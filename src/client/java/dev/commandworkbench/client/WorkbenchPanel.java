package dev.commandworkbench.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import static dev.commandworkbench.CommandWorkbench.message;

abstract class WorkbenchPanel extends Screen {
    protected static final int WHITE = 0xFFF1F5FA;
    protected static final int MUTED = 0xFFABBDCC;
    protected static final int ACCENT = 0xFF72E8BA;
    protected static final int RED = 0xFFFF9589;
    protected static final int BORDER = 0xFF456076;
    protected int left;
    protected int right;

    WorkbenchPanel(Component title) {
        super(title);
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(width - 16, 680);
        left = (width - panelWidth) / 2;
        right = left + panelWidth;
    }

    protected final void drawPanel(GuiGraphics graphics) {
        graphics.fill(left, 6, right, height - 4, 0xF0152130);
        graphics.renderOutline(left, 6, right - left, height - 10, BORDER);
        graphics.drawCenteredString(font, title, width / 2, 13, WHITE);
    }

    protected final Button button(String label, int x, int y, int width, Runnable action) {
        Component caption = message(label);
        return addRenderableWidget(Button.builder(caption, ignored -> action.run())
                .bounds(x, y, width, 19).tooltip(Tooltip.create(caption)).build());
    }

    protected final void clipped(GuiGraphics graphics, Component text, int x, int y, int rightEdge, int color) {
        int maxWidth = rightEdge - x;
        if (maxWidth > 0) {
            graphics.drawString(font, Language.getInstance().getVisualOrder(font.substrByWidth(text, maxWidth)),
                    x, y, color);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
