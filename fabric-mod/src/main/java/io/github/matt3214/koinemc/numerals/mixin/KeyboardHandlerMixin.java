package io.github.matt3214.koinemc.numerals.mixin;

import io.github.matt3214.koinemc.numerals.KeyFallback;
import io.github.matt3214.koinemc.numerals.KoineNumerals;
import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {
    @ModifyVariable(method = "keyPress", at = @At("HEAD"), argsOnly = true)
    private KeyEvent koinenumerals$translate(KeyEvent event) {
        KeyEvent out = KeyFallback.translate(event);
        if (out != event && NumeralsConfig.get().inputDebug) {
            KoineNumerals.LOG.info("[input] Keyman backspace (scancode 255) -> Backspace");
        }
        return out;
    }

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void koinenumerals$keyPress(long window, int action, KeyEvent event, CallbackInfo ci) {
        boolean injected = KeyFallback.isInjecting();
        if (NumeralsConfig.get().inputDebug) {
            KoineNumerals.LOG.info("[input] key {} scancode {} action {} mods {}{}",
                    event.key(), event.scancode(), action, event.modifiers(), injected ? " (Keyman fix)" : "");
        }
        if (!injected && KeyFallback.onRealKey(event.key(), action)) {
            if (NumeralsConfig.get().inputDebug) KoineNumerals.LOG.info("[input]   dropped (already sent by the key fix)");
            ci.cancel();
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"))
    private void koinenumerals$charTyped(long window, CharacterEvent event, CallbackInfo ci) {
        if (NumeralsConfig.get().inputDebug) {
            KoineNumerals.LOG.info("[input] char U+{} '{}' mods {}",
                    Integer.toHexString(event.codepoint()).toUpperCase(), Character.toString(event.codepoint()), event.modifiers());
        }
    }
}
