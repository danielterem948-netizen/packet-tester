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
    private static void face(Vec3 point, double share) {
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

    // ----------------------------------------------------------------- combat

    static final class KillAura extends Module {
        private final Slider range = slider("Range", 3, 2.5, 6, 0.1);
        private final Slider charge = slider("Attack charge %", 100, 0, 100, 5);
        private final Slider turn = slider("Turn speed %", 100, 0, 100, 5);
        private final Slider mobs = slider("Hit mobs too", 0, 0, 1, 1);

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

        TriggerBot() {
            super("Trigger Bot", COMBAT, "Hits when your crosshair is on a player.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || !(MC.hitResult instanceof EntityHitResult hit)) return;
            if (!(hit.getEntity() instanceof Player)) return;
            if (MC.player.getAttackStrengthScale(0) * 100 >= charge.value) hit(hit.getEntity());
        }
    }

    static final class AimAssist extends Module {
        private final Slider range = slider("Range", 5, 3, 10, 0.5);
        private final Slider strength = slider("Strength %", 15, 1, 100, 1);

        AimAssist() {
            super("Aim Assist", COMBAT, "Pulls your aim toward the closest player.");
        }

        @Override
        protected void onTick() {
            if (inMenu()) return;
            Entity target = nearest(range.value, false);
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
        private final Slider turn = slider("Look at crystal", 1, 0, 1, 1);
        private int wait;

        AutoCrystal() {
            super("Auto Crystal", COMBAT, "Places and pops crystals next to players.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || wait-- > 0) return;
            for (Entity e : MC.level.entitiesForRendering()) {
                if (!(e instanceof EndCrystal) || distance(e) > range.value) continue;
                if (turn.value > 0) face(e.getBoundingBox().getCenter(), 1);
                hit(e);
                wait = delay.asInt();
                return;
            }
            Entity target = nearest(range.value + 2, false);
            int slot = hotbar(Items.END_CRYSTAL);
            if (target == null || slot < 0) return;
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
        HoverTotem() {
            super("Hover Totem", COMBAT, "Moves a totem to your offhand when you hover it.");
        }

        @Override
        protected void onTick() {
            if (!(MC.screen instanceof InventoryScreen screen) || screen.hoveredSlot == null) return;
            if (MC.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return;
            if (!screen.hoveredSlot.getItem().is(Items.TOTEM_OF_UNDYING)) return;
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
        AutoJumpReset() {
            super("Auto Jump Reset", COMBAT, "Jumps right when you get hit to take less knockback.");
        }

        @Override
        protected void onTick() {
            if (MC.player.hurtTime == 9 && MC.player.onGround()) MC.player.jumpFromGround();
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
        NoFall() {
            super("No Fall", MOVEMENT, "Tells the server you're on the ground.");
        }

        @Override
        protected void onTick() {
            if (MC.player.fallDistance <= 2 || MC.player.isFallFlying()) return;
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
            if (MC.getConnection() != null) {
                MC.getConnection().getConnection().disconnect(Component.literal("Auto Log: you were low on health"));
            }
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
        AutoTool() {
            super("Auto Tool", MISC, "Picks the fastest tool for the block.");
        }

        @Override
        protected void onTick() {
            if (inMenu() || !MC.options.keyAttack.isDown()) return;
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
        AutoRespawn() {
            super("Auto Respawn", MISC, "Skips the death screen.");
        }

        @Override
        protected void onTick() {
            if (!(MC.screen instanceof DeathScreen)) return;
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

    static final class Esp extends Module {
        Esp(String name, String help) {
            super(name, RENDER, help);
        }
    }

    static final class Fullbright extends Module {
        private Double before;

        Fullbright() {
            super("Fullbright", RENDER, "See in the dark.");
        }

        @Override
        protected void onTick() {
            if (before == null) before = MC.options.gamma().get();
            ((OptionInstanceAccessor) (Object) MC.options.gamma()).turtletester$setRaw(16.0);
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
        public float yaw, pitch;
        private Vec3 position = Vec3.ZERO;
        private Vec3 last = Vec3.ZERO;
        private boolean culling = true;

        Freecam() {
            super("Freecam", ANTIFREECAM, "Fly the camera underground to see what's hidden.");
        }

        @Override
        protected void onEnable() {
            position = MC.player.getEyePosition();
            last = position;
            yaw = MC.player.getYRot();
            pitch = MC.player.getXRot();
            culling = MC.smartCull;
            MC.smartCull = false;
        }

        @Override
        protected void onDisable() {
            MC.smartCull = culling;
        }

        @Override
        protected void onTick() {
            last = position;
            position = position.add(move(yaw, speed.value));
        }

        public Vec3 position(float partialTicks) {
            return last.add(position.subtract(last).scale(partialTicks));
        }

        public void turn(double dx, double dy) {
            yaw += (float) (dx * 0.15);
            pitch = Mth.clamp(pitch + (float) (dy * 0.15), -90, 90);
        }
    }

    public static final class ChunkChecker extends Module {
        private final Slider level = slider("Hidden below Y", 0, -48, 64, 16);

        ChunkChecker() {
            super("Chunk Checker", ANTIFREECAM, "Shows what the server gives away about each chunk.");
        }

        @Override
        protected void onTick() {
            ChunkWatch.configure(true, level.asInt());
            ChunkWatch.tick(MC);
        }

        @Override
        protected void onDisable() {
            ChunkWatch.configure(false, level.asInt());
        }
    }

    static final class ChunkBoxes extends Module {
        ChunkBoxes() {
            super("Leaking Chunk Boxes", ANTIFREECAM, "Boxes chunks that leak. Needs Chunk Checker on.");
        }
    }

    static final class HiddenPlayers extends Module {
        HiddenPlayers() {
            super("Hidden Player Check", ANTIFREECAM, "Boxes players below the hidden Y that the server still sent.");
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
    private static final Module MACE_SWAP = add(new MaceSwap());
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

    private static final Module PLAYER_ESP = add(new Esp("Player ESP", "Boxes players through walls."));
    private static final Module MOB_ESP = add(new Esp("Mob ESP", "Boxes mobs through walls."));
    private static final Module ITEM_ESP = add(new Esp("Item ESP", "Boxes dropped items through walls."));
    private static final Module STORAGE_ESP =
            add(new Esp("Storage ESP", "Boxes chests, shulkers, barrels, hoppers and spawners."));

    static {
        add(new Fullbright());
    }

    public static final Module TARGET_HUD = add(new Esp("Target HUD", "Shows the health of who you're looking at."));
    public static final Freecam FREECAM = add(new Freecam());
    public static final ChunkChecker CHUNK_CHECKER = add(new ChunkChecker());
    private static final Module CHUNK_BOXES = add(new ChunkBoxes());
    private static final Module HIDDEN_PLAYERS = add(new HiddenPlayers());

    // ------------------------------------------------------------------ hooks

    private static int swapBack = -1;

    static void tick() {
        if (MC.player == null || MC.level == null) return;
        if (swapBack >= 0) {
            select(swapBack);
            swapBack = -1;
        }
        for (Module m : ALL) {
            if (m.active()) m.onTick();
        }
    }

    static void allOff() {
        for (Module m : ALL) m.setEnabled(false);
        swapBack = -1;
        ChunkWatch.clear();
    }

    /** Runs right before an attack goes out, so the swapped item is the one that hits. */
    public static void beforeAttack(Entity target) {
        if (!Guard.allowedHere() || !(target instanceof LivingEntity living)) return;
        int slot = -1;
        if (SHIELD_BREAKER.active() && living.isBlocking()) slot = hotbar(stack -> stack.is(ItemTags.AXES));
        else if (MACE_SWAP.active()) slot = hotbar(Items.MACE);
        if (slot < 0 || slot == selected()) return;
        if (swapBack < 0) swapBack = selected();
        select(slot);
    }

    static boolean anyBoxes() {
        return PLAYER_ESP.active() || MOB_ESP.active() || ITEM_ESP.active() || STORAGE_ESP.active()
                || CHUNK_BOXES.active() || HIDDEN_PLAYERS.active();
    }

    static void drawBoxes(Boxes boxes, float partialTicks) {
        for (Entity e : MC.level.entitiesForRendering()) {
            if (e == MC.player) continue;
            int color = -1;
            if (e instanceof Player) {
                if (HIDDEN_PLAYERS.active() && e.getY() < ChunkWatch.hiddenY()) color = 0xFF5555;
                else if (PLAYER_ESP.active()) color = 0x35D0A0;
            } else if (e instanceof ItemEntity) {
                if (ITEM_ESP.active()) color = 0xFFFFFF;
            } else if (e instanceof LivingEntity && MOB_ESP.active()) {
                color = 0xFFB040;
            }
            if (color < 0) continue;
            Vec3 shift = e.getPosition(partialTicks).subtract(e.position());
            boxes.box(e.getBoundingBox().move(shift), color);
        }
        if (STORAGE_ESP.active()) {
            int cx = MC.player.chunkPosition().x;
            int cz = MC.player.chunkPosition().z;
            for (int x = cx - 8; x <= cx + 8; x++) {
                for (int z = cz - 8; z <= cz + 8; z++) {
                    if (!MC.level.hasChunk(x, z)) continue;
                    for (BlockEntity be : MC.level.getChunk(x, z).getBlockEntities().values()) {
                        int color = storageColor(be);
                        if (color >= 0) boxes.box(new AABB(be.getBlockPos()).deflate(0.05), color);
                    }
                }
            }
        }
        if (CHUNK_BOXES.active()) {
            int top = ChunkWatch.hiddenY();
            for (ChunkWatch.Info i : ChunkWatch.worst(40)) {
                boxes.box(new AABB(i.x * 16, MC.level.getMinY(), i.z * 16, i.x * 16 + 16, top, i.z * 16 + 16),
                        i.players > 0 ? 0xFF5555 : 0xFFD040);
            }
        }
    }

    private static int storageColor(BlockEntity be) {
        if (be instanceof ShulkerBoxBlockEntity) return 0xD060FF;
        if (be instanceof EnderChestBlockEntity) return 0x9050FF;
        if (be instanceof SpawnerBlockEntity) return 0xFF5555;
        if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity) return 0xFFA030;
        if (be instanceof HopperBlockEntity) return 0xA0A0A0;
        return -1;
    }
}
