package dev.commandworkbench.client;

import dev.commandworkbench.WorkbenchPackets.Operation;
import dev.commandworkbench.WorkbenchPackets.Reply;
import dev.commandworkbench.WorkbenchPackets.Request;
import dev.commandworkbench.WorkbenchPackets.Row;
import dev.commandworkbench.WorkbenchPackets.Selection;
import dev.commandworkbench.WorkbenchPackets.SelectionMode;
import dev.commandworkbench.WorkbenchPackets.SelectionUpdate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import static dev.commandworkbench.CommandWorkbench.coordinates;
import static dev.commandworkbench.CommandWorkbench.message;
import static dev.commandworkbench.WorkbenchPackets.MAX_COMMAND_LENGTH;

final class WorkbenchScreen extends Screen {
    private static final int ROW_HEIGHT = 37;
    private static final int LIST_TOP = 131;
    private static final int WHITE = 0xFFF1F5FA;
    private static final int MUTED = 0xFFABBDCC;
    private static final int ACCENT = 0xFF72E8BA;
    private static final int RED = 0xFFFF9589;
    private static final int PANEL = 0xF0152130;
    private static final int BORDER = 0xFF456076;

    private Selection selection;
    private final BitSet checked = new BitSet();
    private final List<Component> highlights = new ArrayList<>();
    private List<Row> rows = List.of();
    private int previewId;
    private int offset;
    private int detailIndex = -1;
    private int detailOffset;
    private List<FormattedCharSequence> detailLines = List.of();
    private int pendingTicks;
    private boolean canUndo;
    private boolean error;
    private int unloaded;
    private Component status;
    private String search = "";
    private String replacement = "";
    private int left;
    private int right;
    private int listBottom;
    private int visibleRows;
    private EditBox searchBox;
    private EditBox replacementBox;
    private Button previewButton;
    private Button applyButton;
    private Button undoButton;
    private Button modeButton;
    private Button clearButton;
    private Button toggleButton;
    private Button upButton;
    private Button downButton;
    private Button copyBeforeButton;
    private Button copyAfterButton;

    WorkbenchScreen(Selection selection) {
        super(message("screen.title"));
        this.selection = selection;
        canUndo = selection.canUndo();
        status = selectionStatus();
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(width - 16, 680);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
        listBottom = Math.max(LIST_TOP + ROW_HEIGHT, height - 69);
        visibleRows = Math.max(1, (listBottom - LIST_TOP) / ROW_HEIGHT);
        offset = Math.min(offset, maxOffset());

        int selectionButtonWidth = (right - left - 28) / 2;
        modeButton = button(modeLabel(), left + 12, 24, selectionButtonWidth, () ->
                selectionAction(isFree() ? Operation.SELECT_CUBOID_MODE : Operation.SELECT_FREE_MODE));
        clearButton = button("button.clear_selection", left + 16 + selectionButtonWidth, 24, selectionButtonWidth,
                () -> selectionAction(Operation.CLEAR_SELECTION));
        int fieldWidth = right - left - 27;
        searchBox = field("screen.find", left + 12, 74, fieldWidth, search, text -> {
            search = text;
            inputsChanged();
        });
        replacementBox = field("screen.replace", left + 12, 106, fieldWidth, replacement, text -> {
            replacement = text;
            inputsChanged();
        });

        int column = (right - left - 30) / 4;
        int y = height - 27;
        previewButton = button("button.preview", left + 6, y, column, this::preview);
        applyButton = button("button.apply", left + 12 + column, y, column, this::apply);
        undoButton = button("button.undo", left + 18 + 2 * column, y, column, this::undo);
        button("button.close", left + 24 + 3 * column, y, column, this::onClose);
        toggleButton = button("button.clear_checks", left + 10, height - 51, 80, this::toggleChecks);

        upButton = button("button.previous", right - 68, height - 51, 24,
                () -> scroll(detailIndex >= 0 ? -detailPage() : -visibleRows));
        downButton = button("button.next", right - 40, height - 51, 24,
                () -> scroll(detailIndex >= 0 ? detailPage() : visibleRows));
        copyBeforeButton = button("button.copy_before", left + 10, height - 51, 78, () -> copy(false));
        copyAfterButton = button("button.copy_after", left + 92, height - 51, 78, () -> copy(true));
        if (detailIndex >= 0) {
            buildDetails();
        } else if (selectionReady()) {
            setInitialFocus(searchBox);
        }
        updateControls();
    }

    private EditBox field(String label, int x, int y, int width, String value,
                          java.util.function.Consumer<String> onChange) {
        var field = new EditBox(font, x, y, width, 17, message(label));
        field.setMaxLength(MAX_COMMAND_LENGTH);
        field.setValue(value);
        field.setResponder(onChange);
        return addRenderableWidget(field);
    }

    private Button button(String label, int x, int y, int width, Runnable action) {
        Component caption = message(label);
        return addRenderableWidget(Button.builder(caption, ignored -> action.run())
                .bounds(x, y, width, 19).tooltip(Tooltip.create(caption)).build());
    }

    private boolean isFree() {
        return selection.mode() == SelectionMode.FREE;
    }

    private String modeLabel() {
        return isFree() ? "button.mode_free" : "button.mode_cuboid";
    }

    private boolean selectionReady() {
        if (isFree()) {
            return selection.freeCount() > 0;
        }
        return selection.first().isPresent() && selection.second().isPresent();
    }

    private boolean hasSelection() {
        return isFree() ? selection.freeCount() > 0 : selection.first().isPresent() || selection.second().isPresent();
    }

    private Component selectionStatus() {
        if (selectionReady()) {
            return message("status.ready");
        }
        return message(isFree() ? "status.missing_points" : "status.missing_corners");
    }

    private void updateControls() {
        boolean ready = pendingTicks == 0;
        boolean details = detailIndex >= 0;
        boolean canPreview = ready && !details && selectionReady();
        modeButton.active = ready;
        modeButton.setMessage(message(modeLabel()));
        modeButton.setTooltip(Tooltip.create(message(isFree() ? "screen.switch_to_cuboid" : "screen.switch_to_free")));
        clearButton.active = ready && hasSelection();
        searchBox.setEditable(canPreview);
        replacementBox.setEditable(canPreview);
        previewButton.active = canPreview && !search.isEmpty()
                && !search.equals(replacement);
        applyButton.active = ready && !details && previewId != 0 && !checked.isEmpty();
        undoButton.active = ready && !details && canUndo;
        toggleButton.visible = !details;
        toggleButton.active = ready && !rows.isEmpty();
        toggleButton.setMessage(message(checked.cardinality() == rows.size() ? "button.clear_checks" : "button.check_all"));
        copyBeforeButton.visible = details;
        copyAfterButton.visible = details;
        upButton.active = details ? detailOffset > 0 : offset > 0;
        downButton.active = details ? detailOffset < maxDetailOffset() : offset < maxOffset();
    }

    private void inputsChanged() {
        clearPreview();
        status = message("status.ready");
        error = false;
        updateControls();
    }

    private void clearPreview() {
        previewId = 0;
        rows = List.of();
        highlights.clear();
        checked.clear();
        offset = 0;
        unloaded = 0;
        detailIndex = -1;
        detailLines = List.of();
    }

    private void preview() {
        send(new Request(Operation.PREVIEW, selection.panel(), 0, search, replacement, List.of()));
    }

    private void apply() {
        send(new Request(Operation.APPLY, selection.panel(), previewId, "", "", checked.stream().boxed().toList()));
    }

    private void undo() {
        send(new Request(Operation.UNDO, selection.panel(), 0, "", "", List.of()));
    }

    private void selectionAction(Operation operation) {
        send(new Request(operation, selection.panel(), 0, "", "", List.of()));
    }

    private void send(Request request) {
        if (!ClientPlayNetworking.canSend(Request.TYPE)) {
            status = message("status.connection");
            error = true;
            return;
        }
        pendingTicks = 200;
        status = message("status.waiting");
        error = false;
        clearFocus();
        updateControls();
        ClientPlayNetworking.send(request);
    }

    void receive(Reply reply) {
        if (reply.panel() != selection.panel()) {
            return;
        }
        pendingTicks = 0;
        clearPreview();
        previewId = reply.preview();
        canUndo = reply.canUndo();
        error = reply.error();
        status = reply.message();
        unloaded = reply.unloaded();
        rows = reply.rows();
        checked.set(0, rows.size());
        for (Row row : rows) {
            highlights.add(highlight(row.before(), search));
        }
        updateControls();
    }

    void receiveSelection(Selection update) {
        if (update.panel() != selection.panel() || !update.dimension().equals(selection.dimension())) {
            if (update.panel() == 0) {
                onClose();
            }
            return;
        }
        selection = update;
        if (update.update() != SelectionUpdate.WORLD) {
            pendingTicks = 0;
        }
        clearPreview();
        canUndo = update.canUndo();
        error = false;
        status = update.update() == SelectionUpdate.CLEARED ? message("status.selection_cleared") : selectionStatus();
        updateControls();
    }

    private static Component highlight(String input, String find) {
        if (find.isEmpty()) {
            return Component.literal(input);
        }
        var styled = Component.empty();
        int start = 0;
        int match;
        while ((match = input.indexOf(find, start)) >= 0) {
            if (match > start) {
                styled.append(input.substring(start, match));
            }
            int end = match + find.length();
            while (input.startsWith(find, end)) {
                end += find.length();
            }
            styled.append(Component.literal(input.substring(match, end)).withStyle(ChatFormatting.GOLD));
            start = end;
        }
        if (start < input.length()) {
            styled.append(input.substring(start));
        }
        return styled;
    }

    private void toggleChecks() {
        if (checked.cardinality() == rows.size()) {
            checked.clear();
        } else {
            checked.set(0, rows.size());
        }
        updateControls();
    }

    private void showDetails(int index) {
        detailIndex = index;
        detailOffset = 0;
        clearFocus();
        buildDetails();
        updateControls();
    }

    private void buildDetails() {
        Row row = rows.get(detailIndex);
        int lineWidth = right - left - 32;
        var lines = new ArrayList<FormattedCharSequence>();
        lines.addAll(font.split(message("screen.before").withStyle(ChatFormatting.YELLOW), lineWidth));
        lines.addAll(font.split(highlights.get(detailIndex), lineWidth));
        lines.add(FormattedCharSequence.EMPTY);
        lines.addAll(font.split(message("screen.after").withStyle(ChatFormatting.GREEN), lineWidth));
        Component after = row.after().isEmpty() ? message("screen.empty").withStyle(ChatFormatting.GRAY)
                : Component.literal(row.after());
        lines.addAll(font.split(after, lineWidth));
        detailLines = lines;
        detailOffset = Math.min(detailOffset, maxDetailOffset());
    }

    private void closeDetails() {
        detailIndex = -1;
        detailLines = List.of();
        clearFocus();
        updateControls();
    }

    private void copy(boolean after) {
        Row row = rows.get(detailIndex);
        minecraft.keyboardHandler.setClipboard(after ? row.after() : row.before());
        status = message("status.copied");
        error = false;
    }

    private void scroll(int amount) {
        if (detailIndex >= 0) {
            detailOffset = Math.clamp(detailOffset + amount, 0, maxDetailOffset());
        } else {
            offset = Math.clamp(offset + amount, 0, maxOffset());
        }
        updateControls();
    }

    private int maxOffset() {
        return Math.max(0, rows.size() - visibleRows);
    }

    private int detailPage() {
        return Math.max(1, (listBottom - LIST_TOP - 18) / 11);
    }

    private int maxDetailOffset() {
        return Math.max(0, detailLines.size() - detailPage());
    }

    @Override
    public void tick() {
        if (pendingTicks > 0 && --pendingTicks == 0) {
            clearPreview();
            status = message("status.timeout");
            error = true;
            updateControls();
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() == 0 && pendingTicks == 0 && event.x() >= left + 9 && event.x() < right - 9
                && event.y() >= LIST_TOP && event.y() < listBottom) {
            if (detailIndex >= 0) {
                if (event.y() < LIST_TOP + 19) {
                    closeDetails();
                    return true;
                }
            } else {
                int index = offset + ((int) event.y() - LIST_TOP) / ROW_HEIGHT;
                if (index < rows.size() && index < offset + visibleRows) {
                    if (event.x() < left + 33) {
                        checked.flip(index);
                        updateControls();
                    } else {
                        showDetails(index);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (dy != 0 && mouseX >= left && mouseX < right && mouseY >= LIST_TOP && mouseY < listBottom) {
            int step = detailIndex >= 0 ? 3 : 1;
            scroll(dy > 0 ? -step : step);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape() && detailIndex >= 0) {
            closeDetails();
            return true;
        }
        if (event.hasControlDownWithQuirk() && event.key() == GLFW.GLFW_KEY_F
                && pendingTicks == 0 && detailIndex < 0 && selectionReady()) {
            setInitialFocus(searchBox);
            return true;
        }
        if (event.isConfirmation() && previewButton.active
                && (getFocused() == searchBox || getFocused() == replacementBox)) {
            preview();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, 6, right, height - 4, PANEL);
        graphics.renderOutline(left, 6, right - left, height - 10, BORDER);
        graphics.drawCenteredString(font, title, width / 2, 13, WHITE);
        Component selectionSummary;
        if (isFree()) {
            selectionSummary = message("screen.points", selection.freeCount());
        } else {
            String first = selection.first().map(pos -> coordinates(pos).getString()).orElse("—");
            String second = selection.second().map(pos -> coordinates(pos).getString()).orElse("—");
            selectionSummary = message("screen.corners", first, second);
        }
        clipped(graphics, selectionSummary, left + 12, 48, right - 10, MUTED);
        graphics.drawString(font, message("screen.find"), left + 12, 63, WHITE);
        graphics.drawString(font, message("screen.replace"), left + 12, 95, WHITE);

        if (detailIndex >= 0) {
            renderDetails(graphics, mouseY);
        } else {
            renderRows(graphics, mouseX, mouseY);
        }
        graphics.fill(left + 8, height - 29, right - 8, height - 28, BORDER);
        var info = Component.empty().append(status);
        if (unloaded > 0 && detailIndex < 0) {
            info.append("  ").append(message("status.unloaded", unloaded));
        }
        int infoX = left + 12;
        int infoY = listBottom + 4;
        if (rows.isEmpty()) {
            infoY = LIST_TOP + 10;
        }
        clipped(graphics, info, infoX, infoY, right - 10, error ? RED : (unloaded > 0 ? 0xFFFFCD73 : MUTED));
        if (!rows.isEmpty() && detailIndex < 0) {
            clipped(graphics, message("screen.checked", checked.cardinality(), rows.size()),
                    left + 98, height - 46, right - 72, ACCENT);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void renderRows(GuiGraphics graphics, int mouseX, int mouseY) {
        int count = Math.min(visibleRows, rows.size() - offset);
        for (int i = 0; i < count; i++) {
            int index = offset + i;
            Row row = rows.get(index);
            int y = LIST_TOP + i * ROW_HEIGHT;
            boolean hover = mouseX >= left + 9 && mouseX < right - 9 && mouseY >= y && mouseY < y + ROW_HEIGHT - 2;
            graphics.fill(left + 9, y, right - 9, y + ROW_HEIGHT - 2, hover ? 0xFF2C4355 : 0xFF202F40);
            graphics.renderOutline(left + 16, y + 11, 11, 11, checked.get(index) ? ACCENT : BORDER);
            if (checked.get(index)) {
                graphics.fill(left + 19, y + 14, left + 24, y + 19, ACCENT);
            }
            clipped(graphics, message("screen.row", coordinates(row.pos()), row.matches()), left + 34, y + 3,
                    right - 13, ACCENT);
            clipped(graphics, highlights.get(index), left + 34, y + 13, right - 13, WHITE);
            var after = Component.literal("→ ").append(row.after().isEmpty() ? message("screen.empty")
                    : Component.literal(row.after()));
            clipped(graphics, after, left + 34, y + 23, right - 13, MUTED);
        }
    }

    private void renderDetails(GuiGraphics graphics, int mouseY) {
        graphics.fill(left + 9, LIST_TOP, right - 9, listBottom, 0xFF202F40);
        Row row = rows.get(detailIndex);
        clipped(graphics, message("screen.detail", coordinates(row.pos()), row.matches()), left + 15, LIST_TOP + 4,
                right - 13, mouseY < LIST_TOP + 19 ? WHITE : ACCENT);
        int page = detailPage();
        graphics.enableScissor(left + 14, LIST_TOP + 17, right - 13, listBottom);
        for (int i = 0; i < page && detailOffset + i < detailLines.size(); i++) {
            graphics.drawString(font, detailLines.get(detailOffset + i), left + 15, LIST_TOP + 18 + i * 11, WHITE);
        }
        graphics.disableScissor();
    }

    private void clipped(GuiGraphics graphics, Component text, int x, int y, int rightEdge, int color) {
        int maxWidth = rightEdge - x;
        if (maxWidth > 0) {
            graphics.drawString(font, Language.getInstance().getVisualOrder(font.substrByWidth(text, maxWidth)),
                    x, y, color);
        }
    }
}
