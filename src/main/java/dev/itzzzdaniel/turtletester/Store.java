package dev.itzzzdaniel.turtletester;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** Saves settings and the test log in .minecraft/config/turtletester. */
public final class Store {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Store() {}

    private static Path dir() throws IOException {
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("turtletester");
        Files.createDirectories(dir);
        return dir;
    }

    public static void load() {
        Properties p = new Properties();
        try {
            Path file = dir().resolve("settings.properties");
            if (!Files.exists(file)) return;
            try (Reader in = Files.newBufferedReader(file)) {
                p.load(in);
            }
        } catch (IOException | IllegalArgumentException e) {
            return;
        }
        // Modules that were on come back once you join somewhere it's allowed.
        for (Module m : Modules.ALL) {
            try {
                m.key = Integer.parseInt(p.getProperty(m.name + ".key", "-1"));
                m.setRemembered(Boolean.parseBoolean(p.getProperty(m.name + ".on", "false")));
                String extra = p.getProperty(m.name + ".extra");
                if (extra != null) m.load(extra);
                for (Module.Slider s : m.sliders) {
                    s.set(Double.parseDouble(p.getProperty(m.name + "." + s.name, String.valueOf(s.value))));
                }
            } catch (IllegalArgumentException ignored) {
                // A broken line just keeps the default.
            }
        }
    }

    public static void save() {
        Properties p = new Properties();
        for (Module m : Modules.ALL) {
            p.setProperty(m.name + ".key", String.valueOf(m.key));
            p.setProperty(m.name + ".on", String.valueOf(m.isRemembered()));
            if (m.save() != null) p.setProperty(m.name + ".extra", m.save());
            for (Module.Slider s : m.sliders) p.setProperty(m.name + "." + s.name, String.valueOf(s.value));
        }
        try (Writer out = Files.newBufferedWriter(dir().resolve("settings.properties"))) {
            p.store(out, "Turtle Tester");
        } catch (IOException ignored) {
            // Not worth crashing the game over.
        }
    }

    private static Path pathFile(String place) throws IOException {
        return dir().resolve("flown-" + Integer.toHexString(place.hashCode()) + ".txt");
    }

    /** The chunks you flew through, one per line, so it still knows after you log back in. */
    public static void savePath(String place, Collection<Long> chunks) {
        List<String> lines = new ArrayList<>(chunks.size());
        for (long c : chunks) lines.add(Long.toString(c));
        try {
            Files.write(pathFile(place), lines);
        } catch (IOException ignored) {
            // Not worth crashing the game over.
        }
    }

    public static List<Long> loadPath(String place) {
        List<Long> chunks = new ArrayList<>();
        try {
            Path file = pathFile(place);
            if (Files.exists(file)) for (String line : Files.readAllLines(file)) chunks.add(Long.parseLong(line.trim()));
        } catch (IOException | NumberFormatException ignored) {
            // A broken file just means a shorter path.
        }
        return chunks;
    }

    public static void log(Module m, boolean on) {
        StringBuilder line = new StringBuilder(LocalDateTime.now().format(TIME))
                .append(on ? "  ON   " : "  OFF  ").append(m.name);
        for (Module.Slider s : m.sliders) line.append("  ").append(s.name).append('=').append(s.text());
        try {
            Files.write(dir().resolve("log.txt"), List.of(line.toString()),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // Same here.
        }
    }
}
