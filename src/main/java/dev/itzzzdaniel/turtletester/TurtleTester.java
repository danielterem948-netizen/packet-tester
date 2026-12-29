package dev.itzzzdaniel.turtletester;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import org.lwjgl.glfw.GLFW;

public class TurtleTester implements ClientModInitializer {
    static final int PANEL = 0xE60D1117;
    static final int CARD = 0xFF161D28;
    static final int GREEN = 0xFF35D07F;
    static final int YELLOW = 0xFFE8B931;
    static final int RED = 0xFFF05A5A;
    static final int TEXT = 0xFFF2F5F9;
    static final int DIM = 0xFF8A97A8;

    private static KeyMapping menuKey;
    /** Ticks left where we make sure our menu is the one that ends up on screen. */
    private static int keepOnTop;
    private static boolean justJoined;
    private static final Set<Integer> HELD = new HashSet<>();

    @Override
    public void onInitializeClient() {
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Turtle Tester menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));

        // Minecraft's options aren't ready yet at this point, so the modules load once the game has started.
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> Store.load());
        ClientTickEvents.END_CLIENT_TICK.register(TurtleTester::tick);
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (Guard.allowedHere()) Modules.AUTO_BUILD.beforeClicks(mc);
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> justJoined = true);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(Modules::allOff));
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            // Checked right away, before anything in the chunk changes.
            if (Modules.CHUNK_LOADED.isRemembered() || Modules.AUTO_FIREWORK.follows()) ChunkAge.of(level, chunk);
        });
        HudElementRegistry.addLast(Identifier.parse("turtletester:hud"), (graphics, delta) -> hud(graphics));
    }

    static boolean isMenuKey(int key) {
        InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(menuKey);
        return bound.getType() == InputConstants.Type.KEYSYM && bound.getValue() == key && key >= 32;
    }

    /** Returns true if we used this key press, so nobody else should get it. */
    public static boolean takeKey(int action, int key) {
        Minecraft mc = Minecraft.getInstance();
        if (action == GLFW.GLFW_RELEASE || menuKey == null || !isMenuKey(key) || !Guard.allowedHere()) return false;
        if (mc.screen == null && action == GLFW.GLFW_PRESS) {
            mc.setScreen(new MenuScreen());
            keepOnTop = 3;
            return true;
        }
        // Holding the key down shouldn't close the menu again.
        return mc.screen instanceof MenuScreen && action == GLFW.GLFW_REPEAT;
    }

    private static void tick(Minecraft mc) {
        Walker.lock();
        if (keepOnTop > 0) {
            keepOnTop--;
            // Some launchers watch the keyboard themselves and open their menu anyway. Put ours back on top.
            if (mc.screen != null && !(mc.screen instanceof MenuScreen) && Guard.allowedHere()) {
                mc.setScreen(new MenuScreen());
            }
        }
        while (menuKey.consumeClick()) {
            if (mc.screen != null) continue;
            if (Guard.allowedHere()) mc.setScreen(new MenuScreen());
            else Modules.say("Turtle Tester only works on TurtleSmp and in singleplayer");
        }
        if (mc.player == null) return;
        // Waits a second so the message doesn't get lost in the join messages.
        if (justJoined && mc.player.tickCount > 20 && mc.level != null) {
            justJoined = false;
            Modules.resumeAll();
            if (Guard.allowedHere()) Modules.BASE_FINDER.welcomeBack();
        }
        if (mc.screen == null) keybinds(mc);
        Modules.tick();
    }

    private static void keybinds(Minecraft mc) {
        for (Module m : Modules.ALL) {
            if (m.key < 32) continue;
            boolean down = InputConstants.isKeyDown(mc.getWindow(), m.key);
            if (down && HELD.add(m.key)) {
                for (Module other : Modules.ALL) if (other.key == m.key) other.setEnabled(!other.isEnabled());
            } else if (!down) {
                HELD.remove(m.key);
            }
        }
    }

    private static void hud(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (!Guard.allowedHere() || mc.screen instanceof MenuScreen) return;

        // What's on is always shown, so nobody forgets something is running.
        int y = 4;
        for (Module m : Modules.ALL) {
            if (!m.active()) continue;
            int w = mc.font.width(m.name);
            int right = g.guiWidth();
            g.fill(right - w - 9, y, right, y + 12, PANEL);
            g.fill(right - 2, y, right, y + 12, GREEN);
            g.drawString(mc.font, m.name, right - w - 5, y + 2, TEXT, false);
            y += 12;
        }
        side(g, mc);
        if (mc.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity target
                && Modules.TARGET_HUD.wants(target)) {
            int x = g.guiWidth() / 2 + 12;
            int top = g.guiHeight() / 2 + 12;
            String name = target.getName().getString();
            float share = Math.max(0, Math.min(1, target.getHealth() / Math.max(1, target.getMaxHealth())));
            int w = Math.max(90, mc.font.width(name) + 12);
            g.fill(x, top, x + w, top + 30, PANEL);
            g.drawString(mc.font, name, x + 6, top + 5, TEXT, false);
            g.fill(x + 6, top + 19, x + w - 6, top + 24, CARD);
            g.fill(x + 6, top + 19, x + 6 + (int) ((w - 12) * share), top + 24, share > 0.4 ? GREEN : RED);
        }
    }

    /** The left side: was this chunk loaded before, and who has been found. */
    private static void side(GuiGraphics g, Minecraft mc) {
        int y = 4;
        if (Modules.COORDS.active()) y = list(g, mc, y, Modules.COORDS.lines());
        if (Modules.AUTO_BUILD.active() || Modules.AUTO_BUILD.moving()) y = list(g, mc, y, Modules.AUTO_BUILD.lines());
        if (Modules.CHUNK_LOADED.active()) {
            // The camera's chunk, so this follows you around in freecam.
            BlockPos camera = mc.gameRenderer.getMainCamera().blockPosition();
            int cx = camera.getX() >> 4;
            int cz = camera.getZ() >> 4;
            String text = "Too far away to check";
            int color = DIM;
            if (mc.level.hasChunk(cx, cz)) {
                switch (ChunkAge.smooth(mc.level, cx, cz)) {
                    case BEFORE -> {
                        text = "Chunk loaded before";
                        color = GREEN;
                    }
                    case FIRST -> {
                        text = "Not loaded, you're first";
                        color = RED;
                    }
                    case UNKNOWN -> {
                        text = "Can't tell for this chunk";
                        color = YELLOW;
                    }
                }
            }
            MenuScreen.round(g, 4, y, 4 + mc.font.width(text) + 20, y + 14, PANEL);
            g.fill(9, y + 5, 13, y + 9, color);
            g.drawString(mc.font, text, 18, y + 3, TEXT, false);
            y += 18;
        }
        if (Modules.BASE_FINDER.active()) {
            List<BaseFinder.Base> bases = Modules.BASE_FINDER.bases();
            for (int i = 0; i < Math.min(3, bases.size()); i++) {
                BaseFinder.Base b = bases.get(i);
                card(g, mc, y, b.sure() ? "Base" : "Maybe a base", b.x(), b.z(),
                        b.x() + ", " + b.y() + ", " + b.z() + "  " + b.what(), b.sure() ? RED : YELLOW);
                g.renderItem(Items.CHEST.getDefaultInstance(), 9, y + 5);
                y += 29;
            }
        }
        if (!Modules.FINDER.active()) return;
        List<PlayerFinder.Found> found = PlayerFinder.results();
        for (int i = 0; i < Math.min(8, found.size()); i++) {
            card(g, mc, found.get(i), y);
            y += 29;
        }
        if (found.size() > 8) g.drawString(mc.font, "+" + (found.size() - 8) + " more", 8, y, DIM, true);
    }

    /** A box with lines of text. Returns where the next thing goes. */
    private static int list(GuiGraphics g, Minecraft mc, int y, List<String> lines) {
        int w = 0;
        for (String line : lines) w = Math.max(w, mc.font.width(line));
        int h = lines.size() * 11 + 4;
        MenuScreen.round(g, 4, y, 4 + w + 12, y + h, PANEL);
        for (int i = 0; i < lines.size(); i++) {
            g.drawString(mc.font, lines.get(i), 10, y + 4 + i * 11, i == 0 ? TEXT : DIM, false);
        }
        return y + h + 4;
    }

    private static void card(GuiGraphics g, Minecraft mc, PlayerFinder.Found f, int y) {
        String where = f.x() + ", " + f.y() + ", " + f.z() + (f.known() ? f.now() ? "" : "  (lost)" : "  " + f.how());
        card(g, mc, y, f.name(), f.x(), f.z(), where, f.known() ? f.now() ? RED : DIM : YELLOW);
        if (f.known()) {
            PlayerFaceRenderer.draw(g, f.info().getSkin(), 9, y + 5, 16);
        } else {
            g.fill(9, y + 5, 25, y + 21, CARD);
            g.drawString(mc.font, "?", 15, y + 9, YELLOW, false);
        }
    }

    /** The background and words. The icon goes on top at 9, y + 5. */
    private static void card(GuiGraphics g, Minecraft mc, int y, String name, int x, int z, String below, int color) {
        double dx = x - mc.player.getX();
        double dz = z - mc.player.getZ();
        String title = name + "  " + Math.round(Math.sqrt(dx * dx + dz * dz)) + "m";
        int w = 34 + Math.max(mc.font.width(title), mc.font.width(below));
        MenuScreen.round(g, 4, y, 4 + w, y + 26, PANEL);
        g.drawString(mc.font, title, 30, y + 4, color, false);
        g.drawString(mc.font, below, 30, y + 14, DIM, false);
    }
}
