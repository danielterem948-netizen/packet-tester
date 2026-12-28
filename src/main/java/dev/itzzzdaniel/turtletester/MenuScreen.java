package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** The right shift menu: tabs on top, module cards underneath, settings on the right. */
public class MenuScreen extends Screen {
    private static final String[] TABS = {"Combat", "Movement", "Misc", "Render", "Anti-Freecam"};
    private static final int CARD_H = 26;
    private static final int GAP = 5;
    private static final int SIDE_W = 142;

    private static int tab;
    private static Module picked;

    private double scroll;
    private boolean binding;
    private Module.Slider dragging;
    private int x, y, w, h;

    public MenuScreen() {
        super(Component.literal("Turtle Tester"));
    }

    @Override
    protected void init() {
        w = Math.min(520, this.width - 12);
        h = Math.min(320, this.height - 12);
        x = (this.width - w) / 2;
        y = (this.height - h) / 2;
    }

    private List<Module> shown() {
        List<Module> list = new ArrayList<>();
        for (Module m : Modules.ALL) if (m.category.ordinal() == tab) list.add(m);
        return list;
    }

    private int gridW() {
        return w - SIDE_W - 24;
    }

    private int columns() {
        return gridW() >= 290 ? 2 : 1;
    }

    private int cardW() {
        return (gridW() - GAP * (columns() - 1)) / columns();
    }

    private int gridTop() {
        return y + 50;
    }

    private int gridBottom() {
        return y + h - 8;
    }

    private int cardX(int index) {
        return x + 8 + index % columns() * (cardW() + GAP);
    }

    private int cardY(int index) {
        return gridTop() + index / columns() * (CARD_H + GAP) - (int) scroll;
    }

    private int sideX() {
        return x + w - SIDE_W - 8;
    }

    private int sliderY(int index) {
        return y + 122 + index * 25;
    }

    private int tabX(int index) {
        int tx = x + 8;
        for (int i = 0; i < index; i++) tx += this.font.width(TABS[i]) + 14;
        return tx;
    }

    private static boolean in(double mx, double my, int x1, int y1, int x2, int y2) {
        return mx >= x1 && mx < x2 && my >= y1 && my < y2;
    }

    /** A filled box with its corners knocked off so it looks rounded. */
    private static void round(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        g.fill(x1 + 2, y1, x2 - 2, y1 + 1, color);
        g.fill(x1 + 1, y1 + 1, x2 - 1, y1 + 2, color);
        g.fill(x1, y1 + 2, x2, y2 - 2, color);
        g.fill(x1 + 1, y2 - 2, x2 - 1, y2 - 1, color);
        g.fill(x1 + 2, y2 - 1, x2 - 2, y2, color);
    }

    private static String resultText(Module m) {
        return switch (m.result) {
            case UNTESTED -> "Not tested";
            case CAUGHT -> "Caught";
            case MISSED -> "Missed";
        };
    }

    private static int resultColor(Module m) {
        return switch (m.result) {
            case UNTESTED -> TurtleTester.YELLOW;
            case CAUGHT -> TurtleTester.GREEN;
            case MISSED -> TurtleTester.RED;
        };
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, this.width, this.height, 0x70000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        round(g, x, y, x + w, y + h, 0xF70D1117);
        g.drawString(this.font, "Turtle Tester", x + 10, y + 10, TurtleTester.GREEN, false);
        String off = "All off";
        String report = "Save report";
        g.drawString(this.font, off, x + w - 10 - this.font.width(off), y + 10,
                overOff(mouseX, mouseY) ? TurtleTester.TEXT : TurtleTester.DIM, false);
        g.drawString(this.font, report, x + w - 26 - this.font.width(off) - this.font.width(report), y + 10,
                overReport(mouseX, mouseY) ? TurtleTester.TEXT : TurtleTester.DIM, false);

        for (int i = 0; i < TABS.length; i++) {
            int tx = tabX(i);
            int tw = this.font.width(TABS[i]) + 10;
            if (i == tab) round(g, tx, y + 26, tx + tw, y + 42, TurtleTester.CARD);
            g.drawString(this.font, TABS[i], tx + 5, y + 30, i == tab ? TurtleTester.TEXT : TurtleTester.DIM, false);
        }

        g.enableScissor(x + 8, gridTop(), x + 8 + gridW(), gridBottom());
        List<Module> list = shown();
        for (int i = 0; i < list.size(); i++) drawCard(g, list.get(i), cardX(i), cardY(i), mouseX, mouseY);
        g.disableScissor();
        drawSide(g);
    }

    private void drawCard(GuiGraphics g, Module m, int cx, int cy, int mouseX, int mouseY) {
        boolean hover = in(mouseX, mouseY, cx, cy, cx + cardW(), cy + CARD_H) && my(mouseY);
        int color = m.isEnabled() ? 0xFF17382F : hover ? 0xFF1E2735 : TurtleTester.CARD;
        round(g, cx, cy, cx + cardW(), cy + CARD_H, color);
        if (m == picked) g.fill(cx, cy + 4, cx + 2, cy + CARD_H - 4, TurtleTester.GREEN);
        String badge = resultText(m);
        int bw = this.font.width(badge) + 10;
        int bx = cx + cardW() - bw - 6;
        String name = this.font.plainSubstrByWidth(m.name, bx - cx - 12);
        g.drawString(this.font, name, cx + 8, cy + 9, TurtleTester.TEXT, false);
        round(g, bx, cy + 6, bx + bw, cy + 20, 0x30000000 | (resultColor(m) & 0xFFFFFF));
        g.drawString(this.font, badge, bx + 5, cy + 9, resultColor(m), false);
    }

    private boolean my(double mouseY) {
        return mouseY >= gridTop() && mouseY < gridBottom();
    }

    private void drawSide(GuiGraphics g) {
        int sx = sideX();
        round(g, sx, y + 50, sx + SIDE_W, y + h - 8, TurtleTester.CARD);
        if (picked == null) {
            g.drawWordWrap(this.font, Component.literal(
                    "Left click: on or off\n\nRight click: settings\n\nClick a badge to mark if the anticheat caught it"),
                    sx + 8, y + 60, SIDE_W - 16, TurtleTester.DIM, false);
            return;
        }
        g.drawString(this.font, picked.name, sx + 8, y + 58, TurtleTester.TEXT, false);
        g.drawWordWrap(this.font, Component.literal(picked.help), sx + 8, y + 70, SIDE_W - 16, TurtleTester.DIM, false);
        String key = binding ? "Press a key (Esc = none)"
                : "Key: " + (picked.key < 32 ? "none" : keyName(picked.key));
        round(g, sx + 6, y + 100, sx + SIDE_W - 6, y + 116, 0xFF222D3D);
        g.drawString(this.font, this.font.plainSubstrByWidth(key, SIDE_W - 18), sx + 11, y + 104, TurtleTester.TEXT, false);
        for (int i = 0; i < picked.sliders.size(); i++) {
            Module.Slider s = picked.sliders.get(i);
            int sy = sliderY(i);
            g.drawString(this.font, s.name, sx + 8, sy, TurtleTester.DIM, false);
            g.drawString(this.font, s.text(), sx + SIDE_W - 8 - this.font.width(s.text()), sy, TurtleTester.TEXT, false);
            int full = SIDE_W - 16;
            int at = (int) (full * (s.value - s.min) / (s.max - s.min));
            g.fill(sx + 8, sy + 13, sx + 8 + full, sy + 16, 0xFF2B3647);
            g.fill(sx + 8, sy + 13, sx + 8 + at, sy + 16, TurtleTester.GREEN);
            g.fill(sx + 7 + at, sy + 11, sx + 10 + at, sy + 18, TurtleTester.TEXT);
        }
    }

    private static String keyName(int key) {
        return com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM.getOrCreate(key).getDisplayName().getString();
    }

    private boolean overOff(double mx, double my) {
        return in(mx, my, x + w - 12 - this.font.width("All off"), y + 6, x + w - 6, y + 22);
    }

    private boolean overReport(double mx, double my) {
        int right = x + w - 24 - this.font.width("All off");
        return in(mx, my, right - this.font.width("Save report") - 4, y + 6, right, y + 22);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        binding = false;
        if (overOff(mx, my)) {
            for (Module m : Modules.ALL) m.setEnabled(false);
            return true;
        }
        if (overReport(mx, my)) {
            Modules.say(Store.report() ? "Saved to config/turtletester/report.txt" : "Couldn't save the report");
            return true;
        }
        for (int i = 0; i < TABS.length; i++) {
            if (in(mx, my, tabX(i), y + 24, tabX(i) + this.font.width(TABS[i]) + 10, y + 44)) {
                tab = i;
                scroll = 0;
                picked = null;
                return true;
            }
        }
        List<Module> list = shown();
        for (int i = 0; i < list.size() && my(my); i++) {
            int cx = cardX(i);
            int cy = cardY(i);
            if (!in(mx, my, cx, cy, cx + cardW(), cy + CARD_H)) continue;
            Module m = list.get(i);
            int badge = cx + cardW() - this.font.width(resultText(m)) - 16;
            if (event.button() == 0 && mx >= badge) {
                Module.Result[] all = Module.Result.values();
                m.result = all[(m.result.ordinal() + 1) % all.length];
            } else if (event.button() == 0) {
                m.setEnabled(!m.isEnabled());
                picked = m;
            } else {
                picked = m;
            }
            return true;
        }
        if (picked != null) {
            int sx = sideX();
            if (in(mx, my, sx + 6, y + 100, sx + SIDE_W - 6, y + 116)) {
                binding = true;
                return true;
            }
            for (int i = 0; i < picked.sliders.size(); i++) {
                if (in(mx, my, sx + 4, sliderY(i) + 8, sx + SIDE_W - 4, sliderY(i) + 21)) {
                    dragging = picked.sliders.get(i);
                    drag(mx);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void drag(double mx) {
        double share = (mx - sideX() - 8) / (SIDE_W - 16);
        dragging.set(dragging.min + Math.max(0, Math.min(1, share)) * (dragging.max - dragging.min));
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(event, dx, dy);
        drag(event.x());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int rows = (shown().size() + columns() - 1) / columns();
        int extra = Math.max(0, rows * (CARD_H + GAP) - GAP - (gridBottom() - gridTop()));
        scroll = Math.max(0, Math.min(extra, scroll - dy * 16));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (binding && picked != null) {
            picked.key = event.key() == GLFW.GLFW_KEY_ESCAPE ? -1 : event.key();
            binding = false;
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_RIGHT_SHIFT) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void removed() {
        Store.save();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
