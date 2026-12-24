package cc.sighs.rewind.api;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Properties;

/** Dedicated bootstrap only: vanilla has locked the world but has not read level.dat. */
public final class StartupRecovery {
    private StartupRecovery() {}

    public static void beforeLevelRead(Path world) throws IOException {
        Path ticket = RollbackOperation.ticket(world);
        if (Files.notExists(ticket)) return;
        Path root = world.toRealPath();
        Properties state = new Properties();
        try (java.io.InputStream in = Files.newInputStream(ticket)) { state.load(in); }
        if (RollbackOperation.Phase.REOPENING.name().equals(state.getProperty("phase"))) {
            // Last boot got through the copy but not through ServerStarted. Never replay it.
            RollbackOperation.resume(root, RollbackOperation.Phase.REOPENING);
            return;
        }
        RollbackOperation op = RollbackOperation.resume(root, RollbackOperation.Phase.PREPARED);
        try {
            Path backups = root.resolveSibling(root.getFileName() + "-rewind-backups");
            Files.createDirectories(backups);
            if (backups.toRealPath().startsWith(root)) throw new IOException("Backup directory inside world");
            Path target = backups.resolve(op.id.toString());
            // CREATE_NEW semantics: an interrupted backup or restore needs inspection, not a second copy.
            if (Files.exists(target)) throw new IOException("Interrupted rollback; inspect " + target);
            backup(root, target);
            RewindResult result = op.restoreWithVanillaLock();
            if (!result.success) throw new IOException("Restore failed; inspect backup " + target, result.failure);
            op.persist();
            cc.sighs.rewind.common.RewindLog.LOGGER.info("Rewind: restored {} before level load, backup {}", op.id, target);
        } catch (IOException | RuntimeException failure) {
            op.abort(failure.toString());
            throw failure;
        }
    }

    private static void backup(final Path world, final Path target) throws IOException {
        Files.walkFileTree(world, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(target.resolve(world.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                if (path.equals(world.resolve("session.lock")) || path.equals(RollbackOperation.ticket(world))) return FileVisitResult.CONTINUE;
                if (!attrs.isRegularFile()) throw new IOException("Unsupported entry: " + path);
                Path copy = target.resolve(world.relativize(path));
                Files.copy(path, copy, StandardCopyOption.COPY_ATTRIBUTES);
                if (Files.size(copy) != attrs.size()) throw new IOException("Incomplete backup: " + copy);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
