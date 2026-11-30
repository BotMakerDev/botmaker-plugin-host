// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a process runs from: copies of the parts a build rewrites, each knowing where it came from. */
class ClasspathSnapshotTest {

    @TempDir
    Path dir;

    private final List<Process> holders = new ArrayList<>();

    @AfterEach
    void endHolders() throws InterruptedException {
        for (Process holder : holders) holder.destroyForcibly().waitFor();
    }

    @Test
    void copiesFoldersAndSnapshotsOnly() throws IOException {
        Path classes = Files.createDirectories(dir.resolve("classes/p")).getParent();
        Files.writeString(classes.resolve("p/A.class"), "a");
        Path snapshot = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT.jar"), "s");
        Path shaded = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT-all.jar"), "all");
        Path release = Files.writeString(dir.resolve("lib-1.0.jar"), "r");
        Path missing = dir.resolve("gone-1.0-SNAPSHOT.jar");
        Path root = dir.resolve("cp");
        List<Path> entries = List.of(classes, snapshot, release, shaded, missing);

        List<Path> copies = ClasspathSnapshot.of(entries, root);

        assertEquals(entries.size(), copies.size());
        for (int i : new int[] {0, 1, 3}) {
            assertTrue(copies.get(i).startsWith(root), "copied: " + copies.get(i));
            assertEquals(entries.get(i).getFileName(), copies.get(i).getFileName());
            assertEquals(entries.get(i), ClasspathSnapshot.origin(copies.get(i)));
        }
        assertEquals("a", Files.readString(copies.get(0).resolve("p/A.class")));
        assertEquals("s", Files.readString(copies.get(1)));
        assertEquals(release, copies.get(2));
        assertEquals(missing, copies.get(4));
        assertEquals(release, ClasspathSnapshot.origin(release));
        assertEquals(Files.getLastModifiedTime(snapshot).toMillis(),
                Files.getLastModifiedTime(copies.get(1)).toMillis(), "a copy keeps its original's time");
    }

    @Test
    void aModulesClassFolderStillReadsItsPom() throws IOException {
        Path classes = Files.createDirectories(dir.resolve("module/target/classes"));
        Files.writeString(classes.resolve("A.class"), "a");
        Files.writeString(dir.resolve("module/pom.xml"), PluginFixtures.pom("test", "module", "p.A", null));

        Path copy = ClasspathSnapshot.of(List.of(classes), dir.resolve("cp")).getFirst();

        assertEquals(classes, ClasspathSnapshot.origin(copy));
        assertEquals("p.A", PluginPoms.read(copy).getFirst().pluginClass());
    }

    @Test
    void sameStampReusesTheCopy() throws IOException {
        Path jar = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT.jar"), "s");
        Path root = dir.resolve("cp");

        List<Path> first = ClasspathSnapshot.of(List.of(jar), root);

        assertEquals(first, ClasspathSnapshot.of(List.of(jar), root));
        assertEquals(first, ClasspathSnapshot.of(first, root), "a copy is not copied again");
    }

    @Test
    void aRebuiltJarGetsANewCopy() throws IOException {
        Path jar = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT.jar"), "old");
        Path root = dir.resolve("cp");
        Path first = ClasspathSnapshot.of(List.of(jar), root).getFirst();

        rebuild(jar, "new", 1);
        Path second = ClasspathSnapshot.of(List.of(jar), root).getFirst();

        assertNotEquals(first, second);
        assertEquals("old", Files.readString(first));
        assertEquals("new", Files.readString(second));
    }

    @Test
    @Timeout(60)
    void pruningLeavesAHeldCopy() throws Exception {
        Path jar = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT.jar"), "old");
        Path root = dir.resolve("cp");
        // Another process makes the copy, so only its lock keeps it: this one never held it.
        Process maker = holder("of", root, jar);
        Path held = Path.of(said(maker));

        age(held, root);
        rebuild(jar, "one", 1);
        ClasspathSnapshot.of(List.of(jar), root);
        assertTrue(Files.exists(held), "the process that made it holds it");

        // A second process runs from the copy it was started on, as the core does from its starter's.
        Process runner = holder("hold", root, held);
        said(runner);
        end(maker);
        age(held, root);
        rebuild(jar, "two", 2);
        ClasspathSnapshot.of(List.of(jar), root);
        assertTrue(Files.exists(held), "a process holding it keeps it");

        end(runner);
        age(held, root);
        rebuild(jar, "three", 3);
        ClasspathSnapshot.of(List.of(jar), root);
        assertFalse(Files.exists(held), "nobody holds it, and it is old");
    }

    @Test
    void aFreshCopyNobodyHoldsIsKept() throws Exception {
        Path jar = Files.writeString(dir.resolve("lib-1.0-SNAPSHOT.jar"), "old");
        Path root = dir.resolve("cp");
        Process maker = holder("of", root, jar);
        Path made = Path.of(said(maker));
        end(maker);

        rebuild(jar, "new", 1);
        ClasspathSnapshot.of(List.of(jar), root);

        assertTrue(Files.exists(made), "a starter may be about to run from it");
    }

    @Test
    void commandCopiesTheClasspathOnly() throws IOException {
        Path classes = Files.createDirectories(dir.resolve("classes"));
        Path release = Files.writeString(dir.resolve("lib-1.0.jar"), "r");
        List<String> command = List.of("java", "-Dx=y", "-cp",
                classes + File.pathSeparator + release, "Main", "--dir", dir.toString());

        List<String> copied = ClasspathSnapshot.command(command, dir.resolve("cp"));

        List<String> expected = new ArrayList<>(command);
        String[] path = copied.get(3).split(File.pathSeparator);
        expected.set(3, copied.get(3));
        assertEquals(expected, copied);
        assertEquals(classes, ClasspathSnapshot.origin(Path.of(path[0])));
        assertNotEquals(classes, Path.of(path[0]));
        assertEquals(release.toString(), path[1]);
        assertEquals(List.of("java", "-version"),
                ClasspathSnapshot.command(List.of("java", "-version"), dir.resolve("cp")));
    }

    /** {@code jar} rewritten {@code minutes} later, as a build leaves it. */
    private static void rebuild(Path jar, String text, int minutes) throws IOException {
        long was = Files.getLastModifiedTime(jar).toMillis();
        Files.writeString(jar, text);
        Files.setLastModifiedTime(jar, FileTime.fromMillis(was + minutes * 60_000L));
    }

    /** The snapshot folder {@code copy} is in, made to look last used two hours ago. */
    private static void age(Path copy, Path root) throws IOException {
        Path folder = root.resolve(root.relativize(copy).getName(0));
        Files.setLastModifiedTime(folder, FileTime.from(Instant.now().minus(Duration.ofHours(2))));
    }

    private Process holder(String mode, Path root, Path entry) throws IOException {
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Holder.class.getName(), mode, root.toString(),
                entry.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        holders.add(process);
        return process;
    }

    private static String said(Process holder) throws IOException {
        String line = new BufferedReader(new InputStreamReader(holder.getInputStream(), StandardCharsets.UTF_8))
                .readLine();
        assertTrue(line != null, "the holder said nothing");
        return line;
    }

    private static void end(Process holder) throws Exception {
        holder.getOutputStream().close();
        assertEquals(0, holder.waitFor());
    }

    /** A second process: makes or holds a copy, says which, and keeps it until its input ends. */
    static final class Holder {
        public static void main(String[] args) throws IOException {
            Path root = Path.of(args[1]);
            Path entry = Path.of(args[2]);
            if (args[0].equals("of")) {
                System.out.println(ClasspathSnapshot.of(List.of(entry), root).getFirst());
            } else {
                ClasspathSnapshot.hold(List.of(entry));
                System.out.println(entry);
            }
            System.out.flush();
            System.in.readAllBytes();
        }
    }
}
