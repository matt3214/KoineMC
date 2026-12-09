package io.github.matt3214.koinemc.lens;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.render.state.GuiTextRenderState;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;

/** Finds the word under the mouse in the text drawn last frame. */
public final class WordFinder {
    public record Hit(String word, String line) {}

    private WordFinder() {}

    public static Hit find(double mx, double my) {
        List<GuiTextRenderState> runs = TextCapture.lastFrame();
        for (int r = runs.size() - 1; r >= 0; r--) {
            GuiTextRenderState s = runs.get(r);
            if (s.scissor != null && !s.scissor.containsPoint((int) mx, (int) my)) continue;
            Vector2f local = new Matrix3x2f(s.pose).invert().transformPosition(new Vector2f((float) mx, (float) my));
            float lx = local.x - s.x;
            float ly = local.y - s.y;
            if (ly < -1 || ly > s.font.lineHeight || lx < 0) continue;
            Hit hit = hitIn(s.font, s.text, lx);
            if (hit != null) return hit;
        }
        return null;
    }

    private static Hit hitIn(Font font, FormattedCharSequence text, float lx) {
        List<Integer> cps = new ArrayList<>();
        List<Style> styles = new ArrayList<>();
        text.accept((idx, style, cp) -> {
            cps.add(cp);
            styles.add(style);
            return true;
        });
        float x = 0;
        int at = -1;
        for (int i = 0; i < cps.size(); i++) {
            float w = font.width(FormattedCharSequence.codepoint(cps.get(i), styles.get(i)));
            if (lx >= x && lx < x + w) {
                at = i;
                break;
            }
            x += w;
        }
        if (at < 0 || !isWordChar(cps.get(at))) return null;
        int start = at, end = at;
        while (start > 0 && isWordChar(cps.get(start - 1))) start--;
        while (end + 1 < cps.size() && isWordChar(cps.get(end + 1))) end++;
        StringBuilder word = new StringBuilder();
        for (int i = start; i <= end; i++) word.appendCodePoint(cps.get(i));
        StringBuilder line = new StringBuilder();
        for (int cp : cps) line.appendCodePoint(cp);
        return new Hit(word.toString().replaceAll("^[’'ʼ]+|[’'ʼ]+$", ""), line.toString());
    }

    private static boolean isWordChar(int cp) {
        return Character.isLetter(cp) || Character.getType(cp) == Character.NON_SPACING_MARK
                || cp == '’' || cp == '\'' || cp == 'ʼ' || cp == 0x1FBD || cp == 0x1FBF;
    }
}
