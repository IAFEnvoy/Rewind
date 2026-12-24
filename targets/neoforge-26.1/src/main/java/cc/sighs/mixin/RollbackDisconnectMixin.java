package cc.sighs.mixin;

import cc.sighs.rewind.api.RewindApi;
import cc.sighs.rewind.api.RollbackOperation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(PlayerList.class)
public abstract class RollbackDisconnectMixin {
    @Shadow public abstract MinecraftServer getServer();

    @ModifyArg(method = "removeAll", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;disconnect(Lnet/minecraft/network/chat/Component;)V"), index = 0)
    private Component rewind$shutdownReason(Component original) {
        RollbackOperation op = RollbackOperation.current(RewindApi.worldRoot(getServer()));
        if (op == null || op.phase() != RollbackOperation.Phase.PREPARED) return original;
        return cc.sighs.rewind.server.ServerRollback.disconnectReason();
    }
}
