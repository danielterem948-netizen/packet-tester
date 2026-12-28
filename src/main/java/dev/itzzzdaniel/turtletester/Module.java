package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.List;

/** One thing you can switch on in the menu. */
public class Module {
    public enum Category { COMBAT, MOVEMENT, MISC, RENDER, ANTIFREECAM }

    /** What the anticheat did when you tried it. You set this yourself in the menu. */
    public enum Result { UNTESTED, CAUGHT, MISSED }

    public static final class Slider {
        public final String name;
        public final double min, max, step;
        public double value;

        Slider(String name, double value, double min, double max, double step) {
            this.name = name;
            this.value = value;
            this.min = min;
            this.max = max;
            this.step = step;
        }

        public void set(double raw) {
            double stepped = min + Math.round((raw - min) / step) * step;
            value = Math.max(min, Math.min(max, stepped));
        }

        public int asInt() {
            return (int) Math.round(value);
        }

        public String text() {
            return step >= 1 ? String.valueOf(asInt()) : String.format(java.util.Locale.ROOT, "%.2f", value);
        }
    }

    public final String name;
    public final Category category;
    public final String help;
    public final List<Slider> sliders = new ArrayList<>();
    public Result result = Result.UNTESTED;
    public int key = -1;
    private boolean enabled;

    public Module(String name, Category category, String help) {
        this.name = name;
        this.category = category;
        this.help = help;
    }

    protected Slider slider(String name, double value, double min, double max, double step) {
        Slider s = new Slider(name, value, min, max, step);
        sliders.add(s);
        return s;
    }

    public final boolean isEnabled() {
        return enabled;
    }

    /** On, and on a server where that's allowed. */
    public final boolean active() {
        return enabled && Guard.allowedHere();
    }

    public final void setEnabled(boolean on) {
        if (on == enabled || (on && !Guard.allowedHere())) return;
        enabled = on;
        Store.log(this, on);
        if (on) onEnable();
        else onDisable();
    }

    protected void onEnable() {}

    /** Can run while leaving a server, so the player may already be gone. */
    protected void onDisable() {}

    /** Called 20 times a second while active. */
    protected void onTick() {}
}
