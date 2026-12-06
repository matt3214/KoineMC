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
    private static boolean warned;
    private static boolean lensThisFrame;
    /** True while the screen is being redrawn inside the lens. */
    public static boolean inLensPass;

    private LensRenderer() {}

    private static boolean fullFrame;

    /** Start of GUI collection: with the whole-game key held, collect the whole GUI in English. */
    public static void beginFrame() {
        TextCapture.begin();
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
        // The lens rectangle in GUI units, and the same rectangle in framebuffer pixels.
        int gx0 = Math.round(gmx - Lens.width / 2f), gy0 = Math.round(gmy - Lens.height / 2f);
        int gx1 = gx0 + Lens.width, gy1 = gy0 + Lens.height;
        int px0 = gx0 * scale, py0 = gy0 * scale, px1 = gx1 * scale, py1 = gy1 * scale;
        float zoom = Lens.ZOOM;

        // 1. Background: the world or panorama as it was before any GUI, magnified.
        {
            float cx = gmx * scale, cy = gmy * scale;
            int sw = Math.round((px1 - px0) / zoom), sh = Math.round((py1 - py0) / zoom);
            float sx = cx - (cx - px0) / zoom, sy = cy - (cy - py0) / zoom;
            pixels(g, scale, () -> ScreenCopy.WORLD.blitPixels(g, px0, py0, px1 - px0, py1 - py0, sx, sy, sw, sh));
        }

        // 2. The screen again, in English, magnified around the mouse and clipped to the lens.
        // Elements in one stratum are re-ordered when drawn, so each layer gets its own.
        g.nextStratum();
        g.enableScissor(gx0, gy0, gx1, gy1);
        g.pose().pushMatrix();
        g.pose().translate(gmx, gmy);
        g.pose().scale(zoom, zoom);
        g.pose().translate(-gmx, -gmy);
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
