package dev.commandworkbench;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dev.commandworkbench.CommandWorkbench.coordinates;
import static dev.commandworkbench.CommandWorkbench.message;
import static dev.commandworkbench.WorkbenchPackets.*;

final class ClipboardService {
    private static final class Session {
        final List<ClipboardEntry> history = new ArrayList<>();
        ClipboardEntry current;
        Paste lastPaste;
        int panel;
        int revision;

        void remember(ClipboardEntry entry) {
            history.remove(entry);
            history.addFirst(entry);
            if (history.size() > MAX_CLIPBOARD_HISTORY) {
                history.removeLast();
            }
        }

        void replace(ClipboardEntry entry) {
            if (current != null && !current.equals(entry)) {
                remember(current);
            }
            current = entry;
        }
    }

    private record Paste(ClipboardSource target, String before, String after) {}

    private final Map<UUID, Session> sessions = new HashMap<>();
    private int nextPanel;

    void remove(ServerPlayer player) {
        sessions.remove(player.getUUID());
    }

    void invalidatePanel(ServerPlayer player) {
        Session session = sessions.get(player.getUUID());
        if (session != null && session.panel != 0) {
            if (ServerPlayNetworking.canSend(player, ClipboardState.TYPE)) {
                ServerPlayNetworking.send(player, new ClipboardState(session.panel, session.revision, Optional.empty(),
                        List.of(), false, false, Component.empty(), ClipboardUpdate.CLOSE));
            }
            session.panel = 0;
        }
    }

    void copy(ServerPlayer player, ClipboardCopy packet) {
        if (CommandWorkbench.heldTool(player, InteractionHand.MAIN_HAND) != CommandWorkbench.Tool.CLIPBOARD
                || !dimension(player).equals(packet.dimension()) || !canUse(player)) {
            return;
        }
        BlockPos pos = packet.pos();
        ServerLevel level = player.level();
        CommandBlockEntity block = target(player, pos);
        if (block == null) {
            return;
        }
        String command = block.getCommandBlock().getCommand();
        if (command.length() > MAX_COMMAND_LENGTH) {
            actionBar(player, "clipboard.too_long", MAX_COMMAND_LENGTH);
            return;
        }
        Session session = session(player);
        session.replace(new ClipboardEntry(command,
                Optional.of(new ClipboardSource(level.dimension().identifier(), pos.immutable()))));
        session.revision++;
        actionBar(player, "clipboard.copied", coordinates(pos));
    }

    void paste(ServerPlayer player, BlockPos pos) {
        if (!canUse(player)) {
            return;
        }
        Session session = sessions.get(player.getUUID());
        if (session == null || session.current == null) {
            actionBar(player, "clipboard.empty");
            return;
        }
        CommandBlockEntity block = target(player, pos);
        if (block == null) {
            return;
        }
        String before = block.getCommandBlock().getCommand();
        String after = session.current.command();
        if (before.equals(after)) {
            return;
        }
        write(player.level(), block, after);
        session.lastPaste = new Paste(new ClipboardSource(dimension(player), pos.immutable()), before, after);
        session.revision++;
        actionBar(player, "clipboard.pasted", coordinates(pos));
    }

    void open(ServerPlayer player) {
        if (!canUse(player)) {
            return;
        }
        Session session = session(player);
        session.panel = ++nextPanel;
        if (session.panel == 0) {
            session.panel = ++nextPanel;
        }
        send(player, session, ClipboardUpdate.OPEN, false,
                message(session.current == null ? "clipboard.empty" : "clipboard.ready"));
    }

    void handle(ServerPlayer player, ClipboardRequest packet) {
        Session session = sessions.get(player.getUUID());
        if (session == null || session.panel == 0 || session.panel != packet.panel()
                || !ServerPlayNetworking.canSend(player, ClipboardState.TYPE)) {
            return;
        }
        if (!player.canUseGameMasterBlocks()) {
            send(player, session, ClipboardUpdate.CLOSE, false, Component.empty());
            session.panel = 0;
            actionBar(player, "clipboard.permission");
            return;
        }
        if (session.revision != packet.revision()) {
            reply(player, session, true, "clipboard.stale");
            return;
        }

        switch (packet.operation()) {
            case SAVE_EDIT -> save(player, session, packet.historyIndex(), packet.command());
            case RESTORE_HISTORY -> {
                int index = packet.historyIndex();
                if (index < 0 || index >= session.history.size()) {
                    reply(player, session, true, "clipboard.missing_history");
                    return;
                }
                ClipboardEntry restored = session.history.remove(index);
                if (session.current != null) {
                    session.remember(session.current);
                }
                session.current = restored;
                session.revision++;
                reply(player, session, false, "clipboard.restored");
            }
            case CLEAR -> {
                if (session.current != null) {
                    session.remember(session.current);
                }
                session.current = null;
                session.revision++;
                reply(player, session, false, "clipboard.cleared");
            }
            case UNDO_PASTE -> undo(player, session);
        }
    }

    private static void save(ServerPlayer player, Session session, int index, String text) {
        if (index < -1 || index >= session.history.size()) {
            reply(player, session, true, "clipboard.missing_history");
            return;
        }
        ClipboardEntry previous = index == -1 ? session.current : session.history.get(index);
        ClipboardEntry edited = new ClipboardEntry(text, previous == null ? Optional.empty() : previous.source());
        if (!edited.equals(previous)) {
            if (index == -1) {
                session.replace(edited);
            } else {
                session.history.set(index, edited);
            }
            session.revision++;
        }
        reply(player, session, false, "clipboard.saved");
    }

    private static void undo(ServerPlayer player, Session session) {
        if (!canUndo(player, session)) {
            reply(player, session, true, "clipboard.no_undo");
            return;
        }
        Paste paste = session.lastPaste;
        BlockPos pos = paste.target().pos();
        ServerLevel level = player.level();
        if (!level.getWorldBorder().isWithinBounds(pos) || !player.isWithinBlockInteractionRange(pos, 1.0)) {
            reply(player, session, true, "clipboard.range");
            return;
        }
        LevelChunk chunk = loadedChunk(level, pos);
        if (chunk == null) {
            reply(player, session, true, "clipboard.undo_unloaded", coordinates(pos));
            return;
        }
        CommandBlockEntity block = commandBlock(chunk, pos);
        if (block == null || !block.getCommandBlock().getCommand().equals(paste.after())) {
            reply(player, session, true, "clipboard.undo_conflict", coordinates(pos));
            return;
        }
        write(level, block, paste.before());
        session.lastPaste = null;
        session.revision++;
        reply(player, session, false, "clipboard.undone", coordinates(pos));
    }

    private static CommandBlockEntity target(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.level();
        if (!player.isWithinBlockInteractionRange(pos, 1.0) || !level.getWorldBorder().isWithinBounds(pos)) {
            actionBar(player, "clipboard.range");
            return null;
        }
        LevelChunk chunk = loadedChunk(level, pos);
        CommandBlockEntity block = chunk == null ? null : commandBlock(chunk, pos);
        if (block == null) {
            actionBar(player, "clipboard.target");
        }
        return block;
    }

    private static LevelChunk loadedChunk(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static CommandBlockEntity commandBlock(LevelChunk chunk, BlockPos pos) {
        if (chunk.getBlockState(pos).getBlock() instanceof CommandBlock
                && chunk.getBlockEntity(pos) instanceof CommandBlockEntity block && !block.isRemoved()) {
            return block;
        }
        return null;
    }

    private static void write(ServerLevel level, CommandBlockEntity block, String text) {
        var command = block.getCommandBlock();
        command.setCommand(text);
        command.onUpdated(level);
    }

    private static boolean canUse(ServerPlayer player) {
        if (!player.canUseGameMasterBlocks()) {
            actionBar(player, "status.permission");
            return false;
        }
        return ServerPlayNetworking.canSend(player, ClipboardState.TYPE);
    }

    private static Identifier dimension(ServerPlayer player) {
        return player.level().dimension().identifier();
    }

    private static boolean canUndo(ServerPlayer player, Session session) {
        return session.lastPaste != null && session.lastPaste.target().dimension().equals(dimension(player));
    }

    private Session session(ServerPlayer player) {
        return sessions.computeIfAbsent(player.getUUID(), ignored -> new Session());
    }

    private static void actionBar(ServerPlayer player, String key, Object... args) {
        player.displayClientMessage(message(key, args), true);
    }

    private static void reply(ServerPlayer player, Session session, boolean error, String key, Object... args) {
        send(player, session, ClipboardUpdate.RESPONSE, error, message(key, args));
    }

    private static void send(ServerPlayer player, Session session, ClipboardUpdate update, boolean error,
                             Component status) {
        ServerPlayNetworking.send(player, new ClipboardState(session.panel, session.revision,
                Optional.ofNullable(session.current), List.copyOf(session.history), canUndo(player, session),
                error, status, update));
    }
}
