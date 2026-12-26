// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Which plugin a classpath entry is, read off its poms and nothing else (2026-10-27).
 *
 * <p>A plugin says which class it is the way an npm package states its entry points in its one
 * {@code package.json}: in the one file every Maven artifact has exactly one of. Its pom sets
 * {@code <properties><botmaker.plugin>com.example.MyPlugin</botmaker.plugin></properties>}, and Maven's jar
 * packaging copies that pom to {@code META-INF/maven/<groupId>/<artifactId>/pom.xml}. So the identity (the
 * coordinate), the name a user reads ({@code <name>}) and the class to construct are all known before any of
 * the plugin's code runs, and none of them is a second statement to drift from the build.
 *
 * <p>An entry whose poms name no class is a library. One that has <em>two</em> poms naming a class — a plugin
 * shaded into another — is reported as such, and the loader refuses it: one jar is one plugin, because every
 * jar-scoped answer (which plugin owns a class, what its code may name) needs it. A pom that names a
 * class but cannot be used — no coordinate, an unresolved {@code ${…}}, XML that does not parse — is a problem
 * the loader reports, not a library: a plugin must never vanish without a word.
 *
 * <p>The pom is read as written, not as Maven's effective model: the property must be literal in the jar's pom,
 * which is why a flattened plugin pom keeps {@code properties}. A class directory has no {@code META-INF/maven}:
 * Maven writes it only into the jar. A {@code target/classes} entry reads the module's {@code pom.xml} two levels
 * up instead, which is what {@code botmaker plugin validate} run in a plugin's folder loads.
 *
 * <p>Read with {@code maven-model}, the parser Studio and the CLI read poms with. No plugin code runs here.
 */
public final class PluginPoms {

    /** The property a plugin's pom names its class by. */
    public static final String PROPERTY = "botmaker.plugin";

    /**
     * The property a plugin's pom names the coordinates it was published under before by (2026-12-19, spec
     * {@code 2026-12-19-library-to-plugin-design.md} decision 6): {@code groupId:artifactId}, comma-separated. A bot
     * naming one of them follows the plugin to its coordinate now.
     */
    public static final String FORMERLY = "botmaker.plugin.formerly";

    private static final String MAVEN = "META-INF/maven/";

    /** The plugin contract's artifactId; its groupId has changed once, so it is not asked. */
    private static final String CONTRACT = "botmaker-studio-api";

    private PluginPoms() {
    }

    /**
     * One pom that names a plugin class.
     *
     * @param coordinate  the pom's {@code groupId} (or its parent's) and {@code artifactId}
     * @param name        its {@code <name>}, or the artifactId when it has none
     * @param pluginClass the binary name {@value #PROPERTY} gives
     * @param formerly    the coordinates {@value #FORMERLY} names, in its order; empty when it names none
     */
    public record PluginPom(PluginCoordinate coordinate, String name, String pluginClass,
                            List<PluginCoordinate> formerly) {

        public PluginPom {
            formerly = List.copyOf(formerly);
        }

        /** A pom that names no former coordinate. */
        public PluginPom(PluginCoordinate coordinate, String name, String pluginClass) {
            this(coordinate, name, pluginClass, List.of());
        }

        /**
         * Whether a bot may write what code in the package {@code from} names of the package {@code named}: nothing of
         * an {@code internal} package, and nothing of the declared class's package, its own half, or below it. A
         * plugin whose API sits there too, so that {@code from} is inside, has no half of its own.
         */
        public boolean nameable(String from, String named) {
            if (List.of(named.split("\\.")).contains("internal")) return false;
            int cut = pluginClass.lastIndexOf('.');
            if (cut < 0) return true;
            String own = pluginClass.substring(0, cut);
            return inside(from, own) || !inside(named, own);
        }

        private static boolean inside(String name, String own) {
            return name.equals(own) || name.startsWith(own + ".");
        }
    }

    /**
     * What an entry's poms say: each pom naming a class, and a sentence per pom that tried to and cannot be used.
     * No pom and no problem is a library.
     */
    public record Found(List<PluginPom> poms, List<String> problems) {

        public Found {
            poms = List.copyOf(poms);
            problems = List.copyOf(problems);
        }
    }

    /** What {@code entry}, a jar or a class directory, declares. */
    public static Found find(Path entry) {
        List<PluginPom> poms = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        for (Pom pom : poms(entry, problems)) parse(pom, poms, problems);
        return new Found(poms, problems);
    }

    /** Why an entry whose poms name several plugins gives none of them. */
    static String several(List<PluginPom> poms) {
        return "its poms name " + poms.size() + " plugins (" + String.join(", ", poms.stream()
                .map(PluginPom::pluginClass).toList()) + "); one jar is one plugin, so none of them is loaded";
    }

    /**
     * The plugin contract's version {@code entry}'s poms pin, the plugin's own pom before a library's; null when none
     * pins a released one.
     */
    static String contract(Path entry) {
        String first = null;
        for (Pom pom : poms(entry, new ArrayList<>())) {
            String pin = contract(pom.bytes());
            if (pin == null) continue;
            List<PluginPom> named = new ArrayList<>();
            parse(pom, named, new ArrayList<>());
            if (!named.isEmpty()) return pin;
            if (first == null) first = pin;
        }
        return first;
    }

    /** The plugin contract's version {@code pom} pins; null for none, a property or a snapshot. */
    static String contract(byte[] pom) {
        Model model;
        try {
            model = new MavenXpp3Reader().read(new ByteArrayInputStream(pom), false);
        } catch (IOException | XmlPullParserException | RuntimeException unreadable) {
            return null;
        }
        List<Dependency> declared = new ArrayList<>(model.getDependencies());
        if (model.getDependencyManagement() != null) {
            declared.addAll(model.getDependencyManagement().getDependencies());
        }
        return declared.stream().filter(each -> CONTRACT.equals(plain(each.getArtifactId())))
                .map(each -> plain(each.getVersion()))
                .filter(version -> !version.isEmpty() && !version.endsWith("-SNAPSHOT"))
                .findFirst().orElse(null);
    }

    /** Every pom in {@code entry} that names a plugin class; empty for a library. */
    public static List<PluginPom> read(Path entry) {
        return find(entry).poms();
    }

    /** Whether {@code entry} is a plugin: exactly one of its poms names a class. */
    public static boolean declaresPlugin(Path entry) {
        return read(entry).size() == 1;
    }

    /** One pom's bytes and where they were read from, for a problem's sentence. */
    record Pom(String where, byte[] bytes) {
    }

    /** {@code pom} as a plugin's into {@code poms}, or a sentence into {@code problems}, or nothing for a library's. */
    static void parse(Pom pom, List<PluginPom> poms, List<String> problems) {
        Model model;
        try {
            model = new MavenXpp3Reader().read(new ByteArrayInputStream(pom.bytes()), false);
        } catch (IOException | XmlPullParserException | RuntimeException unreadable) {
            if (new String(pom.bytes(), StandardCharsets.UTF_8).contains(PROPERTY)) {
                problems.add(pom.where() + " names a plugin but does not parse: " + unreadable.getMessage());
            }
            return;
        }
        String raw = model.getProperties().getProperty(PROPERTY);
        if (raw == null || raw.isBlank()) return;
        String pluginClass = plain(raw);
        String groupId = plain(model.getGroupId());
        if (groupId.isEmpty() && model.getParent() != null) groupId = plain(model.getParent().getGroupId());
        String artifactId = plain(model.getArtifactId());
        if (pluginClass.isEmpty()) {
            problems.add(pom.where() + "'s " + PROPERTY + " is " + raw.strip() + ", which nothing resolved: write the"
                    + " class's name itself");
        } else if (groupId.isEmpty() || artifactId.isEmpty()) {
            problems.add(pom.where() + " names " + pluginClass + " but has no literal groupId and artifactId,"
                    + " which are the plugin's id");
        } else {
            String name = plain(model.getName());
            PluginCoordinate coordinate = new PluginCoordinate(groupId, artifactId);
            List<PluginCoordinate> formerly = formerly(pom.where(), coordinate,
                    model.getProperties().getProperty(FORMERLY), problems);
            poms.add(new PluginPom(coordinate, name.isEmpty() ? artifactId : name, pluginClass, formerly));
        }
    }

    /**
     * The coordinates {@code raw}, a pom's {@value #FORMERLY}, names. An entry that is no {@code groupId:artifactId},
     * or is the plugin's own {@code coordinate}, is left out with a sentence in {@code problems}; the plugin still
     * loads.
     */
    static List<PluginCoordinate> formerly(String where, PluginCoordinate coordinate, String raw,
                                           List<String> problems) {
        if (raw == null || raw.isBlank()) return List.of();
        List<PluginCoordinate> out = new ArrayList<>();
        for (String each : raw.split(",")) {
            String text = plain(each);
            if (text.isEmpty()) continue;
            PluginCoordinate former = PluginCoordinate.parse(text);
            if (former == null) {
                problems.add(where + "'s " + FORMERLY + " names " + each.strip() + ", which is no groupId:artifactId");
            } else if (former.equals(coordinate)) {
                problems.add(where + "'s " + FORMERLY + " names the plugin's own coordinate " + former);
            } else if (!out.contains(former)) {
                out.add(former);
            }
        }
        return List.copyOf(out);
    }

    /** {@code text} stripped, or empty when absent or still an unresolved {@code ${…}}. */
    private static String plain(String text) {
        String stripped = text == null ? "" : text.strip();
        return stripped.contains("${") ? "" : stripped;
    }

    /**
     * Every {@code META-INF/maven/<g>/<a>/pom.xml} in {@code entry}, or a class directory's module pom. A pom that
     * cannot be read is skipped on its own; an entry that is not a readable jar or directory has none, and a
     * {@code .jar} that cannot be opened is a sentence in {@code problems}.
     */
    private static List<Pom> poms(Path entry, List<String> problems) {
        List<Pom> poms = new ArrayList<>();
        if (entry == null) return poms;
        if (Files.isDirectory(entry)) {
            Path maven = entry.resolve(MAVEN);
            if (Files.isDirectory(maven)) {
                try (Stream<Path> files = Files.walk(maven, 3)) {
                    for (Path file : files.filter(Files::isRegularFile)
                            .filter(f -> isMavenPom(entry.relativize(f).toString().replace('\\', '/'))).toList()) {
                        read(entry.relativize(file).toString(), file, poms);
                    }
                } catch (IOException | RuntimeException unreadable) {
                    // a directory that cannot be walked declares nothing
                }
            }
            Path module = moduleOf(entry);
            if (poms.isEmpty() && module != null) read(module.toString(), module, poms);
        } else if (Files.isRegularFile(entry)) {
            try (ZipFile zip = new ZipFile(entry.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry each = entries.nextElement();
                    if (each.isDirectory() || !isMavenPom(each.getName())) continue;
                    try (InputStream in = zip.getInputStream(each)) {
                        poms.add(new Pom(entry.getFileName() + "!/" + each.getName(), in.readAllBytes()));
                    } catch (IOException | RuntimeException unreadable) {
                        // this pom alone is skipped
                    }
                }
            } catch (IOException | RuntimeException notAJar) {
                String name = entry.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    problems.add(name + " cannot be opened, so no plugin is read from it: " + notAJar.getMessage());
                }
            }
        }
        return poms;
    }

    private static void read(String where, Path file, List<Pom> poms) {
        try {
            poms.add(new Pom(where, Files.readAllBytes(file)));
        } catch (IOException | RuntimeException unreadable) {
            // this pom alone is skipped
        }
    }

    /** {@code <module>/pom.xml} for a {@code <module>/target/classes} directory, or null. */
    private static Path moduleOf(Path classes) {
        Path target = classes.toAbsolutePath().normalize().getParent();
        if (target == null || !classes.getFileName().toString().equals("classes")
                || !target.getFileName().toString().equals("target") || target.getParent() == null) {
            return null;
        }
        Path pom = target.getParent().resolve("pom.xml");
        return Files.isRegularFile(pom) ? pom : null;
    }

    /** {@code META-INF/maven/<g>/<a>/pom.xml}, and nothing deeper or shallower. */
    private static boolean isMavenPom(String name) {
        if (!name.startsWith(MAVEN) || !name.endsWith("/pom.xml")) return false;
        return name.substring(MAVEN.length()).split("/").length == 3;
    }
}
