package io.github.matt3214.koinemc.lens;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Draws the lens: the open screen again, in English, clipped to a box around the mouse. */
public final class LensRenderer {
    private static boolean warned;
    /** True while the screen is being redrawn inside the lens. */
    public static boolean inLensPass;

    private LensRenderer() {}

    /** Called after the normal GUI has been collected and before it is drawn. */
    public static void render(GuiGraphics g, DeltaTracker delta) {
        TextCapture.end();
        Minecraft mc = Minecraft.getInstance();
        Screen screen = mc.screen;
        if (screen != null && mc.getOverlay() == null && Lens.active()) {
            drawLens(g, mc, screen, delta);
        }
        if (WordCard.isOpen()) {
            g.nextStratum();
            WordCard.renderOpen(g);
        }
    }

    private static void drawLens(GuiGraphics g, Minecraft mc, Screen screen, DeltaTracker delta) {
        int mx = (int) mc.mouseHandler.getScaledXPos(mc.getWindow());
        int my = (int) mc.mouseHandler.getScaledYPos(mc.getWindow());
        int w = Math.min(Lens.width, g.guiWidth()), h = Math.min(Lens.height, g.guiHeight());
        int x0 = Math.max(0, Math.min(mx - w / 2, g.guiWidth() - w));
        int y0 = Math.max(0, Math.min(my - h / 2, g.guiHeight() - h));
        int x1 = x0 + w, y1 = y0 + h;

        g.nextStratum();
        if (mc.level != null && WorldCopy.capture()) {
            WorldCopy.blit(g, x0, y0, x1, y1);
        } else {
            g.fill(x0, y0, x1, y1, 0xFF1A1A20);
        }
        // Elements in one stratum are re-ordered when drawn, so the redrawn screen needs its own.
        g.nextStratum();
        g.enableScissor(x0, y0, x1, y1);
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
        g.nextStratum();
        g.renderOutline(x0 - 1, y0 - 1, w + 2, h + 2, 0xFFD8B060);
        g.renderOutline(x0 - 2, y0 - 2, w + 4, h + 4, 0x80000000);
        Component tag = Component.literal("EN");
        int tw = mc.font.width(tag);
        g.fill(x1 - tw - 4, y1, x1 + 1, y1 + 10, 0xFFD8B060);
        g.drawString(mc.font, tag, x1 - tw - 2, y1 + 1, 0xFF201000, false);
    }
}
