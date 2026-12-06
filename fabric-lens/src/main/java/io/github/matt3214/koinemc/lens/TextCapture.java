package io.github.matt3214.koinemc.lens;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.render.state.GuiTextRenderState;

/** Remembers where text was drawn in the last frame (normal pass only) for word lookup. */
public final class TextCapture {
    private static List<GuiTextRenderState> current = new ArrayList<>();
    private static List<GuiTextRenderState> last = new ArrayList<>();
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
    }

    public static void add(GuiTextRenderState s) {
        if (capturing) current.add(s);
    }

    public static List<GuiTextRenderState> lastFrame() {
        return last;
    }
}
