// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * A private copy of the parts of a classpath a build rewrites (2026-11-30): class folders and {@code -SNAPSHOT} jars.
 * A process that runs from them keeps loading the classes it started with while {@code mvn install} replaces the
 * originals; without it, its next first-time load is a {@code NoClassDefFoundError}. A release jar never changes and
 * is used as it is.
 *
 * <p><b>Layout.</b> {@code root/<stamp>/<n>/<name>}, the stamp a hash of the copied entries' paths, sizes and times,
 * so the same build is copied once. A module's {@code target/classes} keeps that shape, its {@code pom.xml} copied
 * beside {@code target}, because {@link PluginPoms} reads a plugin's name from there. {@code origins} says what each
 * copy was taken from, which {@link #origin} answers: a path shown, written down or compared is the original.
 *
 * <p><b>Life.</b> A process holds a shared lock on each folder it made or {@link #hold holds}, until it ends.
 * {@link #of} deletes the folders no process holds that were last used over an hour ago. Making, holding and deleting
 * take one lock on the root, so a folder is never taken while it is deleted.
 */
public final class ClasspathSnapshot {

    /** How long a folder nobody holds is kept: its starter's process may not hold it yet. */
    private static final Duration KEPT = Duration.ofHours(1);
    private static final String GUARD = ".guard";
    private static final String LOCK = ".lock";
    private static final String ORIGINS = "origins";
    private static final String CLASSES = "classes";
    private static final String TARGET = "target";
    private static final String POM = "pom.xml";
    private static final int ATTEMPTS = 8;
    private static final long PAUSE_MILLIS = 1_000;

    /** The folders this process holds, each by the open channel whose lock holds it. */
    private static final Map<Path, FileChannel> HELD = new HashMap<>();
    /** Each snapshot folder's {@code origins}, as read; a folder never changes once it has its name. */
    private static final Map<Path, Map<String, Path>> READ = new ConcurrentHashMap<>();

    private ClasspathSnapshot() {}

    /**
     * {@code entries} with each class folder and {@code -SNAPSHOT} jar replaced by a copy under {@code root}, held
     * for this process's life; other entries, and entries that are copies already, as they are.
     *
     * @throws IOException when they cannot be copied, or keep changing while they are
     */
    public static synchronized List<Path> of(List<Path> entries, Path root) throws IOException {
        List<Path> rebuildable = entries.stream().filter(ClasspathSnapshot::rebuildable).distinct().toList();
        if (rebuildable.isEmpty()) return List.copyOf(entries);
        Path at = Files.createDirectories(root.toAbsolutePath().normalize());
        Map<Path, Path> copies = new HashMap<>();
        try (FileChannel guard = open(at.resolve(GUARD)); FileLock ignored = guard.lock()) {
            Path folder = copy(rebuildable, at);
            holdFolder(folder);
            for (int i = 0; i < rebuildable.size(); i++) {
                copies.put(rebuildable.get(i), folder.resolve(place(rebuildable.get(i), i)));
            }
            try {
                prune(at);
            } catch (IOException unlisted) {
                // The copy is made and held; old folders wait for a later run.
            }
        }
        return entries.stream().map(entry -> copies.getOrDefault(entry, entry)).toList();
    }

    /** {@code command} with the classpath after {@code -cp} passed through {@link #of}; as it is with none. */
    public static List<String> command(List<String> command, Path root) throws IOException {
        int at = command.indexOf("-cp");
        if (at < 0 || at + 1 >= command.size()) return command;
        List<Path> entries = new ArrayList<>();
        for (String entry : command.get(at + 1).split(File.pathSeparator)) {
            if (!entry.isBlank()) entries.add(Path.of(entry));
        }
        List<String> copied = new ArrayList<>(command);
        copied.set(at + 1, String.join(File.pathSeparator, of(entries, root).stream().map(Path::toString).toList()));
        return List.copyOf(copied);
    }

    /** What the snapshot entry {@code entry} was copied from; {@code entry} itself when it is no copy. */
    public static Path origin(Path entry) {
        Path folder = folderOf(entry);
        if (folder == null) return entry;
        Map<String, Path> origins = READ.computeIfAbsent(folder, ClasspathSnapshot::read);
        return origins == null ? entry : origins.getOrDefault(slashed(folder.relativize(entry)), entry);
    }

    /**
     * Holds, for this process's life, the folder of each of {@code entries} that is a copy: what a process started on
     * another's copies calls, so they outlive the one that made them.
     */
    public static synchronized void hold(List<Path> entries) throws IOException {
        for (Path entry : entries) {
            Path folder = folderOf(entry.toAbsolutePath().normalize());
            if (folder == null) continue;
            try (FileChannel guard = open(folder.resolveSibling(GUARD)); FileLock ignored = guard.lock()) {
                holdFolder(folder);
            }
        }
    }

    private static boolean rebuildable(Path entry) {
        if (folderOf(entry) != null) return false;
        if (Files.isDirectory(entry)) return entry.getFileName() != null;
        String name = String.valueOf(entry.getFileName());
        return name.endsWith(".jar") && name.contains("-SNAPSHOT") && Files.isRegularFile(entry);
    }

    /** The snapshot folder {@code entry} is a copy in, found by its marker files; null for any other path. */
    private static Path folderOf(Path entry) {
        Path folder = entry.getParent();
        // <folder>/<n>/<name>, or <folder>/<n>/target/classes.
        for (int up = 0; up < 3 && folder != null; up++, folder = folder.getParent()) {
            if (up > 0 && Files.isRegularFile(folder.resolve(ORIGINS)) && Files.isRegularFile(folder.resolve(LOCK))) {
                return folder;
            }
        }
        return null;
    }

    /** Where the {@code index}th copied entry goes inside a snapshot folder. */
    private static Path place(Path entry, int index) {
        Path at = Path.of(Integer.toString(index));
        return modulePom(entry) == null ? at.resolve(entry.getFileName().toString())
                : at.resolve(TARGET).resolve(CLASSES);
    }

    /** The {@code pom.xml} of the module whose {@code target/classes} {@code entry} is, or null. */
    private static Path modulePom(Path entry) {
        Path target = entry.toAbsolutePath().normalize().getParent();
        if (target == null || target.getParent() == null || !Files.isDirectory(entry)
                || !CLASSES.equals(String.valueOf(entry.getFileName()))
                || !TARGET.equals(String.valueOf(target.getFileName()))) {
            return null;
        }
        Path pom = target.getParent().resolve(POM);
        return Files.isRegularFile(pom) ? pom : null;
    }

    /** The folder holding {@code entries} as they are now, made when there is none. Under the root's lock. */
    private static Path copy(List<Path> entries, Path root) throws IOException {
        IOException failed = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (attempt > 0) pause();
            try {
                String stamp = stamp(entries);
                Path folder = root.resolve(stamp);
                if (Files.isRegularFile(folder.resolve(ORIGINS))) {
                    Files.setLastModifiedTime(folder, FileTime.from(Instant.now()));
                    return folder;
                }
                Path writing = Files.createTempDirectory(root, ".writing-");
                try {
                    write(entries, writing);
                    // A build that wrote meanwhile left a mix of two: copy again.
                    if (!stamp.equals(stamp(entries))) continue;
                    delete(folder);
                    Files.move(writing, folder, StandardCopyOption.ATOMIC_MOVE);
                    Files.setLastModifiedTime(folder, FileTime.from(Instant.now()));
                    return folder;
                } finally {
                    delete(writing);
                }
            } catch (NoSuchFileException e) {
                failed = e;     // removed by a build under way
            } catch (UncheckedIOException e) {
                failed = e.getCause();
            }
        }
        throw new IOException("The classpath kept changing while it was copied", failed);
    }

    /** A build rewrites jars for a while: wait between copies rather than spend the attempts at once. */
    private static void pause() throws IOException {
        try {
            Thread.sleep(PAUSE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while copying the classpath", e);
        }
    }

    private static void write(List<Path> entries, Path folder) throws IOException {
        List<String> origins = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Path entry = entries.get(i);
            Path place = place(entry, i);
            Path copy = folder.resolve(place);
            Files.createDirectories(copy.getParent());
            if (Files.isDirectory(entry)) {
                for (Path file : files(entry)) {
                    Path to = copy.resolve(entry.relativize(file).toString());
                    Files.createDirectories(to.getParent());
                    Files.copy(file, to, StandardCopyOption.COPY_ATTRIBUTES);
                }
                Files.createDirectories(copy);
                Path pom = modulePom(entry);
                if (pom != null) {
                    Files.copy(pom, folder.resolve(Integer.toString(i)).resolve(POM),
                            StandardCopyOption.COPY_ATTRIBUTES);
                }
            } else {
                Files.copy(entry, copy, StandardCopyOption.COPY_ATTRIBUTES);
            }
            origins.add(slashed(place) + "\t" + entry.toAbsolutePath().normalize());
        }
        Files.createFile(folder.resolve(LOCK));
        Files.write(folder.resolve(ORIGINS), origins, StandardCharsets.UTF_8);
    }

    private static String stamp(List<Path> entries) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);     // every JRE has it
        }
        for (Path entry : entries) {
            add(digest, entry, entry.toString());
            if (!Files.isDirectory(entry)) continue;
            for (Path file : files(entry)) add(digest, file, slashed(entry.relativize(file)));
            Path pom = modulePom(entry);
            if (pom != null) add(digest, pom, POM);
        }
        return HexFormat.of().formatHex(digest.digest(), 0, 12);
    }

    private static void add(MessageDigest digest, Path file, String name) throws IOException {
        String line = name + "\t" + (Files.isDirectory(file) ? ""
                : Files.size(file) + "\t" + Files.getLastModifiedTime(file).toInstant()) + "\n";
        digest.update(line.getBytes(StandardCharsets.UTF_8));
    }

    /** The files under {@code folder}, in one order. */
    private static List<Path> files(Path folder) throws IOException {
        try (Stream<Path> walk = Files.walk(folder, FileVisitOption.FOLLOW_LINKS)) {
            return walk.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static void holdFolder(Path folder) throws IOException {
        if (HELD.containsKey(folder)) return;
        FileChannel channel = FileChannel.open(folder.resolve(LOCK), StandardOpenOption.READ);
        try {
            channel.lock(0, Long.MAX_VALUE, true);
        } catch (IOException | OverlappingFileLockException e) {
            channel.close();
            throw new IOException("Cannot hold " + folder + ": " + e.getMessage(), e);
        }
        HELD.put(folder, channel);
    }

    /** Deletes the old folders no process holds. Under the root's lock; one that cannot go stays for a later run. */
    private static void prune(Path root) throws IOException {
        Instant old = Instant.now().minus(KEPT);
        List<Path> folders;
        try (Stream<Path> children = Files.list(root)) {
            folders = children.filter(Files::isDirectory).toList();
        }
        for (Path folder : folders) {
            // Never opened when held here: closing any channel on a file drops this process's lock on it.
            if (HELD.containsKey(folder)) continue;
            try {
                if (Files.getLastModifiedTime(folder).toInstant().isAfter(old)) continue;
                Path lock = folder.resolve(LOCK);
                if (!Files.isRegularFile(lock)) {
                    delete(folder);
                    continue;
                }
                try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.WRITE);
                     FileLock taken = channel.tryLock()) {
                    if (taken == null) continue;
                    // First, so a folder half deleted is no snapshot.
                    Files.deleteIfExists(folder.resolve(ORIGINS));
                    delete(folder);
                }
            } catch (IOException | OverlappingFileLockException e) {
                // Left for a later run: Windows refuses to delete a file another process has open.
            }
        }
    }

    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) return;
        List<Path> all;
        try (Stream<Path> walk = Files.walk(folder)) {
            all = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : all) Files.deleteIfExists(path);
    }

    private static Map<String, Path> read(Path folder) {
        Map<String, Path> origins = new LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(folder.resolve(ORIGINS), StandardCharsets.UTF_8)) {
                int tab = line.indexOf('\t');
                if (tab > 0) origins.put(line.substring(0, tab), Path.of(line.substring(tab + 1)));
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;    // not remembered, so read again
        }
        return origins;
    }

    private static FileChannel open(Path file) throws IOException {
        return FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static String slashed(Path path) {
        return path.toString().replace('\\', '/');
    }
}
