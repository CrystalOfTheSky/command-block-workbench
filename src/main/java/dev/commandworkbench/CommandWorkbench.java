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
    public static final ResourceKey<Item> CLIPBOARD_TOOL_KEY = ResourceKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(ID, "clipboard_tool"));
    private static Item selectionTool;
    private static Item clipboardTool;

    public enum Tool { SELECTION, CLIPBOARD, NONE }

    @Override
    public void onInitialize() {
        selectionTool = Registry.register(BuiltInRegistries.ITEM, TOOL_KEY,
                new Item(new Item.Properties().setId(TOOL_KEY).stacksTo(1)));
        clipboardTool = Registry.register(BuiltInRegistries.ITEM, CLIPBOARD_TOOL_KEY,
                new Item(new Item.Properties().setId(CLIPBOARD_TOOL_KEY).stacksTo(1)));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES)
                .register(entries -> {
                    entries.accept(selectionTool);
                    entries.accept(clipboardTool);
                });

        WorkbenchPackets.register();
        SelectionService selections = new SelectionService();
        ClipboardService clipboards = new ClipboardService();
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.LeftClick.TYPE, (packet, context) -> {
            ServerPlayer player = context.player();
            BlockPos pos = packet.pos();
            if (heldTool(player, InteractionHand.MAIN_HAND) == Tool.SELECTION
                    && player.level().dimension().identifier().equals(packet.dimension())
                    && player.isWithinBlockInteractionRange(pos, 1.0)
                    && player.level().getWorldBorder().isWithinBounds(pos)) {
                var chunk = player.level().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                if (chunk != null && !chunk.getBlockState(pos).isAir()) {
                    selections.pick(player, pos, true);
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.ClipboardCopy.TYPE,
                (packet, context) -> clipboards.copy(context.player(), packet));
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.Request.TYPE,
                (packet, context) -> selections.handle(context.player(), packet));
        ServerPlayNetworking.registerGlobalReceiver(WorkbenchPackets.ClipboardRequest.TYPE,
                (packet, context) -> clipboards.handle(context.player(), packet));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            selections.remove(handler.player);
            clipboards.remove(handler.player);
        });
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> {
            selections.sync(player);
            clipboards.invalidatePanel(player);
        });

        AttackBlockCallback.EVENT.register((player, level, hand, pos, face) ->
                heldTool(player, hand) == Tool.NONE ? InteractionResult.PASS : InteractionResult.FAIL);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            Tool tool = heldTool(player, hand);
            if (tool == Tool.NONE) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (player.isShiftKeyDown()) {
                    if (tool == Tool.SELECTION) {
                        selections.open(serverPlayer);
                    } else {
                        clipboards.open(serverPlayer);
                    }
                } else if (tool == Tool.SELECTION) {
                    selections.pick(serverPlayer, hit.getBlockPos(), false);
                } else {
                    clipboards.paste(serverPlayer, hit.getBlockPos());
                }
            }
            return InteractionResult.SUCCESS;
        });
        UseItemCallback.EVENT.register((player, level, hand) -> {
            Tool tool = heldTool(player, hand);
            if (tool == Tool.NONE || !player.isShiftKeyDown()) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (tool == Tool.SELECTION) {
                    selections.open(serverPlayer);
                } else {
                    clipboards.open(serverPlayer);
                }
            }
            return InteractionResult.SUCCESS;
        });
    }

    public static Tool heldTool(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND || player.isSpectator()) {
            return Tool.NONE;
        }
        var stack = player.getMainHandItem();
        if (stack.is(selectionTool)) {
            return Tool.SELECTION;
        }
        return stack.is(clipboardTool) ? Tool.CLIPBOARD : Tool.NONE;
    }

    public static MutableComponent message(String key, Object... args) {
        return Component.translatable(ID + "." + key, args);
    }

    public static Component coordinates(BlockPos pos) {
        return Component.literal(pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
    }
}
