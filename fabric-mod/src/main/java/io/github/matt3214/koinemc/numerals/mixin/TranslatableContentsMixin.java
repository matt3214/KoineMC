package io.github.matt3214.koinemc.numerals.mixin;

import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Numbers inside translated text: the %s arguments (durability, enchanting
 * costs, page numbers, attribute values) and digits in the translation itself.
 */
@Mixin(TranslatableContents.class)
public abstract class TranslatableContentsMixin {
    @Shadow @Nullable private Language decomposedWith;
    @Unique private int koinenumerals$generation = -1;

    /** Rebuild the cached text when the setting changes. */
    @Inject(method = "decompose", at = @At("HEAD"))
    private void koinenumerals$invalidate(CallbackInfo ci) {
        int gen = NumeralsConfig.generation();
        if (gen != koinenumerals$generation) {
            koinenumerals$generation = gen;
            decomposedWith = null;
        }
    }

    @ModifyArg(method = "getArgument", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/chat/FormattedText;of(Ljava/lang/String;)Lnet/minecraft/network/chat/FormattedText;"))
    private String koinenumerals$argument(String s) {
        return NumeralsConfig.active(NumeralsConfig.get().translatedText) ? NumeralsConfig.convert(s) : s;
    }

    @ModifyArg(method = "decomposeTemplate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/chat/FormattedText;of(Ljava/lang/String;)Lnet/minecraft/network/chat/FormattedText;"))
    private String koinenumerals$literal(String s) {
        return NumeralsConfig.active(NumeralsConfig.get().translatedText) ? NumeralsConfig.convert(s) : s;
    }
}
