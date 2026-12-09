package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.Lens;
import io.github.matt3214.koinemc.lens.LensLanguage;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Jade/WAILA builds its tooltip text during the client tick, so the tick also runs in
 * English while the lens key is held with no screen open.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Unique
    private boolean koinelens$english;

    @Inject(method = "tick", at = @At("HEAD"))
    private void koinelens$tickStart(CallbackInfo ci) {
        koinelens$english = Lens.hudEnglish();
        if (koinelens$english) LensLanguage.begin();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void koinelens$tickEnd(CallbackInfo ci) {
        if (koinelens$english) {
            koinelens$english = false;
            LensLanguage.end();
        }
    }
}
