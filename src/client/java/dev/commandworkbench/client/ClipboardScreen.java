package dev.commandworkbench.client;

import dev.commandworkbench.WorkbenchPackets.ClipboardEntry;
import dev.commandworkbench.WorkbenchPackets.ClipboardOperation;
import dev.commandworkbench.WorkbenchPackets.ClipboardRequest;
import dev.commandworkbench.WorkbenchPackets.ClipboardState;
import dev.commandworkbench.WorkbenchPackets.ClipboardUpdate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static dev.commandworkbench.CommandWorkbench.coordinates;
import static dev.commandworkbench.CommandWorkbench.message;
import static dev.commandworkbench.WorkbenchPackets.MAX_COMMAND_LENGTH;

final class ClipboardScreen extends WorkbenchPanel {
    private static final int EDITOR_TOP = 66;
    private static final int HISTORY_TOP = 62;
    private static final int ROW_HEIGHT = 22;
    private static final int CURRENT = -1;

    private final List<Button> historyButtons = new ArrayList<>();
    private ClipboardState state;
    private MultiLineEditBox commandEditor;
    private Button currentButton;
    private Button resetButton;
    private Button saveButton;
    private Button restoreButton;
    private Button copyButton;
    private Button clearButton;
    private Button undoButton;
    private Button previousButton;
    private Button nextButton;
    private int selected = CURRENT;
    private int historyOffset;
    private int pendingTicks;
    private boolean needsRefresh;
    private ClipboardOperation pendingOperation;
    private int historyLeft;
    private String draft;
    private Component status;
    private boolean error;

    ClipboardScreen(ClipboardState state) {
        super(message("clipboard.screen.title"));
        this.state = state;
        draft = savedText();
        status = state.message();
    }

    @Override
    protected void init() {
        super.init();
        int editorLeft = left + 10;
        int historyWidth = Math.min(184, Math.max(80, (right - left) / 3));
        historyLeft = right - 10 - historyWidth;
        int editorWidth = Math.max(30, historyLeft - editorLeft - 8);
        int editorHeight = Math.max(28, height - EDITOR_TOP - 57);
        commandEditor = MultiLineEditBox.builder()
                .setX(editorLeft).setY(EDITOR_TOP).setTextColor(WHITE).setTextShadow(true)
                .setPlaceholder(message("clipboard.editor.placeholder"))
                .build(font, editorWidth, editorHeight, message("clipboard.editor.title"));
        commandEditor.setCharacterLimit(MAX_COMMAND_LENGTH);
        commandEditor.setValue(draft);
        commandEditor.setValueListener(value -> {
            draft = value;
            updateControls();
        });
        addRenderableWidget(commandEditor);

        int tabWidth = (editorWidth - 4) / 2;
        currentButton = button("clipboard.button.current", editorLeft, 27, tabWidth, () -> select(CURRENT));
        resetButton = button("clipboard.button.reset", editorLeft + tabWidth + 4, 27, tabWidth, () -> select(selected));
        previousButton = button("button.previous", right - 50, 27, 19, () -> scrollHistory(-1));
        nextButton = button("button.next", right - 29, 27, 19, () -> scrollHistory(1));
        historyButtons.clear();
        int visibleRows = Math.max(1, (height - HISTORY_TOP - 53) / ROW_HEIGHT);
        for (int row = 0; row < Math.min(state.history().size(), visibleRows); row++) {
            int slot = row;
            Button historyButton = Button.builder(Component.empty(), ignored -> select(historyOffset + slot))
                    .bounds(historyLeft, HISTORY_TOP + row * ROW_HEIGHT, historyWidth, 19).build();
            historyButtons.add(addRenderableWidget(historyButton));
        }
        historyOffset = Math.clamp(historyOffset, 0, maxHistoryOffset());

        int gap = 4;
        int buttonWidth = (right - left - 20 - 4 * gap) / 5;
        int stride = buttonWidth + gap;
        int buttonY = height - 27;
        saveButton = button("clipboard.button.save", editorLeft, buttonY, buttonWidth,
                () -> send(ClipboardOperation.SAVE_EDIT, selected, draft));
        restoreButton = button("clipboard.button.restore", editorLeft + stride, buttonY, buttonWidth,
                () -> send(ClipboardOperation.RESTORE_HISTORY, selected, ""));
        copyButton = button("clipboard.button.copy", editorLeft + 2 * stride, buttonY, buttonWidth, () -> {
            minecraft.keyboardHandler.setClipboard(draft);
            status = message("status.copied");
            error = false;
        });
        clearButton = button("clipboard.button.clear", editorLeft + 3 * stride, buttonY, buttonWidth,
                () -> send(ClipboardOperation.CLEAR, CURRENT, ""));
        undoButton = button("clipboard.button.undo_paste", editorLeft + 4 * stride, buttonY, buttonWidth,
                () -> send(ClipboardOperation.UNDO_PASTE, CURRENT, ""));
        updateControls();
    }

    private Optional<ClipboardEntry> selectedEntry() {
        return selected == CURRENT ? state.current() : Optional.of(state.history().get(selected));
    }

    private String savedText() {
        return selectedEntry().map(ClipboardEntry::command).orElse("");
    }

    private boolean dirty() {
        return !draft.equals(savedText());
    }

    private void select(int index) {
        if (index != selected && dirty()) {
            status = message("clipboard.status.save_before_history");
            error = true;
            return;
        }
        selected = index;
        commandEditor.setValue(savedText());
        status = message(index != CURRENT ? "clipboard.status.history_selected"
                : state.current().isPresent() ? "clipboard.ready" : "clipboard.empty");
        error = false;
        updateControls();
    }

    private int maxHistoryOffset() {
        return state.history().size() - historyButtons.size();
    }

    private void scrollHistory(int amount) {
        historyOffset = Math.clamp(historyOffset + amount, 0, maxHistoryOffset());
        updateControls();
    }

    private void updateControls() {
        boolean ready = pendingTicks == 0 && !needsRefresh;
        boolean edited = dirty();
        commandEditor.active = ready;
        currentButton.active = ready && selected != CURRENT;
        resetButton.active = ready && edited;
        saveButton.active = ready && edited;
        restoreButton.active = ready && selected != CURRENT && !edited;
        copyButton.active = ready && !draft.isEmpty();
        clearButton.active = ready && !edited && state.current().isPresent();
        undoButton.active = ready && !edited && state.canUndoPaste();
        previousButton.active = ready && historyOffset > 0;
        nextButton.active = ready && historyOffset < maxHistoryOffset();
        for (int row = 0; row < historyButtons.size(); row++) {
            int index = historyOffset + row;
            Button button = historyButtons.get(row);
            String text = state.history().get(index).command();
            Component summary = text.isEmpty() ? message("screen.empty")
                    : Component.literal(text.lines().findFirst().orElse("").strip());
            String prefix = (index == selected ? "› " : "") + (index + 1) + ". ";
            String snippet = font.plainSubstrByWidth(summary.getString(),
                    Math.max(0, button.getWidth() - font.width(prefix) - 12));
            button.setMessage(Component.literal(prefix + snippet));
            button.setTooltip(Tooltip.create(message("clipboard.history.entry", index + 1)));
            button.active = ready;
        }
    }

    private void send(ClipboardOperation operation, int index, String text) {
        if (!ClientPlayNetworking.canSend(ClipboardRequest.TYPE)) {
            status = message("status.connection");
            error = true;
            return;
        }
        pendingOperation = operation;
        pendingTicks = 200;
        status = message("status.waiting");
        error = false;
        clearFocus();
        updateControls();
        ClientPlayNetworking.send(new ClipboardRequest(operation, state.panel(), state.revision(), index, text));
    }

    void receive(ClipboardState update) {
        if (update.panel() != state.panel()) {
            return;
        }
        if (update.update() == ClipboardUpdate.CLOSE) {
            onClose();
            return;
        }
        pendingTicks = 0;
        needsRefresh = false;
        state = update;
        if (pendingOperation != ClipboardOperation.SAVE_EDIT || selected >= state.history().size() || update.error()) {
            selected = CURRENT;
        }
        if (!update.error()) {
            draft = savedText();
        }
        pendingOperation = null;
        status = update.message();
        error = update.error();
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (pendingTicks > 0 && --pendingTicks == 0) {
            needsRefresh = true;
            status = message("status.timeout");
            error = true;
            updateControls();
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_S && event.hasControlDownWithQuirk() && saveButton.active) {
            send(ClipboardOperation.SAVE_EDIT, selected, draft);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        if (dy != 0 && mouseX >= historyLeft && mouseX < right - 10
                && mouseY >= HISTORY_TOP && mouseY < height - 51) {
            scrollHistory(dy > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, dx, dy);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        drawPanel(graphics);
        Component caption = selectedEntry().flatMap(ClipboardEntry::source)
                .<Component>map(source -> message("clipboard.source", coordinates(source.pos()), source.dimension()))
                .orElse(message(selected == CURRENT ? "clipboard.editor.label" : "clipboard.history.entry", selected + 1));
        clipped(graphics, caption, left + 10, 52, historyLeft - 8, MUTED);
        clipped(graphics, message("clipboard.history.label"), historyLeft, 32, right - 52, WHITE);
        if (state.history().isEmpty()) {
            clipped(graphics, message("clipboard.history.empty"), historyLeft, HISTORY_TOP, right - 10, MUTED);
        }
        clipped(graphics, status, left + 10, height - 44, right - 9, error ? RED : MUTED);
        graphics.fill(left + 8, height - 29, right - 8, height - 28, BORDER);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
