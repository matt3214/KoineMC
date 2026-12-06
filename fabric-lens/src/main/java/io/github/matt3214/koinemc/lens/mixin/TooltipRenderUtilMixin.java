package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.TooltipBounds;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TooltipRenderUtil.class)
abstract class TooltipRenderUtilMixin {
    @Inject(method = "renderTooltipBackground", at = @At("HEAD"))
    private static void koinelens$record(GuiGraphics g, int x, int y, int w, int h, Identifier style, CallbackInfo ci) {
        TooltipBounds.record(x, y, w, h);
    }
}
