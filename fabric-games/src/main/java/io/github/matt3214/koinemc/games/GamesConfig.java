package io.github.matt3214.koinemc.games;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/**
 * config/koinegames.json. Holds the OpenRouter key and the judge panel for "sayname".
 * The key can also come from the OPENROUTER_API_KEY environment variable.
 */
public final class GamesConfig {
    /** One judge on the panel. kind "jev" uses OpenRouter's decision endpoint; "chat" any chat model. */
    public static final class Judge {
        public String name;
        public String model;
        public String kind = "chat";

        Judge() {}

        Judge(String name, String model, String kind) {
            this.name = name;
            this.model = model;
            this.kind = kind;
        }
    }

    public String openrouterKey = "";
    public List<Judge> judges = List.of(
        new Judge("Jev", "~typesafe/jev-latest", "jev"),
        new Judge("Sonnet", "anthropic/claude-sonnet-5.5", "chat"),
        new Judge("Gemini", "~google/gemini-hydrogen-latest", "chat"));
    public int judgeTimeoutSeconds = 25;
    /**
     * Titles use the KoineMC pack's real bold face (font koinemc:bold). Turn off if players
     * join without the pack, since they'd see boxes instead.
     */
    public boolean boldFont = true;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static GamesConfig instance;

    public static synchronized GamesConfig get() {
        if (instance == null) instance = load();
        return instance;
    }

    /** Re-read the file (picked up at the start of each session). */
    public static synchronized void reload() {
        instance = load();
    }

    public String key() {
        if (openrouterKey != null && !openrouterKey.isBlank()) return openrouterKey.trim();
        String env = System.getenv("OPENROUTER_API_KEY");
        return env == null ? "" : env.trim();
    }

    private static GamesConfig load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("koinegames.json");
        try {
            if (Files.exists(file)) {
                GamesConfig c = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), GamesConfig.class);
                if (c != null) {
                    if (c.judges == null) c.judges = List.of();
                    return c;
                }
            }
            GamesConfig c = new GamesConfig();
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(c), StandardCharsets.UTF_8);
            return c;
        } catch (Exception e) {
            KoineGames.LOG.error("Could not read {}", file, e);
            return new GamesConfig();
        }
    }
}
