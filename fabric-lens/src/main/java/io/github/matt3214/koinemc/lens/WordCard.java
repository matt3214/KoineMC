package io.github.matt3214.koinemc.lens;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** The little definition card for a Greek word. Also used by the lexicon screen. */
public final class WordCard {
    public static final int WIDTH = 230;
    private static final int PAD = 6;
    private static final int PIC = 32;

    private static Content open;
    private static int cardX, cardY, cardH;

    public record Content(String word, LexiconData.Entry entry, boolean guess, String english) {}

    private record Line(FormattedCharSequence text, int color, int gapBefore) {}

    private WordCard() {}

    public static boolean isOpen() {
        return open != null;
    }

    public static void close() {
        open = null;
    }

    public static boolean contains(double x, double y) {
        return open != null && x >= cardX && x < cardX + WIDTH && y >= cardY && y < cardY + cardH;
    }

    /** Opens a card for the word under the mouse. Returns false if there is no word there. */
    public static boolean openAt(double mx, double my) {
        WordFinder.Hit hit = WordFinder.find(mx, my);
        if (hit == null) return false;
        open = contentFor(hit.word(), hit.line());
        Lookups.card(hit.word(), hit.line(), open);
        Minecraft mc = Minecraft.getInstance();
        cardH = height(open);
        int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        cardX = (int) Math.max(2, Math.min(mx + 8, w - WIDTH - 2));
        cardY = (int) Math.max(2, Math.min(my + 8, h - cardH - 2));
        return true;
    }

    public static Content contentFor(String word, String line) {
        LexiconData lex = Lexicon.get();
        String english = LensLanguage.usable() ? LensLanguage.englishFor(line) : null;
        String key = LensLanguage.usable() ? LensLanguage.keyFor(line) : null;
        LexiconData.Entry byLine = lex.byKey(key);
        LexiconData.Match m = byLine != null ? new LexiconData.Match(byLine, false) : lex.lookup(word);
        return new Content(word, m == null ? null : m.entry(), m != null && m.guess(), english);
    }

    public static void renderOpen(GuiGraphics g) {
        if (open != null) render(g, open, cardX, cardY);
    }

    public static int height(Content c) {
        int h = PAD * 2;
        for (Line l : lines(c)) h += l.gapBefore() + 10;
        return Math.max(h, c.entry() != null ? PIC + PAD * 2 : 0);
    }

    public static void render(GuiGraphics g, Content c, int x, int y) {
        Font font = Minecraft.getInstance().font;
        int h = height(c);
        g.fill(x, y, x + WIDTH, y + h, 0xF0100010);
        g.renderOutline(x, y, WIDTH, h, 0xFFB08A3E);
        ItemStack pic = c.entry() == null ? ItemStack.EMPTY : Lexicon.picture(c.entry());
        if (!pic.isEmpty()) {
            g.pose().pushMatrix();
            g.pose().translate(x + WIDTH - PAD - PIC, y + PAD);
            g.pose().scale(2f, 2f);
            g.renderFakeItem(pic, 0, 0);
            g.pose().popMatrix();
        }
        int ty = y + PAD;
        for (Line l : lines(c)) {
            ty += l.gapBefore();
            g.drawString(font, l.text(), x + PAD, ty, l.color(), false);
            ty += 10;
        }
    }

    private static List<Line> lines(Content c) {
        Font font = Minecraft.getInstance().font;
        List<Line> out = new ArrayList<>();
        int textW = WIDTH - PAD * 2;
        int headW = c.entry() != null ? textW - PIC - 4 : textW;
        if (c.word() != null && !c.word().isEmpty()) {
            out.add(new Line(Component.literal(c.word()).getVisualOrderText(), 0xFFFFE070, 0));
        }
        LexiconData.Entry e = c.entry();
        if (e != null) {
            String head = (c.guess() ? "≈ " : "") + e.headword();
            for (FormattedCharSequence s : font.split(Component.literal(head), headW)) out.add(new Line(s, 0xFFFFFFFF, 0));
            for (FormattedCharSequence s : font.split(Component.literal(e.english()), headW)) out.add(new Line(s, 0xFFB0B0B0, 0));
            if (!e.ref().isEmpty() && !e.verseGr().isEmpty()) {
                out.add(new Line(Component.literal(e.ref()).getVisualOrderText(), 0xFFD8B060, 6));
                List<FormattedCharSequence> v = font.split(highlight(e.verseGr(), e.boldGr()), textW);
                addCapped(out, v, 0xFFE8E8E8, 5);
                if (!e.verseEn().isEmpty()) {
                    List<FormattedCharSequence> ve = font.split(
                            highlight(e.verseEn(), e.boldEn()).withStyle(ChatFormatting.ITALIC), textW);
                    addCapped(out, ve, 0xFF9A9A9A, 4);
                }
            } else if (!e.note().isEmpty()) {
                for (FormattedCharSequence s : font.split(Component.literal(e.note()).withStyle(ChatFormatting.ITALIC), textW))
                    out.add(new Line(s, 0xFF9A9A9A, 0));
            }
        }
        if (c.english() != null && (e == null || !c.english().equalsIgnoreCase(e.english()))) {
            out.add(new Line(Component.translatable("koinelens.card.line").getVisualOrderText(), 0xFFD8B060, 6));
            for (FormattedCharSequence s : font.split(Component.literal(c.english()), textW)) out.add(new Line(s, 0xFFA8E0A0, 0));
        }
        if (e == null && c.english() == null) {
            out.add(new Line(Component.translatable("koinelens.card.notfound").getVisualOrderText(), 0xFF9A9A9A, 4));
        }
        return out;
    }

    private static void addCapped(List<Line> out, List<FormattedCharSequence> lines, int color, int max) {
        for (int i = 0; i < lines.size() && i < max; i++) {
            FormattedCharSequence s = lines.get(i);
            if (i == max - 1 && lines.size() > max) s = FormattedCharSequence.composite(s, Component.literal(" …").getVisualOrderText());
            out.add(new Line(s, color, 0));
        }
    }

    /** The verse with the headword form(s) in bold and underlined, like the Anki cards. */
    private static MutableComponent highlight(String text, String bold) {
        List<String> forms = new ArrayList<>();
        if (!bold.isEmpty()) {
            if (text.contains(bold)) forms.add(bold);
            else for (String f : bold.split("\\s+")) if (!f.isEmpty()) forms.add(f);
        }
        MutableComponent out = Component.empty();
        // Minecraft fakes bold by drawing each glyph twice, which smears the TTF Greek font.
        Style strong = Style.EMPTY.withUnderlined(true).withColor(0xFFE070);
        int pos = 0;
        while (pos < text.length()) {
            int best = -1;
            String hit = null;
            for (String f : forms) {
                int i = text.indexOf(f, pos);
                if (i >= 0 && (best < 0 || i < best)) {
                    best = i;
                    hit = f;
                }
            }
            if (hit == null) {
                out.append(Component.literal(text.substring(pos)));
                break;
            }
            if (best > pos) out.append(Component.literal(text.substring(pos, best)));
            out.append(Component.literal(hit).withStyle(strong));
            pos = best + hit.length();
        }
        return out;
    }
}
