package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.TextCapture;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.gui.render.state.GuiTextRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderState.class)
abstract class GuiRenderStateMixin {
    @Inject(method = "submitText", at = @At("HEAD"))
    private void koinelens$capture(GuiTextRenderState state, CallbackInfo ci) {
        TextCapture.add(state);
    }
}
