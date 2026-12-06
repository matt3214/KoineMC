package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/** Lens key state and size. */
public final class Lens {
    /** Lens size in GUI units (an inventory slot is 18). */
    public static int width = 64;
    public static int height = 40;
    /** How much the lens magnifies. */
    public static final float ZOOM = 1f;

    private Lens() {}

    /** Lens key (Right Alt) held. */
    public static boolean isHeld() {
        return altDown() && held(KoineLens.lensKey);
    }

    /** Left Alt is down (the lens is Left Alt + its key, E by default). */
    public static boolean altDown() {
        return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(), GLFW.GLFW_KEY_LEFT_ALT);
    }

    /** Whole-game English key (Left Alt) held, and the game is not already in English. */
    public static boolean fullEnglish() {
        return fullEnglishHeld() && LensLanguage.usable() && Lamp.lit();
    }

    /** Whole-game English key held (ignoring the lamp). */
    public static boolean fullEnglishHeld() {
        return held(KoineLens.englishKey);
    }

    private static boolean held(KeyMapping mapping) {
        if (mapping == null || mapping.isUnbound()) return false;
        Window window = Minecraft.getInstance().getWindow();
        InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(mapping);
        return switch (key.getType()) {
            case KEYSYM -> InputConstants.isKeyDown(window, key.getValue());
            case MOUSE -> GLFW.glfwGetMouseButton(window.handle(), key.getValue()) == GLFW.GLFW_PRESS;
            default -> false;
        };
    }

    /** Lens shown: its key is held, the game is not in English, and the whole-game key is not held. */
    public static boolean active() {
        return isHeld() && LensLanguage.usable() && !fullEnglishHeld() && Lamp.lit();
    }

    /**
     * HUD (and Jade/WAILA, which builds its text during the tick) in English: while the
     * whole-game key is held, or the lens key is held with no screen open.
     */
    /** True while the lens covers a screen this frame: the Greek tooltip is then left out. */
    public static boolean hidesTooltips() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen != null && mc.getOverlay() == null && active();
    }

    public static boolean hudEnglish() {
        return fullEnglish() || (Minecraft.getInstance().screen == null && active());
    }

    /** Scroll while holding the lens key to grow or shrink it. */
    public static void resize(double scroll) {
        Window w = Minecraft.getInstance().getWindow();
        double f = Math.pow(1.15, scroll);
        int grown = (int) Math.round(height * f);
        if (grown == height) grown += scroll > 0 ? 1 : -1;
        int h = clamp(grown, 18, w.getGuiScaledHeight());
        width = clamp(Math.round(h * 1.6f), 28, w.getGuiScaledWidth());
        height = h;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
