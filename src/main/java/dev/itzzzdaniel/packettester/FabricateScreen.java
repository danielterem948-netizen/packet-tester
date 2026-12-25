package dev.itzzzdaniel.packettester;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.inventory.ClickType;

/** Builds one slot click or one button click packet by hand. */
public class FabricateScreen extends Screen {
    private static final String[] LABELS = {"Sync Id", "Revision", "Slot", "Button"};

    private final Screen parent;
    private final String[] values;
    private ClickType action = ClickType.PICKUP;
    private String status = "";

    public FabricateScreen(Screen parent, int syncId, int revision) {
        super(Component.literal("Fabricate packet"));
        this.parent = parent;
        this.values = new String[] {String.valueOf(syncId), String.valueOf(revision), "0", "0"};
    }

    @Override
    protected void init() {
        int left = this.width / 2 - 100;
        int top = this.height / 2 - 90;
        for (int i = 0; i < LABELS.length; i++) {
            final int index = i;
            EditBox box = new EditBox(this.font, left + 80, top + 18 + i * 24, 120, 20, Component.literal(LABELS[i]));
            box.setValue(values[i]);
            box.setResponder(text -> values[index] = text);
            addRenderableWidget(box);
        }
        addRenderableWidget(Button.builder(Component.literal("Action: " + action), b -> {
            ClickType[] all = ClickType.values();
            action = all[(action.ordinal() + 1) % all.length];
            b.setMessage(Component.literal("Action: " + action));
        }).bounds(left, top + 114, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Send slot click"), b -> sendSlotClick())
                .bounds(left, top + 138, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Send button click"), b -> sendButtonClick())
                .bounds(left + 102, top + 138, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(left, top + 162, 200, 20).build());
    }

    private void sendSlotClick() {
        try {
            send(new ServerboundContainerClickPacket(
                    number(0), number(1), Short.parseShort(values[2].trim()), Byte.parseByte(values[3].trim()),
                    action, new Int2ObjectOpenHashMap<>(), HashedStack.EMPTY));
        } catch (NumberFormatException e) {
            status = "One of those isn't a valid number";
        }
    }

    private void sendButtonClick() {
        try {
            send(new ServerboundContainerButtonClickPacket(number(0), number(3)));
        } catch (NumberFormatException e) {
            status = "One of those isn't a valid number";
        }
    }

    private int number(int index) {
        return Integer.parseInt(values[index].trim());
    }

    private void send(Packet<?> packet) {
        if (this.minecraft.getConnection() == null || !PacketControl.allowedHere()) return;
        this.minecraft.getConnection().send(packet);
        if (!PacketControl.sendPackets) status = "Blocked (Send packets is false)";
        else if (PacketControl.delayPackets) status = "Queued (Delay packets is true)";
        else status = "Sent";
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);
        int left = this.width / 2 - 100;
        int top = this.height / 2 - 90;
        graphics.drawCenteredString(this.font, this.title, this.width / 2, top, 0xFFFFFFFF);
        for (int i = 0; i < LABELS.length; i++) {
            graphics.drawString(this.font, LABELS[i], left, top + 24 + i * 24, 0xFFFFFFFF);
        }
        graphics.drawCenteredString(this.font, status, this.width / 2, top + 186, 0xFFFFFF55);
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
