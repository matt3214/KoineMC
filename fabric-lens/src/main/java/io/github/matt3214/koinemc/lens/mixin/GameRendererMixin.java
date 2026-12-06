package io.github.matt3214.koinemc.lens.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import io.github.matt3214.koinemc.lens.Lens;
import io.github.matt3214.koinemc.lens.LensLanguage;
import io.github.matt3214.koinemc.lens.LensRenderer;
import io.github.matt3214.koinemc.lens.TextCapture;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/state/GuiRenderState;reset()V", shift = At.Shift.AFTER))
    private void koinelens$beginCapture(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        TextCapture.begin();
    }

    /** With no screen open, the whole HUD (including Jade/WAILA) is drawn in English while the key is held. */
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V"))
    private void koinelens$hud(Gui gui, GuiGraphics g, DeltaTracker delta, Operation<Void> original) {
        if (Lens.hudEnglish()) {
            LensLanguage.begin();
            try {
                original.call(gui, g, delta);
            } finally {
                LensLanguage.end();
            }
        } else {
            original.call(gui, g, delta);
        }
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void koinelens$lens(DeltaTracker delta, boolean renderLevel, CallbackInfo ci, @Local GuiGraphics g) {
        LensRenderer.render(g, delta);
    }
}
