package dev.commandworkbench;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class WorkbenchPackets {
    public static final int MAX_COMMAND_LENGTH = 32_500;
    public static final int MAX_ROWS = 2_048;
    public static final int MAX_PREVIEW_CHARACTERS = 240_000;

    private WorkbenchPackets() {}

    public static void register() {
        PayloadTypeRegistry.playC2S().register(LeftClick.TYPE, LeftClick.CODEC);
        PayloadTypeRegistry.playC2S().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.playS2C().register(Selection.TYPE, Selection.CODEC);
        PayloadTypeRegistry.playS2C().register(Reply.TYPE, Reply.CODEC);
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> type(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(CommandWorkbench.ID, path));
    }

    private static int readCount(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ROWS) {
            throw new DecoderException("Invalid command workbench row count: " + count);
        }
        return count;
    }

    public enum Operation { PREVIEW, APPLY, UNDO, CLEAR_SELECTION, SELECT_CUBOID_MODE, SELECT_FREE_MODE }

    public enum SelectionMode { CUBOID, FREE }

    public enum SelectionUpdate { WORLD, OPEN, CLEARED, MODE_CHANGED }

    public record LeftClick(Identifier dimension, BlockPos pos) implements CustomPacketPayload {
        public static final Type<LeftClick> TYPE = WorkbenchPackets.type("left_click");
        public static final StreamCodec<RegistryFriendlyByteBuf, LeftClick> CODEC = StreamCodec.composite(
                Identifier.STREAM_CODEC, LeftClick::dimension,
                BlockPos.STREAM_CODEC, LeftClick::pos, LeftClick::new);

        @Override
        public Type<LeftClick> type() {
            return TYPE;
        }
    }

    public record Request(Operation operation, int panel, int preview, String find, String replacement,
                          List<Integer> rows) implements CustomPacketPayload {
        public static final Type<Request> TYPE = WorkbenchPackets.type("request_v2");
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
                StreamCodec.ofMember(Request::write, Request::read);

        private static Request read(RegistryFriendlyByteBuf buf) {
            Operation operation = buf.readEnum(Operation.class);
            int panel = buf.readVarInt();
            if (operation == Operation.PREVIEW) {
                return new Request(operation, panel, 0, buf.readUtf(MAX_COMMAND_LENGTH),
                        buf.readUtf(MAX_COMMAND_LENGTH), List.of());
            }
            if (operation == Operation.APPLY) {
                int preview = buf.readVarInt();
                int count = readCount(buf);
                List<Integer> rows = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    rows.add(buf.readVarInt());
                }
                return new Request(operation, panel, preview, "", "", rows);
            }
            return new Request(operation, panel, 0, "", "", List.of());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeEnum(operation);
            buf.writeVarInt(panel);
            if (operation == Operation.PREVIEW) {
                buf.writeUtf(find, MAX_COMMAND_LENGTH);
                buf.writeUtf(replacement, MAX_COMMAND_LENGTH);
            } else if (operation == Operation.APPLY) {
                buf.writeVarInt(preview);
                buf.writeVarInt(rows.size());
                rows.forEach(buf::writeVarInt);
            }
        }

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    public record PointChange(BlockPos pos, boolean selected) {
        private static PointChange read(FriendlyByteBuf buf) {
            return new PointChange(buf.readBlockPos(), buf.readBoolean());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeBoolean(selected);
        }
    }

    public record Selection(Identifier dimension, SelectionMode mode, Optional<BlockPos> first,
                            Optional<BlockPos> second, int freeCount, Optional<PointChange> pointChange,
                            int panel, SelectionUpdate update, boolean canUndo) implements CustomPacketPayload {
        public static final Type<Selection> TYPE = WorkbenchPackets.type("selection_v2");
        public static final StreamCodec<RegistryFriendlyByteBuf, Selection> CODEC =
                StreamCodec.ofMember(Selection::write, Selection::read);

        private static Selection read(RegistryFriendlyByteBuf buf) {
            return new Selection(buf.readIdentifier(), buf.readEnum(SelectionMode.class),
                    buf.readOptional(RegistryFriendlyByteBuf::readBlockPos),
                    buf.readOptional(RegistryFriendlyByteBuf::readBlockPos), buf.readVarInt(),
                    buf.readOptional(PointChange::read), buf.readVarInt(),
                    buf.readEnum(SelectionUpdate.class), buf.readBoolean());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeIdentifier(dimension);
            buf.writeEnum(mode);
            buf.writeOptional(first, RegistryFriendlyByteBuf::writeBlockPos);
            buf.writeOptional(second, RegistryFriendlyByteBuf::writeBlockPos);
            buf.writeVarInt(freeCount);
            buf.writeOptional(pointChange, (buffer, change) -> change.write(buffer));
            buf.writeVarInt(panel);
            buf.writeEnum(update);
            buf.writeBoolean(canUndo);
        }

        @Override
        public Type<Selection> type() {
            return TYPE;
        }
    }

    public record Row(BlockPos pos, String before, String after, int matches) {
        private static Row read(RegistryFriendlyByteBuf buf) {
            return new Row(buf.readBlockPos(), buf.readUtf(MAX_COMMAND_LENGTH),
                    buf.readUtf(MAX_COMMAND_LENGTH), buf.readVarInt());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeBlockPos(pos);
            buf.writeUtf(before, MAX_COMMAND_LENGTH);
            buf.writeUtf(after, MAX_COMMAND_LENGTH);
            buf.writeVarInt(matches);
        }
    }

    public record Reply(int panel, int preview, boolean canUndo, boolean error, Component message,
                        int scanned, int unloaded, List<Row> rows) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = WorkbenchPackets.type("reply");
        public static final StreamCodec<RegistryFriendlyByteBuf, Reply> CODEC =
                StreamCodec.ofMember(Reply::write, Reply::read);

        private static Reply read(RegistryFriendlyByteBuf buf) {
            int panel = buf.readVarInt();
            int preview = buf.readVarInt();
            boolean canUndo = buf.readBoolean();
            boolean error = buf.readBoolean();
            Component message = ComponentSerialization.STREAM_CODEC.decode(buf);
            int scanned = buf.readVarInt();
            int unloaded = buf.readVarInt();
            int count = readCount(buf);
            List<Row> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rows.add(Row.read(buf));
            }
            return new Reply(panel, preview, canUndo, error, message, scanned, unloaded, rows);
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeVarInt(panel);
            buf.writeVarInt(preview);
            buf.writeBoolean(canUndo);
            buf.writeBoolean(error);
            ComponentSerialization.STREAM_CODEC.encode(buf, message);
            buf.writeVarInt(scanned);
            buf.writeVarInt(unloaded);
            buf.writeVarInt(rows.size());
            rows.forEach(row -> row.write(buf));
        }

        @Override
        public Type<Reply> type() {
            return TYPE;
        }
    }
}
