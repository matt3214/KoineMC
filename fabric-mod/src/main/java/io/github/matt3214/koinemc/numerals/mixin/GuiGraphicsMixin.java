package io.github.matt3214.koinemc.numerals.mixin;

import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Item stack counts in slots and on the hotbar. */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsMixin {
    @ModifyVariable(method = "renderItemCount", at = @At("STORE"), ordinal = 1)
    private String koinenumerals$count(String count) {
        return NumeralsConfig.active(NumeralsConfig.get().itemCounts) ? NumeralsConfig.convert(count) : count;
    }
}
