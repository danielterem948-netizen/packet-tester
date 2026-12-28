package dev.itzzzdaniel.turtletester;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Keeps you boosted while you fly with an elytra, and can steer along chunks someone already loaded. */
public final class AutoFirework extends Module {
    private static final int OFFHAND = 40;
    private static final int DECIDE_EVERY = 10;
    /** How many chunks to each side of your path count as already checked. */
    private static final int SEEN_WIDTH = 2;

    private final Slider wait = slider("Wait longer (ticks)", 0, 0, 40, 1);
    private final Slider refill = toggle("Refill from inventory", true);
    private final Slider refillSlot = slider("Refill slot", 9, 1, 9, 1);
    private final Slider noStars = toggle("Skip exploding ones", true);
    private final Slider follow = toggle("Follow loaded chunks", false);
    private final Slider height = slider("Fly at Y", 180, 80, 310, 5);
    private final Slider turnSpeed = slider("Turn speed", 4, 1, 15, 1);
    private final Slider lowElytra = slider("Elytra is low at", 30, 5, 200, 5);
    private final Slider leaveWhenOut = toggle("Leave when it runs out", true);

    private int sinceUse;
    private int longestBoost;
    private boolean sawRocket;
    private int endedFor;
    private int swapBack = -1;
    private boolean out;
    private int sinceWarning;

    private final Set<Long> visited = new HashSet<>();
    private Object visitedIn;
    private float heading;
    private boolean steering;
    private int sinceDecision;

    AutoFirework() {
        super("Auto Firework", Category.MISC, "Uses the next rocket right when the last boost ends.");
    }

    public boolean follows() {
        return active() && follow.on();
    }

    @Override
    protected void onEnable() {
        visited.clear();
        reset();
    }

    @Override
    protected void onDisable() {
        Minecraft mc = Minecraft.getInstance();
        if (swapBack >= 0 && mc.player != null) mc.player.getInventory().setSelectedSlot(swapBack);
        swapBack = -1;
    }

    private void reset() {
        sinceUse = 0;
        longestBoost = 0;
        sawRocket = false;
        endedFor = 0;
        steering = false;
        out = false;
        sinceWarning = 1000;
    }

    @Override
    protected void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (swapBack >= 0) {
            mc.player.getInventory().setSelectedSlot(swapBack);
            swapBack = -1;
        }
        if (!mc.player.isFallFlying()) {
            reset();
            return;
        }
        sinceWarning++;
        if (elytraLow(mc)) {
            trouble("Your elytra is almost broken");
            if (!active()) return;
        }
        if (follow.on()) steer(mc);

        sinceUse++;
        if (!boostEnded(mc)) {
            endedFor = 0;
            return;
        }
        if (endedFor++ < wait.asInt()) return;
        // Going faster than chunks can load just gets you pulled back.
        if (follow.on() && !loadedAhead(mc)) return;
        fire(mc);
    }

    // ---------------------------------------------------------------- rockets

    /**
     * A rocket lasts 10 ticks for each level of flight duration, plus 10, plus a random 0 to 11. The random part is
     * picked by the server, so this watches the real rocket and only uses the timer if it never shows up.
     */
    private boolean boostEnded(Minecraft mc) {
        if (longestBoost == 0) return true;
        boolean near = false;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof FireworkRocketEntity && e.distanceToSqr(mc.player) < 36) {
                near = true;
                break;
            }
        }
        if (near) sawRocket = true;
        if (sinceUse > longestBoost + 10) return true;
        return sawRocket ? !near : sinceUse >= longestBoost;
    }

    private boolean usable(ItemStack stack) {
        if (!stack.is(Items.FIREWORK_ROCKET)) return false;
        Fireworks info = stack.get(DataComponents.FIREWORKS);
        return !noStars.on() || info == null || info.explosions().isEmpty();
    }

    private static int longest(ItemStack stack) {
        Fireworks info = stack.get(DataComponents.FIREWORKS);
        int duration = info == null ? 1 : info.flightDuration();
        return 10 * (duration + 1) + 11;
    }

    private void fire(Minecraft mc) {
        ItemStack offhand = mc.player.getOffhandItem();
        if (usable(offhand)) {
            use(mc, InteractionHand.OFF_HAND, offhand);
            return;
        }
        var inventory = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!usable(stack)) continue;
            int before = inventory.getSelectedSlot();
            if (before != i) {
                inventory.setSelectedSlot(i);
                swapBack = before;
            }
            use(mc, InteractionHand.MAIN_HAND, stack);
            return;
        }
        if (refill.on() && refill(mc)) return;
        out = true;
        trouble("You're out of fireworks");
    }

    private void use(Minecraft mc, InteractionHand hand, ItemStack stack) {
        longestBoost = longest(stack);
        sinceUse = 0;
        endedFor = 0;
        sawRocket = false;
        out = false;
        mc.gameMode.useItem(mc.player, hand);
        mc.player.swing(hand);
    }

    /** Moves a stack from the inventory to the hotbar. The next tick uses it. */
    private boolean refill(Minecraft mc) {
        var inventory = mc.player.getInventory();
        int best = -1;
        for (int i = 9; i < 36; i++) {
            if (usable(inventory.getItem(i)) && (best < 0
                    || inventory.getItem(i).getCount() > inventory.getItem(best).getCount())) best = i;
        }
        if (best < 0) return false;
        // Has some, but a chest or something is open. Try again once it's closed.
        if (mc.player.containerMenu.containerId != 0) return true;
        int target = refillSlot.asInt() - 1;
        for (int i = 0; i < 9; i++) {
            if (inventory.getItem(i).isEmpty()) {
                target = i;
                break;
            }
        }
        mc.gameMode.handleInventoryMouseClick(0, best, target, ClickType.SWAP, mc.player);
        return true;
    }

    // ----------------------------------------------------------------- safety

    private boolean elytraLow(Minecraft mc) {
        ItemStack elytra = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        return elytra.isDamageableItem() && elytra.getMaxDamage() - elytra.getDamageValue() <= lowElytra.value;
    }

    private void trouble(String what) {
        if (follow.on() && leaveWhenOut.on()) {
            // Without this it would leave again the moment you log back in and turn it on.
            follow.set(0);
            Store.save();
            Modules.leave("Auto Firework: " + what.toLowerCase(java.util.Locale.ROOT) + ". You're still in the air!");
            return;
        }
        if (sinceWarning < 100) return;
        sinceWarning = 0;
        Modules.say(what);
    }

    // --------------------------------------------------------------- steering

    private static long id(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    private boolean loadedAhead(Minecraft mc) {
        Vec3 way = Vec3.directionFromRotation(0, mc.player.getYRot());
        for (int d = 16; d <= 48; d += 16) {
            if (!mc.level.hasChunk(Mth.floor(mc.player.getX() + way.x * d) >> 4,
                    Mth.floor(mc.player.getZ() + way.z * d) >> 4)) return false;
        }
        return true;
    }

    private void steer(Minecraft mc) {
        if (visitedIn != mc.level.dimension()) {
            visited.clear();
            visitedIn = mc.level.dimension();
        }
        if (!steering) {
            steering = true;
            heading = mc.player.getYRot();
            sinceDecision = DECIDE_EVERY;
        }
        int cx = mc.player.chunkPosition().x;
        int cz = mc.player.chunkPosition().z;
        if (++sinceDecision >= DECIDE_EVERY) {
            sinceDecision = 0;
            heading = decide(mc, cx, cz);
        }
        // After deciding, so the chunks around you don't count against going forward.
        for (int x = -SEEN_WIDTH; x <= SEEN_WIDTH; x++) {
            for (int z = -SEEN_WIDTH; z <= SEEN_WIDTH; z++) visited.add(id(cx + x, cz + z));
        }

        float turn = Mth.wrapDegrees(heading - mc.player.getYRot());
        float most = (float) turnSpeed.value;
        mc.player.setYRot(mc.player.getYRot() + Mth.clamp(turn, -most, most));

        float pitch;
        if (out) {
            // No rockets left, so glide down gently instead of climbing and stalling.
            pitch = 5;
        } else {
            pitch = Mth.clamp((float) ((mc.player.getY() - height.value) * 0.6), -35, 12);
            if (wallAhead(mc)) pitch = -50;
        }
        mc.player.setXRot(mc.player.getXRot() + Mth.clamp(pitch - mc.player.getXRot(), -4, 4));
    }

    private static boolean wallAhead(Minecraft mc) {
        Vec3 eye = mc.player.getEyePosition();
        for (float down : new float[] {0, 12}) {
            Vec3 end = eye.add(Vec3.directionFromRotation(down, mc.player.getYRot()).scale(64));
            HitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY,
                    mc.player));
            if (hit.getType() == HitResult.Type.BLOCK) return true;
        }
        return false;
    }

    /** Looks in every direction and picks the one with the most loaded chunks you haven't been to. */
    private float decide(Minecraft mc, int cx, int cz) {
        int far = Math.max(4, Math.min(12, mc.options.getEffectiveRenderDistance() - 1));
        double x = mc.player.getX();
        double z = mc.player.getZ();
        float best = heading;
        double bestScore = Double.NEGATIVE_INFINITY;
        int bestTrail = 0;
        for (int step = 0; step < 36; step++) {
            float yaw = heading + step * 10;
            Vec3 way = Vec3.directionFromRotation(0, yaw);
            double score = 0;
            int trail = 0;
            for (int d = 1; d <= far; d++) {
                int tx = Mth.floor(x + way.x * 16 * d) >> 4;
                int tz = Mth.floor(z + way.z * 16 * d) >> 4;
                // Close chunks matter more, since they're where you'd be next.
                double weight = 1 - d / (far * 2.0);
                boolean mine = visited.contains(id(tx, tz));
                if (mine && Math.max(Math.abs(tx - cx), Math.abs(tz - cz)) > SEEN_WIDTH) {
                    score -= weight;
                    continue;
                }
                ChunkAge.Age age = ChunkAge.lookup(mc.level, tx, tz);
                if (age == ChunkAge.Age.BEFORE) {
                    score += weight;
                    if (!mine) trail++;
                } else if (age == ChunkAge.Age.FIRST) {
                    score -= weight * 0.6;
                }
            }
            // Going straight is better than zigzagging when two ways are about the same.
            score -= Math.abs(Mth.wrapDegrees(yaw - heading)) / 180 * 2;
            if (score > bestScore) {
                bestScore = score;
                best = yaw;
                bestTrail = trail;
            }
        }
        if (bestTrail > 0) return best;
        // Dead end. Head back to the closest loaded chunk that hasn't been checked, or just keep going.
        long next = ChunkAge.closestLoaded(mc.level, cx, cz, visited);
        if (next == ChunkAge.NOWHERE) return heading;
        double dx = ((int) (next >> 32)) * 16 + 8 - x;
        double dz = ((int) next) * 16 + 8 - z;
        return (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
    }
}
