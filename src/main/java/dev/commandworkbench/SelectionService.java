package dev.commandworkbench;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static dev.commandworkbench.CommandWorkbench.coordinates;
import static dev.commandworkbench.CommandWorkbench.message;
import static dev.commandworkbench.WorkbenchPackets.*;

final class SelectionService {
    private static final int MAX_CHUNKS = 1_024;
    private static final Comparator<Row> BY_POSITION = Comparator
            .comparingInt((Row row) -> row.pos().getX())
            .thenComparingInt(row -> row.pos().getY()).thenComparingInt(row -> row.pos().getZ());

    private final Map<UUID, Session> sessions = new HashMap<>();
    private int nextPanel;
    private int nextPreview;

    private static final class Session {
        final Map<Identifier, Choices> choicesByDimension = new HashMap<>();
        int panel;
        Identifier panelDimension;
        Preview preview;
        History history;
    }

    private static final class Choices {
        SelectionMode mode = SelectionMode.CUBOID;
        BlockPos first;
        BlockPos second;
        final Set<BlockPos> points = new HashSet<>();

        void clear() {
            if (mode == SelectionMode.FREE) {
                points.clear();
            } else {
                first = null;
                second = null;
            }
        }
    }

    private record Preview(int id, List<Row> rows) {}
    private record History(Identifier dimension, List<Row> rows) {}

    void remove(ServerPlayer player) {
        sessions.remove(player.getUUID());
    }

    void sync(ServerPlayer player) {
        Session session = sessions.get(player.getUUID());
        if (session != null) {
            session.panel = 0;
            session.preview = null;
            sendSelection(player, session, SelectionUpdate.WORLD, null);
        }
    }

    void pick(ServerPlayer player, BlockPos pos, boolean leftClick) {
        if (!canEdit(player) || !player.isWithinBlockInteractionRange(pos, 1.0)) {
            return;
        }
        Session session = session(player);
        Choices choices = choices(player, session);
        if (choices.mode == SelectionMode.FREE) {
            boolean selected = !leftClick;
            boolean changed = selected ? choices.points.add(pos.immutable()) : choices.points.remove(pos);
            if (!changed) {
                return;
            }
            session.preview = null;
            sendSelection(player, session, SelectionUpdate.WORLD, new PointChange(pos, selected));
            player.displayClientMessage(message(selected ? "point.selected" : "point.removed",
                    coordinates(pos), choices.points.size()), true);
            return;
        }
        if (pos.equals(leftClick ? choices.first : choices.second)) {
            return;
        }
        if (leftClick) {
            choices.first = pos.immutable();
        } else {
            choices.second = pos.immutable();
        }
        session.preview = null;
        sendSelection(player, session, SelectionUpdate.WORLD, null);
        player.displayClientMessage(message(leftClick ? "corner.first_set" : "corner.second_set", coordinates(pos)), true);
    }

    void open(ServerPlayer player) {
        if (!canEdit(player)) {
            return;
        }
        Session session = session(player);
        session.panel = ++nextPanel;
        session.preview = null;
        session.panelDimension = dimension(player);
        sendSelection(player, session, SelectionUpdate.OPEN, null);
    }

    void handle(ServerPlayer player, Request packet) {
        Session session = sessions.get(player.getUUID());
        if (session == null || session.panel == 0 || session.panel != packet.panel()
                || !dimension(player).equals(session.panelDimension)) {
            return;
        }
        if (!player.canUseGameMasterBlocks()) {
            fail(player, session, message("status.permission"));
            return;
        }
        ServerLevel level = player.level();
        switch (packet.operation()) {
            case PREVIEW -> preview(player, session, level, packet.find(), packet.replacement());
            case APPLY -> apply(player, session, level, packet);
            case UNDO -> undo(player, session, level);
            case CLEAR_SELECTION -> {
                choices(player, session).clear();
                session.preview = null;
                sendSelection(player, session, SelectionUpdate.CLEARED, null);
            }
            case SELECT_CUBOID_MODE, SELECT_FREE_MODE -> {
                Choices choices = choices(player, session);
                choices.mode = packet.operation() == Operation.SELECT_CUBOID_MODE
                        ? SelectionMode.CUBOID : SelectionMode.FREE;
                session.preview = null;
                sendSelection(player, session, SelectionUpdate.MODE_CHANGED, null);
            }
        }
    }

    private void preview(ServerPlayer player, Session session, ServerLevel level, String find, String replacement) {
        session.preview = null;
        Choices choices = choices(player, session);
        boolean free = choices.mode == SelectionMode.FREE;
        if (free && choices.points.isEmpty()) {
            fail(player, session, message("status.missing_points"));
            return;
        }
        if (!free && (choices.first == null || choices.second == null)) {
            fail(player, session, message("status.missing_corners"));
            return;
        }
        if (find.isEmpty() || find.equals(replacement)) {
            fail(player, session, message(find.isEmpty() ? "status.empty_find" : "status.same_text"));
            return;
        }

        PreviewSearch search = new PreviewSearch(find, replacement);
        if (free) {
            scanPoints(level, choices.points, search);
        } else {
            scanCuboid(level, choices, search);
        }
        if (search.error != null) {
            fail(player, session, search.error);
            return;
        }

        search.rows.sort(BY_POSITION);
        int previewId = search.rows.isEmpty() ? 0 : ++nextPreview;
        List<Row> rows = List.copyOf(search.rows);
        session.preview = rows.isEmpty() ? null : new Preview(previewId, rows);
        ServerPlayNetworking.send(player, new Reply(session.panel, previewId, canUndo(player, session), false,
                message("status.preview", search.scanned, rows.size(), search.totalMatches),
                search.scanned, search.unloaded, rows));
    }

    private static void scanPoints(ServerLevel level, Set<BlockPos> points, PreviewSearch search) {
        Set<Long> unloadedChunks = new HashSet<>();
        for (BlockPos pos : points) {
            long chunkKey = ChunkPos.asLong(pos);
            if (unloadedChunks.contains(chunkKey)) {
                continue;
            }
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey));
            if (chunk == null) {
                unloadedChunks.add(chunkKey);
            } else if (!search.scan(chunk, pos)) {
                return;
            }
        }
        search.unloaded = unloadedChunks.size();
    }

    private static void scanCuboid(ServerLevel level, Choices choices, PreviewSearch search) {
        BlockPos min = BlockPos.min(choices.first, choices.second);
        BlockPos max = BlockPos.max(choices.first, choices.second);
        int minChunkX = min.getX() >> 4;
        int maxChunkX = max.getX() >> 4;
        int minChunkZ = min.getZ() >> 4;
        int maxChunkZ = max.getZ() >> 4;
        if ((long) (maxChunkX - minChunkX + 1) * (maxChunkZ - minChunkZ + 1) > MAX_CHUNKS) {
            search.error = message("status.large_region", MAX_CHUNKS);
            return;
        }

        for (int x = minChunkX; x <= maxChunkX; x++) {
            for (int z = minChunkZ; z <= maxChunkZ; z++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) {
                    search.unloaded++;
                    continue;
                }
                for (BlockPos pos : chunk.getBlockEntitiesPos()) {
                    if (inside(pos, min, max) && !search.scan(chunk, pos)) {
                        return;
                    }
                }
            }
        }
    }

    private static final class PreviewSearch {
        final String find;
        final String replacement;
        final List<Row> rows = new ArrayList<>();
        int scanned;
        int unloaded;
        int totalCharacters;
        int totalMatches;
        Component error;

        PreviewSearch(String find, String replacement) {
            this.find = find;
            this.replacement = replacement;
        }

        boolean scan(LevelChunk chunk, BlockPos pos) {
            if (!(chunk.getBlockState(pos).getBlock() instanceof CommandBlock)
                    || !(chunk.getBlockEntity(pos) instanceof CommandBlockEntity entity)) {
                return true;
            }
            scanned++;
            String before = entity.getCommandBlock().getCommand();
            int matches = count(before, find);
            if (matches == 0) {
                return true;
            }
            long newLength = (long) before.length() + (long) matches * (replacement.length() - find.length());
            if (before.length() > MAX_COMMAND_LENGTH || newLength > MAX_COMMAND_LENGTH) {
                error = message("status.long_command", coordinates(pos), MAX_COMMAND_LENGTH);
                return false;
            }
            totalCharacters += before.length() + (int) newLength;
            if (rows.size() >= MAX_ROWS || totalCharacters > MAX_PREVIEW_CHARACTERS) {
                error = message("status.large_preview", MAX_ROWS, MAX_PREVIEW_CHARACTERS);
                return false;
            }
            totalMatches += matches;
            rows.add(new Row(pos, before, before.replace(find, replacement), matches));
            return true;
        }
    }

    private void apply(ServerPlayer player, Session session, ServerLevel level, Request packet) {
        Preview preview = session.preview;
        session.preview = null;
        if (preview == null || preview.id() != packet.preview() || packet.rows().isEmpty()) {
            fail(player, session, message("status.preview_again"));
            return;
        }
        List<Row> chosen = new ArrayList<>(packet.rows().size());
        int previous = -1;
        for (int index : packet.rows()) {
            if (index <= previous || index >= preview.rows().size()) {
                fail(player, session, message("status.preview_again"));
                return;
            }
            previous = index;
            chosen.add(preview.rows().get(index));
        }
        if (write(player, session, level, chosen, false)) {
            session.history = new History(dimension(player), List.copyOf(chosen));
            reply(player, session, false, message("status.applied", chosen.size()));
        }
    }

    private void undo(ServerPlayer player, Session session, ServerLevel level) {
        session.preview = null;
        if (!canUndo(player, session)) {
            fail(player, session, message("status.no_undo"));
            return;
        }
        List<Row> rows = session.history.rows();
        if (write(player, session, level, rows, true)) {
            session.history = null;
            reply(player, session, false, message("status.undone", rows.size()));
        }
    }

    private boolean write(ServerPlayer player, Session session, ServerLevel level, List<Row> rows, boolean undo) {
        List<CommandBlockEntity> entities = new ArrayList<>(rows.size());
        for (Row row : rows) {
            BlockPos pos = row.pos();
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) {
                fail(player, session, message("status.unloaded_conflict", coordinates(pos)));
                return false;
            }
            String expected = undo ? row.after() : row.before();
            if (!(chunk.getBlockEntity(pos) instanceof CommandBlockEntity entity) || entity.isRemoved()
                    || !(entity.getBlockState().getBlock() instanceof CommandBlock)
                    || !entity.getCommandBlock().getCommand().equals(expected)) {
                fail(player, session, message("status.changed_conflict", coordinates(pos)));
                return false;
            }
            entities.add(entity);
        }
        for (int i = 0; i < rows.size(); i++) {
            entities.get(i).getCommandBlock().setCommand(undo ? rows.get(i).before() : rows.get(i).after());
        }
        for (CommandBlockEntity entity : entities) {
            // setCommand already marks the block entity dirty. This also sends the client update.
            entity.getCommandBlock().onUpdated(level);
        }
        return true;
    }

    private static boolean inside(BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX()
                && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    private static int count(String text, String find) {
        int matches = 0;
        for (int from = 0; (from = text.indexOf(find, from)) >= 0; from += find.length()) {
            matches++;
        }
        return matches;
    }

    private static boolean canEdit(ServerPlayer player) {
        if (!player.canUseGameMasterBlocks()) {
            player.displayClientMessage(message("status.permission"), true);
            return false;
        }
        return ServerPlayNetworking.canSend(player, Selection.TYPE);
    }

    private static Identifier dimension(ServerPlayer player) {
        return player.level().dimension().identifier();
    }

    private static boolean canUndo(ServerPlayer player, Session session) {
        return session.history != null && session.history.dimension().equals(dimension(player));
    }

    private Session session(ServerPlayer player) {
        return sessions.computeIfAbsent(player.getUUID(), ignored -> new Session());
    }

    private static Choices choices(ServerPlayer player, Session session) {
        return session.choicesByDimension.computeIfAbsent(dimension(player), ignored -> new Choices());
    }

    private static void sendSelection(ServerPlayer player, Session session, SelectionUpdate update, PointChange change) {
        if (!ServerPlayNetworking.canSend(player, Selection.TYPE)) {
            return;
        }
        Identifier dimension = dimension(player);
        Choices choices = choices(player, session);
        ServerPlayNetworking.send(player, new Selection(dimension, choices.mode, Optional.ofNullable(choices.first),
                Optional.ofNullable(choices.second), choices.points.size(), Optional.ofNullable(change),
                session.panel, update, canUndo(player, session)));
    }

    private static void fail(ServerPlayer player, Session session, Component status) {
        reply(player, session, true, status);
    }

    private static void reply(ServerPlayer player, Session session, boolean error, Component status) {
        ServerPlayNetworking.send(player, new Reply(session.panel, 0, canUndo(player, session), error,
                status, 0, 0, List.of()));
    }
}
