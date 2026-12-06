package io.github.matt3214.koinemc.numerals.mixin;

import io.github.matt3214.koinemc.numerals.KeyFallback;
import io.github.matt3214.koinemc.numerals.KoineNumerals;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Inject(method = "handleKeybinds", at = @At("TAIL"))
    private void koinenumerals$keys(CallbackInfo ci) {
        KoineNumerals.handleKeys((Minecraft) (Object) this);
    }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void koinenumerals$pollKeys(boolean tick, CallbackInfo ci) {
        KeyFallback.poll((Minecraft) (Object) this);
    }
}
