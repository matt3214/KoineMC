package io.github.matt3214.koinemc.games.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The console's name in chat ("[Server: ...]", "[Server] ...") becomes Ὑπηρέτης, the
 * KoineMC word for a server. Translatable, so the English lens still shows "Server".
 */
@Mixin(MinecraftServer.class)
abstract class ServerNameMixin {
    @ModifyArg(method = "createCommandSourceStack",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/commands/CommandSourceStack;<init>(Lnet/minecraft/commands/CommandSource;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec2;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/server/permissions/PermissionSet;Ljava/lang/String;Lnet/minecraft/network/chat/Component;Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/world/entity/Entity;)V"),
        index = 6)
    private Component koinegames$serverName(Component original) {
        return Component.translatableWithFallback("koinegames.server", "Ὑπηρέτης");
    }
}
