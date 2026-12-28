package dev.itzzzdaniel.turtletester;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;

/** Saves settings, results and the test log in .minecraft/config/turtletester. */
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
        // Modules always start switched off. Only the settings come back.
        for (Module m : Modules.ALL) {
            try {
                m.key = Integer.parseInt(p.getProperty(m.name + ".key", "-1"));
                m.result = Module.Result.valueOf(p.getProperty(m.name + ".result", "UNTESTED"));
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
            p.setProperty(m.name + ".result", m.result.name());
            for (Module.Slider s : m.sliders) p.setProperty(m.name + "." + s.name, String.valueOf(s.value));
        }
        try (Writer out = Files.newBufferedWriter(dir().resolve("settings.properties"))) {
            p.store(out, "Turtle Tester");
        } catch (IOException ignored) {
            // Not worth crashing the game over.
        }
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

    /** Returns true if the report was written. */
    public static boolean report() {
        List<String> lines = new java.util.ArrayList<>();
        lines.add("Turtle Tester report, " + LocalDateTime.now().format(TIME));
        lines.add("");
        for (Module.Result r : Module.Result.values()) {
            lines.add("== " + r + " ==");
            for (Module m : Modules.ALL) {
                if (m.result != r) continue;
                StringBuilder line = new StringBuilder(m.name);
                for (Module.Slider s : m.sliders) line.append("  ").append(s.name).append('=').append(s.text());
                lines.add(line.toString());
            }
            lines.add("");
        }
        lines.add("== CHUNKS WHERE THE SERVER GAVE SOMETHING AWAY ==");
        lines.addAll(ChunkWatch.reportLines());
        try {
            Files.write(dir().resolve("report.txt"), lines);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
