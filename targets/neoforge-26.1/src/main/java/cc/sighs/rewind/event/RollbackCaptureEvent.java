package cc.sighs.rewind.event;

import cc.sighs.rewind.api.RollbackOperation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.Event;

/** All prepare listeners accepted. Capture under operation.id; an exception aborts shutdown. */
public final class RollbackCaptureEvent extends Event {
    public final MinecraftServer server;
    public final RollbackOperation operation;
    public RollbackCaptureEvent(MinecraftServer server, RollbackOperation operation) {
        this.server = server;
        this.operation = operation;
    }
}
