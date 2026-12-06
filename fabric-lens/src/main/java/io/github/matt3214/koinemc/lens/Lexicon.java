package io.github.matt3214.koinemc.lens;

import java.io.InputStream;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Game-side access to the bundled word list, plus pictures (item icons). */
public final class Lexicon {
    private static LexiconData data;

    private Lexicon() {}

    public static LexiconData get() {
        if (data == null) {
            try (InputStream in = Lexicon.class.getResourceAsStream("/assets/koinelens/lexicon.csv")) {
                data = in == null ? new LexiconData(List.of()) : LexiconData.load(in);
            } catch (Exception e) {
                KoineLens.LOG.error("Could not read the KoineMC word list", e);
                data = new LexiconData(List.of());
            }
        }
        return data;
    }

    /** An item to draw as the picture for an entry, or EMPTY. */
    public static ItemStack picture(LexiconData.Entry e) {
        String key = e.key();
        String[] parts = key.split("\\.");
        if (parts.length >= 3 && parts[1].equals("minecraft")) {
            String id = parts[2];
            switch (parts[0]) {
                case "block", "item" -> {
                    ItemStack s = item(id);
                    if (!s.isEmpty()) return s;
                }
                case "entity" -> {
                    ItemStack s = item(id + "_spawn_egg");
                    if (!s.isEmpty()) return s;
                }
                case "effect" -> {
                    return new ItemStack(Items.POTION);
                }
                case "enchantment" -> {
                    return new ItemStack(Items.ENCHANTED_BOOK);
                }
                default -> {}
            }
        }
        String tex = e.texture();
        if (!tex.isEmpty()) {
            String name = tex.substring(tex.lastIndexOf('/') + 1);
            ItemStack s = item(name);
            if (!s.isEmpty()) return s;
            s = item(name.replaceAll("_(side|top|bottom|front|end|inner|still|flow)$", ""));
            if (!s.isEmpty()) return s;
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack item(String path) {
        Identifier id = Identifier.tryBuild("minecraft", path);
        if (id == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }
}
