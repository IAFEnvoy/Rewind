package cc.sighs.rewind.supervisor;

import cc.sighs.rewind.api.*;
import java.io.IOException;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Run from the server directory, outside the Minecraft JVM. Never invokes a shell. */
public final class Supervisor {
    private Supervisor() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 3) throw new IllegalArgumentException("<existing-world> <backup-directory> <server executable> [arguments...]");
        Path world = Paths.get(args[0]).toRealPath();
        Path backups = Paths.get(args[1]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(world.resolve("level.dat")) || backups.startsWith(world)) throw new IOException("Invalid world or backup location");
        Files.createDirectories(backups);
        backups = backups.toRealPath();
        if (backups.startsWith(world)) throw new IOException("Backups must stay outside world");
        Path ticket = RollbackOperation.ticket(world);
        Path guard = ticket.resolveSibling("supervisor.lock");
        Files.createDirectories(guard.getParent());
        try (FileChannel channel = FileChannel.open(guard, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock lock = channel.tryLock()) {
            if (lock == null || Files.exists(ticket)) throw new IOException("Already managed or interrupted handoff; inspect operation.properties before starting");
            ProcessBuilder server = new ProcessBuilder(Arrays.copyOfRange(args, 2, args.length)).inheritIO();
            server.environment().put("REWIND_MANAGED_WORLD", world.toString());
            while (true) {
                int exit = server.start().waitFor();
                if (exit != 0) throw new IOException("Server exited " + exit + "; automatic recovery disabled");
                if (!Files.exists(ticket)) return;
                handoff(world, backups);
            }
        }
    }

    static void handoff(Path world, Path backups) throws IOException {
        RollbackOperation op = RollbackOperation.resume(world, RollbackOperation.Phase.PREPARED);
        Path backup = backups.resolve(op.id.toString());
        try {
            try (FileChannel channel = FileChannel.open(world.resolve("session.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock lock = channel.tryLock()) {
                if (lock == null) throw new IOException("World still in use");
                backup(world, backup);
            }
            RewindResult result = op.restore();
            if (!result.success) throw new IOException("Restore failed; use backup " + backup, result.failure);
            op.persist();
            System.out.println("Rewind: restored " + op.snapshotId + " operation=" + op.id + " backup=" + backup);
        } finally {
            op.detach();
        }
    }

    private static void backup(final Path world, final Path target) throws IOException {
        Files.walkFileTree(world, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(target.resolve(world.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                if (path.equals(world.resolve("session.lock")) || path.equals(RollbackOperation.ticket(world))
                        || path.equals(RollbackOperation.ticket(world).resolveSibling("supervisor.lock"))) return FileVisitResult.CONTINUE;
                if (!attrs.isRegularFile()) throw new IOException("Unsupported entry: " + path);
                Path copy = target.resolve(world.relativize(path));
                Files.copy(path, copy, StandardCopyOption.COPY_ATTRIBUTES);
                if (Files.size(copy) != attrs.size()) throw new IOException("Incomplete backup: " + copy);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
