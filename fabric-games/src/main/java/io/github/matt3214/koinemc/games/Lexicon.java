package io.github.matt3214.koinemc.games;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * The study word list (res/curriculum/phase2.csv, copied in at build time) restricted to
 * words that are items, for modes that show a picture and ask for the name.
 */
public final class Lexicon {
    /** One word: the item, the lexicon form ("ὁ ἄρτος"), the in-game name and the English. */
    public record Word(Item item, String key, String lemma, String gameName, String english, String unit) {
        /** Every Koine form that counts as the answer. */
        public List<String> references() {
            List<String> out = new ArrayList<>();
            if (lemma != null && !lemma.isBlank()) out.add(lemma);
            if (gameName != null && !gameName.isBlank() && !out.contains(gameName)) out.add(gameName);
            return out;
        }

        /** In-game name as the client shows it, Koine for clients without the pack. */
        public Component name() {
            return Component.translatableWithFallback(key, gameName != null ? gameName : lemma);
        }
    }

    private static List<Word> words;

    private Lexicon() {}

    public static synchronized List<Word> items() {
        if (words != null) return words;
        Map<String, Item> byKey = new HashMap<>();
        for (Item item : BuiltInRegistries.ITEM) if (item != Items.AIR) byKey.putIfAbsent(item.getDescriptionId(), item);
        List<Word> out = new ArrayList<>();
        try (InputStream in = Lexicon.class.getResourceAsStream("/data/koinegames/lexicon.csv")) {
            List<List<String>> rows = Answers.csv(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            List<String> head = rows.get(0);
            int unit = head.indexOf("unit"), en = head.indexOf("english"), key = head.indexOf("key"), gr = head.indexOf("greek");
            Set<Item> seen = new HashSet<>();
            for (List<String> r : rows.subList(1, rows.size())) {
                if (r.size() <= Math.max(Math.max(unit, en), Math.max(key, gr))) continue;
                Item item = byKey.get(r.get(key));
                if (item == null || !seen.add(item)) continue;
                out.add(new Word(item, r.get(key), r.get(gr), BlockNames.name(r.get(key)), r.get(en), r.get(unit)));
            }
        } catch (Exception e) {
            KoineGames.LOG.error("Could not read the lexicon", e);
        }
        KoineGames.LOG.info("Koine Games: {} lexicon words are items", out.size());
        words = out;
        return out;
    }
}
