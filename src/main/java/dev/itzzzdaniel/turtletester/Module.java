package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.List;

/** One thing you can switch on in the menu. */
public class Module {
    public enum Category { COMBAT, MOVEMENT, MISC, RENDER, ANTIFREECAM }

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

        /** An on/off switch instead of a slider. */
        public boolean isSwitch() {
            return min == 0 && max == 1 && step == 1;
        }

        public boolean on() {
            return value > 0;
        }

        public boolean isColor() {
            return name.equals("Color");
        }

        /** Turns a color slider (0 to 360 around the rainbow) into RGB. */
        public int rgb() {
            return rainbow(value);
        }

        static int rainbow(double hue) {
            double h = hue / 60;
            int rgb = 0;
            for (int offset : new int[] {5, 3, 1}) {
                double k = (offset + h) % 6;
                double channel = 1 - 0.8 * Math.max(0, Math.min(1, Math.min(k, 4 - k)));
                rgb = rgb << 8 | (int) Math.round(channel * 255);
            }
            return rgb;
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

    protected Slider toggle(String name, boolean on) {
        return slider(name, on ? 1 : 0, 0, 1, 1);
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

    /** Anything to save besides the sliders. Null means nothing. */
    public String save() {
        return null;
    }

    public void load(String saved) {}

    /** A button in the settings that opens something. Null means no button. */
    public String buttonText() {
        return null;
    }

    public void pressButton() {}

    protected void onEnable() {}

    /** Can run while leaving a server, so the player may already be gone. */
    protected void onDisable() {}

    /** Called 20 times a second while active. */
    protected void onTick() {}
}
