package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Pick a farm or a schematic on the left, see what it takes on the right. */
public class BuildScreen extends Screen {
    private static final int ROW = 20;

    private final Screen parent;
    private final AutoBuild build;
    private final List<String> choices = new ArrayList<>();
    private List<String> needs = List.of();
    private double scroll;
    private int x, y, w, h;

    public BuildScreen(Screen parent, AutoBuild build) {
        super(Component.literal("Auto Build"));
        this.parent = parent;
        this.build = build;
    }

    @Override
    protected void init() {
        w = Math.min(400, this.width - 12);
        h = Math.min(260, this.height - 12);
        x = (this.width - w) / 2;
        y = (this.height - h) / 2;
        choices.clear();
        if (GhostBlocks.installed()) choices.add(AutoBuild.LITEMATICA);
        choices.add("pickles");
        choices.add("crops");
        choices.addAll(AutoBuild.files());
        refresh();
    }

    private void refresh() {
        List<String> lines = new ArrayList<>();
        BuildPlan plan = build.plan();
        if (!build.problem().isEmpty()) lines.add(build.problem());
        if (plan != null) {
            for (Map.Entry<String, Integer> e : plan.shopping().entrySet()) lines.add(e.getValue() + "  " + e.getKey());
        }
        needs = lines;
    }

    private int listWidth() {
        return w / 2 - 10;
    }

    private int top() {
        return y + 26;
    }

    private int bottom() {
        return y + h - 28;
    }

    private static boolean over(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // No dark background, so you can see the outline move.
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        MenuScreen.round(g, x, y, x + w, y + h, 0xF20D1117);
        g.drawString(this.font, "Auto Build", x + 10, y + 9, TurtleTester.GREEN, false);
        BuildPlan plan = build.plan();
        if (plan != null) {
            String size = plan.width + " x " + plan.height + " x " + plan.length;
            g.drawString(this.font, size, x + w - 10 - this.font.width(size), y + 9, TurtleTester.DIM, false);
        }
        super.render(g, mouseX, mouseY, delta);

        int lw = listWidth();
        g.enableScissor(x + 8, top(), x + 8 + lw, bottom());
        boolean inList = mouseY >= top() && mouseY < bottom();
        for (int i = (int) (scroll / ROW); i < choices.size(); i++) {
            int ry = top() + i * ROW - (int) scroll;
            if (ry >= bottom()) break;
            String c = choices.get(i);
            boolean on = c.equals(build.choice());
            boolean hover = inList && over(mouseX, mouseY, x + 8, ry, lw, ROW - 1);
            g.fill(x + 8, ry, x + 8 + lw, ry + ROW - 1, on ? 0xFF17382F : hover ? 0xFF1E2735 : TurtleTester.CARD);
            ItemStack icon = (c.equals("pickles") ? Items.SEA_PICKLE : c.equals("crops") ? Items.WHEAT
                    : c.equals(AutoBuild.LITEMATICA) ? Items.STICK : Items.PAPER)
                    .getDefaultInstance();
            g.renderItem(icon, x + 11, ry + 1);
            g.drawString(this.font, this.font.plainSubstrByWidth(AutoBuild.title(c), lw - 28), x + 32, ry + 6,
                    on ? TurtleTester.GREEN : TurtleTester.TEXT, false);
        }
        g.disableScissor();
        int own = GhostBlocks.installed() ? 3 : 2;
        if (choices.size() == own) {
            g.drawString(this.font, "Put schematics in", x + 12, top() + own * ROW + 8, TurtleTester.DIM, false);
            g.drawString(this.font, ".minecraft/schematics", x + 12, top() + own * ROW + 19, TurtleTester.DIM, false);
        }

        int rx = x + 16 + lw;
        int rw = w - lw - 24;
        g.drawString(this.font, plan == null && needs.isEmpty() ? "Pick something on the left" : "What it takes", rx, top() + 2,
                TurtleTester.TEXT, false);
        int fits = (bottom() - top() - 16) / 11;
        for (int i = 0; i < Math.min(fits, needs.size()); i++) {
            String line = i == fits - 1 && needs.size() > fits ? "+" + (needs.size() - i) + " more" : needs.get(i);
            g.drawString(this.font, this.font.plainSubstrByWidth(line, rw), rx, top() + 16 + i * 11,
                    build.problem().isEmpty() ? TurtleTester.DIM : TurtleTester.RED, false);
        }

        String[] names = {build.fromLitematica() ? "Uses your spot" : "Place it", build.fromLitematica() ? "-" : "Turn it", build.isEnabled() ? "Stop" : "Start"};
        for (int i = 0; i < 3; i++) button(g, i, names[i], mouseX, mouseY);
    }

    private int buttonWidth() {
        return (w - 24) / 3;
    }

    private int buttonX(int i) {
        return x + 8 + i * (buttonWidth() + 4);
    }

    private void button(GuiGraphics g, int i, String text, int mouseX, int mouseY) {
        int bx = buttonX(i);
        int by = bottom() + 6;
        boolean hover = over(mouseX, mouseY, bx, by, buttonWidth(), 16);
        MenuScreen.round(g, bx, by, bx + buttonWidth(), by + 16, hover ? 0xFF2B3647 : 0xFF1E2735);
        g.drawString(this.font, text, bx + (buttonWidth() - this.font.width(text)) / 2, by + 4,
                i == 2 ? TurtleTester.GREEN : TurtleTester.TEXT, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (over(mx, my, x + 8, top(), listWidth(), bottom() - top())) {
            int index = (int) ((my - top() + (int) scroll) / ROW);
            if (index < choices.size()) {
                build.pick(choices.get(index));
                refresh();
            }
            return true;
        }
        for (int i = 0; i < 3; i++) {
            if (!over(mx, my, buttonX(i), bottom() + 6, buttonWidth(), 16)) continue;
            if (i == 0) build.startAiming();
            else if (i == 1) build.turn();
            else {
                boolean start = !build.isEnabled();
                build.setEnabled(start);
                // Out of the way, so you can watch.
                if (start && build.plan() != null) this.minecraft.setScreen(null);
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int extra = Math.max(0, choices.size() * ROW - (bottom() - top()));
        scroll = Math.max(0, Math.min(extra, scroll - dy * ROW * 2));
        return true;
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
