package io.github.matt3214.koinemc.games;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Koine block names, copied at build time from translations/grc.json, and the
 * blocks that can take part in the game, grouped by first letter.
 */
public final class BlockNames {
    /** Blocks players can't get or stand on in normal play. */
    private static final Set<String> EXCLUDED = Set.of(
        "air", "cave_air", "void_air", "barrier", "light", "structure_void", "structure_block",
        "jigsaw", "command_block", "chain_command_block", "repeating_command_block",
        "test_block", "test_instance_block", "moving_piston", "piston_head", "debug_stick");

    private static Map<String, String> names;
    private static Map<Character, List<Block>> byLetter;
    private static Map<Block, Character> letterOf;
    private static Map<Block, Set<Character>> wordLetters;
    private static Map<String, Block> byAnswer;

    private BlockNames() {}

    private static synchronized void load() {
        if (names != null) return;
        Map<String, String> map = new HashMap<>();
        try (InputStream in = BlockNames.class.getResourceAsStream("/data/koinegames/block_names.json")) {
            JsonObject obj = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            obj.entrySet().forEach(e -> map.put(e.getKey(), e.getValue().getAsString()));
        } catch (Exception e) {
            KoineGames.LOG.error("Could not read Koine block names", e);
        }
        names = map;

        Map<Character, List<Block>> groups = new TreeMap<>();
        Map<Block, Character> letters = new HashMap<>();
        Map<Block, Set<Character>> words = new HashMap<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            var id = BuiltInRegistries.BLOCK.getKey(block);
            if (!id.getNamespace().equals("minecraft") || EXCLUDED.contains(id.getPath())) continue;
            if (block.asItem() == Items.AIR) continue; // wall variants, crops etc. share a name with an item block or can't be held
            String greek = map.get(block.getDescriptionId());
            char letter = GreekLetters.initial(greek);
            if (letter == 0) continue;
            letters.put(block, letter);
            Set<Character> initials = initials(greek);
            initials.add(letter);
            words.put(block, initials);
            for (char c : initials) groups.computeIfAbsent(c, k -> new ArrayList<>()).add(block);
        }
        byLetter = groups;
        letterOf = letters;
        wordLetters = words;
        Map<String, Block> answers = new HashMap<>();
        for (Block b : letters.keySet()) answers.putIfAbsent(Answers.normalize(map.get(b.getDescriptionId())), b);
        byAnswer = answers;
        KoineGames.LOG.info("Koine Games: {} named blocks, {} usable across {} letters",
            map.size(), letters.size(), groups.size());
    }

    /** Koine text for any lang key copied from the translation (blocks and items), or null. */
    public static String name(String langKey) {
        load();
        return names.get(langKey);
    }

    /** The Koine name from the translation, or null when the block has none. */
    public static String greek(Block block) {
        load();
        return names.get(block.getDescriptionId());
    }

    /** First letter of the block's Koine name, or 0 when it can't take part. */
    public static char letter(Block block) {
        load();
        if (block == Blocks.AIR) return 0;
        Character c = letterOf.get(block);
        return c == null ? 0 : c;
    }

    /** Little words that never count for a letter: articles, prepositions, "and". */
    private static final Set<String> SMALL_WORDS = Set.of(
        "ο", "η", "το", "του", "τησ", "των", "τω", "τη", "τον", "την", "οι", "αι", "τα", "τουσ", "τασ", "τοισ", "ταισ",
        "εκ", "εξ", "εν", "επι", "απο", "μετα", "συν", "υπο", "περι", "προσ", "παρα", "δια", "κατα", "εισ", "και", "δε");

    /** Initials of every word in a name except the little words. */
    private static Set<Character> initials(String name) {
        Set<Character> out = new HashSet<>();
        for (String w : Answers.normalize(name).split(" ")) {
            if (w.isEmpty() || SMALL_WORDS.contains(w)) continue;
            char c = GreekLetters.initial(w);
            if (c != 0) out.add(c);
        }
        return out;
    }

    /** True when any word of the block's Koine name (not counting little words) starts with the letter. */
    public static boolean hasLetter(Block block, char letter) {
        load();
        if (block == Blocks.AIR || letter == 0) return false;
        Set<Character> s = wordLetters.get(block);
        return s != null && s.contains(letter);
    }

    /** Every letter the block counts for (see {@link #hasLetter}). */
    public static Set<Character> lettersOf(Block block) {
        load();
        return wordLetters.getOrDefault(block, Set.of());
    }

    /** The block whose Koine name a typed answer spells (accents, case, article ignored), or null. */
    public static Block fromAnswer(String typed) {
        load();
        String key = Answers.normalize(typed);
        return key.isEmpty() ? null : byAnswer.get(key);
    }

    public static List<Block> blocksFor(char letter) {
        load();
        return byLetter.getOrDefault(letter, List.of());
    }

    /** Letters with at least {@code min} usable blocks. */
    public static List<Character> letters(int min) {
        load();
        List<Character> out = new ArrayList<>();
        byLetter.forEach((c, list) -> { if (list.size() >= min) out.add(c); });
        return out;
    }

    /**
     * The block's name as the client's language shows it (so the English lens works),
     * falling back to the Koine text for clients without the KoineMC pack.
     */
    public static Component component(Block block) {
        String greek = greek(block);
        return greek == null ? block.getName() : Component.translatableWithFallback(block.getDescriptionId(), greek);
    }
}
