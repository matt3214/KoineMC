package io.github.matt3214.koinemc.numerals;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class KoineNumerals implements ClientModInitializer {
    public static final String MOD_ID = "koinenumerals";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    public static KeyMapping toggleKey;

    @Override
    public void onInitializeClient() {
        NumeralsConfig.load();
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.koinenumerals.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, KeyMapping.Category.MISC));
    }

    /** Called every client tick from MinecraftMixin. */
    public static void handleKeys(Minecraft mc) {
        while (toggleKey != null && toggleKey.consumeClick()) {
            NumeralsConfig c = NumeralsConfig.get();
            c.enabled = !c.enabled;
            NumeralsConfig.save();
            mc.gui.setOverlayMessage(Component.translatable(
                    c.enabled ? "koinenumerals.toggle.on" : "koinenumerals.toggle.off"), false);
        }
    }
}
