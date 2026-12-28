package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** Search for blocks and click the ones Block ESP should show. */
public class BlockPickerScreen extends Screen {
    private static final int ROW = 20;

    private final Screen parent;
    private final BlockEsp esp;
    private List<Block> shown = new ArrayList<>();
    private String search = "";
    private double scroll;
    private int x, y, w, h;

    public BlockPickerScreen(Screen parent, BlockEsp esp) {
        super(Component.literal("Pick blocks"));
        this.parent = parent;
        this.esp = esp;
    }

    @Override
    protected void init() {
        w = Math.min(300, this.width - 12);
        h = Math.min(300, this.height - 12);
        x = (this.width - w) / 2;
        y = (this.height - h) / 2;
        EditBox box = new EditBox(this.font, x + 8, y + 24, w - 16, 18, Component.literal("Search"));
        box.setHint(Component.literal("Search, like chest or ore"));
        box.setValue(search);
        box.setResponder(text -> {
            search = text;
            scroll = 0;
            refresh();
        });
        addRenderableWidget(box);
        setInitialFocus(box);
        refresh();
    }

    /** Picked blocks come first. It only re-sorts on a new search, so rows don't jump while you click. */
    private void refresh() {
        String wanted = search.trim().toLowerCase(Locale.ROOT);
        List<Block> on = new ArrayList<>();
        List<Block> off = new ArrayList<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            if (b.defaultBlockState().isAir()) continue;
            String id = BuiltInRegistries.BLOCK.getKey(b).getPath().replace('_', ' ');
            if (!id.contains(wanted.replace('_', ' ')) && !name(b).toLowerCase(Locale.ROOT).contains(wanted)) continue;
            (esp.has(b) ? on : off).add(b);
        }
        on.addAll(off);
        shown = on;
    }

    private static String name(Block b) {
        return b.getName().getString();
    }

    private int top() {
        return y + 48;
    }

    private int bottom() {
        return y + h - 26;
    }

    private Block lookedAt() {
        if (!(this.minecraft.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        if (this.minecraft.level == null) return null;
        Block b = this.minecraft.level.getBlockState(hit.getBlockPos()).getBlock();
        return b.defaultBlockState().isAir() ? null : b;
    }

    private static boolean over(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(0, 0, this.width, this.height, 0x80000000);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        MenuScreen.round(g, x, y, x + w, y + h, 0xF70D1117);
        g.drawString(this.font, "Pick blocks", x + 10, y + 9, TurtleTester.GREEN, false);
        String count = esp.picked().size() + " picked";
        g.drawString(this.font, count, x + w - 10 - this.font.width(count), y + 9, TurtleTester.DIM, false);
        super.render(g, mouseX, mouseY, delta);

        g.enableScissor(x + 8, top(), x + w - 8, bottom());
        boolean inList = mouseY >= top() && mouseY < bottom();
        for (int i = (int) (scroll / ROW); i < shown.size(); i++) {
            int ry = top() + i * ROW - (int) scroll;
            if (ry >= bottom()) break;
            Block b = shown.get(i);
            boolean on = esp.has(b);
            boolean hover = inList && over(mouseX, mouseY, x + 8, ry, w - 16, ROW - 1);
            g.fill(x + 8, ry, x + w - 8, ry + ROW - 1, on ? 0xFF17382F : hover ? 0xFF1E2735 : TurtleTester.CARD);
            ItemStack icon = b.asItem().getDefaultInstance();
            if (!icon.isEmpty()) g.renderItem(icon, x + 11, ry + 1);
            g.drawString(this.font, this.font.plainSubstrByWidth(name(b), w - 70), x + 32, ry + 6,
                    on ? TurtleTester.GREEN : TurtleTester.TEXT, false);
            if (on) g.fill(x + w - 22, ry + 6, x + w - 14, ry + 14, 0xFF000000 | esp.colorOf(b));
        }
        g.disableScissor();
        if (shown.isEmpty()) g.drawString(this.font, "No blocks match that", x + 12, top() + 6, TurtleTester.DIM, false);

        int half = (w - 20) / 2;
        Block looked = lookedAt();
        String add = looked == null ? "Look at a block to add it" : (esp.has(looked) ? "Remove " : "Add ") + name(looked);
        button(g, x + 8, half, add, mouseX, mouseY);
        button(g, x + 12 + half, half, "Clear all", mouseX, mouseY);
    }

    private void button(GuiGraphics g, int bx, int bw, String text, int mouseX, int mouseY) {
        boolean hover = over(mouseX, mouseY, bx, bottom() + 5, bw, 16);
        MenuScreen.round(g, bx, bottom() + 5, bx + bw, bottom() + 21, hover ? 0xFF2B3647 : 0xFF1E2735);
        g.drawString(this.font, this.font.plainSubstrByWidth(text, bw - 10), bx + 6, bottom() + 9, TurtleTester.TEXT, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();
        if (over(mx, my, x + 8, top(), w - 16, bottom() - top())) {
            int index = (int) ((my - top() + (int) scroll) / ROW);
            if (index < shown.size()) esp.flip(shown.get(index));
            return true;
        }
        int half = (w - 20) / 2;
        if (over(mx, my, x + 8, bottom() + 5, half, 16)) {
            Block looked = lookedAt();
            if (looked != null) esp.flip(looked);
            return true;
        }
        if (over(mx, my, x + 12 + half, bottom() + 5, half, 16)) {
            esp.pickNone();
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double dx, double dy) {
        int extra = Math.max(0, shown.size() * ROW - (bottom() - top()));
        scroll = Math.max(0, Math.min(extra, scroll - dy * ROW * 2));
        return true;
    }

    @Override
    public void removed() {
        Store.save();
        super.removed();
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
