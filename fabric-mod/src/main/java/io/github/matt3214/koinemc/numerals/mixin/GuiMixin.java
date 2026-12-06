package io.github.matt3214.koinemc.numerals.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.matt3214.koinemc.numerals.NumeralsConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.contextualbar.ContextualBarRenderer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The experience level above the hotbar. Mirrors ContextualBarRenderer.renderExperienceLevel. */
@Mixin(Gui.class)
public abstract class GuiMixin {
    @WrapOperation(method = "renderHotbarAndDecorations", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;renderExperienceLevel(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;I)V"))
    private void koinenumerals$xpLevel(GuiGraphics g, Font font, int level, Operation<Void> original) {
        if (!NumeralsConfig.active(NumeralsConfig.get().xpLevel)) {
            original.call(g, font, level);
            return;
        }
        Component c = Component.translatable("gui.experience.level", NumeralsConfig.number(level));
        int x = (g.guiWidth() - font.width(c)) / 2;
        int y = g.guiHeight() - 24 - 9 - 2;
        g.drawString(font, c, x + 1, y, 0xFF000000, false);
        g.drawString(font, c, x - 1, y, 0xFF000000, false);
        g.drawString(font, c, x, y + 1, 0xFF000000, false);
        g.drawString(font, c, x, y - 1, 0xFF000000, false);
        g.drawString(font, c, x, y, 0xFF80FF20, false);
    }
}
