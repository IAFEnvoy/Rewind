package cc.sighs.rewind.api;

import cc.sighs.rewind.snapshot.SnapshotLayout;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A path-scoped lease. The server thread, disk worker and replacement server are different owners in time. */
public final class RollbackOperation {
    public enum Phase { MUTATING, PREPARING, PREPARED, RESTORING_FILES, REOPENING, FILES_RESTORED, READY,
        CANCELED, INVALID_TARGET, PREPARE_FAILED, RESTORE_FAILED, REOPEN_FAILED }
    private static final Map<Path, RollbackOperation> ACTIVE = new ConcurrentHashMap<>();
    private static final Map<Path, RollbackOperation> LAST = new ConcurrentHashMap<>();
    public final UUID id;
    public final Path world;
    public final String slot, snapshotId, source;
    public final UUID initiator;
    private volatile Phase phase;
    private volatile boolean mayHaveChangedFiles;
    private boolean onlinePreflight;
    boolean onlinePreflight() { return onlinePreflight; }
    private volatile String detail = "";

    private RollbackOperation(UUID id, Path world, String slot, String snapshotId, String source, UUID initiator, Phase phase) {
        this.id = id;
        this.world = world;
        this.slot = slot;
        this.snapshotId = snapshotId;
        this.source = source == null ? "api" : source;
        this.initiator = initiator;
        this.phase = phase;
    }

    public Phase phase() { return phase; }
    public String detail() { return detail; }
    public boolean mayHaveChangedFiles() { return mayHaveChangedFiles; }
    public boolean active() { return ACTIVE.get(world) == this; }
    private static Path key(Path world) {
        try { return world.toRealPath(); }
        catch (IOException e) { return world.toAbsolutePath().normalize(); }
    }
    public static RollbackOperation current(Path world) { return ACTIVE.get(key(world)); }
    public static RollbackOperation last(Path world) { return LAST.get(key(world)); }
    public static Path ticket(Path world) { return SnapshotLayout.snapshotRoot(world).resolve("operation.properties"); }

    private RollbackOperation acquire() throws IOException {
        if (ACTIVE.putIfAbsent(world, this) != null) throw new IOException("World busy: " + world);
        return this;
    }
    static RollbackOperation mutate(Path world, String slot) throws IOException {
        return begin(world, slot, "", "mutation", null, Phase.MUTATING);
    }
    private static RollbackOperation begin(Path world, String slot, String snapshotId, String source, UUID player, Phase phase) throws IOException {
        Path path = key(world);
        if (Files.exists(ticket(path))) throw new IOException("Server handoff pending: " + path);
        return new RollbackOperation(UUID.randomUUID(), path, slot, snapshotId, source, player, phase).acquire();
    }
    static void release(RollbackOperation op) { ACTIVE.remove(op.world, op); }

    public static RollbackOperation reserve(Path world, String slot, String snapshotId, String source, UUID player) throws IOException {
        RollbackOperation op = begin(world, slot, snapshotId, source, player, Phase.PREPARING);
        try {
            op.validate();
            if (RewindApi.rollbackCooldownRemainingMillis(world) > 0) throw new IOException("Rollback cooldown");
            return op;
        } catch (IOException | RuntimeException e) {
            op.finish(Phase.INVALID_TARGET, e.toString());
            throw e;
        }
    }
    private void validate() throws IOException {
        if (!SnapshotContents.inspect(world, slot).snapshotId.equals(snapshotId)) throw new IOException("Snapshot replaced: " + slot);
    }
    private void require(Phase expected) {
        if (!active() || phase != expected) throw new IllegalStateException(id + ": expected " + expected + ", got " + phase);
    }
    public synchronized RollbackRequest preflightOnline() throws IOException {
        require(Phase.PREPARING);
        RollbackRequest request = new RollbackRequest(world, slot, source, false, RewindApi.describe(world, slot));
        cc.sighs.rewind.common.spi.RewindPlatform platform = cc.sighs.rewind.common.spi.RewindPlatforms.require();
        if (!platform.beforeRollback(request)) {
            cancel(request.cancelReason);
            throw new RollbackCanceledException(request.cancelReason);
        }
        onlineRequest = request;
        onlinePreflight = true;
        return request;
    }
    private RollbackRequest onlineRequest;
    RollbackRequest request() { return onlineRequest != null ? onlineRequest : new RollbackRequest(world, slot, source, false, RewindApi.describe(world, slot)); }
    public synchronized void prepared() { require(Phase.PREPARING); phase = Phase.PREPARED; }
    public synchronized void cancel(String reason) { require(Phase.PREPARING); finish(Phase.CANCELED, reason); }
    public synchronized void abort(String reason) {
        if (!active()) return;
        if (phase == Phase.RESTORING_FILES) throw new IllegalStateException("Disk worker still owns world");
        finish(phase == Phase.REOPENING ? Phase.REOPEN_FAILED : Phase.PREPARE_FAILED, reason);
    }
    public synchronized void ready() { require(Phase.REOPENING); finish(Phase.READY, ""); }
    private void finish(Phase result, String message) {
        detail = message;
        phase = result;
        LAST.put(world, this);
        release(this);
        cc.sighs.rewind.common.spi.RewindPlatform platform = cc.sighs.rewind.common.spi.RewindPlatforms.get();
        if (platform != null) {
            try { platform.rollbackFinished(this); }
            catch (Throwable error) { cc.sighs.rewind.common.RewindLog.LOGGER.error("Terminal listener failed: " + id, error); }
        }
    }
    public synchronized RewindResult restore() {
        require(Phase.PREPARED);
        phase = Phase.RESTORING_FILES;
        Path lock = world.resolve("session.lock");
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             java.nio.channels.FileLock held = channel.tryLock()) {
            if (held == null) throw new IOException("World still open");
            return restoreUnderLock();
        } catch (IOException | RuntimeException failure) {
            finish(Phase.RESTORE_FAILED, failure.toString());
            return RewindResult.failure(RewindResult.Kind.ROLLBACK, slot, failure);
        }
    }

    synchronized RewindResult restoreWithVanillaLock() {
        require(Phase.PREPARED);
        phase = Phase.RESTORING_FILES;
        return restoreUnderLock();
    }

    private RewindResult restoreUnderLock() {
        try {
            validate();
            RewindResult result = RewindApi.restoreReserved(this);
            if (result.success) phase = Phase.REOPENING;
            else finish(result.failure instanceof RollbackCanceledException ? Phase.CANCELED : Phase.RESTORE_FAILED, String.valueOf(result.failure));
            return result;
        } catch (Throwable failure) {
            finish(Phase.RESTORE_FAILED, failure.toString());
            return RewindResult.failure(RewindResult.Kind.ROLLBACK, slot, failure);
        }
    }
    void writing() { mayHaveChangedFiles = true; }
    void filesOnly() { require(Phase.REOPENING); finish(Phase.FILES_RESTORED, ""); }

    /** Atomic handoff from shutdown to the next dedicated server bootstrap. */
    public synchronized void persist() throws IOException {
        if (phase != Phase.PREPARED && phase != Phase.REOPENING) throw new IllegalStateException(phase.name());
        require(phase);
        Properties p = new Properties();
        p.setProperty("operation", id.toString());
        p.setProperty("snapshot", snapshotId);
        p.setProperty("slot", slot);
        p.setProperty("source", source);
        p.setProperty("phase", phase.name());
        p.setProperty("world", world.toString());
        if (initiator != null) p.setProperty("player", initiator.toString());
        Path file = ticket(world), tmp = file.resolveSibling("operation.tmp");
        try (java.io.OutputStream out = Files.newOutputStream(tmp)) { p.store(out, "Rewind (RBC Fork)"); }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    /** Drop only this process's lease. The persisted ticket still blocks all ordinary writers. */
    public synchronized void detach() {
        if (!Files.exists(ticket(world))) throw new IllegalStateException("No persisted handoff");
        release(this);
    }

    public static RollbackOperation resume(Path world, Phase expected) throws IOException {
        Properties p = new Properties();
        try (java.io.InputStream in = Files.newInputStream(ticket(world))) { p.load(in); }
        if ((expected != Phase.PREPARED && expected != Phase.REOPENING) || !expected.name().equals(p.getProperty("phase"))
                || !key(world).toString().equals(p.getProperty("world"))) throw new IOException("Wrong world or phase for handoff");
        RollbackOperation op = new RollbackOperation(UUID.fromString(p.getProperty("operation")), key(world), p.getProperty("slot"),
                p.getProperty("snapshot"), p.getProperty("source"), p.containsKey("player") ? UUID.fromString(p.getProperty("player")) : null, expected);
        op.validate();
        op.onlinePreflight = true;
        op.mayHaveChangedFiles = expected == Phase.REOPENING;
        return op.acquire();
    }
}
