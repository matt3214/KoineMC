package io.github.matt3214.koinemc.lens;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.render.state.GuiTextRenderState;

/** Remembers where text was drawn in the last frame (normal pass only) for word lookup. */
public final class TextCapture {
    private static List<GuiTextRenderState> current = new ArrayList<>();
    private static List<GuiTextRenderState> last = new ArrayList<>();
    private static List<GuiTextRenderState> greek = new ArrayList<>();
    private static boolean capturing;

    private TextCapture() {}

    public static void begin() {
        current.clear();
        capturing = true;
    }

    public static void end() {
        if (!capturing) return;
        capturing = false;
        List<GuiTextRenderState> t = last;
        last = current;
        current = t;
        if (!LensRenderer.fullFrame()) greek = new ArrayList<>(last);
    }

    public static void add(GuiTextRenderState s) {
        if (capturing) current.add(s);
    }

    /** Text of the last frame that was drawn in Greek (not under all-English). */
    public static List<GuiTextRenderState> lastGreekFrame() {
        return greek;
    }

    public static List<GuiTextRenderState> lastFrame() {
        return last;
    }
}
