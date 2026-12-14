package io.github.matt3214.koinemc.games;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;

/**
 * Block Party categories (colours, materials, qualities) and which floor blocks fit each,
 * decided once offline by Jev (tools/blockparty_categories.py) and shipped in the jar.
 */
final class PartyCategories {
    record Category(String id, String group, String koine, String english) {
        Component name() {
            return Component.translatableWithFallback("koinegames.cat." + id, koine);
        }
    }

    private static List<Category> categories;
    private static Map<Block, Set<String>> fits;

    private PartyCategories() {}

    private static synchronized void load() {
        if (categories != null) return;
        List<Category> cats = new ArrayList<>();
        Map<Block, Set<String>> map = new LinkedHashMap<>();
        try (InputStream in = PartyCategories.class.getResourceAsStream("/data/koinegames/blockparty.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (JsonElement e : root.getAsJsonArray("categories")) {
                JsonObject c = e.getAsJsonObject();
                cats.add(new Category(c.get("id").getAsString(), c.get("group").getAsString(),
                    c.get("koine").getAsString(), c.get("english").getAsString()));
            }
            Map<String, Block> byPath = new HashMap<>();
            for (Block b : BuiltInRegistries.BLOCK) byPath.put(BuiltInRegistries.BLOCK.getKey(b).getPath(), b);
            root.getAsJsonObject("blocks").entrySet().forEach(e -> {
                Block b = byPath.get(e.getKey());
                if (b == null || !FloorBlocks.ok(b)) return;
                Set<String> ids = new HashSet<>();
                e.getValue().getAsJsonArray().forEach(x -> ids.add(x.getAsString()));
                map.put(b, ids);
            });
        } catch (Exception e) {
            KoineGames.LOG.error("Could not read Block Party categories", e);
        }
        categories = cats;
        fits = map;
        KoineGames.LOG.info("Koine Games: {} Block Party categories over {} floor blocks", cats.size(), map.size());
    }

    static List<Category> all() { load(); return categories; }

    static List<Block> floorBlocks() { load(); return new ArrayList<>(fits.keySet()); }

    static boolean fits(Block b, Category c) {
        load();
        Set<String> s = fits.get(b);
        return s != null && s.contains(c.id());
    }
}
