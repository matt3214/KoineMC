package io.github.matt3214.koinemc.games;

import io.github.matt3214.koinemc.games.mixin.ChatAccessor;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.util.ArrayListDeque;

/**
 * Client side: when a session ends, everything that reached the chat during it (guesses,
 * calls, results) and the guesses you typed (the up-arrow history) are taken out again,
 * so the game leaves no trace in your normal chat.
 */
public final class KoineGamesClient implements ClientModInitializer {
    private static boolean active;
    private static GuiMessage firstBefore;   // newest chat line before the session, or null
    private static String lastTypedBefore;   // newest typed line before the session, or null
    private static int typedBefore;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SessionPayload.TYPE,
            (payload, context) -> context.client().execute(() -> {
                if (payload.active()) begin(); else end();
            }));
    }

    private static void begin() {
        ChatComponent chat = Minecraft.getInstance().gui.getChat();
        List<GuiMessage> all = ((ChatAccessor) chat).koinegames$allMessages();
        firstBefore = all.isEmpty() ? null : all.get(0);
        ArrayListDeque<String> typed = chat.getRecentChat();
        typedBefore = typed.size();
        lastTypedBefore = typed.isEmpty() ? null : typed.get(typed.size() - 1);
        active = true;
    }

    private static void end() {
        if (!active) return;
        active = false;
        ChatComponent chat = Minecraft.getInstance().gui.getChat();
        List<GuiMessage> all = ((ChatAccessor) chat).koinegames$allMessages();
        // Newest lines are at the front: drop them until the line that was newest before.
        while (!all.isEmpty() && all.get(0) != firstBefore) all.remove(0);
        chat.rescaleChat();
        ArrayListDeque<String> typed = chat.getRecentChat();
        int keep = 0;
        for (int i = typed.size() - 1; i >= 0; i--) if (typed.get(i) == lastTypedBefore) { keep = i + 1; break; }
        if (lastTypedBefore == null) keep = 0;
        while (typed.size() > keep) typed.remove(typed.size() - 1);
    }
}
