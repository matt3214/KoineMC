package io.github.matt3214.koinemc.lens;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class KoineLens implements ClientModInitializer {
    public static final String MOD_ID = "koinelens";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    public static KeyMapping englishKey;
    public static KeyMapping lensKey;
    public static KeyMapping lookupKey;
    public static KeyMapping lexiconKey;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        englishKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.koinelens.all_english", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_ALT, cat));
        lensKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.koinelens.lens_alt", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_E, cat));
        lookupKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.koinelens.lookup", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_MIDDLE, cat));
        lexiconKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.koinelens.lexicon", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, cat));

        LensClient.init();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "lamp"), (g, t) -> Lamp.render(g));
        // Left Alt + E is the lens: don't let that E also open the inventory.
        ClientTickEvents.START_CLIENT_TICK.register(mc -> {
            if (!Lens.altDown()) return;
            for (KeyMapping m : mc.options.keyMappings) {
                if (m != lensKey && m.same(lensKey)) {
                    while (m.consumeClick()) { }
                }
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            Lamp.tick(mc);
            while (lexiconKey.consumeClick()) {
                if (mc.screen == null) mc.setScreen(new LexiconScreen(null));
            }
        });

        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            ScreenMouseEvents.allowMouseClick(screen).register((s, ev) -> {
                if (WordCard.isOpen()) {
                    if (WordCard.contains(ev.x(), ev.y())) return false;
                    WordCard.close();
                }
                if (lookupKey.matchesMouse(ev)) return !WordCard.openAt(ev.x(), ev.y());
                return true;
            });
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, ev) -> {
                // Left Alt + E: the lens, not "close inventory".
                if (Lens.altDown() && lensKey.matches(ev)) return false;
                if (WordCard.isOpen() && ev.isEscape()) {
                    WordCard.close();
                    return false;
                }
                if (lookupKey.matches(ev)) {
                    Minecraft m = Minecraft.getInstance();
                    double x = m.mouseHandler.getScaledXPos(m.getWindow());
                    double y = m.mouseHandler.getScaledYPos(m.getWindow());
                    return !WordCard.openAt(x, y);
                }
                return true;
            });
            ScreenMouseEvents.allowMouseScroll(screen).register((s, x, y, horizontal, vertical) -> {
                if (Lens.active()) {
                    Lens.resize(vertical);
                    return false;
                }
                return true;
            });
            ScreenEvents.afterRender(screen).register((s, g, x, y, d) -> Lamp.render(g));
            ScreenEvents.remove(screen).register(s -> WordCard.close());
        });
    }
}
