package io.github.matt3214.koinemc.lens.mixin;

import io.github.matt3214.koinemc.lens.LensLanguage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Chat keeps its lines already wrapped (and so already translated) from when each message
 * arrived. While the lens / all-English draws, re-wrap the messages so translated ones (system
 * messages, advancements, deaths, commands...) come out in English, then put the Greek lines back.
 */
@Mixin(ChatComponent.class)
abstract class ChatComponentMixin {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private List<GuiMessage> allMessages;
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;

    @Shadow public abstract int getWidth();

    @Shadow public abstract double getScale();

    @Unique private List<GuiMessage.Line> koinelens$greek;

    @Inject(method = "render", at = @At("HEAD"))
    private void koinelens$english(GuiGraphics g, Font font, int tick, int mx, int my, boolean focused, boolean insert, CallbackInfo ci) {
        if (!LensLanguage.active() || allMessages.isEmpty()) return;
        koinelens$greek = new ArrayList<>(trimmedMessages);
        List<GuiMessage.Line> lines = new ArrayList<>();
        int width = Mth.floor(getWidth() / getScale());
        for (GuiMessage m : allMessages) { // newest first, like trimmedMessages
            List<FormattedCharSequence> split = m.splitLines(minecraft.font, width);
            for (int j = split.size() - 1; j >= 0; j--) {
                lines.add(new GuiMessage.Line(m.addedTime(), split.get(j), m.tag(), j == split.size() - 1));
                if (lines.size() >= 100) break;
            }
            if (lines.size() >= 100) break;
        }
        trimmedMessages.clear();
        trimmedMessages.addAll(lines);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void koinelens$greekAgain(CallbackInfo ci) {
        if (koinelens$greek == null) return;
        trimmedMessages.clear();
        trimmedMessages.addAll(koinelens$greek);
        koinelens$greek = null;
    }
}
