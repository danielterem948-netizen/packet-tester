package dev.itzzzdaniel.packettester;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import net.fabricmc.loader.api.FabricLoader;

/** Writes what was tested to packet-tester.log in the game folder, so a dupe can be repeated and fixed. */
public final class TestLog {
    private TestLog() {}

    public static void write(String line) {
        try {
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("packet-tester.log"),
                    "[" + LocalTime.now().truncatedTo(ChronoUnit.MILLIS) + "] " + line + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // Logging must never break the game.
        }
    }
}
