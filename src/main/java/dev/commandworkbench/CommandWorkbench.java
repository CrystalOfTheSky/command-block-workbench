package dev.commandworkbench;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;

public final class CommandWorkbench implements ModInitializer {
    public static final String ID = "commandworkbench";
    public static final ResourceKey<Item> TOOL_KEY = ResourceKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(ID, "selection_tool"));
    private static Item tool;

    @Override
    public void onInitialize() {
        tool = Registry.register(BuiltInRegistries.ITEM, TOOL_KEY,
                new Item(new Item.Properties().setId(TOOL_KEY).stacksTo(1)));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> entries.accept(tool));

        WorkbenchPackets.register();
        SelectionService selections = new SelectionService();
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.LeftClick.TYPE, (packet, context) -> {
            ServerPlayer player = context.player();
            BlockPos pos = packet.pos();
            if (usingTool(player, InteractionHand.MAIN_HAND)
                    && player.level().dimension().identifier().equals(packet.dimension())
                    && player.isWithinBlockInteractionRange(pos, 1.0)
                    && player.level().getWorldBorder().isWithinBounds(pos)) {
                var chunk = player.level().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk != null && !chunk.getBlockState(pos).isAir()) {
                    selections.pick(player, pos, true);
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.Request.TYPE,
                (packet, context) -> selections.handle(context.player(), packet));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> selections.remove(handler.player));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(
                (player, origin, destination) -> selections.sync(player));

        AttackBlockCallback.EVENT.register((player, level, hand, pos, face) -> {
            if (!usingTool(player, hand)) {
                return InteractionResult.PASS;
            }
            return InteractionResult.FAIL;
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!usingTool(player, hand)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (player.isShiftKeyDown()) {
                    selections.open(serverPlayer);
                } else {
                    selections.pick(serverPlayer, hit.getBlockPos(), false);
                }
            }
            return InteractionResult.SUCCESS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (!usingTool(player, hand) || !player.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                selections.open(serverPlayer);
            }
            return InteractionResult.SUCCESS;
        });
    }

    public static boolean usingTool(Player player, InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND && !player.isSpectator()
                && player.getMainHandItem().is(tool);
    }

    public static MutableComponent message(String key, Object... args) {
        return Component.translatable(ID + "." + key, args);
    }

    public static Component coordinates(BlockPos pos) {
        return Component.literal(pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
    }
}
