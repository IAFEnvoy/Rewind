package cc.sighs.rewind.event;

import cc.sighs.rewind.api.RollbackOperation;
import net.neoforged.bus.api.Event;

/** Terminal outcome on the completing thread. Do not assume that a server or a player exists. */
public final class RollbackFinishedEvent extends Event {
    public final RollbackOperation operation;
    public RollbackFinishedEvent(RollbackOperation operation) {
        this.operation = operation;
    }
}
