// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.java.grammar.ValueGrammar;
import com.botmaker.plugin.api.PluginState;
import com.botmaker.plugin.api.source.ManagedMethod;
import com.botmaker.plugin.api.source.ManagedValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A run's half of a plugin's values of this PC (2026-11-15): its own values only, written in place, unchecked. */
class RunHostFoldersTest {

    private static final ManagedMethod<String> DONE = ManagedValue.method(TestRunValue.Id.DONE)
            .in(TestRunValue.Holder.RUNS)
            .holds(String.class, "none")
            .because("What the runs did.");

    private static final String RUNS = """
            package com_github_botmakerdev.my_plugin;

            import com.botmaker.plugin.host.TestRunValue;

            public class Runs {
                @TestRunValue(TestRunValue.Id.DONE)
                public static String done() { return "first"; }
            }
            """;

    /** The plugin's folder: BotMaker's older groupId kept under the current one, as the host keeps it. */
    private static Path folder(Path root) {
        return root.resolve("plugins").resolve(PluginState.part("com.github.BotMakerDev"))
                .resolve(PluginState.part("my-plugin"));
    }

    private static Path seeded(Path root) throws IOException {
        String g = PluginState.part("com.github.BotMakerDev");
        String a = PluginState.part("my-plugin");
        Path file = folder(root).resolve("src/main/java").resolve(g).resolve(a).resolve("Runs.java");
        Files.createDirectories(file.getParent());
        return Files.writeString(file, RUNS);
    }

    private static RunHostFolders folders(Path root) {
        return new RunHostFolders(root, location -> Optional.of(new PluginCoordinate("com.github.LiQiyeDev",
                "my-plugin")), ValueGrammar::empty);
    }

    @Test
    void aRunReadsAndChangesItsOwnValueInPlace(@TempDir Path root) throws IOException {
        Path file = seeded(root);
        RunHostFolders folders = folders(root);

        assertEquals(Optional.of("first"), folders.read(RunHostFoldersTest.class, DONE));
        assertEquals(Optional.empty(), folders.update(RunHostFoldersTest.class, DONE, kept -> kept + " then second"));

        assertEquals(Optional.of("first then second"), folders.read(RunHostFoldersTest.class, DONE));
        assertTrue(Files.readString(file).contains("return \"first then second\";"));
        assertTrue(Files.exists(folder(root).resolve(ValuesFolder.LOCK_FILE)), "written under the folder's lock");
        try (Stream<Path> left = Files.list(file.getParent())) {
            assertEquals(1, left.count(), "no temporary file left");
        }
    }

    @Test
    void anotherJarsCallIsRefused(@TempDir Path root) throws IOException {
        Path file = seeded(root);
        RunHostFolders folders = folders(root);

        assertEquals(Optional.empty(), folders.read(Test.class, DONE));
        Optional<String> refused = folders.update(Test.class, DONE, kept -> "taken");

        assertTrue(refused.orElseThrow().contains("only its own"), refused.toString());
        assertEquals(RUNS, Files.readString(file), "nothing written");
    }

    @Test
    void aValueThisVersionCannotReadIsLeftAsItIs(@TempDir Path root) throws IOException {
        Path file = seeded(root);
        String newer = RUNS.replace("return \"first\";", "return String.valueOf(new Object());");
        Files.writeString(file, newer);

        Optional<String> refused = folders(root).update(RunHostFoldersTest.class, DONE, kept -> "mine");

        assertTrue(refused.orElseThrow().contains("left as it is"), refused.toString());
        assertEquals(newer, Files.readString(file), "a newer version's value is never replaced by a start");
    }

    /** The core that started the run had loaded a plugin from before the value: the refusal says what to do. */
    @Test
    void aValueTheClassLacksIsRefusedWithWhatToDo(@TempDir Path root) throws IOException {
        Path file = seeded(root);
        String before = RUNS.replaceAll("(?m)^ {4}.*\\n", "");
        Files.writeString(file, before);

        String refused = folders(root).update(RunHostFoldersTest.class, DONE, kept -> "x").orElseThrow();

        assertTrue(refused.contains("has no DONE"), refused);
        assertTrue(refused.contains("restart BotMaker's core"), refused);
        assertEquals(before, Files.readString(file));
    }

    @Test
    void aClassNotOnThisPcYetIsRefusedWithWhy(@TempDir Path root) {
        RunHostFolders folders = folders(root);

        assertEquals(Optional.empty(), folders.read(RunHostFoldersTest.class, DONE));
        assertTrue(folders.update(RunHostFoldersTest.class, DONE, kept -> "x").orElseThrow().contains("not on this PC"));
    }

    /** What the host may still take back is never read: a read waits for the folder's lock. */
    @Test
    @Timeout(60)
    void aReadWaitsForTheHostsWrite(@TempDir Path root) throws Exception {
        Path file = seeded(root);
        Path errors = root.resolve("host.log");
        Process host = host(errors, folder(root).resolve(".lock").toString(), file.toString(),
                RUNS.replace("first", "taken back"));
        try (ExecutorService reader = Executors.newSingleThreadExecutor()) {
            assertEquals("written", host.inputReader().readLine(), () -> said(errors));
            Future<Optional<String>> read = reader.submit(() -> folders(root).read(RunHostFoldersTest.class, DONE));
            try {
                assertThrows(TimeoutException.class, () -> read.get(500, TimeUnit.MILLISECONDS));
            } finally {
                host.getOutputStream().write('\n');
                host.getOutputStream().flush();
            }
            assertEquals(Optional.of("first"), read.get());
        } finally {
            host.destroyForcibly();
        }
    }

    @Test
    @Timeout(60)
    void aChangeReadsItsOwnPluginsValuesAndKeepsTheLock(@TempDir Path root) throws IOException {
        seeded(root);
        RunHostFolders folders = folders(root);
        Path errors = root.resolve("host.log");
        List<String> lock = new ArrayList<>();

        assertEquals(Optional.empty(), folders.update(RunHostFoldersTest.class, DONE, kept -> {
            String read = folders.read(RunHostFoldersTest.class, DONE).orElse("?");
            try {
                lock.add(host(errors, folder(root).resolve(".lock").toString()).inputReader().readLine());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return kept + read;
        }));

        assertEquals(List.of("held"), lock, () -> said(errors));
        assertEquals(Optional.of("firstfirst"), folders.read(RunHostFoldersTest.class, DONE));
    }

    /** A change that waits for another thread's read is not waited for by that read. */
    @Test
    void aChangeReadsOnAnotherThread(@TempDir Path root) throws IOException {
        seeded(root);
        RunHostFolders folders = folders(root);

        assertEquals(Optional.empty(), folders.update(RunHostFoldersTest.class, DONE,
                kept -> kept + CompletableFuture.supplyAsync(() -> folders.read(RunHostFoldersTest.class, DONE))
                        .orTimeout(10, TimeUnit.SECONDS).join().orElse("?")));

        assertEquals(Optional.of("firstfirst"), folders.read(RunHostFoldersTest.class, DONE));
    }

    @Test
    void aChangeThatChangesAValueOfItsPluginIsToldSo(@TempDir Path root) throws IOException {
        seeded(root);
        RunHostFolders folders = folders(root);
        List<String> inner = new ArrayList<>();

        assertEquals(Optional.empty(), folders.update(RunHostFoldersTest.class, DONE, kept -> {
            folders.update(RunHostFoldersTest.class, DONE, again -> "inner").ifPresent(inner::add);
            return kept + " outer";
        }));

        assertEquals(List.of("A value of this plugin is being changed already: a change cannot itself change another"
                + " one, so make them one after the other."), inner);
        assertEquals(Optional.of("first outer"), folders.read(RunHostFoldersTest.class, DONE));
        assertEquals(Optional.empty(), folders.update(RunHostFoldersTest.class, DONE, kept -> "after"));
    }

    /** A class of the plugin that does not link costs the value, never the bot's step. */
    @Test
    void aPluginThatDoesNotLinkIsAnswered(@TempDir Path root) throws IOException {
        Path file = seeded(root);
        RunHostFolders folders = new RunHostFolders(root, location -> Optional.of(new PluginCoordinate(
                "com.github.BotMakerDev", "my-plugin")), () -> {
            throw new NoClassDefFoundError("p/Gone");
        });

        assertEquals(Optional.empty(), folders.read(RunHostFoldersTest.class, DONE));
        String refused = folders.update(RunHostFoldersTest.class, DONE, kept -> "x").orElseThrow();
        assertEquals("The value could not be written: java.lang.NoClassDefFoundError: p/Gone", refused);
        assertEquals(RUNS, Files.readString(file));
    }

    /** {@link HostWriter} in its own process, on this test's classes. */
    private static Process host(Path errors, String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                Path.of(URI.create(HostWriter.class.getProtectionDomain().getCodeSource().getLocation().toString()))
                        .toString(),
                HostWriter.class.getName()));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectError(errors.toFile()).start();
    }

    private static String said(Path log) {
        try {
            return Files.readString(log);
        } catch (IOException e) {
            return e.toString();
        }
    }
}
