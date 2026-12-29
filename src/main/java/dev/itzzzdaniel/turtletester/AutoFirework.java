package dev.itzzzdaniel.turtletester;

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
    private static final int DECIDE_EVERY = 5;
    private static final int LONGEST_WAIT = 40;

    private final Slider wait = slider("Wait longer (ticks)", 0, 0, 40, 1);
    private final Slider refill = toggle("Refill from inventory", true);
    private final Slider refillSlot = slider("Refill slot", 9, 1, 9, 1);
    private final Slider noStars = toggle("Skip exploding ones", true);
    private final Slider follow = toggle("Follow loaded chunks", false);
    private final Slider checkBases = toggle("Fly to maybe bases", true);
    private final Slider height = slider("Fly at Y", 180, 80, 310, 5);
    private final Slider turnSpeed = slider("Fastest turn (deg/s)", 90, 30, 180, 10);
    private final Slider lowElytra = slider("Elytra is low at", 30, 5, 200, 5);
    private final Slider leaveWhenOut = toggle("Leave when it runs out", true);

    private int sinceUse;
    private int longestBoost;
    private boolean sawRocket;
    private int endedFor;
    private int swapBack = -1;
    private boolean out;
    private int sinceWarning;

    private final Pilot pilot = new Pilot();
    /** The server and dimension the path belongs to. */
    private String place;
    private int sinceSave;
    private int chasing;
    private boolean toldEnd;
    private float heading;
    private float pitch;
    private double yawSpeed, pitchSpeed;
    private long lastFrame;
    private boolean steering;
    private int sinceDecision;
    /** Ticks without a rocket because the chunks ahead aren't here yet. */
    private int waiting;

    AutoFirework() {
        super("Auto Firework", Category.MISC, "Uses the next rocket right when the last boost ends.");
    }

    void stopFollowing() {
        follow.set(0);
    }

    public boolean follows() {
        return active() && follow.on();
    }

    @Override
    protected void onEnable() {
        reset();
    }

    @Override
    protected void onDisable() {
        Minecraft mc = Minecraft.getInstance();
        if (swapBack >= 0 && mc.player != null) mc.player.getInventory().setSelectedSlot(swapBack);
        swapBack = -1;
        steering = false;
        savePath();
    }

    private void reset() {
        sinceUse = 0;
        longestBoost = 0;
        sawRocket = false;
        endedFor = 0;
        steering = false;
        out = false;
        waiting = 0;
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
        if (follow.on() && !loadedAhead(mc) && ++waiting < LONGEST_WAIT) return;
        waiting = 0;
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

    private boolean loadedAhead(Minecraft mc) {
        Vec3 way = Vec3.directionFromRotation(0, mc.player.getYRot());
        for (int d = 16; d <= 32; d += 16) {
            if (!ChunkAge.sent(mc.level, Mth.floor(mc.player.getX() + way.x * d) >> 4,
                    Mth.floor(mc.player.getZ() + way.z * d) >> 4)) return false;
        }
        return true;
    }

    private static int view(Minecraft mc) {
        return Math.max(4, Math.min(10, mc.options.getEffectiveRenderDistance() - 1));
    }

    private void steer(Minecraft mc) {
        int view = view(mc);
        String here = Guard.place();
        if (!here.equals(place)) {
            savePath();
            place = here;
            pilot.restore(Store.loadPath(place), view);
        }
        if (!steering) {
            steering = true;
            heading = mc.player.getYRot();
            sinceDecision = DECIDE_EVERY;
            yawSpeed = 0;
            pitchSpeed = 0;
        }
        pilot.fly(mc.player.chunkPosition().x, mc.player.chunkPosition().z, view);
        BaseFinder.Base maybe = checkBases.on() && Modules.BASE_FINDER.active()
                ? Modules.BASE_FINDER.toCheck(mc.player.getX(), mc.player.getZ()) : null;
        if (maybe != null) {
            // Base Finder decides once we're over it, and then this goes back to the trail.
            heading = (float) (Math.toDegrees(Math.atan2(maybe.z() - mc.player.getZ(), maybe.x() - mc.player.getX())) - 90);
            sinceDecision = 0;
            if (++chasing > 600) {
                Modules.BASE_FINDER.skip(maybe);
                chasing = 0;
            }
        } else if (++sinceDecision >= DECIDE_EVERY) {
            chasing = 0;
            sinceDecision = 0;
            heading = pilot.decide((x, z) -> ChunkAge.lookup(mc.level, x, z), mc.player.getX(), mc.player.getZ(),
                    heading, view);
            if (pilot.ended() && !toldEnd) Modules.say("No more loaded chunks around here, flying straight");
            toldEnd = pilot.ended();
        }
        if (++sinceSave >= 1200) savePath();

        if (out || waiting > 0) {
            // No rocket right now, so glide down gently instead of climbing and stalling.
            pitch = 5;
        } else {
            pitch = Mth.clamp((float) ((mc.player.getY() - height.value) * 0.6), -35, 12);
        }
        if (!out && wallAhead(mc)) pitch = -50;
    }

    /** Runs every frame, so the view turns as smoothly as it does with a mouse. */
    void frame() {
        long now = System.nanoTime();
        double seconds = Math.min(0.05, (now - lastFrame) / 1.0E9);
        lastFrame = now;
        Minecraft mc = Minecraft.getInstance();
        if (!steering || !follows() || mc.isPaused() || !mc.player.isFallFlying()) return;
        // Speeds up, then slows down as it gets close, instead of turning at one speed and stopping dead.
        double yawLeft = Mth.wrapDegrees(heading - mc.player.getYRot());
        double pitchLeft = pitch - mc.player.getXRot();
        double most = turnSpeed.value;
        yawSpeed = ease(yawSpeed, yawLeft, 3, most, seconds);
        pitchSpeed = ease(pitchSpeed, pitchLeft, 3, most, seconds);
        // The game turns mouse movement into degrees by multiplying by 0.15.
        mc.player.turn(yawSpeed * seconds / 0.15, pitchSpeed * seconds / 0.15);
    }

    private static double ease(double speed, double left, double quickness, double most, double seconds) {
        speed += (quickness * quickness * left - 2 * quickness * speed) * seconds;
        return Math.max(-most, Math.min(most, speed));
    }

    // -------------------------------------------------------- where you've been

    private void savePath() {
        sinceSave = 0;
        if (place != null) Store.savePath(place, pilot.flown());
    }

    @Override
    public String buttonText() {
        return pilot.flown().isEmpty() ? null : "Forget my path";
    }

    @Override
    public void pressButton() {
        pilot.clear();
        savePath();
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
}
