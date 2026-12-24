package cc.sighs.rewind.server;

import cc.sighs.rewind.api.RewindApi;
import cc.sighs.rewind.api.RollbackOperation;
import cc.sighs.rewind.event.*;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Server integration point. Voting and retained-item transactions belong to the host mod. */
public final class ServerRollback {
    private ServerRollback() {}

    public static net.minecraft.network.chat.Component disconnectReason() {
        return net.minecraft.network.chat.Component.translatableWithFallback("rewind.disconnect.rollback",
                "正在回档，请在服务器重新启动后再连接。");
    }

    public static RollbackOperation prepare(MinecraftServer server, String slot, String expectedId,
                                            String source, UUID player) throws IOException {
        if (!server.isSameThread()) throw new IllegalStateException("Expected server thread");
        Path root = RewindApi.worldRoot(server);
        RollbackOperation op = RollbackOperation.reserve(root, slot, expectedId, source, player);
        try {
            if ((server.isDedicatedServer() || server.isPublished()) && !RewindApi.isOnCurrentBranch(root, expectedId)) {
                op.cancel("Snapshot is not on the current branch");
                throw new IOException(op.detail());
            }
            RollbackPrepareEvent event = NeoForge.EVENT_BUS.post(new RollbackPrepareEvent(server, op));
            if (event.isCanceled()) {
                op.cancel(event.reason());
                throw new IOException(event.reason());
            }
            op.preflightOnline();
            NeoForge.EVENT_BUS.post(new RollbackCaptureEvent(server, op));
            op.prepared();
            // IntegratedServer.halt removes guests before PlayerList.removeAll sends its reason.
            if (!server.isDedicatedServer() && server.isPublished()) {
                for (var guest : java.util.List.copyOf(server.getPlayerList().getPlayers())) {
                    if (!server.isSingleplayerOwner(guest.nameAndId())) guest.connection.disconnect(disconnectReason());
                }
            }
            return op;
        } catch (Throwable error) {
            op.abort(error.toString());
            throw error;
        }
    }

    public static UUID shutdown(MinecraftServer server, String slot, String expectedId,
                                String source, UUID player) throws IOException {
        if (!server.isDedicatedServer()) throw new IOException("Use the integrated client to reopen this world");
        RollbackOperation op = prepare(server, slot, expectedId, source, player);
        try {
            op.persist();
            server.halt(false);
            return op.id;
        } catch (Throwable error) {
            op.abort(error.toString());
            Files.deleteIfExists(RollbackOperation.ticket(op.world));
            throw error;
        }
    }

    public static void started(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        Path world = RewindApi.worldRoot(server);
        Path ticket = RollbackOperation.ticket(world);
        RollbackOperation op = RollbackOperation.current(world);
        try {
            boolean managed = Files.exists(ticket);
            if (managed && (op == null || op.phase() != RollbackOperation.Phase.REOPENING))
                throw new IOException("Pending rewind was not processed before world load");
            if (op == null || op.phase() != RollbackOperation.Phase.REOPENING) return;
            if (!op.snapshotId.equals(RewindApi.describe(world, op.slot).snapshotId)) throw new IOException("Target changed");
            NeoForge.EVENT_BUS.post(new RollbackReadyEvent(server, op));
            if (managed) Files.delete(ticket);
            op.ready();
        } catch (Exception error) {
            if (op != null) op.abort(error.toString());
            throw new IllegalStateException("Rewind startup validation failed; do not admit players", error);
        }
    }
}
