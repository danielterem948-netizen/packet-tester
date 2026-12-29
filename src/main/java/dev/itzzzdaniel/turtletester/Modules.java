package dev.itzzzdaniel.turtletester;

import static dev.itzzzdaniel.turtletester.Module.Category.ANTIFREECAM;
import static dev.itzzzdaniel.turtletester.Module.Category.COMBAT;
import static dev.itzzzdaniel.turtletester.Module.Category.MISC;
import static dev.itzzzdaniel.turtletester.Module.Category.MOVEMENT;
import static dev.itzzzdaniel.turtletester.Module.Category.RENDER;

import com.mojang.blaze3d.platform.InputConstants;
import dev.itzzzdaniel.turtletester.mixin.OptionInstanceAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Every module in the menu. */
public final class Modules {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final int OFFHAND_BUTTON = 40;

    public static final List<Module> ALL = new ArrayList<>();

    private Modules() {}

    private static <T extends Module> T add(T module) {
        ALL.add(module);
        return module;
    }

    // ---------------------------------------------------------------- helpers

    private static int hotbar(Predicate<ItemStack> wanted) {
        for (int i = 0; i < 9; i++) {
            if (wanted.test(MC.player.getInventory().getItem(i))) return i;
        }
        return -1;
    }

    private static int hotbar(Item item) {
        return hotbar(stack -> stack.is(item));
    }

    private static int selected() {
        return MC.player.getInventory().getSelectedSlot();
    }

    private static void select(int slot) {
        MC.player.getInventory().setSelectedSlot(slot);
    }

    private static double distance(Entity e) {
        return Math.sqrt(e.getBoundingBox().distanceToSqr(MC.player.getEyePosition()));
    }

    private static Entity nearest(double range, boolean mobs) {
        Entity best = null;
        double bestDistance = range;
        for (Entity e : MC.level.entitiesForRendering()) {
            if (e == MC.player || !(e instanceof LivingEntity living) || living.getHealth() <= 0) continue;
            if (!(e instanceof Player) && !mobs) continue;
            double d = distance(e);
            if (d <= bestDistance) {
                best = e;
                bestDistance = d;
            }
        }
        return best;
    }

    private static float yawTo(Vec3 point) {
        Vec3 d = point.subtract(MC.player.getEyePosition());
        return (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90);
    }

    private static float pitchTo(Vec3 point) {
        Vec3 d = point.subtract(MC.player.getEyePosition());
        return (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
    }

    /** Turns toward a point. share is 0 to 1, where 1 snaps straight there. */
    static void face(Vec3 point, double share) {
        float yaw = MC.player.getYRot();
        float pitch = MC.player.getXRot();
        MC.player.setYRot(yaw + (float) (Mth.wrapDegrees(yawTo(point) - yaw) * share));
        MC.player.setXRot(pitch + (float) ((pitchTo(point) - pitch) * share));
    }

    private static void hit(Entity target) {
        MC.gameMode.attack(MC.player, target);
        MC.player.swing(InteractionHand.MAIN_HAND);
    }

    private static void use(BlockPos pos, Direction side) {
        Vec3 point = Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(side.getUnitVec3i()).scale(0.5));
        MC.gameMode.useItemOn(MC.player, InteractionHand.MAIN_HAND, new BlockHitResult(point, side, pos, false));
        MC.player.swing(InteractionHand.MAIN_HAND);
    }

    private static boolean inMenu() {
        return MC.screen != null;
    }

    static boolean physicallyDown(KeyMapping mapping) {
        InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(mapping);
        return key.getType() == InputConstants.Type.KEYSYM && key.getValue() >= 32
                && InputConstants.isKeyDown(MC.getWindow(), key.getValue());
    }

    static void say(String text) {
        if (MC.player != null) MC.player.displayClientMessage(Component.literal(text), true);
    }

    /** Disconnects and shows why on the screen you get after. */
    static void leave(String why) {
        if (MC.getConnection() != null) MC.getConnection().getConnection().disconnect(Component.literal(why));
    }

    // ----------------------------------------------------------------- combat

    static final class KillAura extends Module {
        private final Slider range = slider("Range", 3, 2.5, 6, 0.1);
        private final Slider charge = slider("Attack charge %", 100, 0, 100, 5);
        private final Slider turn = slider("Turn speed %", 100, 0, 100, 5);
        private final Slider mobs = toggle("Hit mobs too", false);

        KillAura() {
            super("Kill Aura", COMBAT, "Hits the closest player by itself.");
        }

        @Override
        protected void onTick() {
            if (inMenu()) return;
            Entity target = nearest(range.value, mobs.value > 0);
            if (target == null) return;
            if (turn.value > 0) face(target.getBoundingBox().getCenter(), turn.value / 100);
            if (MC.player.getAttackStrengthScale(0) * 100 >= charge.value) hit(target);
        }
    }

    static final class TriggerBot extends Module {
        private final Slider charge = slider("Attack charge %", 100, 0, 100, 5);
        private final Slider mobs = toggle("Hit mobs too", false);

        TriggerBot() {
            super("Trigger Bot", COMBAT, "Hits when your crosshair is on a player.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || !(MC.hitResult instanceof EntityHitResult hit)) return;
            if (!(hit.getEntity() instanceof LivingEntity)) return;
            if (!(hit.getEntity() instanceof Player) && !mobs.on()) return;
            if (MC.player.getAttackStrengthScale(0) * 100 >= charge.value) hit(hit.getEntity());
        }
    }

    static final class AimAssist extends Module {
        private final Slider range = slider("Range", 5, 3, 10, 0.5);
        private final Slider strength = slider("Strength %", 15, 1, 100, 1);
        private final Slider mobs = toggle("Aim at mobs too", false);
        private final Slider holding = toggle("Only holding attack", false);

        AimAssist() {
            super("Aim Assist", COMBAT, "Pulls your aim toward the closest player.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || (holding.on() && !MC.options.keyAttack.isDown())) return;
            Entity target = nearest(range.value, mobs.on());
            if (target != null) face(target.getBoundingBox().getCenter(), strength.value / 100);
        }
    }

    public static final class Reach extends Module {
        public final Slider distance = slider("Distance", 3.1, 3, 6, 0.05);

        Reach() {
            super("Reach", COMBAT, "Hits players from farther than 3 blocks.");
        }
    }

    public static final class HitBox extends Module {
        public final Slider extra = slider("Extra size", 0.1, 0.05, 1, 0.05);

        HitBox() {
            super("HitBox", COMBAT, "Makes players easier to hit.");
        }
    }

    static final class AutoCrystal extends Module {
        private final Slider range = slider("Range", 4.5, 3, 6, 0.1);
        private final Slider delay = slider("Delay (ticks)", 2, 0, 10, 1);
        private final Slider turn = toggle("Look at crystal", true);
        private final Slider place = toggle("Place crystals", true);
        private final Slider pop = toggle("Pop crystals", true);
        private int wait;

        AutoCrystal() {
            super("Auto Crystal", COMBAT, "Places and pops crystals next to players.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || wait-- > 0) return;
            for (Entity e : MC.level.entitiesForRendering()) {
                if (!pop.on() || !(e instanceof EndCrystal) || distance(e) > range.value) continue;
                if (turn.value > 0) face(e.getBoundingBox().getCenter(), 1);
                hit(e);
                wait = delay.asInt();
                return;
            }
            Entity target = nearest(range.value + 2, false);
            int slot = hotbar(Items.END_CRYSTAL);
            if (!place.on() || target == null || slot < 0) return;
            BlockPos base = spot(target);
            if (base == null) return;
            select(slot);
            if (turn.value > 0) face(Vec3.atCenterOf(base).add(0, 0.5, 0), 1);
            use(base, Direction.UP);
            wait = delay.asInt();
        }

        private BlockPos spot(Entity target) {
            BlockPos best = null;
            double bestDistance = Double.MAX_VALUE;
            BlockPos feet = target.blockPosition();
            for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-2, -2, -2), feet.offset(2, 0, 2))) {
                BlockState state = MC.level.getBlockState(pos);
                if (!state.is(Blocks.OBSIDIAN) && !state.is(Blocks.BEDROCK)) continue;
                BlockPos up = pos.above();
                if (!MC.level.getBlockState(up).isAir()) continue;
                AABB space = new AABB(up).expandTowards(0, 1, 0);
                if (space.intersects(target.getBoundingBox()) || space.intersects(MC.player.getBoundingBox())) continue;
                Vec3 top = Vec3.atCenterOf(pos).add(0, 0.5, 0);
                if (top.distanceTo(MC.player.getEyePosition()) > range.value) continue;
                double d = top.distanceTo(target.position());
                if (d < bestDistance) {
                    bestDistance = d;
                    best = pos.immutable();
                }
            }
            return best;
        }
    }

    static final class AnchorMacro extends Module {
        private final Slider delay = slider("Delay (ticks)", 1, 0, 10, 1);
        private final Slider blow = toggle("Blow it up too", true);
        private int wait;

        AnchorMacro() {
            super("Anchor Macro", COMBAT, "Charges and blows up the anchor you look at.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || wait-- > 0) return;
            if (!(MC.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;
            BlockState state = MC.level.getBlockState(hit.getBlockPos());
            if (!state.is(Blocks.RESPAWN_ANCHOR)) return;
            boolean charged = state.getValue(RespawnAnchorBlock.CHARGE) > 0;
            if (charged && !blow.on()) return;
            int slot = charged
                    ? hotbar(stack -> !stack.is(Items.GLOWSTONE) && !stack.is(Items.RESPAWN_ANCHOR))
                    : hotbar(Items.GLOWSTONE);
            if (slot < 0) return;
            select(slot);
            MC.gameMode.useItemOn(MC.player, InteractionHand.MAIN_HAND, hit);
            MC.player.swing(InteractionHand.MAIN_HAND);
            wait = delay.asInt();
        }
    }

    static final class AutoTotem extends Module {
        private final Slider delay = slider("Delay (ticks)", 0, 0, 20, 1);
        private int empty;

        AutoTotem() {
            super("Auto Totem", COMBAT, "Refills your offhand totem.");
        }

        @Override
        protected void onTick() {
            if (MC.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
                empty = 0;
                return;
            }
            if (MC.player.containerMenu.containerId != 0 || empty++ < delay.asInt()) return;
            for (int i = 0; i < 36; i++) {
                if (!MC.player.getInventory().getItem(i).is(Items.TOTEM_OF_UNDYING)) continue;
                MC.gameMode.handleInventoryMouseClick(0, i < 9 ? i + 36 : i, OFFHAND_BUTTON, ClickType.SWAP, MC.player);
                empty = 0;
                return;
            }
        }
    }

    static final class HoverTotem extends Module {
        private final Slider delay = slider("Delay (ticks)", 0, 0, 10, 1);
        private int hovered;

        HoverTotem() {
            super("Hover Totem", COMBAT, "Moves a totem to your offhand when you hover it.");
        }

        @Override
        protected void onTick() {
            if (!(MC.screen instanceof InventoryScreen screen) || screen.hoveredSlot == null
                    || MC.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
                    || !screen.hoveredSlot.getItem().is(Items.TOTEM_OF_UNDYING)) {
                hovered = 0;
                return;
            }
            if (hovered++ < delay.asInt()) return;
            MC.gameMode.handleInventoryMouseClick(0, screen.hoveredSlot.index, OFFHAND_BUTTON, ClickType.SWAP, MC.player);
        }
    }

    static final class AutoDoubleHand extends Module {
        private final Slider health = slider("Health", 8, 1, 20, 1);

        AutoDoubleHand() {
            super("Auto Double Hand", COMBAT, "Holds a second totem when you get low.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || MC.player.getHealth() > health.value) return;
            int slot = hotbar(Items.TOTEM_OF_UNDYING);
            if (slot >= 0) select(slot);
        }
    }

    static final class AutoJumpReset extends Module {
        private final Slider chance = slider("Chance %", 100, 5, 100, 5);

        AutoJumpReset() {
            super("Auto Jump Reset", COMBAT, "Jumps right when you get hit to take less knockback.");
        }

        @Override
        protected void onTick() {
            if (MC.player.hurtTime == 9 && MC.player.onGround() && Math.random() * 100 < chance.value) MC.player.jumpFromGround();
        }
    }

    public static final class NoKnockback extends Module {
        private final Slider horizontal = slider("Horizontal %", 0, 0, 100, 5);
        private final Slider vertical = slider("Vertical %", 0, 0, 100, 5);

        NoKnockback() {
            super("No Knockback", COMBAT, "Takes less or no knockback.");
        }

        public Vec3 change(Vec3 v) {
            return active() ? v.multiply(horizontal.value / 100, vertical.value / 100, horizontal.value / 100) : v;
        }
    }

    static final class MaceSwap extends Module {
        private final Slider falling = toggle("Only when falling", false);

        boolean wanted() {
            return active() && (!falling.on() || MC.player.fallDistance > 1.5);
        }

        MaceSwap() {
            super("Mace Swap", COMBAT, "Swaps to your mace for the hit, then back.");
        }
    }

    static final class ShieldBreaker extends Module {
        ShieldBreaker() {
            super("Shield Breaker", COMBAT, "Swaps to an axe when they're blocking.");
        }
    }

    static final class NoHitDelay extends Module {
        NoHitDelay() {
            super("No Hit Delay", COMBAT, "Removes the wait after you miss.");
        }

        @Override
        protected void onTick() {
            MC.missTime = 0;
        }
    }

    // --------------------------------------------------------------- movement

    static final class Fly extends Module {
        private final Slider speed = slider("Speed", 0.5, 0.1, 3, 0.1);

        Fly() {
            super("Fly", MOVEMENT, "Flies in survival.");
        }

        @Override
        protected void onTick() {
            if (FREECAM.active()) return;
            MC.player.setDeltaMovement(move(MC.player.getYRot(), speed.value));
        }
    }

    static final class Speed extends Module {
        private final Slider speed = slider("Blocks per tick", 0.35, 0.29, 1, 0.01);

        Speed() {
            super("Speed", MOVEMENT, "Runs faster. Normal sprinting is about 0.28.");
        }

        @Override
        protected void onTick() {
            if (FREECAM.active() || !MC.player.onGround()) return;
            Vec3 move = move(MC.player.getYRot(), speed.value);
            if (move.x == 0 && move.z == 0) return;
            MC.player.setDeltaMovement(move.x, MC.player.getDeltaMovement().y, move.z);
        }
    }

    static final class NoFall extends Module {
        private final Slider distance = slider("Start after (blocks)", 2, 0, 10, 0.5);

        NoFall() {
            super("No Fall", MOVEMENT, "Tells the server you're on the ground.");
        }

        @Override
        protected void onTick() {
            if (MC.player.fallDistance <= distance.value || MC.player.isFallFlying()) return;
            MC.player.connection.send(new ServerboundMovePlayerPacket.StatusOnly(true, MC.player.horizontalCollision));
        }
    }

    static final class Sprint extends Module {
        Sprint() {
            super("Sprint", MOVEMENT, "Always sprints.");
        }

        @Override
        protected void onTick() {
            if (!FREECAM.active() && MC.options.keyUp.isDown()) MC.options.keySprint.setDown(true);
        }

        @Override
        protected void onDisable() {
            MC.options.keySprint.setDown(false);
        }
    }

    /** WASD, jump and sneak turned into movement, using the keys you're really holding. */
    private static Vec3 move(float yaw, double speed) {
        if (inMenu()) return Vec3.ZERO;
        double forward = (physicallyDown(MC.options.keyUp) ? 1 : 0) - (physicallyDown(MC.options.keyDown) ? 1 : 0);
        double left = (physicallyDown(MC.options.keyLeft) ? 1 : 0) - (physicallyDown(MC.options.keyRight) ? 1 : 0);
        double up = (physicallyDown(MC.options.keyJump) ? 1 : 0) - (physicallyDown(MC.options.keyShift) ? 1 : 0);
        double length = Math.max(1, Math.sqrt(forward * forward + left * left));
        double sin = Math.sin(Math.toRadians(yaw));
        double cos = Math.cos(Math.toRadians(yaw));
        return new Vec3((left * cos - forward * sin) / length * speed, up * speed,
                (forward * cos + left * sin) / length * speed);
    }

    // ------------------------------------------------------------------- misc

    static final class AutoClicker extends Module {
        private final Slider cps = slider("Clicks per second", 10, 1, 20, 1);
        private double due;

        AutoClicker() {
            super("Auto Clicker", MISC, "Clicks while you hold left click.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || !MC.options.keyAttack.isDown()) return;
            if (MC.hitResult != null && MC.hitResult.getType() == HitResult.Type.BLOCK) return;
            due += cps.value / 20;
            if (due < 1) return;
            due -= 1;
            MC.startAttack();
        }
    }

    static final class FastPlace extends Module {
        private final Slider delay = slider("Delay (ticks)", 0, 0, 3, 1);

        FastPlace() {
            super("Fast Place", MISC, "Places blocks faster. Normal is 4 ticks.");
        }

        @Override
        protected void onTick() {
            MC.rightClickDelay = Math.min(MC.rightClickDelay, delay.asInt());
        }
    }

    static final class AutoEat extends Module {
        private final Slider hunger = slider("Eat below", 14, 1, 19, 1);
        private int before = -1;

        AutoEat() {
            super("Auto Eat", MISC, "Eats from your hotbar when hungry.");
        }

        @Override
        protected void onTick() {
            boolean hungry = MC.player.getFoodData().getFoodLevel() < hunger.value;
            int slot = hotbar(stack -> stack.has(DataComponents.FOOD));
            if (hungry && slot >= 0 && !inMenu()) {
                if (before < 0) before = selected();
                select(slot);
                MC.options.keyUse.setDown(true);
            } else if (before >= 0) {
                stop();
            }
        }

        private void stop() {
            if (before < 0) return;
            MC.options.keyUse.setDown(false);
            if (MC.player != null) select(before);
            before = -1;
        }

        @Override
        protected void onDisable() {
            stop();
        }
    }

    static final class AutoLog extends Module {
        private final Slider health = slider("Health", 4, 1, 19, 1);

        AutoLog() {
            super("Auto Log", MISC, "Leaves the server when you get low.");
        }

        @Override
        protected void onTick() {
            if (MC.player.getHealth() <= 0 || MC.player.getHealth() > health.value) return;
            setEnabled(false);
            leave("Auto Log: you were low on health");
        }
    }

    static final class HoldKey extends Module {
        private final KeyMapping key;

        HoldKey(String name, String help, KeyMapping key) {
            super(name, MISC, help);
            this.key = key;
        }

        @Override
        protected void onTick() {
            key.setDown(!inMenu());
        }

        @Override
        protected void onDisable() {
            key.setDown(false);
        }
    }

    static final class AutoTool extends Module {
        private final Slider sneaking = toggle("Not while sneaking", false);

        AutoTool() {
            super("Auto Tool", MISC, "Picks the fastest tool for the block.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || !MC.options.keyAttack.isDown()) return;
            if (sneaking.on() && MC.player.isShiftKeyDown()) return;
            if (!(MC.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;
            BlockState state = MC.level.getBlockState(hit.getBlockPos());
            int best = selected();
            float speed = MC.player.getInventory().getItem(best).getDestroySpeed(state);
            for (int i = 0; i < 9; i++) {
                float s = MC.player.getInventory().getItem(i).getDestroySpeed(state);
                if (s > speed) {
                    speed = s;
                    best = i;
                }
            }
            if (best != selected()) select(best);
        }
    }

    static final class AutoRespawn extends Module {
        private final Slider delay = slider("Delay (ticks)", 0, 0, 60, 5);
        private int waited;

        AutoRespawn() {
            super("Auto Respawn", MISC, "Skips the death screen.");
        }

        @Override
        protected void onTick() {
            if (!(MC.screen instanceof DeathScreen)) {
                waited = 0;
                return;
            }
            if (waited++ < delay.asInt()) return;
            MC.player.respawn();
            MC.setScreen(null);
        }
    }

    /** Bind one of these to a key. It throws once and switches itself off. */
    static final class ThrowItem extends Module {
        private final Item item;
        private int before;
        private int step;

        ThrowItem(String name, String help, Item item) {
            super(name, MISC, help);
            this.item = item;
        }

        @Override
        protected boolean comesBack() {
            return false;
        }

        @Override
        protected void onEnable() {
            step = 0;
        }

        @Override
        protected void onTick() {
            if (step == 0) {
                int slot = hotbar(item);
                if (slot < 0 || inMenu()) {
                    if (slot < 0) say("None in your hotbar");
                    setEnabled(false);
                    return;
                }
                before = selected();
                select(slot);
                MC.gameMode.useItem(MC.player, InteractionHand.MAIN_HAND);
                MC.player.swing(InteractionHand.MAIN_HAND);
                step = 1;
            } else {
                select(before);
                setEnabled(false);
            }
        }
    }

    // ----------------------------------------------------------------- render

    /** Boxes and tracers for one kind of thing. */
    static class Esp extends Module {
        final Slider box = toggle("Box", true);
        final Slider fill = toggle("Fill box", true);
        final Slider tracers = toggle("Tracers", false);
        final Slider range = slider("Range (blocks)", 128, 16, 256, 16);

        Esp(String name, Category category, String help) {
            super(name, category, help);
        }

        void draw(Boxes boxes, AABB where, int rgb) {
            Vec3 middle = where.getCenter();
            if (middle.distanceTo(MC.gameRenderer.getMainCamera().position()) > range.value) return;
            if (box.on()) boxes.box(where, rgb, fill.on());
            if (tracers.on()) boxes.tracer(middle, rgb);
        }
    }

    static class ColorEsp extends Esp {
        final Slider color;

        ColorEsp(String name, String help, int hue) {
            super(name, RENDER, help);
            color = slider("Color", hue, 0, 360, 5);
        }
    }

    static final class StorageEsp extends Esp {
        private final Slider chests = toggle("Chests", true);
        private final Slider shulkers = toggle("Shulkers", true);
        private final Slider barrels = toggle("Barrels", true);
        private final Slider ender = toggle("Ender chests", true);
        private final Slider hoppers = toggle("Hoppers", true);
        private final Slider spawners = toggle("Spawners", true);

        StorageEsp() {
            super("Storage ESP", RENDER, "Boxes chests, shulkers, barrels, hoppers and spawners.");
        }

        /** -1 means don't draw it. */
        int colorOf(BlockEntity be) {
            if (be instanceof ShulkerBoxBlockEntity) return shulkers.on() ? 0xD060FF : -1;
            if (be instanceof EnderChestBlockEntity) return ender.on() ? 0x9050FF : -1;
            if (be instanceof SpawnerBlockEntity) return spawners.on() ? 0xFF5555 : -1;
            if (be instanceof ChestBlockEntity) return chests.on() ? 0xFFA030 : -1;
            if (be instanceof BarrelBlockEntity) return barrels.on() ? 0xC08040 : -1;
            if (be instanceof HopperBlockEntity) return hoppers.on() ? 0xA0A0A0 : -1;
            return -1;
        }
    }

    static final class HealthHearts extends Module {
        private final Slider size = slider("Size", 1, 0.5, 3, 0.1);
        private final Slider range = slider("Range (blocks)", 64, 16, 256, 16);
        private final Slider walls = toggle("Through walls", true);
        private final Slider mobs = toggle("Mobs too", false);

        HealthHearts() {
            super("Health Above Head", RENDER, "Shows players' health in hearts above their head.");
        }

        void draw(Boxes boxes, LivingEntity e, float partialTicks) {
            if (!(e instanceof Player) && !mobs.on()) return;
            if (e.getHealth() <= 0 || e.isInvisible()) return;
            if (!walls.on() && !MC.player.hasLineOfSight(e)) return;
            // High enough to sit above the name tag.
            Vec3 spot = e.getPosition(partialTicks).add(0, e.getBbHeight() + 0.85, 0);
            if (spot.distanceTo(MC.gameRenderer.getMainCamera().position()) > range.value) return;
            boxes.hearts(spot, e.getHealth(), e.getMaxHealth(), e.getAbsorptionAmount(), size.value);
        }
    }

    static final class Coords extends Module {
        private final Slider facing = toggle("Direction", true);
        private final Slider other = toggle("Nether coords", true);
        private final Slider camera = toggle("Follow freecam", false);

        Coords() {
            super("Coords", RENDER, "Shows your coords on the side.");
        }

        List<String> lines() {
            List<String> lines = new ArrayList<>();
            boolean free = camera.on() && FREECAM.active();
            Vec3 at = free ? FREECAM.position(1) : MC.player.position();
            int x = Mth.floor(at.x);
            int z = Mth.floor(at.z);
            String text = x + ", " + Mth.floor(at.y) + ", " + z;
            if (facing.on()) {
                float yaw = Mth.wrapDegrees(free ? FREECAM.yaw : MC.player.getYRot());
                String[] names = {"South", "West", "North", "East"};
                text += "  " + names[Math.floorMod(Math.round(yaw / 90), 4)];
            }
            lines.add(text);
            if (other.on() && MC.level.dimension() == Level.OVERWORLD) {
                lines.add("Nether: " + Math.floorDiv(x, 8) + ", " + Math.floorDiv(z, 8));
            } else if (other.on() && MC.level.dimension() == Level.NETHER) {
                lines.add("Overworld: " + x * 8 + ", " + z * 8);
            }
            return lines;
        }
    }

    static final class TargetHud extends Module {
        private final Slider playersOnly = toggle("Players only", false);

        TargetHud() {
            super("Target HUD", RENDER, "Shows the health of who you're looking at.");
        }

        boolean wants(LivingEntity e) {
            return active() && (!playersOnly.on() || e instanceof Player);
        }
    }

    static final class Fullbright extends Module {
        private final Slider brightness = slider("Brightness", 16, 1, 16, 1);
        private Double before;

        Fullbright() {
            super("Fullbright", RENDER, "See in the dark.");
        }

        @Override
        protected void onTick() {
            if (before == null) before = MC.options.gamma().get();
            ((OptionInstanceAccessor) (Object) MC.options.gamma()).turtletester$setRaw(brightness.value);
        }

        @Override
        protected void onDisable() {
            if (before == null) return;
            ((OptionInstanceAccessor) (Object) MC.options.gamma()).turtletester$setRaw(Math.min(1.0, before));
            before = null;
        }
    }

    // ----------------------------------------------------------- anti-freecam

    public static final class Freecam extends Module {
        private final Slider speed = slider("Speed", 1, 0.1, 5, 0.1);
        private final Slider keepCrouch = toggle("Keep crouching", true);
        private final Slider alwaysCrouch = toggle("Always crouch", false);
        private final Slider keepMining = toggle("Keep mining", true);
        private final Slider keepWalking = toggle("Keep walking", false);
        public float yaw, pitch;
        /** What your body was doing when freecam came on. */
        private boolean crouching, walking, mining;
        private boolean shiftStillHeld;
        private Vec3 position = Vec3.ZERO;
        private Vec3 last = Vec3.ZERO;
        private boolean culling = true;

        Freecam() {
            super("Freecam", ANTIFREECAM, "Fly the camera underground to see what's hidden.");
        }

        @Override
        protected boolean comesBack() {
            return false;
        }

        @Override
        protected void onEnable() {
            position = MC.player.getEyePosition();
            last = position;
            yaw = MC.player.getYRot();
            pitch = MC.player.getXRot();
            culling = MC.smartCull;
            MC.smartCull = false;
            crouching = MC.player.input.keyPresses.shift();
            walking = MC.player.input.keyPresses.forward();
            mining = MC.options.keyAttack.isDown() && keepMining.on();
            shiftStillHeld = physicallyDown(MC.options.keyShift);
        }

        @Override
        protected void onDisable() {
            MC.smartCull = culling;
            if (mining) MC.options.keyAttack.setDown(false);
            mining = false;
        }

        public boolean bodyCrouches() {
            return alwaysCrouch.on() || (crouching && keepCrouch.on());
        }

        public boolean bodyWalks() {
            return walking && keepWalking.on();
        }

        @Override
        protected void onTick() {
            last = position;
            Vec3 step = move(yaw, speed.value);
            // The shift press that made you crouch shouldn't also sink the camera. Let go once to use it again.
            if (!physicallyDown(MC.options.keyShift)) shiftStillHeld = false;
            if (shiftStillHeld) step = new Vec3(step.x, Math.max(0, step.y), step.z);
            position = position.add(step);
            // Your body still looks where it did, so this mines the block in front of it.
            if (mining && !inMenu()) MC.options.keyAttack.setDown(true);
        }

        public Vec3 position(float partialTicks) {
            return last.add(position.subtract(last).scale(partialTicks));
        }

        public void turn(double dx, double dy) {
            yaw += (float) (dx * 0.15);
            pitch = Mth.clamp(pitch + (float) (dy * 0.15), -90, 90);
        }
    }

    public static final class Finder extends Module {
        private final Slider level = slider("Hidden below Y", 0, -48, 64, 16);
        private final Slider onlyHidden = toggle("Only below hidden Y", false);
        private final Slider alert = toggle("Alert sound", true);

        Finder() {
            super("Player Finder", ANTIFREECAM, "Tells you when a player loads in, and lists them on the left.");
        }

        @Override
        protected void onTick() {
            PlayerFinder.configure(true, level.asInt());
            PlayerFinder.tick(MC, onlyHidden.value > 0, alert.value > 0);
        }

        @Override
        protected void onDisable() {
            PlayerFinder.configure(false, level.asInt());
        }
    }

    static final class ChunkLoaded extends Module {
        private final Slider markers = toggle("Chunk markers", true);
        private final Slider borders = toggle("Chunk borders", true);
        private final Slider loaded = toggle("Show loaded", true);
        private final Slider notLoaded = toggle("Show not loaded", true);
        private final Slider unknown = toggle("Show can't tell", false);
        private final Slider range = slider("Range (chunks)", 5, 1, 12, 1);
        private final Slider height = slider("Height", 0, -20, 40, 1);
        private final Slider lock = toggle("Lock to one Y", false);
        private final Slider lockedY = slider("Locked Y", 64, -64, 320, 1);
        private final Slider size = slider("Marker size", 1, 0.5, 3, 0.1);

        ChunkLoaded() {
            super("Chunk Loaded", ANTIFREECAM, "Shows which chunks someone was in before you.");
        }

        boolean drawsMarkers() {
            return active() && (markers.on() || borders.on());
        }

        void draw(Boxes boxes) {
            // Goes by the camera, so it works in freecam too.
            Vec3 view = MC.gameRenderer.getMainCamera().position();
            int cx = Mth.floor(view.x) >> 4;
            int cz = Mth.floor(view.z) >> 4;
            int far = range.asInt();
            double y = lock.on() ? lockedY.value : view.y - 1.6 + height.value;
            for (int pass = 0; pass < 2; pass++) {
                for (int x = cx - far; x <= cx + far; x++) {
                    for (int z = cz - far; z <= cz + far; z++) {
                        if (!MC.level.hasChunk(x, z)) continue;
                        ChunkAge.Age age = ChunkAge.smooth(MC.level, x, z);
                        boolean show = switch (age) {
                            case BEFORE -> loaded.on();
                            case FIRST -> notLoaded.on();
                            case UNKNOWN -> unknown.on();
                        };
                        if (!show) continue;
                        int rgb = switch (age) {
                            case BEFORE -> 0x35D07F;
                            case FIRST -> 0xF05A5A;
                            case UNKNOWN -> 0xE8B931;
                        };
                        // Borders first, then signs, so the lines don't cover the words.
                        if (pass == 0 && borders.on()) {
                            boxes.box(new AABB(x * 16 + 0.3, y, z * 16 + 0.3, x * 16 + 15.7, y + 0.02, z * 16 + 15.7),
                                    rgb, false);
                        } else if (pass == 1 && markers.on()) {
                            String text = switch (age) {
                                case BEFORE -> "LOADED";
                                case FIRST -> "NOT LOADED";
                                case UNKNOWN -> "?";
                            };
                            boxes.sign(new Vec3(x * 16 + 8, y + 1, z * 16 + 8), text, rgb, size.value);
                        }
                    }
                }
            }
        }
    }

    // --------------------------------------------------------------- the list

    static {
        add(new KillAura());
        add(new TriggerBot());
        add(new AimAssist());
    }

    public static final Reach REACH = add(new Reach());
    public static final HitBox HITBOX = add(new HitBox());

    static {
        add(new AutoCrystal());
        add(new AnchorMacro());
        add(new AutoTotem());
        add(new HoverTotem());
        add(new AutoDoubleHand());
        add(new AutoJumpReset());
    }

    public static final NoKnockback NO_KNOCKBACK = add(new NoKnockback());
    private static final MaceSwap MACE_SWAP = add(new MaceSwap());
    private static final Module SHIELD_BREAKER = add(new ShieldBreaker());

    static {
        add(new NoHitDelay());
        add(new Fly());
        add(new Speed());
        add(new NoFall());
        add(new Sprint());
        add(new AutoClicker());
        add(new FastPlace());
        add(new AutoEat());
        add(new AutoLog());
        add(new HoldKey("Auto Mine", "Holds left click for you.", MC.options.keyAttack));
        add(new HoldKey("Auto Walk", "Holds W for you.", MC.options.keyUp));
        add(new AutoTool());
        add(new AutoRespawn());
        add(new ThrowItem("Key Pearl", "Throws a pearl. Bind it to a key.", Items.ENDER_PEARL));
        add(new ThrowItem("Key Wind Charge", "Throws a wind charge. Bind it to a key.", Items.WIND_CHARGE));
    }

    static final AutoBuild AUTO_BUILD = add(new AutoBuild());

    private static final ColorEsp PLAYER_ESP = add(new ColorEsp("Player ESP", "Shows players through walls.", 160));
    private static final ColorEsp MOB_ESP = add(new ColorEsp("Mob ESP", "Shows mobs through walls.", 35));
    private static final ColorEsp ITEM_ESP = add(new ColorEsp("Item ESP", "Shows dropped items through walls.", 55));
    private static final StorageEsp STORAGE_ESP = add(new StorageEsp());
    private static final BlockEsp BLOCK_ESP = add(new BlockEsp());

    static {
        add(new Fullbright());
    }

    private static final HealthHearts HEALTH_HEARTS = add(new HealthHearts());
    static final Coords COORDS = add(new Coords());
    static final TargetHud TARGET_HUD = add(new TargetHud());
    public static final Freecam FREECAM = add(new Freecam());
    public static final Finder FINDER = add(new Finder());
    private static final Esp FOUND_BOXES =
            add(new Esp("Found Player Boxes", ANTIFREECAM, "Boxes everyone on the list. Needs Player Finder on."));
    static final ChunkLoaded CHUNK_LOADED = add(new ChunkLoaded());
    static final BaseFinder BASE_FINDER = add(new BaseFinder());
    static final AutoFirework AUTO_FIREWORK = add(new AutoFirework());

    // ------------------------------------------------------------------ hooks

    private static int swapBack = -1;

    static void tick() {
        if (MC.player == null || MC.level == null) return;
        if (swapBack >= 0) {
            select(swapBack);
            swapBack = -1;
        }
        AUTO_BUILD.tickPreview();
        for (Module m : ALL) {
            if (m.active()) m.onTick();
        }
    }

    /** Runs every frame. */
    public static void frame() {
        if (MC.player != null && MC.level != null) AUTO_FIREWORK.frame();
    }

    /** Turns everything back on that was on when you left. */
    static void resumeAll() {
        List<String> names = new ArrayList<>();
        for (Module m : ALL) {
            m.resume();
            if (m.isEnabled()) names.add(m.name);
        }
        if (!names.isEmpty()) say("Back on: " + String.join(", ", names));
    }

    static void allOff() {
        for (Module m : ALL) m.pause();
        swapBack = -1;
        PlayerFinder.clear();
        ChunkAge.clear();
    }

    /** Runs right before an attack goes out, so the swapped item is the one that hits. */
    public static void beforeAttack(Entity target) {
        if (!Guard.allowedHere() || !(target instanceof LivingEntity living)) return;
        int slot = -1;
        if (SHIELD_BREAKER.active() && living.isBlocking()) slot = hotbar(stack -> stack.is(ItemTags.AXES));
        else if (MACE_SWAP.wanted()) slot = hotbar(Items.MACE);
        if (slot < 0 || slot == selected()) return;
        if (swapBack < 0) swapBack = selected();
        select(slot);
    }

    static boolean anyBoxes() {
        return PLAYER_ESP.active() || MOB_ESP.active() || ITEM_ESP.active() || STORAGE_ESP.active()
                || FOUND_BOXES.active() || HEALTH_HEARTS.active()
                || BLOCK_ESP.active() || CHUNK_LOADED.drawsMarkers()
                || BASE_FINDER.active() || AUTO_BUILD.draws();
    }

    static void drawBoxes(Boxes boxes, float partialTicks) {
        for (Entity e : MC.level.entitiesForRendering()) {
            if (e == MC.player) continue;
            ColorEsp esp = e instanceof Player ? PLAYER_ESP : e instanceof ItemEntity ? ITEM_ESP
                    : e instanceof LivingEntity ? MOB_ESP : null;
            if (esp == null || !esp.active()) continue;
            Vec3 shift = e.getPosition(partialTicks).subtract(e.position());
            esp.draw(boxes, e.getBoundingBox().move(shift), esp.color.rgb());
        }
        if (STORAGE_ESP.active()) {
            int cx = MC.player.chunkPosition().x;
            int cz = MC.player.chunkPosition().z;
            int chunks = (int) Math.ceil(STORAGE_ESP.range.value / 16);
            for (int x = cx - chunks; x <= cx + chunks; x++) {
                for (int z = cz - chunks; z <= cz + chunks; z++) {
                    if (!MC.level.hasChunk(x, z)) continue;
                    for (BlockEntity be : MC.level.getChunk(x, z).getBlockEntities().values()) {
                        int color = STORAGE_ESP.colorOf(be);
                        if (color >= 0) STORAGE_ESP.draw(boxes, new AABB(be.getBlockPos()).deflate(0.05), color);
                    }
                }
            }
        }
        if (CHUNK_LOADED.drawsMarkers()) CHUNK_LOADED.draw(boxes);
        if (BASE_FINDER.active()) BASE_FINDER.drawAll(boxes);
        if (BLOCK_ESP.active()) BLOCK_ESP.drawAll(boxes);
        if (AUTO_BUILD.draws()) AUTO_BUILD.draw(boxes);
        if (FOUND_BOXES.active()) {
            for (PlayerFinder.Found f : PlayerFinder.results()) {
                AABB spot = new AABB(f.x(), f.y(), f.z(), f.x() + 1, f.y() + 2, f.z() + 1);
                FOUND_BOXES.draw(boxes, f.known() ? spot : spot.inflate(2), f.known() ? 0xFF5555 : 0xFFD040);
            }
        }
        // Last, so boxes don't cover the hearts.
        if (HEALTH_HEARTS.active()) {
            for (Entity e : MC.level.entitiesForRendering()) {
                if (e != MC.player && e instanceof LivingEntity living) HEALTH_HEARTS.draw(boxes, living, partialTicks);
            }
        }
    }
}
