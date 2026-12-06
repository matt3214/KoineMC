package io.github.matt3214.koinemc.numerals.mixin;

import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/** Coordinates and everything else on the F3 screen. */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenOverlayMixin {
    @ModifyVariable(method = "renderLines", at = @At("HEAD"), argsOnly = true)
    private List<String> koinenumerals$lines(List<String> lines) {
        if (!NumeralsConfig.active(NumeralsConfig.get().debugScreen)) return lines;
        List<String> out = new ArrayList<>(lines.size());
        for (String s : lines) out.add(s == null ? null : NumeralsConfig.convert(s));
        return out;
    }
}
