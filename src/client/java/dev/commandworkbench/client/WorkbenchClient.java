package dev.commandworkbench.client;

import dev.commandworkbench.CommandWorkbench;
import dev.commandworkbench.CommandWorkbench.Tool;
import dev.commandworkbench.WorkbenchPackets.ClipboardCopy;
import dev.commandworkbench.WorkbenchPackets.ClipboardState;
import dev.commandworkbench.WorkbenchPackets.ClipboardUpdate;
import dev.commandworkbench.WorkbenchPackets.LeftClick;
import dev.commandworkbench.WorkbenchPackets.PointChange;
import dev.commandworkbench.WorkbenchPackets.Reply;
import dev.commandworkbench.WorkbenchPackets.Selection;
import dev.commandworkbench.WorkbenchPackets.SelectionMode;
import dev.commandworkbench.WorkbenchPackets.SelectionUpdate;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class WorkbenchClient implements ClientModInitializer {
    private static final double POINT_PADDING = 0.012;
    private static final int FREE_COLOR = 0xFF72F7A4;

    private final Map<Identifier, Map<Long, Set<BlockPos>>> pointsByDimension = new HashMap<>();
    private Selection selection;

    @Override
    public void onInitializeClient() {
        ClientPreAttackCallback.EVENT.register((client, player, clicks) -> {
            Tool tool = CommandWorkbench.heldTool(player, InteractionHand.MAIN_HAND);
            if (tool == Tool.NONE || !(client.hitResult instanceof BlockHitResult hit)
                    || hit.getType() != HitResult.Type.BLOCK) {
                return false;
            }
            if (clicks > 0) {
                Identifier dimension = player.level().dimension().identifier();
                if (tool == Tool.SELECTION && ClientPlayNetworking.canSend(LeftClick.TYPE)) {
                    ClientPlayNetworking.send(new LeftClick(dimension, hit.getBlockPos()));
                } else if (tool == Tool.CLIPBOARD && ClientPlayNetworking.canSend(ClipboardCopy.TYPE)) {
                    ClientPlayNetworking.send(new ClipboardCopy(dimension, hit.getBlockPos()));
                }
            }
            return true;
        });
        ClientPlayNetworking.registerGlobalReceiver(Selection.TYPE, (packet, context) -> {
            selection = packet;
            if (packet.update() == SelectionUpdate.CLEARED && packet.mode() == SelectionMode.FREE) {
                pointsByDimension.remove(packet.dimension());
            }
            packet.pointChange().ifPresent(change -> updatePoint(packet.dimension(), change));
            if (packet.update() == SelectionUpdate.OPEN) {
                context.client().setScreen(new WorkbenchScreen(packet));
            } else if (context.client().screen instanceof WorkbenchScreen screen) {
                screen.receiveSelection(packet);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Reply.TYPE, (packet, context) -> {
            if (context.client().screen instanceof WorkbenchScreen screen) {
                screen.receive(packet);
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(ClipboardState.TYPE, (packet, context) -> {
            if (packet.update() == ClipboardUpdate.OPEN) {
                context.client().setScreen(new ClipboardScreen(packet));
            } else if (context.client().screen instanceof ClipboardScreen screen) {
                screen.receive(packet);
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            selection = null;
            pointsByDimension.clear();
        });
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(this::renderSelection);
    }

    private void renderSelection(WorldRenderContext context) {
        Minecraft client = Minecraft.getInstance();
        if (selection == null || client.level == null || client.player == null
                || !client.level.dimension().identifier().equals(selection.dimension())
                || CommandWorkbench.heldTool(client.player, InteractionHand.MAIN_HAND) != Tool.SELECTION) {
            return;
        }
        if (selection.mode() == SelectionMode.FREE) {
            renderPoints(context, client);
            return;
        }
        selection.first().ifPresent(pos -> outline(context, pos, pos, 0xFF42E6FF, 2.0F, 0.012));
        selection.second().ifPresent(pos -> outline(context, pos, pos, 0xFFFFC35C, 2.0F, 0.025));
        if (selection.first().isPresent() && selection.second().isPresent()) {
            BlockPos first = selection.first().orElseThrow();
            BlockPos second = selection.second().orElseThrow();
            if (!first.equals(second)) {
                outline(context, BlockPos.min(first, second), BlockPos.max(first, second),
                        0xFF72F7A4, 1.5F, 0.004);
            }
        }
    }

    private void updatePoint(Identifier dimension, PointChange change) {
        long key = ChunkPos.asLong(change.pos());
        if (change.selected()) {
            pointsByDimension.computeIfAbsent(dimension, ignored -> new HashMap<>())
                    .computeIfAbsent(key, ignored -> new HashSet<>()).add(change.pos());
            return;
        }
        Map<Long, Set<BlockPos>> chunks = pointsByDimension.get(dimension);
        if (chunks == null) {
            return;
        }
        Set<BlockPos> positions = chunks.get(key);
        if (positions != null && positions.remove(change.pos()) && positions.isEmpty()) {
            chunks.remove(key);
        }
    }

    private void renderPoints(WorldRenderContext context, Minecraft client) {
        var cameraState = context.worldState().cameraRenderState;
        Map<Long, Set<BlockPos>> chunks = pointsByDimension.get(selection.dimension());
        if (chunks == null || chunks.isEmpty() || cameraState.pos == null) {
            return;
        }
        var camera = cameraState.pos;
        int chunkX = cameraState.blockPos.getX() >> 4;
        int chunkZ = cameraState.blockPos.getZ() >> 4;
        int radius = client.options.getEffectiveRenderDistance() + 1;
        var buffer = context.consumers().getBuffer(RenderTypes.lines());
        var shape = Shapes.box(-POINT_PADDING, -POINT_PADDING, -POINT_PADDING,
                1 + POINT_PADDING, 1 + POINT_PADDING, 1 + POINT_PADDING);
        for (int x = chunkX - radius; x <= chunkX + radius; x++) {
            for (int z = chunkZ - radius; z <= chunkZ + radius; z++) {
                Set<BlockPos> positions = chunks.get(ChunkPos.asLong(x, z));
                if (positions == null) {
                    continue;
                }
                for (BlockPos pos : positions) {
                    ShapeRenderer.renderShape(context.matrices(), buffer, shape, pos.getX() - camera.x,
                            pos.getY() - camera.y, pos.getZ() - camera.z, FREE_COLOR, 2.0F);
                }
            }
        }
    }

    private static void outline(WorldRenderContext context, BlockPos min, BlockPos max, int color, float width,
                                double padding) {
        var camera = context.worldState().cameraRenderState.pos;
        if (camera == null) {
            return;
        }
        var shape = Shapes.box(-padding, -padding, -padding,
                (double) max.getX() - min.getX() + 1 + padding,
                (double) max.getY() - min.getY() + 1 + padding,
                (double) max.getZ() - min.getZ() + 1 + padding);
        ShapeRenderer.renderShape(context.matrices(), context.consumers().getBuffer(RenderTypes.lines()),
                shape, min.getX() - camera.x, min.getY() - camera.y, min.getZ() - camera.z, color, width);
    }
}
