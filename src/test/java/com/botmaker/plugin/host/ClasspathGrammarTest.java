// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.botmaker.plugin.host.PluginFixtures.compile;
import static com.botmaker.plugin.host.PluginFixtures.contractPath;
import static com.botmaker.plugin.host.PluginFixtures.declare;
import static com.botmaker.plugin.host.PluginFixtures.plugin;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which plugins a running bot's grammar is made of, and what is said of one left out. */
class ClasspathGrammarTest {

    @Test
    void a_plugin_that_loads_is_left_out_of_nothing(@TempDir Path dir) throws IOException {
        Path good = declare(compile(dir, contractPath(), Map.ofEntries(plugin("Fits"))), "fits", "p.Fits");

        assertEquals("", saidOf(good));
    }

    /** As the loader has it: one jar is one plugin, so neither of two is made. */
    @Test
    void an_entry_that_declares_two_plugins_gives_none_and_is_said(@TempDir Path dir) throws IOException {
        Path classes = compile(dir, contractPath(), Map.ofEntries(throwing("One"), throwing("Two")));
        declare(classes, "one", "p.One");
        declare(classes, "two", "p.Two");

        String said = saidOf(classes);

        assertEquals(1, said.lines().count(), said);
        assertEquals("[BotMaker] a plugin's values are left out: classes — its poms name 2 plugins",
                said.substring(0, said.indexOf(" (")));
    }

    @Test
    void a_plugin_that_cannot_be_made_is_said_with_why_and_once(@TempDir Path dir) throws IOException {
        Path classes = declare(compile(dir, contractPath(), Map.ofEntries(throwing("Fails"))), "fails", "p.Fails");

        assertEquals("[BotMaker] a plugin's values are left out: p.Fails — no display" + System.lineSeparator(),
                saidOf(classes));
        assertEquals("", saidOf(classes), "a run builds the grammar twice, and says it once");
    }

    private static Map.Entry<String, String> throwing(String name) {
        return Map.entry("p/" + name + ".java", "package p; import com.botmaker.plugin.api.*;"
                + " public final class " + name + " extends DeclaredPlugin {"
                + " public " + name + "() { super(StudioPlugin.declare());"
                + " if (true) throw new IllegalStateException(\"no display\"); } }");
    }

    /** What making the grammar of {@code entry} printed. */
    private static String saidOf(Path entry) throws IOException {
        PrintStream before = System.err;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{entry.toUri().toURL()},
                ClasspathGrammarTest.class.getClassLoader());
             PrintStream err = new PrintStream(said, true, StandardCharsets.UTF_8)) {
            System.setErr(err);
            ClasspathGrammar.of(List.of(entry.toString()), loader);
        } finally {
            System.setErr(before);
        }
        return said.toString(StandardCharsets.UTF_8);
    }
}
