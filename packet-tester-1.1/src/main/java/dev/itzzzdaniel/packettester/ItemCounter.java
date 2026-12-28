package dev.itzzzdaniel.packettester;

import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/** Counts every item in the open GUI plus the inventory, before and after a test. */
public final class ItemCounter {
    private static Map<String, Integer> before;
    private static String beforeTitle = "";
    private static boolean relogged;

    private ItemCounter() {}

    public static void onJoin() {
        relogged = true;
    }

    public static void start(Minecraft mc, AbstractContainerMenu menu, String title) {
        before = count(menu);
        beforeTitle = title;
        relogged = false;
        TestLog.write("COUNT START in \"" + title + "\": " + before);
        PacketTester.say(mc, "Counted. Do the test, relog, open this same GUI and click Check count.");
    }

    public static void check(Minecraft mc, AbstractContainerMenu menu, String title) {
        if (before == null) {
            PacketTester.say(mc, "Click Start count before the test first.");
            return;
        }
        if (!title.equals(beforeTitle)) {
            PacketTester.say(mc, "Open the same GUI you counted in: " + beforeTitle);
            return;
        }
        Map<String, Integer> after = count(menu);
        TreeSet<String> names = new TreeSet<>(before.keySet());
        names.addAll(after.keySet());
        StringBuilder changes = new StringBuilder();
        for (String name : names) {
            int change = after.getOrDefault(name, 0) - before.getOrDefault(name, 0);
            if (change == 0) continue;
            if (changes.length() > 0) changes.append(", ");
            changes.append(change > 0 ? "+" : "").append(change).append(' ').append(name);
        }
        String result = changes.length() == 0 ? "Same items as before." : "Changed: " + changes;
        if (!relogged) result += " (Not confirmed. Relog and check again.)";
        TestLog.write("COUNT CHECK in \"" + title + "\": " + result);
        PacketTester.say(mc, result);
    }

    private static Map<String, Integer> count(AbstractContainerMenu menu) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Slot slot : menu.slots) add(counts, slot.getItem());
        add(counts, menu.getCarried());
        return counts;
    }

    private static void add(Map<String, Integer> counts, ItemStack stack) {
        if (stack.isEmpty()) return;
        String name = stack.getHoverName().getString()
                + " (" + BuiltInRegistries.ITEM.getKey(stack.getItem()) + ")";
        counts.merge(name, stack.getCount(), Integer::sum);
    }
}
