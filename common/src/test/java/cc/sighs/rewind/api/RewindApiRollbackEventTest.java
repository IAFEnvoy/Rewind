package cc.sighs.rewind.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import cc.sighs.rewind.common.spi.FlushOutcome;
import cc.sighs.rewind.common.spi.RewindPlatform;
import cc.sighs.rewind.common.spi.RewindPlatforms;
import cc.sighs.rewind.common.spi.RollbackOutcome;
import cc.sighs.rewind.snapshot.SnapshotIndex;
import cc.sighs.rewind.snapshot.SnapshotLayout;
import cc.sighs.rewind.snapshot.SnapshotMeta;

/**
 * {@link RewindApi} 两个回溯入口与「开始 / 结束」钩子（加载器事件那一层）的接线。
 *
 * <p>守着三件事：开始钩子能取消——取消之后引擎一次都不跑、没有结束钩子、返回的失败里是
 * {@link RollbackCanceledException}；不取消时结束钩子拿到同一个请求对象与真实结果（成功失败都有）；
 * 只覆盖文件那条路在没有装平台实现时跳过事件、照旧干活。
 */
class RewindApiRollbackEventTest {

    @TempDir
    Path tempRoot;

    private Path world;

    @AfterEach
    void uninstallPlatform() {
        RewindPlatforms.install(null);
    }

    /** 假平台：只把这条链路用得上的方法做出来，另外记下引擎与两个钩子的调用痕迹。 */
    private final class FakePlatform implements RewindPlatform {
        int engineCalls;
        RollbackRequest seen;
        RollbackRequest reportedRequest;
        RewindResult reported;
        boolean cancel;
        String reason = "";
        Exception engineFailure;
        RollbackOutcome outcome = new RollbackOutcome("copied=0", 0, 0, 0, 1L);

        FakePlatform() {
            RewindPlatforms.install(this);
        }

        @Override
        public String modVersion() {
            return "test";
        }

        @Override
        public Path worldRoot(Object server) {
            return world;
        }

        @Override
        public boolean isSameThread(Object server) {
            return true;
        }

        @Override
        public boolean isDedicatedServer(Object server) {
            return false;
        }

        @Override
        public boolean isPublished(Object server) {
            return false;
        }

        @Override
        public boolean hasPlayers(Object server) {
            return false;
        }

        @Override
        public FlushOutcome flushForCheckpoint(Object server, String slot, String source) {
            SnapshotMeta meta = new SnapshotMeta();
            meta.slot = slot;
            meta.savedAtMillis = 100;
            return new FlushOutcome(world, meta, java.util.Collections.emptyList());
        }

        @Override
        public boolean supportsInPlaceRollback() {
            return true;
        }

        @Override
        public RollbackOutcome rollbackInPlace(Object server, Path worldRoot, String slot) throws Exception {
            engineCalls++;
            if (engineFailure != null) {
                throw engineFailure;
            }
            return outcome;
        }

        @Override
        public ClassLoader modClassLoader(String modId) {
            return null;
        }

        @Override
        public boolean beforeRollback(RollbackRequest request) {
            seen = request;
            if (cancel) {
                request.cancelReason = reason;
            }
            return !cancel;
        }

        @Override
        public void afterRollback(RollbackRequest request, RewindResult result) {
            reportedRequest = request;
            reported = result;
        }
    }

    private Path freshWorld() throws IOException {
        world = Files.createDirectories(tempRoot.resolve("world"));
        return world;
    }

    /** 往索引里写一条完整的槽位。 */
    private static void writeMeta(Path worldRoot, String slot) throws IOException {
        Path file = SnapshotLayout.indexFile(worldRoot);
        SnapshotIndex index = SnapshotIndex.load(file);
        SnapshotMeta meta = new SnapshotMeta();
        meta.slot = slot;
        meta.status = SnapshotLayout.STATUS_COMPLETE;
        meta.savedAtMillis = 100L;
        index.put(meta, slot);
        index.save(file);
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Test
    void aCancelledRollbackNeverRunsTheEngine() throws IOException {
        freshWorld();
        writeMeta(world, "s1");
        FakePlatform platform = new FakePlatform();
        platform.cancel = true;
        platform.reason = "正在打 BOSS";

        RewindResult result = RewindApi.rollbackInPlace("server", "s1", "key");

        assertFalse(result.success);
        assertTrue(result.failure instanceof RollbackCanceledException, String.valueOf(result.failure));
        assertEquals("正在打 BOSS", result.failure.getMessage());
        assertNotNull(platform.seen, "开始钩子应该先拿到请求");
        assertEquals("s1", platform.seen.slot);
        assertEquals("key", platform.seen.source);
        assertTrue(platform.seen.inPlace);
        assertNotNull(platform.seen.meta, "监听者要能看到目标存档点的元数据");
        assertEquals(0, platform.engineCalls, "被取消就不该动引擎");
        assertNull(platform.reported, "没有开始就没有结束");
    }

    @Test
    void aCancelWithoutAReasonGetsADefaultOne() throws IOException {
        freshWorld();
        FakePlatform platform = new FakePlatform();
        platform.cancel = true;

        RewindResult result = RewindApi.rollbackInPlace("server", "quick");

        assertTrue(result.failure instanceof RollbackCanceledException);
        assertEquals("canceled by a listener", result.failure.getMessage());
        assertEquals("api", platform.seen.source, "没写来源时按 api 记");
    }

    @Test
    void theEndHookSeesTheSameRequestAndTheResult() throws IOException {
        freshWorld();
        writeMeta(world, "s1");
        FakePlatform platform = new FakePlatform();
        platform.outcome = new RollbackOutcome("copied=3 skipped=1", 3, 1, 4, 12L);

        RewindResult result = RewindApi.rollbackInPlace("server", "s1", "command");

        assertTrue(result.success, String.valueOf(result.failure));
        assertEquals(1, platform.engineCalls);
        assertSame(platform.seen, platform.reportedRequest, "同一次回溯复用同一个请求对象");
        assertSame(result, platform.reported);
        assertEquals(3, platform.reported.copiedFiles);
        assertEquals(12L, platform.reported.millis);
    }

    @Test
    void aFailedEngineStillReportsTheEnd() throws IOException {
        freshWorld();
        FakePlatform platform = new FakePlatform();
        platform.engineFailure = new IOException("engine blew up");

        RewindResult result = RewindApi.rollbackInPlace("server", "s1");

        assertFalse(result.success);
        assertNotNull(platform.reported, "失败了也要有一次结束");
        assertFalse(platform.reported.success);
        assertSame(result, platform.reported);
    }

    @Test
    void aCancelledFileRestoreLeavesTheWorldAlone() throws IOException {
        Path worldRoot = freshWorld();
        write(worldRoot.resolve("level.dat"), "current");
        write(SnapshotLayout.slotDir(worldRoot, "s1").resolve("level.dat"), "snapshot");
        writeFileIndex(worldRoot);
        FakePlatform platform = new FakePlatform();
        platform.cancel = true;

        RewindResult result = RewindApi.restoreFiles(worldRoot, "s1", "repair");

        assertFalse(result.success);
        assertTrue(result.failure instanceof RollbackCanceledException);
        assertEquals("repair", platform.seen.source);
        assertFalse(platform.seen.inPlace, "只覆盖文件那条路 inPlace=false");
        assertEquals("current", read(worldRoot.resolve("level.dat")), "取消就一个文件都不该动");
    }

    @Test
    void theFileRestoreStillWorksWithoutAPlatform() throws IOException {
        Path worldRoot = freshWorld();
        write(worldRoot.resolve("level.dat"), "current");
        write(SnapshotLayout.slotDir(worldRoot, "s1").resolve("level.dat"), "snapshot");
        writeFileIndex(worldRoot);
        RewindPlatforms.install(null);

        RewindResult result = RewindApi.restoreFiles(worldRoot, "s1", "repair");

        assertTrue(result.success, String.valueOf(result.failure));
        assertEquals("snapshot", read(worldRoot.resolve("level.dat")));
    }

    private void writeFileIndex(Path worldRoot) throws IOException {
        SnapshotMeta meta = new SnapshotMeta();
        meta.status = SnapshotLayout.STATUS_COMPLETE;
        meta.fileCount = 1;
        SnapshotIndex index = SnapshotIndex.empty();
        index.put(meta, "s1");
        index.save(SnapshotLayout.indexFile(worldRoot));
        cc.sighs.rewind.snapshot.SnapshotManifest files = cc.sighs.rewind.snapshot.SnapshotManifest.empty();
        files.put("level.dat", 8, 0);
        files.save(SnapshotLayout.manifestFile(worldRoot, "s1"));
    }

    @Test void leasePinsSlotAndWorldAcrossHandoff() throws Exception {
        freshWorld();
        new FakePlatform();
        write(world.resolve("level.dat"), "past");
        write(world.resolve("players/data/a.dat"), "old");
        write(world.resolve("dimensions/test/other/data/story.dat"), "old");
        write(world.resolve("rbcc_preserved/state.dat"), "balance");
        SnapshotMeta first = RewindApi.createCheckpoint("server", "s1").meta;
        SnapshotMeta next = RewindApi.createCheckpoint("server", "s1").meta;
        assertFalse(first.snapshotId.equals(next.snapshotId));
        assertEquals(first.snapshotId, next.parentSnapshotId);
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
            () -> RollbackOperation.reserve(world, "s1", first.snapshotId, "test", null));
        SnapshotContents view = SnapshotContents.inspect(world, "s1");
        assertTrue(view.hasDirectory("players/data"));
        assertTrue(view.contains("dimensions/test/other/data/story.dat"));
        assertFalse(view.hasDirectory("rbcc_preserved"));
        write(world.resolve("level.dat"), "next");
        write(world.resolve("rbcc_preserved/state.dat"), "kept");
        write(world.resolve("players/data/late.dat"), "future");
        RollbackOperation op = RollbackOperation.reserve(world, "s1", next.snapshotId, "test", java.util.UUID.randomUUID());
        assertFalse(RewindApi.createCheckpoint("server", "s1").success);
        assertFalse(RewindApi.deleteCheckpoint(world, "s1"));
        assertFalse(RewindApi.renameCheckpoint(world, "s1", "renamed"));
        assertFalse(RewindApi.restoreFiles(world, "s1").success);
        op.prepared();
        op.persist();
        op.detach();
        assertTrue(RewindApi.isBusy(world));
        RewindPlatforms.install(null);
        RollbackOperation disk = RollbackOperation.resume(world, RollbackOperation.Phase.PREPARED);
        assertTrue(disk.restore().success);
        disk.persist();
        disk.detach();
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
            () -> RollbackOperation.resume(world, RollbackOperation.Phase.PREPARED));
        RollbackOperation reopened = RollbackOperation.resume(world, RollbackOperation.Phase.REOPENING);
        assertEquals(op.id, reopened.id);
        assertEquals(op.initiator, reopened.initiator);
        Files.delete(RollbackOperation.ticket(world));
        reopened.ready();
        assertFalse(RewindApi.isBusy(world));
        assertEquals("past", read(world.resolve("level.dat")));
        assertFalse(Files.exists(world.resolve("players/data/late.dat")));
        assertEquals("kept", read(world.resolve("rbcc_preserved/state.dat")));
        assertEquals(RollbackOperation.Phase.READY, RollbackOperation.last(world).phase());
    }

    @Test void missingPayloadDoesNotTouchWorld() throws Exception {
        freshWorld();
        new FakePlatform();
        write(world.resolve("level.dat"), "old");
        RewindApi.createCheckpoint("server", "s1");
        write(world.resolve("level.dat"), "future");
        Files.delete(SnapshotLayout.slotDir(world, "s1").resolve("level.dat"));
        assertFalse(RewindApi.restoreFiles(world, "s1").success);
        assertFalse(RollbackOperation.last(world).mayHaveChangedFiles());
        assertEquals("future", read(world.resolve("level.dat")));
    }

    @Test void snapshotAttributesAndBranchLinksSurviveAnOverwrite() throws Exception {
        freshWorld();
        new FakePlatform();
        write(world.resolve("level.dat"), "past");
        assertFalse(RewindApi.createCheckpoint("server", "blocks").success);
        assertFalse(RewindApi.createCheckpoint("server", "s1", "test", java.util.Collections.singletonMap("invalid", "v")).success);
        SnapshotMeta first = RewindApi.createCheckpoint("server", "s1", "test", java.util.Collections.singletonMap("example:profile", "trial")).meta;
        assertEquals("trial", RewindApi.describe(world, "s1").attributes.get("example:profile"));
        SnapshotMeta future = RewindApi.createCheckpoint("server", "s2").meta;
        assertTrue(RewindApi.isOnCurrentBranch(world, first.snapshotId));
        assertTrue(RewindApi.restoreFiles(world, "s1").success);
        assertFalse(RewindApi.isOnCurrentBranch(world, future.snapshotId));
        RewindApi.createCheckpoint("server", "s1");
        assertTrue(RewindApi.describe(world, "s1").attributes.isEmpty());
        assertTrue(RewindApi.isOnCurrentBranch(world, first.snapshotId));
    }

    @Test void openWorldLockPreventsFileRestore() throws Exception {
        freshWorld();
        new FakePlatform();
        write(world.resolve("level.dat"), "past");
        RewindApi.createCheckpoint("server", "s1");
        write(world.resolve("level.dat"), "future");
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(world.resolve("session.lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
             java.nio.channels.FileLock lock = channel.lock()) {
            assertFalse(RewindApi.restoreFiles(world, "s1").success);
            assertFalse(RollbackOperation.last(world).mayHaveChangedFiles());
            assertEquals("future", read(world.resolve("level.dat")));
        }
    }

    @Test void nextStartRestoresOnceAndPreservesPreRestoreBackup() throws Exception {
        freshWorld();
        new FakePlatform();
        StartupRecovery.beforeLevelRead(world);
        write(world.resolve("level.dat"), "past");
        SnapshotMeta target = RewindApi.createCheckpoint("server", "s1").meta;
        write(world.resolve("level.dat"), "future");
        RollbackOperation op = RollbackOperation.reserve(world, "s1", target.snapshotId, "test", null);
        op.prepared();
        op.persist();
        op.detach();
        StartupRecovery.beforeLevelRead(world);
        Path backup = world.resolveSibling("world-rewind-backups").resolve(op.id.toString());
        assertEquals("future", read(backup.resolve("level.dat")));
        assertFalse(Files.exists(RollbackOperation.ticket(backup)));
        assertEquals("past", read(world.resolve("level.dat")));
        RollbackOperation.current(world).detach();
        write(world.resolve("level.dat"), "after copy");
        StartupRecovery.beforeLevelRead(world);
        assertEquals("after copy", read(world.resolve("level.dat")));
        assertEquals(op.id, RollbackOperation.current(world).id);
        RollbackOperation.current(world).detach();
    }

    @Test void interruptedBackupStopsStartupWithoutReplacingEitherWorld() throws Exception {
        freshWorld();
        new FakePlatform();
        write(world.resolve("level.dat"), "past");
        SnapshotMeta target = RewindApi.createCheckpoint("server", "s1").meta;
        RollbackOperation op = RollbackOperation.reserve(world, "s1", target.snapshotId, "test", null);
        op.prepared();
        op.persist();
        op.detach();
        write(world.resolve("level.dat"), "future");
        Path backup = world.resolveSibling("world-rewind-backups").resolve(op.id.toString());
        write(backup.resolve("level.dat"), "original backup");
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> StartupRecovery.beforeLevelRead(world));
        assertEquals("future", read(world.resolve("level.dat")));
        assertEquals("original backup", read(backup.resolve("level.dat")));
        assertTrue(Files.exists(RollbackOperation.ticket(world)));
    }
}
