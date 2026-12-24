package cc.sighs.rewind.event;

import cc.sighs.rewind.api.RollbackOperation;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/** Fired on the OLD server thread. Only validate here; capture after all vetoes have run. */
public final class RollbackPrepareEvent extends Event implements ICancellableEvent {
    public enum Mode { INTEGRATED, LAN, DEDICATED }
    public final MinecraftServer server;
    public final RollbackOperation operation;
    public final Mode mode;
    private String reason = "Canceled by listener";

    public RollbackPrepareEvent(MinecraftServer server, RollbackOperation operation) {
        this.server = server;
        this.operation = operation;
        this.mode = server.isDedicatedServer() ? Mode.DEDICATED : server.isPublished() ? Mode.LAN : Mode.INTEGRATED;
    }
    public void reject(String message) { reason = message; setCanceled(true); }
    public String reason() { return reason; }
}
