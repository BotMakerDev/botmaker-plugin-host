// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;
import com.botmaker.plugin.api.catalog.FacadeEntry;
import com.botmaker.plugin.api.catalog.PaletteCatalog;
import com.botmaker.plugin.api.palette.PaletteSteps;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A value the bot fills in is declared by a {@code fills} step of the plugin's palette; a factory of the wrong shape,
 * or a second one for a class, declares nothing and says why.
 */
class FilledTypesTest {

    public record Match(int x) {
    }

    public record Score(int value) {
    }

    @SuppressWarnings("unused")
    public static final class Api {
        public static Match last() {
            return null;
        }

        public static Match other() {
            return null;
        }

        public static Match of(int x) {
            return null;
        }

        public static Score zero() {
            return null;
        }

        public static int count() {
            return 0;
        }
    }

    private static PaletteSteps.Fill fill(String name, String label, Class<?>... parameters) throws Exception {
        return new PaletteSteps.Fill(Api.class.getMethod(name, parameters), label);
    }

    @Test
    void each_fill_declares_its_return_type_and_a_wrong_one_says_why() throws Exception {
        FilledTypes.Found found = FilledTypes.read(List.of(fill("last", "Picture match"), fill("other", "Other"),
                fill("of", "Of", int.class), fill("zero", "Score"), fill("count", "Count"), fill("last", "Again")));
        assertEquals(List.of("Match: Picture match <- last", "Score: Score <- zero"), found.filled().stream()
                .map(f -> f.type().getSimpleName() + ": " + f.label() + " <- " + f.call().getName()).toList());
        assertEquals(3, found.problems().size(), found.problems().toString());
        assertTrue(found.problems().stream().anyMatch(p -> p.contains("Api.other()") && p.contains("already")));
        assertTrue(found.problems().stream().anyMatch(p -> p.contains("Api.of()") && p.contains("parameters")));
        assertTrue(found.problems().stream().anyMatch(p -> p.contains("Api.count()") && p.contains("returns int")));
    }

    /** A plain library, its palette declared by the plugin's steps: the step's fill counts, the catalog is the step's. */
    @Test
    void a_palette_step_over_a_plain_library_fills_and_catalogues(@TempDir Path dir) throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assumeTrue(javac != null, "no javac in this JRE");
        String contract = StudioPlugin.class.getProtectionDomain().getCodeSource().getLocation().getPath();

        Path libSrc = Files.createDirectories(dir.resolve("lib-src/lib"));
        Files.writeString(libSrc.resolve("Match.java"), "package lib; public record Match(int x) { }");
        Files.writeString(libSrc.resolve("Vision.java"), "package lib; public final class Vision {"
                + " public static Match last() { return null; } public static void reset() { } }");
        Path lib = Files.createDirectories(dir.resolve("lib"));
        assertEquals(0, javac.run(null, null, null, "-d", lib.toString(), libSrc.resolve("Match.java").toString(),
                libSrc.resolve("Vision.java").toString()), "the library compiles, naming no contract type");

        Path src = Files.createDirectories(dir.resolve("src/p"));
        Files.writeString(src.resolve("ThePlugin.java"), """
                package p;
                import com.botmaker.plugin.api.*;
                import com.botmaker.plugin.api.catalog.Category;
                import com.botmaker.plugin.api.palette.PaletteSteps;
                import com.botmaker.plugin.api.value.Ref;
                public final class ThePlugin extends DeclaredPlugin {
                    public ThePlugin() { super(StudioPlugin.declare().palette(ThePalette.class)); }
                }
                final class ThePalette implements PaletteHolder {
                    @Override public PaletteSteps palette() {
                        return PaletteSteps.of().offer(lib.Vision.class, Category.of("vision", "Vision"))
                                .hidden((Ref.Void0) lib.Vision::reset).fills(lib.Vision::last, "Picture match");
                    }
                }
                """);
        Path classes = Files.createDirectories(dir.resolve("classes"));
        assertEquals(0, javac.run(null, null, null, "-cp", contract + File.pathSeparator + lib,
                "-d", classes.toString(), src.resolve("ThePlugin.java").toString()), "the plugin compiles");
        Path plugin = PluginFixtures.declare(classes, "over-plain-lib", "p.ThePlugin");

        try (PluginLoader loader = PluginLoader.open(List.of(plugin.toString(), lib.toString()))) {
            assertNotNull(loader);
            StudioPlugin loaded = loader.plugins().getFirst().plugin();
            FilledTypes.Found found = FilledTypes.of(loaded);
            assertEquals(List.of("lib.Match: Picture match <- last"), found.filled().stream()
                    .map(f -> f.type().getName() + ": " + f.label() + " <- " + f.call().getName()).toList());
            assertEquals(List.of(), found.problems());
            PaletteCatalog palette = loaded.catalog();
            assertEquals(List.of(), palette.problems());
            FacadeEntry vision = palette.facade("lib.Vision").orElseThrow();
            assertTrue(vision.offered());
            assertTrue(vision.offers("last"));
            assertFalse(vision.offers("reset"), "hidden by the step");
            assertTrue(palette.facade("lib.Match").isPresent(), "what an offered call returns is catalogued");
        }
    }
}
