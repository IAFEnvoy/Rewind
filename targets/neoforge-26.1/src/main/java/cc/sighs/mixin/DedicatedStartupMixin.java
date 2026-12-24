package cc.sighs.mixin;

import cc.sighs.rewind.api.StartupRecovery;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.Main;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Main.class)
public abstract class DedicatedStartupMixin {
    @ModifyExpressionValue(method = "main", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/LevelStorageSource;validateAndCreateAccess(Ljava/lang/String;)Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;"))
    private static LevelStorageAccess rewind$beforeLevelRead(LevelStorageAccess access) throws Exception {
        try {
            StartupRecovery.beforeLevelRead(access.getLevelDirectory().path());
            return access;
        } catch (Exception failure) {
            access.safeClose();
            throw new IllegalStateException("Rewind: refusing to load an incompletely restored world", failure);
        }
    }
}
