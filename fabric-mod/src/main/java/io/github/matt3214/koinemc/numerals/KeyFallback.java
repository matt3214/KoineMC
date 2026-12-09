package io.github.matt3214.koinemc.numerals;

import com.mojang.blaze3d.platform.InputConstants;
import com.sun.jna.Library;
import com.sun.jna.Native;
import io.github.matt3214.koinemc.numerals.mixin.KeyboardHandlerAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

/**
 * Makes controls work while a Keyman keyboard (or any input method that
 * swallows letter keys and sends Unicode text instead) is active on Windows.
 *
 * Keyman eats the physical keystroke for every key its keyboard maps (all the
 * letters, for a Greek layout) and sends a VK_PACKET carrying the Greek letter
 * instead. GLFW reports that as an unknown key, so W, E, T, Q, 1–9 and the
 * rest never reach Minecraft. Windows still records the physical key in its
 * asynchronous key state, so each frame we read that for every printable key
 * and, where GLFW has not reported the key, hand Minecraft the press and
 * release ourselves. A key must be down for two frames in a row before we
 * act, and a late real press from GLFW for a key we already pressed is
 * swallowed, so ordinary keyboards never get a double press.
 */
public final class KeyFallback {
    private static final boolean WINDOWS = Util.getPlatform() == Util.OS.WINDOWS;
    /** Dev-only: pretend letters are swallowed, to exercise this on Linux. */
    private static final boolean SIMULATE = Boolean.getBoolean("koinenumerals.simulateKeyman");

    private static final int[] KEYS = buildKeys();
    private static final int SIZE = GLFW.GLFW_KEY_LAST + 1;
    private static final boolean[] glfwDown = new boolean[SIZE];
    private static final boolean[] synthDown = new boolean[SIZE];
    private static final boolean[] simulatedPhysical = new boolean[SIZE];
    private static final int[] pending = new int[SIZE];
    private static final long[] pressedAt = new long[SIZE];
    private static final long[] lastRepeat = new long[SIZE];
    private static final long REPEAT_DELAY_MS = 500, REPEAT_RATE_MS = 33;
    private static final int[] vkCache = new int[SIZE];
    private static boolean injecting;
    private static boolean failed;
    private static int logged;

    private interface User32 extends Library {
        short GetAsyncKeyState(int vKey);
        int MapVirtualKeyW(int uCode, int uMapType);
    }

    private static User32 user32;

    private interface Imm32 extends Library {
        boolean ImmAssociateContextEx(com.sun.jna.Pointer hWnd, com.sun.jna.Pointer hIMC, int dwFlags);
    }

    private static boolean imeDetached;
    private static final boolean[] lastPhys = new boolean[SIZE];

    private KeyFallback() {}

    private static int[] buildKeys() {
        java.util.List<Integer> k = new java.util.ArrayList<>();
        // Keyman sends Space as a Unicode packet too, so jump never registered.
        k.add(GLFW.GLFW_KEY_SPACE);
        k.add(GLFW.GLFW_KEY_APOSTROPHE);
        for (int c = GLFW.GLFW_KEY_COMMA; c <= GLFW.GLFW_KEY_9; c++) k.add(c);
        k.add(GLFW.GLFW_KEY_SEMICOLON);
        k.add(GLFW.GLFW_KEY_EQUAL);
        for (int c = GLFW.GLFW_KEY_A; c <= GLFW.GLFW_KEY_RIGHT_BRACKET; c++) k.add(c);
        k.add(GLFW.GLFW_KEY_GRAVE_ACCENT);
        k.add(GLFW.GLFW_KEY_WORLD_1);
        k.add(GLFW.GLFW_KEY_WORLD_2);
        return k.stream().mapToInt(Integer::intValue).toArray();
    }

    private static boolean enabled() {
        return (WINDOWS || SIMULATE) && !failed && NumeralsConfig.get().keyFix;
    }

    public static boolean isInjecting() { return injecting; }

    /**
     * Keyman deletes text by sending VK_BACK with scancode 0xFF. GLFW finds no
     * key for that scancode and reports GLFW_KEY_UNKNOWN, so Minecraft never
     * deleted anything: replacing ι with ὶ left "ιὶ", and Backspace (which
     * Keyman takes over while it remembers typed letters) seemed to skip.
     * Turn those events back into Backspace.
     */
    public static KeyEvent translate(KeyEvent e) {
        if (enabledAnywhere() && e.key() == GLFW.GLFW_KEY_UNKNOWN && e.scancode() == 0xFF) {
            return new KeyEvent(GLFW.GLFW_KEY_BACKSPACE, GLFW.glfwGetKeyScancode(GLFW.GLFW_KEY_BACKSPACE), e.modifiers());
        }
        return e;
    }

    private static boolean enabledAnywhere() {
        return NumeralsConfig.get().keyFix;
    }

    public static boolean isSynthDown(int key) {
        return key >= 0 && key < SIZE && synthDown[key];
    }

    /**
     * Called for every real key event from GLFW, before Minecraft sees it.
     * Returns true to drop the event.
     */
    public static boolean onRealKey(int key, int action) {
        if (key < 0 || key >= SIZE) return false;
        if (SIMULATE && isWatched(key)) {
            // Pretend Keyman ate it: remember the physical state, drop the event.
            simulatedPhysical[key] = action != GLFW.GLFW_RELEASE;
            return true;
        }
        if (action == GLFW.GLFW_PRESS) {
            if (synthDown[key]) return true; // we already pressed it
            glfwDown[key] = true;
        } else if (action == GLFW.GLFW_RELEASE) {
            glfwDown[key] = false;
            if (synthDown[key]) synthDown[key] = false;
        } else if (synthDown[key]) {
            return true; // repeats for a key we own
        }
        return false;
    }

    private static boolean isWatched(int key) {
        for (int k : KEYS) if (k == key) return true;
        return false;
    }

    /** Called once per frame on the render thread. */
    public static void poll(Minecraft mc) {
        if (!enabled()) return;
        try {
            if (WINDOWS && !imeDetached && NumeralsConfig.get().detachIme) {
                imeDetached = true;
                long hwnd = org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(mc.getWindow().handle());
                Imm32 imm = Native.load("imm32", Imm32.class);
                boolean ok = imm.ImmAssociateContextEx(new com.sun.jna.Pointer(hwnd), null, 0);
                KoineNumerals.LOG.info("Keyman key fix: detached the input-method context from the game window ({})", ok ? "ok" : "failed");
            }
            if (!mc.isWindowActive()) {
                for (int key : KEYS) if (synthDown[key]) send(mc, key, GLFW.GLFW_RELEASE);
                return;
            }
            for (int key : KEYS) {
                boolean phys = physicalDown(key);
                if (NumeralsConfig.get().inputDebug && phys != lastPhys[key]) {
                    KoineNumerals.LOG.info("[input] physical {} {} (glfwDown={}, ours={})",
                            key, phys ? "down" : "up", glfwDown[key], synthDown[key]);
                }
                lastPhys[key] = phys;
                if (phys && !glfwDown[key] && !synthDown[key]) {
                    if (++pending[key] >= 2) {
                        pending[key] = 0;
                        send(mc, key, GLFW.GLFW_PRESS);
                    }
                } else {
                    pending[key] = 0;
                    if (!phys && synthDown[key]) {
                        send(mc, key, GLFW.GLFW_RELEASE);
                    } else if (phys && synthDown[key] && key == GLFW.GLFW_KEY_BACKSPACE) {
                        long now = Util.getMillis();
                        if (now - pressedAt[key] >= REPEAT_DELAY_MS && now - lastRepeat[key] >= REPEAT_RATE_MS) {
                            lastRepeat[key] = now;
                            send(mc, key, GLFW.GLFW_REPEAT);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            failed = true;
            KoineNumerals.LOG.error("Keyman key fix disabled after an error", t);
        }
    }

    private static boolean physicalDown(int key) {
        if (SIMULATE) return simulatedPhysical[key];
        int vk = vk(key);
        return vk != 0 && (user32().GetAsyncKeyState(vk) & 0x8000) != 0;
    }

    private static int mods() {
        if (SIMULATE) return 0;
        int m = 0;
        if ((user32().GetAsyncKeyState(0x10) & 0x8000) != 0) m |= GLFW.GLFW_MOD_SHIFT;
        if ((user32().GetAsyncKeyState(0x11) & 0x8000) != 0) m |= GLFW.GLFW_MOD_CONTROL;
        if ((user32().GetAsyncKeyState(0x12) & 0x8000) != 0) m |= GLFW.GLFW_MOD_ALT;
        return m;
    }

    private static void send(Minecraft mc, int key, int action) {
        synthDown[key] = action != GLFW.GLFW_RELEASE;
        if (action == GLFW.GLFW_PRESS) pressedAt[key] = Util.getMillis();
        int scancode = GLFW.glfwGetKeyScancode(key);
        if (NumeralsConfig.get().inputDebug || (logged < 20 && action != GLFW.GLFW_REPEAT)) {
            logged++;
            KoineNumerals.LOG.info("Keyman key fix: sending {} {} (scancode {})",
                    action == GLFW.GLFW_PRESS ? "press" : action == GLFW.GLFW_REPEAT ? "repeat" : "release",
                    key == GLFW.GLFW_KEY_BACKSPACE ? "backspace" : key == GLFW.GLFW_KEY_SPACE ? "space" : GLFW.glfwGetKeyName(key, scancode), scancode);
        }
        injecting = true;
        try {
            ((KeyboardHandlerAccessor) mc.keyboardHandler).koinenumerals$keyPress(
                    mc.getWindow().handle(), action, new KeyEvent(key, scancode, mods()));
        } finally {
            injecting = false;
        }
        if (action == GLFW.GLFW_RELEASE) {
            // Minecraft re-reads held keys from GLFW when a screen closes; keep it honest.
            InputConstants.Key k = InputConstants.Type.KEYSYM.getOrCreate(key);
            net.minecraft.client.KeyMapping.set(k, false);
        }
    }

    private static User32 user32() {
        if (user32 == null) user32 = Native.load("user32", User32.class);
        return user32;
    }

    /** Windows virtual-key code for a GLFW key, through its scancode so any base layout works. */
    private static int vk(int key) {
        int v = vkCache[key];
        if (v != 0) return v < 0 ? 0 : v;
        int sc = GLFW.glfwGetKeyScancode(key);
        v = sc > 0 ? user32().MapVirtualKeyW(sc, 3 /* MAPVK_VSC_TO_VK_EX */) : 0;
        if (v == 0) v = fallbackVk(key);
        vkCache[key] = v == 0 ? -1 : v;
        return v;
    }

    private static int fallbackVk(int key) {
        if ((key >= GLFW.GLFW_KEY_0 && key <= GLFW.GLFW_KEY_9) || (key >= GLFW.GLFW_KEY_A && key <= GLFW.GLFW_KEY_Z)) return key;
        return switch (key) {
            case GLFW.GLFW_KEY_SEMICOLON -> 0xBA;
            case GLFW.GLFW_KEY_EQUAL -> 0xBB;
            case GLFW.GLFW_KEY_COMMA -> 0xBC;
            case GLFW.GLFW_KEY_MINUS -> 0xBD;
            case GLFW.GLFW_KEY_PERIOD -> 0xBE;
            case GLFW.GLFW_KEY_SLASH -> 0xBF;
            case GLFW.GLFW_KEY_GRAVE_ACCENT -> 0xC0;
            case GLFW.GLFW_KEY_LEFT_BRACKET -> 0xDB;
            case GLFW.GLFW_KEY_BACKSLASH -> 0xDC;
            case GLFW.GLFW_KEY_RIGHT_BRACKET -> 0xDD;
            case GLFW.GLFW_KEY_APOSTROPHE -> 0xDE;
            case GLFW.GLFW_KEY_WORLD_2 -> 0xE2;
            case GLFW.GLFW_KEY_BACKSPACE -> 0x08;
            case GLFW.GLFW_KEY_SPACE -> 0x20;
            default -> 0;
        };
    }
}
