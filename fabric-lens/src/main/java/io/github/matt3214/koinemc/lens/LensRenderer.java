package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;

/**
 * Draws the lens: the open screen again, in English and slightly magnified, inside a
 * rounded rectangle around the mouse.
 *
 * The game's GUI can only clip to sharp rectangles, so the frame is drawn in two GUI
 * passes: the normal (Greek) pass, then a second pass with the English redraw, whose
 * corners are rounded off with a copy of the finished Greek pass, one pixel row at a time.
 */
public final class LensRenderer {
    /** Corner radius in GUI units. */
    private static final double RADIUS = 6;
    private static final int OIL = 0xFFE8A93A;   // lamp flame
    private static final int DRY = 0xFFD03030;   // empty lamp: paying XP / hearts
    private static final int UNLIT = 0x70201810; // burnt-out stroke
    private static boolean warned;
    private static boolean lensThisFrame;
    /** True while the screen is being redrawn inside the lens. */
    public static boolean inLensPass;

    private LensRenderer() {}

    private static boolean fullFrame;

    /** Start of GUI collection: with the whole-game key held, collect the whole GUI in English. */
    public static void beginFrame() {
        TextCapture.begin();
        TooltipBounds.beginFrame();
        fullFrame = Lens.fullEnglish();
        if (fullFrame) LensLanguage.begin();
    }

    private static void endFullFrame() {
        if (fullFrame) {
            fullFrame = false;
            LensLanguage.end();
        }
    }

    public static boolean fullFrame() {
        return fullFrame;
    }

    private static boolean wantLens(Minecraft mc) {
        return mc.screen != null && mc.getOverlay() == null && Lens.active();
    }

    /** Before the normal GUI is drawn: the framebuffer holds only the world. */
    public static void beforeGui() {
        TextCapture.end();
        endFullFrame();
        Minecraft mc = Minecraft.getInstance();
        // Holds the world, or the menu panorama (which is drawn straight to the screen).
        lensThisFrame = wantLens(mc) && ScreenCopy.WORLD.capture();
    }

    /**
     * After the normal GUI is drawn. Collects the second pass into {@code g}; returns true
     * if the GUI renderer must run again.
     */
    public static boolean afterGui(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        boolean lens = lensThisFrame && wantLens(mc) && ScreenCopy.GUI.capture();
        lensThisFrame = false;
        if (lens) drawLens(g, mc, mc.screen, delta);
        if (WordCard.isOpen()) {
            g.nextStratum();
            WordCard.renderOpen(g);
        }
        return lens || WordCard.isOpen();
    }

    private static void drawLens(GuiGraphics g, Minecraft mc, Screen screen, DeltaTracker delta) {
        Window win = mc.getWindow();
        int scale = win.getGuiScale();
        float gmx = (float) mc.mouseHandler.getScaledXPos(win), gmy = (float) mc.mouseHandler.getScaledYPos(win);
        int mx = (int) gmx, my = (int) gmy;
        float zoom = Lens.ZOOM;
        // Lens centre and size in GUI units. With a tooltip up, the lens snaps to it and grows
        // to cover the whole (magnified) tooltip and the mouse pointer.
        // Target: magnification centre and lens rectangle, in GUI units.
        float[] target;
        TooltipBounds.Box tip = TooltipBounds.current();
        if (tip != null) {
            // Snap to the tooltip: cover it (magnified) and the mouse pointer. If that would run
            // off the screen, move the magnification centre so the magnified box fits.
            TooltipBounds.Box b = tip.union(gmx - 2, gmy - 2).union(gmx + 10, gmy + 12);
            float[] x = fit(b.x0(), b.x1(), g.guiWidth(), zoom);
            float[] y = fit(b.y0(), b.y1(), g.guiHeight(), zoom);
            target = new float[] {x[0], y[0], x[1], y[1], x[2], y[2]};
        } else {
            float x0 = gmx - Lens.width / 2f, y0 = gmy - Lens.height / 2f;
            target = new float[] {gmx, gmy, x0, y0, x0 + Lens.width, y0 + Lens.height};
        }
        float[] at = smooth(target);
        float zcx = at[0], zcy = at[1];
        // The lens edge moves by whole framebuffer pixels; the GUI clip works in whole GUI
        // units, so the clip is the enclosing GUI rectangle and the sliver between is covered
        // with the Greek frame in step 3.
        int px0 = Math.round(at[2] * scale), py0 = Math.round(at[3] * scale);
        int px1 = Math.round(at[4] * scale), py1 = Math.round(at[5] * scale);
        int gx0 = Math.floorDiv(px0, scale), gy0 = Math.floorDiv(py0, scale);
        int gx1 = -Math.floorDiv(-px1, scale), gy1 = -Math.floorDiv(-py1, scale);
        int cx0 = gx0 * scale, cy0 = gy0 * scale, cx1 = gx1 * scale, cy1 = gy1 * scale;
        Lookups.lensFrame(at[2], at[3], at[4], at[5]);

        // 1. Background: the world or panorama as it was before any GUI, magnified.
        {
            float cx = zcx * scale, cy = zcy * scale;
            int sw = Math.round((px1 - px0) / zoom), sh = Math.round((py1 - py0) / zoom);
            float sx = cx - (cx - px0) / zoom, sy = cy - (cy - py0) / zoom;
            pixels(g, scale, () -> ScreenCopy.WORLD.blitPixels(g, px0, py0, px1 - px0, py1 - py0, sx, sy, sw, sh));
        }

        // 2. The screen again, in English, magnified around the mouse and clipped to the lens.
        // Elements in one stratum are re-ordered when drawn, so each layer gets its own.
        g.nextStratum();
        g.enableScissor(gx0, gy0, gx1, gy1);
        g.pose().pushMatrix();
        g.pose().translate(zcx, zcy);
        g.pose().scale(zoom, zoom);
        g.pose().translate(-zcx, -zcy);
        LensLanguage.begin();
        inLensPass = true;
        try {
            // Same steps as Screen.renderWithTooltipAndSubtitles (blur is skipped, see GuiGraphicsMixin).
            screen.renderBackground(g, mx, my, delta.getGameTimeDeltaTicks());
            g.nextStratum();
            screen.render(g, mx, my, delta.getGameTimeDeltaTicks());
            g.renderDeferredElements();
        } catch (Throwable t) {
            if (!warned) {
                warned = true;
                KoineLens.LOG.warn("Lens could not redraw {}", screen.getClass().getName(), t);
            }
        } finally {
            inLensPass = false;
            LensLanguage.end();
            g.pose().popMatrix();
            g.disableScissor();
        }

        // 3. Round the corners: outside them, put back the finished Greek frame, row by row.
        g.nextStratum();
        double radius = Math.min(RADIUS * scale, Math.min(px1 - px0, py1 - py0) / 2.0);
        pixels(g, scale, () -> {
            ScreenCopy.GUI.blitPixels(g, cx0, cy0, cx1 - cx0, py0 - cy0);
            ScreenCopy.GUI.blitPixels(g, cx0, py1, cx1 - cx0, cy1 - py1);
            ScreenCopy.GUI.blitPixels(g, cx0, py0, px0 - cx0, py1 - py0);
            ScreenCopy.GUI.blitPixels(g, px1, py0, cx1 - px1, py1 - py0);
            int rows = (int) Math.ceil(radius);
            for (int i = 0; i < rows; i++) {
                double d = radius - (i + 0.5);
                int inset = (int) Math.round(radius - Math.sqrt(Math.max(0, radius * radius - d * d)));
                if (inset <= 0) continue;
                for (int py : new int[] {py0 + i, py1 - 1 - i}) {
                    ScreenCopy.GUI.blitPixels(g, px0, py, inset, 1);
                    ScreenCopy.GUI.blitPixels(g, px1 - inset, py, inset, 1);
                }
            }
        });

        // 4. The border is the lamp (λύχνος): the lit stroke drains from the top centre down both
        // sides to the bottom centre as oil burns, turns red on an empty lamp (paying XP or
        // hearts), and flashes each time a peek costs something.
        g.nextStratum();
        int t = Math.max(1, Math.round(scale / 2f));
        float oil = Lamp.oil();
        boolean dry = Lamp.paying();
        float pulse = Lamp.pulse();
        int lit = lerp(dry ? DRY : OIL, 0xFFFFFFFF, 0.6f * pulse);
        int unlit = lerp(UNLIT, dry ? DRY : OIL, pulse);
        float cx = (px0 + px1) / 2f, halfW = (px1 - px0) / 2f, total = halfW * 2 + (py1 - py0);
        // Path distance from top centre below which the stroke is burnt out.
        float burnt = dry ? 0 : (1 - oil) * total;
        pixels(g, scale, () -> {
            double inner = Math.max(0, radius - t);
            for (int py = py0; py < py1; py++) {
                int l = px0 + inset(py, py0, py1, radius), r = px1 - inset(py, py0, py1, radius);
                if (py < py0 + t) {
                    // Top edge: burnt within `burnt` of the centre.
                    split(g, py, l, r, cx - burnt, cx + burnt, unlit, lit);
                } else if (py >= py1 - t) {
                    // Bottom edge: path distance is total - |x - cx|; lit within the remainder.
                    float m = total - burnt;
                    split(g, py, l, r, cx - m, cx + m, lit, unlit);
                } else {
                    int c = halfW + (py - py0) >= burnt ? lit : unlit;
                    int il = px0 + t + inset(py, py0 + t, py1 - t, inner);
                    int ir = px1 - t - inset(py, py0 + t, py1 - t, inner);
                    g.fill(l, py, Math.max(il, l + 1), py + 1, c);
                    g.fill(Math.min(ir, r - 1), py, r, py + 1, c);
                }
            }
        });
    }

    /** Fill row py from l to r: colour `in` inside [a, b), `out` elsewhere. */
    private static void split(GuiGraphics g, int py, int l, int r, float a, float b, int in, int out) {
        int ia = Math.max(l, Math.min(r, Math.round(a))), ib = Math.max(l, Math.min(r, Math.round(b)));
        if (ia > l) g.fill(l, py, ia, py + 1, out);
        if (ib > ia) g.fill(ia, py, ib, py + 1, in);
        if (r > ib) g.fill(ib, py, r, py + 1, out);
    }

    private static int lerp(int a, int b, float f) {
        f = Math.max(0, Math.min(1, f));
        int out = 0;
        for (int sh = 0; sh < 32; sh += 8) {
            int ca = (a >>> sh) & 0xFF, cb = (b >>> sh) & 0xFF;
            out |= Math.round(ca + (cb - ca) * f) << sh;
        }
        return out;
    }

    /** How far a rounded rectangle's edge is pulled in at pixel row py (0 outside the corners). */
    private static int inset(int py, int top, int bottom, double radius) {
        double y = py + 0.5, dy = 0;
        if (y < top + radius) dy = top + radius - y;
        else if (y > bottom - radius) dy = y - (bottom - radius);
        if (dy <= 0) return 0;
        return (int) Math.round(radius - Math.sqrt(Math.max(0, radius * radius - dy * dy)));
    }

    /** Lens position follows its target with a short time constant (seconds): light momentum. */
    private static final double TAU = 0.045;
    private static float[] shown;
    private static long lastNanos;

    private static float[] smooth(float[] target) {
        long now = System.nanoTime();
        double dt = (now - lastNanos) / 1e9;
        lastNanos = now;
        if (shown == null || dt > 0.25) {
            shown = target.clone();
            return shown;
        }
        float a = (float) (1 - Math.exp(-dt / TAU));
        for (int i = 0; i < shown.length; i++) shown[i] += (target[i] - shown[i]) * a;
        return shown;
    }

    /**
     * For one axis: the magnification centre and the magnified extent [lo, hi] of the box
     * [b0, b1], keeping the extent inside [0, limit] where it fits.
     */
    private static float[] fit(float b0, float b1, float limit, float zoom) {
        float c = (b0 + b1) / 2;
        float lo = c + zoom * (b0 - c) - 1, hi = c + zoom * (b1 - c) + 1;
        if (hi - lo <= limit) {
            // Moving the centre by d moves the magnified box by -(zoom - 1) * d.
            if (hi > limit) {
                float d = (hi - limit) / (zoom - 1);
                c += d;
                lo -= hi - limit;
                hi = limit;
            } else if (lo < 0) {
                float d = -lo / (zoom - 1);
                c -= d;
                hi -= lo;
                lo = 0;
            }
        }
        return new float[] {c, Math.max(0, lo), Math.min(limit, hi)};
    }

    /** Runs drawing code with one GUI unit = one framebuffer pixel. */
    private static void pixels(GuiGraphics g, int scale, Runnable draw) {
        g.pose().pushMatrix();
        g.pose().scale(1f / scale, 1f / scale);
        try {
            draw.run();
        } finally {
            g.pose().popMatrix();
        }
    }
}
