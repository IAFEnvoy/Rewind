package cc.sighs.rewind.api;

import cc.sighs.rewind.snapshot.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** Read-only view of actual files, not the display inventory of the first player. */
public final class SnapshotContents {
    public final String snapshotId, parentSnapshotId;
    public final Set<String> files;
    public final Set<String> protectedDirectories = SnapshotLayout.protectedDirectories();

    private SnapshotContents(SnapshotMeta meta, Set<String> files) {
        this.snapshotId = meta.snapshotId;
        this.parentSnapshotId = meta.parentSnapshotId;
        this.files = Collections.unmodifiableSet(files);
    }

    public boolean contains(String relative) { return files.contains(SnapshotLayout.normalize(relative)); }
    public boolean hasDirectory(String relative) {
        String prefix = SnapshotLayout.normalize(relative) + "/";
        return files.stream().anyMatch(path -> path.startsWith(prefix));
    }

    public static SnapshotContents inspect(Path world, String slot) throws IOException {
        if (!SnapshotLayout.isValidSlotName(slot)) throw new IOException("Invalid slot: " + slot);
        SnapshotMeta meta = SnapshotIndex.load(SnapshotLayout.indexFile(world)).get(slot);
        Path root = SnapshotLayout.slotDir(world, slot);
        SnapshotManifest manifest = SnapshotManifest.load(SnapshotLayout.manifestFile(world, slot));
        if (meta == null || !meta.isComplete() || !Files.isDirectory(root) || manifest.size() != meta.fileCount
                || manifest.get("level.dat") == null) throw new IOException("Incomplete snapshot: " + slot);
        Set<String> paths = new LinkedHashSet<>(manifest.paths());
        SnapshotBlocks blocks = SnapshotBlocks.load(SnapshotLayout.blockMapFile(world, slot));
        if (!paths.containsAll(blocks.paths())) throw new IOException("Unexpected block map entries");
        try (Stream<Path> tree = Files.walk(root)) {
            for (Iterator<Path> it = tree.iterator(); it.hasNext();) {
                Path path = it.next();
                if (Files.isSymbolicLink(path) || (!Files.isDirectory(path) && !paths.contains(SnapshotLayout.relativize(root, path))))
                    throw new IOException("Unexpected snapshot entry: " + path);
            }
        }
        for (String path : paths) {
            Path file = root.resolve(path).normalize();
            SnapshotManifest.Entry entry = manifest.get(path);
            SnapshotBlocks.Entry mapped = blocks.get(path);
            if (!file.startsWith(root.normalize()) || !SnapshotLayout.relativize(root, file).equals(path)
                    || entry.untouched() || (mapped != null ? mapped.size != entry.size
                    : !Files.isRegularFile(file) || Files.size(file) != entry.size))
                throw new IOException("Missing or invalid snapshot file: " + path);
        }
        paths.removeIf(SnapshotLayout::isExcluded);
        return new SnapshotContents(meta, paths);
    }
}
