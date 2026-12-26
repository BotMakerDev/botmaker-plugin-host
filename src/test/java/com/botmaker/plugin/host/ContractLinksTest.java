// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A plugin built against a newer contract is refused at load, naming what it needs; one built against this
 * contract loads.
 *
 * <p>The newer contract is a stub compiled here: the plugin's classes are built against it, then read against
 * the real one, which is exactly the state of a jar built for a later Studio.
 */
class ContractLinksTest {

    private static final ClassLoader CONTRACT = StudioPlugin.class.getClassLoader();

    @Test
    void a_member_this_contract_lacks_is_missing(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/StudioPlugin.java",
                "package com.botmaker.plugin.api; public interface StudioPlugin {"
                        + " String id(); default void newer() {} }"),
                Map.of("p/Newer.java",
                        "package p; public final class Newer implements com.botmaker.plugin.api.StudioPlugin {"
                                + " public String id() { newer(); return \"test.newer\"; } }"));

        List<ContractLinks.Link> missing = ContractLinks.missing(classes, CONTRACT);

        assertEquals(List.of("StudioPlugin.newer(…)"), missing.stream().map(ContractLinks.Link::describe).toList());
    }

    @Test
    void a_class_this_contract_lacks_is_missing(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/Later.java",
                "package com.botmaker.plugin.api; public final class Later { public static int soon() { return 1; } }"),
                Map.of("p/UsesLater.java",
                        "package p; public final class UsesLater {"
                                + " int use() { return com.botmaker.plugin.api.Later.soon(); } }"));

        List<String> missing = ContractLinks.missing(classes, CONTRACT).stream()
                .map(ContractLinks.Link::describe).toList();

        assertTrue(missing.contains("Later"), missing.toString());
        assertTrue(missing.contains("Later.soon(…)"), missing.toString());
    }

    /**
     * The trap the steps close: a record's public constructor, made private when a step builder replaced it.
     * A plugin compiled against the record links a constructor that still exists and may not be called.
     */
    @Test
    void a_constructor_this_contract_hides_is_missing(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/source/ManagedValue.java",
                "package com.botmaker.plugin.api.source; public final class ManagedValue<T> {"
                        + " public ManagedValue(String id, String reason, String holder, Class<T> type, T initial) {} }"),
                Map.of("p/Builds.java",
                        "package p; public final class Builds { Object make() { return new"
                                + " com.botmaker.plugin.api.source.ManagedValue<>(\"a\", \"b\", null, String.class, \"\"); } }"));

        List<String> missing = ContractLinks.missing(classes, CONTRACT).stream()
                .map(ContractLinks.Link::describe).toList();

        assertEquals(List.of("ManagedValue(…)"), missing);
    }

    @Test
    void a_plugin_built_against_this_contract_links_nothing_missing(@TempDir Path dir) throws IOException {
        Path classes = compile(dir, contractPath(), Map.of("p/Current.java",
                "package p; import com.botmaker.plugin.api.*; import com.botmaker.plugin.api.toolbar.*;"
                        + " public final class Current extends DeclaredPlugin {"
                        + " public Current() { super(StudioPlugin.declare()); }"
                        + " String id() { return \"test.current\"; }"
                        + " ToolbarItem item() { return ToolbarItem.id(\"x\").label(\"x\").tooltip(\"y\")"
                        + " .onBar(1).enabledWhen(EnabledWhen.ALWAYS).onPress(() -> c -> { }); }"
                        + " String name() { return ToolbarItem.Place.BAR.name() + id().hashCode(); } }"));

        assertEquals(List.of(), ContractLinks.missing(classes, CONTRACT));
    }

    // ---- bot-api, which the host answers for too ----

    @Test
    void a_bot_api_member_this_host_lacks_is_missing(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/bot/params/Params.java",
                "package com.botmaker.bot.params; public final class Params { public static void later() {} }",
                "com/botmaker/bot/params/Soon.java",
                "package com.botmaker.bot.params; public final class Soon { public static void soon() {} }"),
                Map.of("p/Uses.java",
                        "package p; import com.botmaker.bot.params.*; public final class Uses {"
                                + " void use() { Params.later(); Soon.soon(); } }"));

        assertEquals(Set.of("Params.later(…)", "Soon", "Soon.soon(…)"),
                Set.copyOf(described(ContractLinks.missing(classes, CONTRACT))));
    }

    // ---- what the contract asks a plugin to supply ----

    @Test
    void a_holder_without_a_method_this_contract_asks_for_is_refused(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/ToolbarHolder.java",
                "package com.botmaker.plugin.api; public interface ToolbarHolder { }"),
                Map.of("p/Buttons.java",
                        "package p; public final class Buttons implements com.botmaker.plugin.api.ToolbarHolder { }"));

        List<ContractLinks.Link> missing = ContractLinks.missing(classes, CONTRACT);

        assertEquals(List.of("ToolbarHolder.toolbar(…)"), described(missing));
        assertEquals("built for a different Studio: it lacks ToolbarHolder.toolbar(…), which this Studio asks for",
                ContractLinks.mismatch(classes, missing).getMessage());
    }

    @Test
    void a_lambda_written_for_another_method_is_refused(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/ToolbarHolder.java",
                "package com.botmaker.plugin.api; public interface ToolbarHolder { java.util.List<Object> buttons(); }"),
                Map.of("p/Buttons.java",
                        "package p; public final class Buttons {"
                                + " Object make() { com.botmaker.plugin.api.ToolbarHolder h = () -> null; return h; } }"));

        assertEquals(List.of("ToolbarHolder.toolbar(…)"), described(ContractLinks.missing(classes, CONTRACT)));
    }

    /** Each way a method can be supplied: itself, a base class of its own, a default, the JDK, a lambda. */
    @Test
    void a_method_supplied_anywhere_above_is_not_missing(@TempDir Path dir) throws IOException {
        // javac refuses a class whose JDK default meets an abstract method; the JVM runs one an older contract let by.
        Path before = compile(dir.resolve("before"), null, Map.of("com/botmaker/plugin/api/Streams.java",
                "package com.botmaker.plugin.api; public interface Streams { }"));
        Path host = compile(dir.resolve("host"), null, Map.of(
                "com/botmaker/plugin/api/Asked.java",
                "package com.botmaker.plugin.api; public interface Asked { String name(); }",
                "com/botmaker/plugin/api/Streams.java",
                "package com.botmaker.plugin.api; public interface Streams {"
                        + " java.util.stream.Stream<String> stream(); String toString(); }",
                "com/botmaker/plugin/api/Given.java",
                "package com.botmaker.plugin.api; public interface Given extends Asked {"
                        + " default String name() { return \"given\"; } }"));
        Path classes = compile(dir.resolve("plugin"), before + File.pathSeparator + host, Map.of("p/All.java",
                "package p; import com.botmaker.plugin.api.*;"
                        + " final class Itself implements Asked { public String name() { return \"\"; } }"
                        + " abstract class Base { public String name() { return \"\"; } }"
                        + " final class ByBase extends Base implements Asked { }"
                        + " abstract class Partly implements Asked { }"
                        + " final class ByDefault implements Given { }"
                        + " enum ByEnum implements Asked { ONE }"
                        + " final class ByJdk extends java.util.ArrayList<String> implements Streams { }"
                        + " final class Lambdas { Asked plain = () -> \"\";"
                        + " Object both = (Asked & java.io.Serializable) () -> \"\"; }"));

        try (URLClassLoader contract = new URLClassLoader(new URL[]{host.toUri().toURL()}, null)) {
            assertEquals(List.of(), described(ContractLinks.missing(classes, contract)));
        }
    }

    @Test
    void a_class_above_which_something_cannot_be_read_is_not_judged(@TempDir Path dir) throws IOException {
        Path stub = compile(dir.resolve("stub"), null, Map.of(
                "com/botmaker/plugin/api/ToolbarHolder.java",
                "package com.botmaker.plugin.api; public interface ToolbarHolder { }",
                "lib/Base.java", "package lib; public abstract class Base { }"));
        Path classes = compile(dir.resolve("plugin"), stub.toString(), Map.of("p/Buttons.java",
                "package p; public final class Buttons extends lib.Base"
                        + " implements com.botmaker.plugin.api.ToolbarHolder { }"));

        assertEquals(List.of(), described(ContractLinks.missing(classes, CONTRACT)));
    }

    @Test
    void the_loader_refuses_the_newer_plugin_and_says_what_it_needs(@TempDir Path dir) throws IOException {
        Path classes = compileAgainstStub(dir, Map.of(
                "com/botmaker/plugin/api/StudioPlugin.java",
                "package com.botmaker.plugin.api; public interface StudioPlugin {"
                        + " String id(); default void newer() {} }"),
                Map.of("p/Newer.java",
                        "package p; public final class Newer implements com.botmaker.plugin.api.StudioPlugin {"
                                + " public String id() { newer(); return \"test.newer\"; } }"));
        PluginFixtures.declare(classes, "newer", "p.Newer");

        PluginLoader.Loaded loaded = PluginLoader.openReporting(List.of(classes.toString()));

        assertNull(loaded.loader());
        // A class directory carries no pom, so which side is behind is not known: the line says what is missing.
        assertEquals(List.of("p.Newer — built for a different Studio: it uses StudioPlugin.newer(…),"
                        + " which this Studio has not got"),
                loaded.failures().stream().map(PluginLoader.PluginFailure::describe).toList());
    }

    // ---- which side is behind ----

    @Test
    void the_direction_is_the_plugins_pin_against_the_hosts() {
        assertEquals(ContractLinks.Direction.OLDER, ContractLinks.direction("v0.2.1", "v0.3.0"));
        assertEquals(ContractLinks.Direction.NEWER, ContractLinks.direction("v0.4.0", "v0.3.0"));
        assertEquals(ContractLinks.Direction.NEWER, ContractLinks.direction("v0.10.0", "v0.9.3"));
        assertEquals(ContractLinks.Direction.DIFFERENT, ContractLinks.direction(null, "v0.3.0"));
        assertEquals(ContractLinks.Direction.DIFFERENT, ContractLinks.direction("v0.3.0", "v0.3.0"));
        // A development host is main, at or past every tag.
        assertEquals(ContractLinks.Direction.OLDER, ContractLinks.direction("v0.2.1", null));
    }

    @Test
    void a_jars_flattened_pom_names_its_contract(@TempDir Path dir) throws IOException {
        Path tagged = jar(dir.resolve("tagged.jar"), Map.of("META-INF/maven/g/a/pom.xml", pom("v0.2.1")));
        Path snapshot = jar(dir.resolve("snapshot.jar"), Map.of("META-INF/maven/g/a/pom.xml", pom("0.0.0-SNAPSHOT")));
        Path none = jar(dir.resolve("none.jar"), Map.of("x.txt", "x"));

        assertEquals("v0.2.1", ContractLinks.declaredContract(tagged));
        assertNull(ContractLinks.declaredContract(snapshot));
        assertNull(ContractLinks.declaredContract(none));
    }

    /** Read as Maven reads it: a comment is no pin, and the elements come in any order. */
    @Test
    void a_pin_is_the_dependencys_own(@TempDir Path dir) throws IOException {
        String commented = "<!-- <dependency><artifactId>botmaker-studio-api</artifactId><version>v0.1.0</version>"
                + "</dependency> -->";
        String pinned = "<dependency><version>v0.2.0</version><scope>provided</scope>"
                + "<artifactId>botmaker-studio-api</artifactId></dependency>";
        Path both = jar(dir.resolve("both.jar"), Map.of("META-INF/maven/g/a/pom.xml",
                "<project><dependencies>" + commented + pinned + "</dependencies></project>"));
        Path comment = jar(dir.resolve("comment.jar"), Map.of("META-INF/maven/g/a/pom.xml",
                "<project><dependencies>" + commented + "</dependencies></project>"));

        assertEquals("v0.2.0", ContractLinks.declaredContract(both));
        assertNull(ContractLinks.declaredContract(comment));
    }

    /** A jar that carries a library's pom too answers by the plugin's, wherever it stands in the jar. */
    @Test
    void the_plugins_own_pom_says_its_contract(@TempDir Path dir) throws IOException {
        Map<String, String> entries = new java.util.LinkedHashMap<>();
        entries.put("META-INF/maven/g/library/pom.xml", PluginFixtures.pom("g", "library", null, "v0.1.0"));
        entries.put("META-INF/maven/g/plugin/pom.xml", PluginFixtures.pom("g", "plugin", "p.A", "v0.2.0"));

        assertEquals("v0.2.0", ContractLinks.declaredContract(jar(dir.resolve("two.jar"), entries)));
    }

    @Test
    void a_version_too_long_for_a_number_is_unknown() {
        assertEquals(ContractLinks.Direction.DIFFERENT, ContractLinks.direction("1.2.99999999999", "v0.3.0"));
        assertEquals(ContractLinks.Direction.OLDER, ContractLinks.direction("v0.2.1", "99999999999.0.0"));
    }

    /**
     * The user's case of 2026-09-29: an SDK whose plugin extends a contract type Studio has since deleted. The
     * provider cannot even be resolved, so before the fix the line was {@code a plugin — com/…/Gone is not on
     * the classpath}, naming neither the plugin nor the way out.
     */
    @Test
    void a_plugin_built_on_a_deleted_contract_type_is_named_and_called_older(@TempDir Path dir) throws IOException {
        Path stub = compile(dir.resolve("stub"), contractPath(), Map.of(
                "com/botmaker/plugin/api/Gone.java",
                "package com.botmaker.plugin.api; public abstract class Gone extends DeclaredPlugin {"
                        + " protected Gone() { super(StudioPlugin.declare()); } }"));
        Path classes = compile(dir.resolve("plugin"), stub + File.pathSeparator + contractPath(), Map.of(
                "p/Old.java",
                "package p; public final class Old extends com.botmaker.plugin.api.Gone { }"));
        Map<String, String> entries = new java.util.HashMap<>();
        entries.put("p/Old.class", PluginFixtures.bytes(classes.resolve("p/Old.class")));
        entries.put("META-INF/maven/g/old/pom.xml", PluginFixtures.pom("g", "old", "p.Old", "v0.0.1"));
        Path jar = jar(dir.resolve("old.jar"), entries);

        PluginLoader.Loaded loaded = PluginLoader.openReporting(List.of(jar.toString()));

        assertNull(loaded.loader());
        assertEquals(1, loaded.failures().size(), loaded.failures().toString());
        PluginLoader.PluginFailure failure = loaded.failures().getFirst();
        assertEquals("p.Old", failure.provider());
        ContractLinks.ContractMismatch mismatch = (ContractLinks.ContractMismatch) failure.cause();
        assertEquals(ContractLinks.Direction.OLDER, mismatch.direction());
        assertEquals("v0.0.1", mismatch.pluginContract());
        assertTrue(failure.describe().startsWith("p.Old — built for an older Studio (contract v0.0.1); update the plugin."),
                failure.describe());
    }

    // ---- fixtures ----

    private static List<String> described(List<ContractLinks.Link> links) {
        return links.stream().map(ContractLinks.Link::describe).toList();
    }

    /** Compiles {@code stub} alone, then {@code plugin} against it, and answers the plugin's classes. */
    private static Path compileAgainstStub(Path dir, Map<String, String> stub, Map<String, String> plugin)
            throws IOException {
        Path stubClasses = compile(dir.resolve("stub"), null, stub);
        return compile(dir.resolve("plugin"), stubClasses.toString(), plugin);
    }

    private static Path compile(Path dir, String classpath, Map<String, String> sources) throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        assumeTrue(javac != null, "no javac in this JRE");
        List<String> args = new ArrayList<>();
        if (classpath != null) args.addAll(List.of("-cp", classpath));
        Path classes = Files.createDirectories(dir.resolve("classes"));
        args.addAll(List.of("-d", classes.toString()));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        // A fixture that stops compiling is this test failing, never a reason to skip it.
        assertEquals(0, javac.run(null, null, null, args.toArray(String[]::new)), "the fixture compiles");
        return classes;
    }

    private static String pom(String contract) {
        return "<project><dependencies><dependency><groupId>com.github.BotMakerDev</groupId>"
                + "<artifactId>botmaker-studio-api</artifactId>\n      <version>" + contract
                + "</version></dependency></dependencies></project>";
    }

    /** A jar of {@code entries}; each value's chars are written as bytes one-for-one (ISO-8859-1). */
    private static Path jar(Path file, Map<String, String> entries) throws IOException {
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(file))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new java.util.zip.ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
                out.closeEntry();
            }
        }
        return file;
    }

    private static String contractPath() {
        return StudioPlugin.class.getProtectionDomain().getCodeSource().getLocation().getPath();
    }
}
