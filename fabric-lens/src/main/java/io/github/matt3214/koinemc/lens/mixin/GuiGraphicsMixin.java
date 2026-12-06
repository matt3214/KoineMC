package io.github.matt3214.koinemc.lens.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.matt3214.koinemc.lens.Lens;
import io.github.matt3214.koinemc.lens.LensRenderer;
import io.github.matt3214.koinemc.lens.Lookups;
import io.github.matt3214.koinemc.lens.TooltipBounds;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphics.class)
abstract class GuiGraphicsMixin {
    @Unique private boolean koinelens$hideTooltip;

    /** The game allows one blur per frame; the lens redraw must not ask for a second. */
    @Inject(method = "blurBeforeThisStratum", at = @At("HEAD"), cancellable = true)
    private void koinelens$noSecondBlur(CallbackInfo ci) {
        if (LensRenderer.inLensPass) ci.cancel();
    }

    /*
     * While the lens is up, the Greek tooltip is left out of the normal pass: the lens shows the
     * English one, and only has to be as big as that (plus the pointer). Its box is still recorded.
     */
    @WrapOperation(method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil;renderTooltipBackground(Lnet/minecraft/client/gui/GuiGraphics;IIIILnet/minecraft/resources/Identifier;)V"))
    private void koinelens$background(GuiGraphics g, int x, int y, int w, int h, Identifier style, Operation<Void> original) {
        koinelens$hideTooltip = !LensRenderer.inLensPass && Lens.hidesTooltips();
        if (koinelens$hideTooltip) TooltipBounds.record(x, y, w, h);
        else original.call(g, x, y, w, h, style);
    }

    @WrapOperation(method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;renderText(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;II)V"))
    private void koinelens$text(ClientTooltipComponent c, GuiGraphics g, Font font, int x, int y, Operation<Void> original) {
        if (!koinelens$hideTooltip) original.call(c, g, font, x, y);
        else if (c instanceof ClientTextTooltipAccessor t) Lookups.tooltip(t.koinelens$text());
    }

    @WrapOperation(method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipComponent;renderImage(Lnet/minecraft/client/gui/Font;IIIILnet/minecraft/client/gui/GuiGraphics;)V"))
    private void koinelens$image(ClientTooltipComponent c, Font font, int x, int y, int w, int h, GuiGraphics g, Operation<Void> original) {
        if (!koinelens$hideTooltip) original.call(c, font, x, y, w, h, g);
    }
}
