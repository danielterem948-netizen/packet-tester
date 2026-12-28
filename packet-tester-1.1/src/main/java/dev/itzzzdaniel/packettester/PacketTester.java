package dev.itzzzdaniel.packettester;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.serialization.JsonOps;
import dev.itzzzdaniel.packettester.mixin.ContainerScreenAccessor;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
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
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import org.lwjgl.glfw.GLFW;

public class PacketTester implements ClientModInitializer {
    private static final int WHITE = 0xFFFFFFFF;

    private static final int[] BURST_SIZES = {2, 5, 10, 20};
    private static final String[] AFTER_BURST = {"stay", "close", "leave"};

    private static KeyMapping restoreKey;
    private static KeyMapping burstKey;
    private static KeyMapping delayKey;
    private static int burstSize = 1;
    private static int afterBurst = 0;
    private static Screen savedScreen;
    private static AbstractContainerMenu savedMenu;

    @Override
    public void onInitializeClient() {
        restoreKey = key("Packet Tester: restore saved GUI", GLFW.GLFW_KEY_V);
        burstKey = key("Packet Tester: burst click slot", GLFW.GLFW_KEY_B);
        delayKey = key("Packet Tester: toggle delay", GLFW.GLFW_KEY_N);

        ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> container
                    && !(screen instanceof CreativeModeInventoryScreen)
                    && PacketControl.allowedHere()) {
                addControls(mc, container, width, height);
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (restoreKey.consumeClick()) restore(mc);
            while (delayKey.consumeClick()) {
                if (PacketControl.allowedHere()) toggleDelay(mc);
            }
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> ItemCounter.onJoin());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> mc.execute(() -> {
            PacketControl.reset();
            savedScreen = null;
            savedMenu = null;
        }));
    }

    private static KeyMapping key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyMapping(name, InputConstants.Type.KEYSYM, code, KeyMapping.Category.MISC));
    }

    private static void toggleDelay(Minecraft mc) {
        int sent = PacketControl.toggleDelay();
        say(mc, PacketControl.delayPackets ? "Delay is ON" : "Delay is off. Sent " + sent + " packets.");
    }

    private static Component delayText() {
        return Component.literal("Delay packets: " + PacketControl.delayPackets);
    }

    private static void leave(Minecraft mc) {
        PacketControl.delayPackets = false;
        PacketControl.release();
        if (mc.getConnection() != null) {
            mc.getConnection().getConnection().disconnect(Component.literal("Disconnected and sent packets"));
        }
    }

    /** Sends the same click many times at once, then stays, closes the GUI or leaves the server. */
    private static void burst(Minecraft mc, AbstractContainerScreen<?> screen, boolean shift) {
        Slot slot = ((ContainerScreenAccessor) screen).packettester$getHoveredSlot();
        if (mc.getConnection() == null || mc.player == null) return;
        if (slot == null) {
            say(mc, "Put your mouse on a slot first.");
            return;
        }
        AbstractContainerMenu menu = screen.getMenu();
        int amount = BURST_SIZES[burstSize];
        String after = AFTER_BURST[afterBurst];
        TestLog.write("BURST x" + amount + (shift ? " shift" : "") + " in \"" + screen.getTitle().getString()
                + "\" slot " + slot.index + " (" + slot.getItem().getHoverName().getString() + ") then " + after);
        for (int i = 0; i < amount; i++) {
            mc.getConnection().send(new ServerboundContainerClickPacket(
                    menu.containerId, menu.getStateId(), (short) slot.index, (byte) 0,
                    shift ? ClickType.QUICK_MOVE : ClickType.PICKUP,
                    new Int2ObjectOpenHashMap<>(), HashedStack.EMPTY));
        }
        if (after.equals("close")) {
            mc.player.closeContainer();
        } else if (after.equals("leave")) {
            leave(mc);
        } else {
            say(mc, (PacketControl.delayPackets ? "Holding " : "Sent ") + amount + " clicks.");
        }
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
            PacketControl.sendNow(new ServerboundContainerClosePacket(menu.containerId));
        }));
        y += step;

        widgets.add(button("Send packets: " + PacketControl.sendPackets, x, y, normal, b -> {
            PacketControl.sendPackets = !PacketControl.sendPackets;
            b.setMessage(Component.literal("Send packets: " + PacketControl.sendPackets));
        }));
        y += step;

        Button delayButton = button("", x, y, normal, b -> {
            toggleDelay(mc);
            b.setMessage(delayText());
        });
        delayButton.setMessage(delayText());
        widgets.add(delayButton);
        y += step;

        widgets.add(button("Save GUI", x, y, normal, b -> {
            savedScreen = screen;
            savedMenu = menu;
            say(mc, "GUI saved. Press your Restore saved GUI key (V) to open it.");
        }));
        y += step;

        widgets.add(button("Disconnect and send packets", x, y, wide, b -> leave(mc)));
        y += step;

        widgets.add(button("Fabricate packet", x, y, normal,
                b -> mc.setScreen(new FabricateScreen(screen, menu.containerId, menu.getStateId()))));
        y += step;

        widgets.add(button("Copy GUI Title JSON", x, y, normal, b -> copyTitle(mc, screen)));
        y += step;

        EditBox chat = new EditBox(mc.font, x, Math.min(y, height - 21), wide, 20, Component.literal("Chat"));
        chat.setMaxLength(256);
        widgets.add(chat);

        // Test tools on the right side.
        String title = screen.getTitle().getString();
        int rightX = width - normal - 5;
        widgets.add(button("Start count", rightX, 5, normal, b -> ItemCounter.start(mc, menu, title)));
        widgets.add(button("Check count", rightX, 5 + step, normal, b -> ItemCounter.check(mc, menu, title)));
        widgets.add(button("Burst (B): x" + BURST_SIZES[burstSize], rightX, 5 + step * 2, normal, b -> {
            burstSize = (burstSize + 1) % BURST_SIZES.length;
            b.setMessage(Component.literal("Burst (B): x" + BURST_SIZES[burstSize]));
        }));
        widgets.add(button("After burst: " + AFTER_BURST[afterBurst], rightX, 5 + step * 3, normal, b -> {
            afterBurst = (afterBurst + 1) % AFTER_BURST.length;
            b.setMessage(Component.literal("After burst: " + AFTER_BURST[afterBurst]));
        }));
        widgets.add(button("Delay: " + delayWhat(), rightX, 5 + step * 4, normal, b -> {
            PacketControl.delayEverything = !PacketControl.delayEverything;
            b.setMessage(Component.literal("Delay: " + delayWhat()));
        }));

        // While typing, keep keys like E from closing the chest. Enter sends.
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) return true;
            if (!chat.isFocused()) {
                if (burstKey.matches(event)) {
                    burst(mc, screen, (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0);
                    return false;
                }
                if (delayKey.matches(event)) {
                    toggleDelay(mc);
                    delayButton.setMessage(delayText());
                    return false;
                }
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                sendChat(mc, chat.getValue().trim());
                chat.setValue("");
            } else {
                chat.keyPressed(event);
            }
            return false;
        });

        int labelY = 5 + step * 5 + 4;
        ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, delta) -> {
            graphics.drawString(mc.font, "Sync Id: " + menu.containerId, rightX, labelY, WHITE);
            graphics.drawString(mc.font, "Revision: " + menu.getStateId(), rightX, labelY + 12, WHITE);
            graphics.drawString(mc.font, "Held packets: " + PacketControl.held(), rightX, labelY + 24, WHITE);
        });
    }

    private static String delayWhat() {
        return PacketControl.delayEverything ? "everything" : "clicks only";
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
