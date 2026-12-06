package io.github.matt3214.koinemc.lens;

/**
 * Where tooltips were drawn, so the lens can snap to them. Rectangles are the tooltip's
 * visible box in GUI units, before any lens magnification.
 */
public final class TooltipBounds {
    public record Box(float x0, float y0, float x1, float y1) {
        Box union(float x, float y) {
            return new Box(Math.min(x0, x), Math.min(y0, y), Math.max(x1, x), Math.max(y1, y));
        }

        Box union(Box o) {
            return o == null ? this : union(o.x0, o.y0).union(o.x1, o.y1);
        }
    }

    /** Tooltip in the normal (Greek) pass of this frame. */
    private static Box normal;
    /** Tooltip in the lens (English) pass: written during the pass, read next frame. */
    private static Box lens, lensLastFrame;

    private TooltipBounds() {}

    /** From TooltipRenderUtil.renderTooltipBackground: x, y, w, h of the text area. */
    public static void record(int x, int y, int w, int h) {
        Box b = new Box(x - 4, y - 4, x + w + 4, y + h + 4);
        if (LensRenderer.inLensPass) lens = b;
        else normal = b;
    }

    /** Start of a frame's GUI collection. */
    static void beginFrame() {
        normal = null;
        lensLastFrame = lens;
        lens = null;
    }

    /**
     * The box the lens should cover when a tooltip is up: the Greek tooltip together with
     * the English one as last drawn in the lens (the two can differ in size). Null when
     * there is no tooltip.
     */
    static Box current() {
        if (normal == null) return null;
        // The Greek tooltip is hidden under the lens, so only the English one needs covering
        // (the Greek box is the first-frame fallback).
        return lensLastFrame != null ? lensLastFrame : normal;
    }
}
