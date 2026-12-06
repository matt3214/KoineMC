package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Draws the round lens: the open screen again, in English, inside a circle around the mouse.
 *
 * The game's GUI can only clip to rectangles, so the frame is drawn in two GUI passes:
 * the normal (Greek) pass, then a second pass with the English redraw clipped to the
 * circle's bounding square, whose corners are covered with a copy of the finished Greek
 * pass one pixel row at a time.
 */
public final class LensRenderer {
    private static final int GOLD = 0xFFD8B060;
    private static boolean warned;
    private static boolean lensThisFrame;
    /** True while the screen is being redrawn inside the lens. */
    public static boolean inLensPass;

    private LensRenderer() {}

    private static boolean wantLens(Minecraft mc) {
        return mc.screen != null && mc.getOverlay() == null && Lens.active();
    }

    /** Before the normal GUI is drawn: the framebuffer holds only the world. */
    public static void beforeGui() {
        TextCapture.end();
        Minecraft mc = Minecraft.getInstance();
        lensThisFrame = wantLens(mc) && (mc.level == null || ScreenCopy.WORLD.capture());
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
        double gmx = mc.mouseHandler.getScaledXPos(win), gmy = mc.mouseHandler.getScaledYPos(win);
        int mx = (int) gmx, my = (int) gmy;
        // Circle in framebuffer pixels.
        double cx = gmx * scale, cy = gmy * scale, r = Lens.diameter * scale / 2.0;
        // Bounding square in GUI units, and the same square in pixels.
        int gx0 = (int) Math.floor((cx - r) / scale), gy0 = (int) Math.floor((cy - r) / scale);
        int gx1 = (int) Math.ceil((cx + r) / scale), gy1 = (int) Math.ceil((cy + r) / scale);
        int px0 = gx0 * scale, py0 = gy0 * scale, px1 = gx1 * scale, py1 = gy1 * scale;

        // 1. Background: the world as it was before any GUI, or plain dark in menus.
        if (mc.level != null) {
            pixels(g, scale, () -> ScreenCopy.WORLD.blitPixels(g, px0, py0, px1 - px0, py1 - py0));
        } else {
            g.fill(gx0, gy0, gx1, gy1, 0xFF1A1A20);
        }

        // 2. The screen again, in English, clipped to the square.
        // Elements in one stratum are re-ordered when drawn, so each layer gets its own.
        g.nextStratum();
        g.enableScissor(gx0, gy0, gx1, gy1);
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
            g.disableScissor();
        }

        // 3. Round it off: outside the circle, put back the Greek pass; then a gold rim.
        g.nextStratum();
        double rim = Math.max(1.5, scale * 0.75);
        pixels(g, scale, () -> {
            for (int py = py0; py < py1; py++) {
                double dy = py + 0.5 - cy;
                double half = Math.abs(dy) < r ? Math.sqrt(r * r - dy * dy) : 0;
                int left = (int) Math.round(cx - half), right = (int) Math.round(cx + half);
                if (half == 0) {
                    ScreenCopy.GUI.blitPixels(g, px0, py, px1 - px0, 1);
                    continue;
                }
                ScreenCopy.GUI.blitPixels(g, px0, py, left - px0, 1);
                ScreenCopy.GUI.blitPixels(g, right, py, px1 - right, 1);
            }
        });
        g.nextStratum();
        pixels(g, scale, () -> {
            double ro = r + rim / 2, ri = r - rim / 2;
            for (int py = (int) Math.floor(cy - ro); py <= (int) Math.ceil(cy + ro); py++) {
                double dy = py + 0.5 - cy;
                if (Math.abs(dy) >= ro) continue;
                double outer = Math.sqrt(ro * ro - dy * dy);
                double inner = Math.abs(dy) < ri ? Math.sqrt(ri * ri - dy * dy) : 0;
                int a = (int) Math.round(cx - outer), b = (int) Math.round(cx - inner);
                int c = (int) Math.round(cx + inner), d = (int) Math.round(cx + outer);
                if (inner == 0) {
                    g.fill(a, py, d, py + 1, GOLD);
                } else {
                    g.fill(a, py, Math.max(b, a + 1), py + 1, GOLD);
                    g.fill(Math.min(c, d - 1), py, d, py + 1, GOLD);
                }
            }
        });
        Component tag = Component.literal("EN");
        int tw = mc.font.width(tag);
        int tx = (int) Math.round((cx + r * 0.62) / scale), ty = (int) Math.round((cy + r * 0.62) / scale);
        g.fill(tx, ty, tx + tw + 3, ty + 9, GOLD);
        g.drawString(mc.font, tag, tx + 2, ty + 1, 0xFF201000, false);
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
