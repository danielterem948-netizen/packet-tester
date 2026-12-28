package dev.itzzzdaniel.turtletester;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** The right shift menu: one draggable panel per category, with settings that open under each module. */
public class MenuScreen extends Screen {
    private static final String[] TITLES = {"Combat", "Movement", "Misc", "Render", "Anti-Freecam"};
    private static final int HEAD = 19;
    private static final int ROW = 15;
    private static final int KEY_ROW = 14;
    private static final int SLIDER_ROW = 22;
    private static final int SWITCH_ROW = 14;
    private static final int BUTTON_ROW = 19;

    /** Kept between openings so your panels stay where you put them. */
    private static final int[] PX = new int[TITLES.length];
    private static final int[] PY = new int[TITLES.length];
    private static final boolean[] CLOSED = new boolean[TITLES.length];
    private static final Set<Module> OPEN = new HashSet<>();
    private static int placedFor = -1;

    private int panelW;
    private Module binding;
    private Module.Slider sliding;
    private int slidingX;
    private int moving = -1;
    private int mouseAtX, mouseAtY;
    /** Full name of the setting under the mouse, since long ones get cut off. */
    private String settingName;
    private double grabX, grabY;

    public MenuScreen() {
        super(Component.literal("Turtle Tester"));
    }

    @Override
    protected void init() {
        int count = TITLES.length;
        panelW = Math.max(70, Math.min(116, (this.width - 8) / count - 5));
        if (placedFor != this.width) {
            int x = (this.width - count * panelW - (count - 1) * 5) / 2;
            for (int i = 0; i < count; i++) {
                PX[i] = x + i * (panelW + 5);
                PY[i] = 14;
            }
            placedFor = this.width;
        }
    }

    private static List<Module> in(int panel) {
        List<Module> list = new ArrayList<>();
        for (Module m : Modules.ALL) if (m.category.ordinal() == panel) list.add(m);
        return list;
    }

    private static int heightOf(Module m) {
        if (!OPEN.contains(m)) return ROW;
        int h = ROW + KEY_ROW + 3 + (m.buttonText() != null ? BUTTON_ROW : 0);
        for (Module.Slider s : m.sliders) h += heightOf(s);
        return h;
    }

    private static int heightOf(Module.Slider s) {
        return s.isSwitch() ? SWITCH_ROW : SLIDER_ROW;
    }

    private static int heightOf(int panel) {
        if (CLOSED[panel]) return HEAD;
        int h = HEAD + 3;
        for (Module m : in(panel)) h += heightOf(m);
        return h;
    }

    private static boolean over(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** A filled box with its corners knocked off so it looks rounded. */
    static void round(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        g.fill(x1 + 2, y1, x2 - 2, y1 + 1, color);
        g.fill(x1 + 1, y1 + 1, x2 - 1, y1 + 2, color);
        g.fill(x1, y1 + 2, x2, y2 - 2, color);
        g.fill(x1 + 1, y2 - 2, x2 - 1, y2 - 1, color);
        g.fill(x1 + 2, y2 - 1, x2 - 2, y2, color);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, this.width, this.height, 0x80000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        mouseAtX = mouseX;
        mouseAtY = mouseY;
        settingName = null;
        Module hovered = null;
        for (int p = 0; p < TITLES.length; p++) {
            Module m = drawPanel(g, p, mouseX, mouseY);
            if (m != null) hovered = m;
        }
        String help = hovered != null ? hovered.help : settingName != null ? settingName : "Left click: on/off    Right click: settings    Drag the titles to move them";
        int w = this.font.width(help) + 14;
        int x = (this.width - w) / 2;
        round(g, x, this.height - 20, x + w, this.height - 5, 0xF00D1117);
        g.drawString(this.font, help, x + 7, this.height - 16, hovered != null || settingName != null ? TurtleTester.TEXT : TurtleTester.DIM, false);
    }

    private Module drawPanel(GuiGraphics g, int p, int mouseX, int mouseY) {
        int x = PX[p];
        int y = PY[p];
        Module hovered = null;
        round(g, x, y, x + panelW, y + heightOf(p), 0xF20D1117);
        g.drawString(this.font, TITLES[p], x + 7, y + 6, TurtleTester.TEXT, false);
        g.drawString(this.font, CLOSED[p] ? "+" : "-", x + panelW - 12, y + 6, TurtleTester.DIM, false);
        if (CLOSED[p]) return null;
        g.fill(x, y + HEAD - 2, x + panelW, y + HEAD - 1, TurtleTester.GREEN);
        int at = y + HEAD;
        for (Module m : in(p)) {
            boolean hover = over(mouseX, mouseY, x, at, panelW, ROW);
            if (hover) hovered = m;
            if (m.isEnabled()) {
                g.fill(x + 2, at, x + panelW - 2, at + ROW - 1, hover ? 0xFF1F4A3B : 0xFF17382F);
                g.fill(x + 2, at, x + 4, at + ROW - 1, TurtleTester.GREEN);
            } else if (hover) {
                g.fill(x + 2, at, x + panelW - 2, at + ROW - 1, 0xFF1E2735);
            }
            g.drawString(this.font, this.font.plainSubstrByWidth(m.name, panelW - 18), x + 8, at + 3,
                    m.isEnabled() ? TurtleTester.GREEN : 0xFFC3CDD9, false);
            if (OPEN.contains(m)) drawSettings(g, m, x, at + ROW);
            else if (hover) g.drawString(this.font, "...", x + panelW - 11, at + 2, TurtleTester.DIM, false);
            at += heightOf(m);
        }
        return hovered;
    }

    private void drawSettings(GuiGraphics g, Module m, int x, int y) {
        g.fill(x + 2, y, x + panelW - 2, y + heightOf(m) - ROW - 2, 0xFF141B26);
        String key = binding == m ? "Press a key..." : "Key: " + (m.key < 32 ? "none"
                : InputConstants.Type.KEYSYM.getOrCreate(m.key).getDisplayName().getString());
        g.drawString(this.font, this.font.plainSubstrByWidth(key, panelW - 14), x + 8, y + 3,
                binding == m ? TurtleTester.GREEN : TurtleTester.DIM, false);
        y += KEY_ROW;
        if (m.buttonText() != null) {
            round(g, x + 6, y + 2, x + panelW - 6, y + 16, 0xFF25533F);
            g.drawString(this.font, this.font.plainSubstrByWidth(m.buttonText(), panelW - 18), x + 10, y + 5,
                    TurtleTester.TEXT, false);
            y += BUTTON_ROW;
        }
        for (Module.Slider s : m.sliders) {
            if (over(mouseAtX, mouseAtY, x, y, panelW, heightOf(s))) settingName = s.name;
            if (s.isSwitch()) {
                g.drawString(this.font, this.font.plainSubstrByWidth(s.name, panelW - 34), x + 8, y + 3,
                        s.on() ? TurtleTester.TEXT : TurtleTester.DIM, false);
                int sx = x + panelW - 24;
                round(g, sx, y + 3, sx + 16, y + 11, s.on() ? TurtleTester.GREEN : 0xFF2B3647);
                int knob = s.on() ? sx + 9 : sx + 1;
                g.fill(knob, y + 4, knob + 6, y + 10, TurtleTester.TEXT);
                y += SWITCH_ROW;
                continue;
            }
            String value = s.isColor() ? "" : s.text();
            int bar = s.isColor() ? 0xFF000000 | s.rgb() : TurtleTester.GREEN;
            int valueW = this.font.width(value);
            g.drawString(this.font, this.font.plainSubstrByWidth(s.name, panelW - valueW - 20), x + 8, y + 3,
                    TurtleTester.DIM, false);
            g.drawString(this.font, value, x + panelW - 8 - valueW, y + 3, TurtleTester.TEXT, false);
            int full = panelW - 16;
            int filled = (int) (full * (s.value - s.min) / (s.max - s.min));
            g.fill(x + 8, y + 15, x + 8 + full, y + 17, 0xFF2B3647);
            g.fill(x + 8, y + 15, x + 8 + (s.isColor() ? full : filled), y + 17, bar);
            if (s.isColor()) g.fill(x + panelW - 18, y + 3, x + panelW - 8, y + 11, bar);
            g.fill(x + 7 + filled, y + 13, x + 10 + filled, y + 19, TurtleTester.TEXT);
            y += SLIDER_ROW;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        binding = null;
        // Last panel is drawn on top, so check it first.
        for (int p = TITLES.length - 1; p >= 0; p--) {
            if (over(mx, my, PX[p], PY[p], panelW, heightOf(p))) {
                clickPanel(p, mx, my, event.button());
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void clickPanel(int p, double mx, double my, int button) {
        int x = PX[p];
        int at = PY[p];
        if (my < at + HEAD) {
            if (button != 0 || mx >= x + panelW - 16) {
                CLOSED[p] = !CLOSED[p];
            } else {
                moving = p;
                grabX = mx - x;
                grabY = my - at;
            }
            return;
        }
        at += HEAD;
        for (Module m : in(p)) {
            int h = heightOf(m);
            if (my >= at && my < at + h) {
                if (my < at + ROW) {
                    if (button == 0) m.setEnabled(!m.isEnabled());
                    else if (!OPEN.remove(m)) OPEN.add(m);
                } else if (my < at + ROW + KEY_ROW) {
                    binding = m;
                } else {
                    clickSetting(m, at + ROW + KEY_ROW, x, mx, my);
                }
                return;
            }
            at += h;
        }
    }

    private void clickSetting(Module m, int y, int x, double mx, double my) {
        if (m.buttonText() != null) {
            if (my < y + BUTTON_ROW) {
                m.pressButton();
                return;
            }
            y += BUTTON_ROW;
        }
        for (Module.Slider s : m.sliders) {
            if (my >= y && my < y + heightOf(s)) {
                if (s.isSwitch()) {
                    s.set(s.on() ? 0 : 1);
                } else {
                    sliding = s;
                    slidingX = x + 8;
                    slide(mx);
                }
                return;
            }
            y += heightOf(s);
        }
    }

    private void slide(double mx) {
        double share = Math.max(0, Math.min(1, (mx - slidingX) / (panelW - 16)));
        sliding.set(sliding.min + share * (sliding.max - sliding.min));
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (sliding != null) {
            slide(event.x());
            return true;
        }
        if (moving >= 0) {
            PX[moving] = (int) Math.max(0, Math.min(this.width - panelW, event.x() - grabX));
            PY[moving] = (int) Math.max(0, Math.min(this.height - HEAD, event.y() - grabY));
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        sliding = null;
        moving = -1;
        return super.mouseReleased(event);
    }

    /** Scrolls all the panels together, for when one gets taller than the screen. */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int lowest = 0;
        int highest = Integer.MAX_VALUE;
        for (int p = 0; p < TITLES.length; p++) {
            lowest = Math.max(lowest, PY[p] + heightOf(p));
            highest = Math.min(highest, PY[p]);
        }
        int move = (int) (dy * 16);
        if (move < 0) move = Math.min(0, Math.max(move, this.height - 26 - lowest));
        else move = Math.max(0, Math.min(move, 14 - highest));
        for (int p = 0; p < TITLES.length; p++) PY[p] += move;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (binding != null) {
            binding.key = event.key() == GLFW.GLFW_KEY_ESCAPE ? -1 : event.key();
            binding = null;
            return true;
        }
        if (TurtleTester.isMenuKey(event.key())) {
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
