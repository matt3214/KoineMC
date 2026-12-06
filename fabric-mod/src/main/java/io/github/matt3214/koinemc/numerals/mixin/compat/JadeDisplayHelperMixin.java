package io.github.matt3214.koinemc.numerals.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Jade draws the item counts in its tooltip itself (DisplayHelper
 * .renderGuiItemDecorations, via humanReadableNumber) instead of through
 * GuiGraphics.renderItemCount, so convert them here. Only applies when Jade
 * is installed.
 */
@Pseudo
@Mixin(targets = "snownee.jade.overlay.DisplayHelper", remap = false)
public abstract class JadeDisplayHelperMixin {
    @ModifyExpressionValue(method = "renderGuiItemDecorations", at = @At(value = "INVOKE",
            target = "Lsnownee/jade/overlay/DisplayHelper;humanReadableNumber(DLjava/lang/String;ZLjava/text/Format;)Ljava/lang/String;"))
    private static String koinenumerals$count(String count) {
        return convert(count);
    }

    @ModifyVariable(method = "renderGuiItemDecorations", at = @At("HEAD"), argsOnly = true)
    private static String koinenumerals$text(String text) {
        return text == null ? null : convert(text);
    }

    private static String convert(String s) {
        return NumeralsConfig.active(NumeralsConfig.get().itemCounts) ? NumeralsConfig.convert(s) : s;
    }
}
