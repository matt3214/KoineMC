package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.LensLanguage;
import net.minecraft.client.resources.language.LanguageManager;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LanguageManager.class)
abstract class LanguageManagerMixin {
    @Inject(method = "onResourceManagerReload", at = @At("TAIL"))
    private void koinelens$invalidate(ResourceManager rm, CallbackInfo ci) {
        LensLanguage.invalidate();
    }
}
