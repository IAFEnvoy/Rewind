package cc.sighs.rewind.event;

import cc.sighs.rewind.api.RollbackOperation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.Event;

/** New server thread, levels and SavedData accessible. NOT a player login or a retention receipt. */
public final class RollbackReadyEvent extends Event {
    public final MinecraftServer server;
    public final RollbackOperation operation;
    public RollbackReadyEvent(MinecraftServer server, RollbackOperation operation) {
        this.server = server;
        this.operation = operation;
    }
}
