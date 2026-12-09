package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.Lens;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    /** Left Alt + E is the lens: the E must not also type into chat or a text box. */
    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void koinelens$noLensChar(long window, CharacterEvent ev, CallbackInfo ci) {
        if (Lens.isHeld()) ci.cancel();
    }
}
