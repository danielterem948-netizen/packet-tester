package dev.itzzzdaniel.packettester;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.serialization.JsonOps;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.lwjgl.glfw.GLFW;

public class PacketTester implements ClientModInitializer {
    private static final int WHITE = 0xFFFFFFFF;

    private static KeyMapping restoreKey;
    private static Screen savedScreen;
    private static AbstractContainerMenu savedMenu;

    @Override
    public void onInitializeClient() {
        restoreKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "Restore saved GUI", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, KeyMapping.Category.MISC));

        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> container
                    && !(screen instanceof CreativeModeInventoryScreen)
                    && PacketControl.allowedHere()) {
                addControls(mc, container, width, height);
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (restoreKey.consumeClick()) restore(mc);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(() -> {
            PacketControl.reset();
            savedScreen = null;
            savedMenu = null;
        }));
    }

    private static void addControls(Minecraft mc, AbstractContainerScreen<?> screen, int width, int height) {
        List<AbstractWidget> widgets = Screens.getButtons(screen);
        AbstractContainerMenu menu = screen.getMenu();

        // Shrinks to stay left of the chest when the GUI scale is big.
        int room = Math.max(60, (width - 176) / 2 - 10);
        int normal = Math.min(123, room);
        int wide = Math.min(172, room);
        int step = Math.max(21, Math.min(32, (height - 26) / 8));
        int x = 5;
        int y = 5;

        widgets.add(button("Close without packet", x, y, normal, b -> mc.setScreen(null)));
        y += step;

        widgets.add(button("De-sync", x, y, normal, b -> {
            if (mc.getConnection() != null) {
                mc.getConnection().send(new ServerboundContainerClosePacket(menu.containerId));
            }
        }));
        y += step;

        widgets.add(button("Send packets: " + PacketControl.sendPackets, x, y, normal, b -> {
            PacketControl.sendPackets = !PacketControl.sendPackets;
            b.setMessage(Component.literal("Send packets: " + PacketControl.sendPackets));
        }));
        y += step;

        widgets.add(button("Delay packets: " + PacketControl.delayPackets, x, y, normal, b -> {
            PacketControl.delayPackets = !PacketControl.delayPackets;
            b.setMessage(Component.literal("Delay packets: " + PacketControl.delayPackets));
            if (!PacketControl.delayPackets) {
                int sent = PacketControl.release();
                if (sent > 0) say(mc, "Sent " + sent + " packets.");
            }
        }));
        y += step;

        widgets.add(button("Save GUI", x, y, normal, b -> {
            savedScreen = screen;
            savedMenu = menu;
            say(mc, "GUI saved. Press your Restore saved GUI key (V) to open it.");
        }));
        y += step;

        widgets.add(button("Disconnect and send packets", x, y, wide, b -> {
            PacketControl.delayPackets = false;
            PacketControl.release();
            if (mc.getConnection() != null) {
                mc.getConnection().getConnection().disconnect(Component.literal("Disconnected and sent packets"));
            }
        }));
        y += step;

        widgets.add(button("Fabricate packet", x, y, normal,
                b -> mc.setScreen(new FabricateScreen(screen, menu.containerId, menu.getStateId()))));
        y += step;

        widgets.add(button("Copy GUI Title JSON", x, y, normal, b -> copyTitle(mc, screen)));
        y += step;

        EditBox chat = new EditBox(mc.font, x, Math.min(y, height - 21), wide, 20, Component.literal("Chat"));
        chat.setMaxLength(256);
        widgets.add(chat);

        // While typing, keep keys like E from closing the chest. Enter sends.
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
            if (!chat.isFocused() || event.key() == GLFW.GLFW_KEY_ESCAPE) return true;
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                sendChat(mc, chat.getValue().trim());
                chat.setValue("");
            } else {
                chat.keyPressed(event);
            }
            return false;
        });

        int labelX = width >= 620 ? 216 : (width + 176) / 2 + 6;
        ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, delta) -> {
            graphics.drawString(mc.font, "Sync Id: " + menu.containerId, labelX, 5, WHITE);
            graphics.drawString(mc.font, "Revision: " + menu.getStateId(), labelX, 5 + step, WHITE);
        });
    }

    private static Button button(String text, int x, int y, int width, Button.OnPress onPress) {
        return Button.builder(Component.literal(text), onPress).bounds(x, y, width, 20).build();
    }

    private static void restore(Minecraft mc) {
        if (mc.player == null || mc.screen != null || savedScreen == null || !PacketControl.allowedHere()) return;
        mc.player.containerMenu = savedMenu;
        mc.setScreen(savedScreen);
    }

    private static void copyTitle(Minecraft mc, Screen screen) {
        if (mc.level == null) return;
        ComponentSerialization.CODEC
                .encodeStart(mc.level.registryAccess().createSerializationContext(JsonOps.INSTANCE), screen.getTitle())
                .result()
                .ifPresent(json -> {
                    mc.keyboardHandler.setClipboard(json.toString());
                    say(mc, "Copied the GUI title.");
                });
    }

    private static void sendChat(Minecraft mc, String text) {
        if (text.isEmpty() || mc.getConnection() == null) return;
        if (text.startsWith("/")) {
            mc.getConnection().sendCommand(text.substring(1));
        } else {
            mc.getConnection().sendChat(text);
        }
    }

    static void say(Minecraft mc, String text) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(text), false);
    }
}
