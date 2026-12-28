package dev.itzzzdaniel.turtletester;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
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
    private static final Set<Integer> HELD = new HashSet<>();

    @Override
    public void onInitializeClient() {
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Turtle Tester menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, KeyMapping.Category.MISC));

        // Minecraft's options aren't ready yet at this point, so the modules load once the game has started.
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> Store.load());
        ClientTickEvents.END_CLIENT_TICK.register(TurtleTester::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(Modules::allOff));
        HudElementRegistry.addLast(Identifier.parse("turtletester:hud"), (graphics, delta) -> hud(graphics));
    }

    private static void tick(Minecraft mc) {
        while (menuKey.consumeClick()) {
            if (mc.screen != null) continue;
            if (Guard.allowedHere()) mc.setScreen(new MenuScreen());
            else Modules.say("Turtle Tester only works on TurtleSmp and in singleplayer");
        }
        if (mc.player == null) return;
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
        if (Modules.CHUNK_CHECKER.active()) chunkPanel(g, mc);
        if (Modules.TARGET_HUD.active() && mc.hitResult instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity target) {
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

    private record Line(String text, int color) {}

    private static void chunkPanel(GuiGraphics g, Minecraft mc) {
        // With freecam on, check the chunk the camera is in instead of the one you're standing in.
        int bx = mc.gameRenderer.getMainCamera().blockPosition().getX();
        int bz = mc.gameRenderer.getMainCamera().blockPosition().getZ();
        ChunkWatch.Info i = ChunkWatch.at(bx >> 4, bz >> 4);
        List<Line> lines = new ArrayList<>();
        lines.add(new Line("Chunk " + (bx >> 4) + ", " + (bz >> 4) + "  below Y " + ChunkWatch.hiddenY(), TEXT));
        if (mc.player.getY() < ChunkWatch.hiddenY()) {
            lines.add(new Line("Go above Y " + ChunkWatch.hiddenY() + " for a fair test", YELLOW));
        }
        if (i == null || !i.scanned) {
            lines.add(new Line("Checking...", DIM));
        } else {
            lines.add(count("Players sent", i.players));
            lines.add(count("Other entities sent", i.entities));
            lines.add(count("Chests/block data sent", i.containers));
            lines.add(count("Block changes", i.updates));
            lines.add(count("Mining cracks", i.breaking));
            lines.add(count("Sounds", i.sounds));
            lines.add(new Line("Underground blocks: " + (i.realBlocks ? "real" : "hidden"), i.realBlocks ? RED : GREEN));
            String verdict;
            int color;
            if (i.players > 0) {
                verdict = "LEAK: there's a player here";
                color = RED;
            } else if (i.breaking > 0 || i.recent()) {
                verdict = "LEAK: someone could be here";
                color = RED;
            } else if (i.leaks()) {
                verdict = "LEAK: shows hidden stuff";
                color = YELLOW;
            } else {
                verdict = "Nothing leaked";
                color = GREEN;
            }
            lines.add(new Line(verdict, color));
        }
        int w = 0;
        for (Line l : lines) w = Math.max(w, mc.font.width(l.text));
        g.fill(4, 4, w + 16, 10 + lines.size() * 11, PANEL);
        g.fill(4, 4, 6, 10 + lines.size() * 11, GREEN);
        int y = 8;
        for (Line l : lines) {
            g.drawString(mc.font, l.text, 11, y, l.color, false);
            y += 11;
        }
    }

    private static Line count(String label, int n) {
        return new Line(label + ": " + n, n > 0 ? RED : DIM);
    }
}
