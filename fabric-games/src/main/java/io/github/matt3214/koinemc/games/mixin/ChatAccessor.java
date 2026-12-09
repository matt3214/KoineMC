package io.github.matt3214.koinemc.games.mixin;

import java.util.List;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChatComponent.class)
public interface ChatAccessor {
    @Accessor("allMessages")
    List<GuiMessage> koinegames$allMessages();
}
