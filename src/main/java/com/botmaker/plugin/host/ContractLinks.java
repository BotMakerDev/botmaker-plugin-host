// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Where a plugin's compiled classes and the host's contract do not fit: what they link that the host's has not got,
 * and what the host's asks a plugin to supply that they do not.
 *
 * <p>The contract here is every package the host answers for ({@link #HOST_PACKAGES}): the plugin contract, and
 * bot-api, which it depends on.
 *
 * <h2>Why a link check and not a version</h2>
 *
 * <p>A plugin built against a newer contract than the host's fails the first time it calls the member the
 * host lacks: a {@link NoSuchMethodError} three screens into a session, from a button that looked fine. Nothing
 * earlier can compare versions, because there are none to compare — every tag before 2026-10-06 has the
 * cosmetic {@code 0.0.0-SNAPSHOT} in its pom, and JitPack's tag is not in the jar. What is in the jar is every reference it makes,
 * in each class's constant pool, with its owner, name and descriptor. So the host reads those and looks each
 * one that reaches the contract up in its own. A plugin whose every link resolves loads; one that names
 * something the host lacks is refused at load, with the member named.
 *
 * <p>It is sharper than a version, too. A plugin built against a newer contract that uses nothing new loads
 * fine, which a version comparison would have refused.
 *
 * <p>A version is still read, for one thing only: <em>which way</em> a refused plugin is out of step
 * ({@link Direction}). The plugin's own version is not in its jar, but its flattened pom names the contract tag
 * it pinned, and that is what tells <i>update the plugin</i> from <i>update Studio</i>. It never admits or
 * refuses anything.
 *
 * <h2>A link reaches the contract two ways</h2>
 *
 * <p>Directly, when its owner is a contract class ({@code ToolbarItem.id(…)}). And through the plugin's own
 * class: javac writes an inherited call as a reference to the class it is made on, so {@code newer()} inside
 * a plugin implementing {@code StudioPlugin} is {@code p/Newer.newer()}. So a reference owned by one of the
 * entry's classes is followed up that class's supertypes, through the entry's classes, the contract's and the
 * JDK's. A supertype from anywhere else (the toolkit, a library) cannot be read from here, and a reference
 * that reaches one is not judged: the check refuses only what it can prove is missing.
 *
 * <h2>What a plugin must supply</h2>
 *
 * <p>A method the host's contract asks for and an older plugin never heard of is a reference to nothing: the plugin
 * loads, and the host's call throws {@link AbstractMethodError}. So each concrete class of the entry, and each lambda
 * written for a contract interface, is held against the abstract contract methods above it. One counts as supplied when
 * any class or interface above declares it with a body. A supertype that cannot be read may be what supplies it, so a
 * class with one is not judged.
 *
 * <h2>The contract is read as class files, never reflected</h2>
 *
 * <p>Reflecting on a contract class links every type its members name, and {@code SlotEditor}'s name
 * {@code javafx.scene.Node} — which a headless host (the CLI, the registry's CI) does not have. So a contract
 * class is read the way a plugin's is: its bytes, off the host's loader. Only a JDK class ({@code Object},
 * {@code Enum}, {@code Record}, where a contract type's inherited members live) is reflected.
 *
 * <p>A contract member counts only when it is {@code public} or {@code protected}. A plugin never shares a
 * package with the contract, so a package-private member — a record's constructor made so when steps replaced
 * it — is as missing to it as a deleted one, and fails the same way at run time.
 *
 * <p>The constant-pool reader follows the contract's {@code catalog.SourceOrder}; that one is package-private
 * and keeps only names, so this is a copy that keeps the references too, rather than a widened contract.
 */
public final class ContractLinks {

    /**
     * The packages the host answers for and a plugin's own copy never does: the plugin contract, and bot-api
     * (2026-11-29), which the contract depends on and whose {@code @Param} and {@code Pool} a plugin reads off a bot.
     * {@link PluginLoader} takes them from the host, so they are what this checks.
     */
    static final List<String> HOST_PACKAGES = List.of("com.botmaker.plugin.api.", "com.botmaker.bot.");

    private static final String LAMBDAS = "java/lang/invoke/LambdaMetafactory";

    private static final int PUBLIC = 0x0001;
    private static final int PROTECTED = 0x0004;
    private static final int STATIC = 0x0008;
    private static final int INTERFACE = 0x0200;
    private static final int ABSTRACT = 0x0400;

    private ContractLinks() {
    }

    /** Whether {@code type}, in either spelling, is in a package the host answers for. */
    static boolean hostAnswers(String type) {
        String name = type.replace('/', '.');
        return HOST_PACKAGES.stream().anyMatch(name::startsWith);
    }

    /** What a {@link Link} is to the plugin. */
    public enum Kind {
        /** A type it names. */
        TYPE,
        /** A field it reads or writes. */
        FIELD,
        /** A method or constructor it calls. */
        METHOD,
        /** A method the host's contract asks it for, which it does not supply. */
        UNSUPPLIED
    }

    /**
     * One place a plugin and the contract meet: a class, or a field or method of one.
     *
     * @param owner      the contract class, in class-file spelling
     *                   ({@code com/botmaker/plugin/api/toolbar/ToolbarItem}); for a member reached through a
     *                   plugin's own class, the first contract type above it
     * @param name       the member's name, {@code <init>} for a constructor, or null for the class itself
     * @param descriptor the member's descriptor, or null for the class itself
     * @param kind       what it is to the plugin
     */
    public record Link(String owner, String name, String descriptor, Kind kind) {

        /** {@code ToolbarSteps.Pressing.badge(…)}, {@code ToolbarItem(…)}, {@code Theme.DARK}, {@code Drawn}. */
        public String describe() {
            String type = owner.substring(owner.lastIndexOf('/') + 1).replace('$', '.');
            if (name == null) return type;
            if (kind == Kind.FIELD) return type + "." + name;
            return name.equals("<init>") ? type + "(…)" : type + "." + name + "(…)";
        }
    }

    /**
     * Which side of a mismatch is behind, which is what decides what the user updates.
     *
     * <p>Until 2026-09-29 every mismatch read <i>built for a newer Studio</i>, and the first one a user met was
     * the other way round: an SDK built against contract 0.2 in a Studio on 0.3, naming members 0.3 had
     * deleted. The links alone cannot tell the two apart — a member the host lacks is lacking either way — so
     * the direction comes from the contract tag the plugin's own published pom names ({@link #declaredContract})
     * against the one this host was built with.
     */
    public enum Direction {
        /** The plugin pins an older contract than this host's: update the plugin. */
        OLDER,
        /** The plugin pins a newer contract than this host's: update Studio. */
        NEWER,
        /** Either side's tag is unknown (a local build, a hand-made jar): say what is missing, not whose fault. */
        DIFFERENT
    }

    /** Thrown into a load failure: the plugin does not fit this host's contract. */
    public static final class ContractMismatch extends RuntimeException {

        private final List<Link> missing;
        private final Direction direction;
        private final String pluginContract;

        ContractMismatch(List<Link> missing, Direction direction, String pluginContract) {
            super(message(missing, direction, pluginContract));
            this.missing = List.copyOf(missing);
            this.direction = direction;
            this.pluginContract = pluginContract;
        }

        /** Every link that did not resolve and every method not supplied, in the order the entry's classes were read. */
        public List<Link> missing() {
            return missing;
        }

        public Direction direction() {
            return direction;
        }

        /** The contract tag the plugin was built against ({@code v0.2.1}), or null when its jar does not say. */
        public String pluginContract() {
            return pluginContract;
        }

        private static String message(List<Link> missing, Direction direction, String pluginContract) {
            // A whole missing class says more than each of its members, and says it once.
            Set<String> gone = new HashSet<>();
            for (Link link : missing) if (link.name() == null) gone.add(link.owner());
            String used = listed(missing.stream().filter(link -> link.kind() != Kind.UNSUPPLIED)
                    .filter(link -> link.name() == null || !gone.contains(link.owner())));
            String unsupplied = listed(missing.stream().filter(link -> link.kind() == Kind.UNSUPPLIED));
            List<String> said = new ArrayList<>();
            if (!used.isEmpty()) {
                said.add(switch (direction) {
                    case OLDER -> "it uses " + used + ", which this Studio no longer has";
                    case NEWER -> "it needs " + used;
                    case DIFFERENT -> "it uses " + used + ", which this Studio has not got";
                });
            }
            if (!unsupplied.isEmpty()) said.add("it lacks " + unsupplied + ", which this Studio asks for");
            String why = String.join("; ", said);
            String built = pluginContract == null ? "" : " (contract " + pluginContract + ")";
            return switch (direction) {
                case OLDER -> "built for an older Studio" + built + "; update the plugin. " + sentence(why);
                case NEWER -> "built for a newer Studio" + built + "; update Studio. " + sentence(why);
                case DIFFERENT -> "built for a different Studio" + built + ": " + why;
            };
        }

        /** The first three of {@code links}, and how many more; empty for none. */
        private static String listed(Stream<Link> links) {
            List<String> names = links.map(Link::describe).distinct().toList();
            int shown = Math.min(3, names.size());
            return String.join(", ", names.subList(0, shown))
                    + (names.size() > shown ? " and " + (names.size() - shown) + " more" : "");
        }

        private static String sentence(String words) {
            return words.isEmpty() ? words : Character.toUpperCase(words.charAt(0)) + words.substring(1);
        }
    }

    /**
     * The mismatch {@code missing} amounts to for the plugin at {@code entry}, its direction read off the
     * plugin's pinned contract against this host's.
     */
    public static ContractMismatch mismatch(Path entry, List<Link> missing) {
        return mismatch(entry, missing, hostContract());
    }

    static ContractMismatch mismatch(Path entry, List<Link> missing, String hostContract) {
        String plugin = declaredContract(entry);
        return new ContractMismatch(missing, direction(plugin, hostContract), plugin);
    }

    /**
     * Which side is behind. A host without a tag is a build from {@code main} — a development Studio — and
     * {@code main} is at or past every tag, so a tagged plugin that mismatches it is the older one.
     */
    static Direction direction(String pluginContract, String hostContract) {
        int[] plugin = version(pluginContract);
        if (plugin == null) return Direction.DIFFERENT;
        int[] host = version(hostContract);
        if (host == null) return Direction.OLDER;
        int order = Arrays.compare(plugin, host);
        return order < 0 ? Direction.OLDER : order > 0 ? Direction.NEWER : Direction.DIFFERENT;
    }

    /** {@code v1.2.3} or {@code 1.2.3} as three numbers; null for a snapshot or anything else. */
    private static int[] version(String tag) {
        if (tag == null) return null;
        Matcher m = TAG.matcher(tag.trim());
        if (!m.matches()) return null;
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
    }

    private static final Pattern TAG = Pattern.compile("v?(\\d+)\\.(\\d+)\\.(\\d+)");

    private static final Pattern CONTRACT_PIN = Pattern.compile(
            "<artifactId>botmaker-studio-api</artifactId>\\s*<version>([^<]+)</version>");

    /**
     * The contract tag {@code entry}'s published pom pins, or null. Every released module's pom is flattened, so
     * the jar's {@code META-INF/maven/…/pom.xml} carries the tag the release injected, not the property; a class
     * directory carries no pom and answers null.
     */
    public static String declaredContract(Path entry) {
        if (entry == null || !Files.isRegularFile(entry)) return null;
        try (ZipFile zip = new ZipFile(entry.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry each = entries.nextElement();
                String name = each.getName();
                if (!name.startsWith("META-INF/maven/") || !name.endsWith("/pom.xml")) continue;
                try (InputStream in = zip.getInputStream(each)) {
                    String pin = contractPin(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    if (pin != null) return pin;
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return null;
    }

    private static volatile String hostContract;

    /**
     * The contract tag this host was built with: the pin in this module's own published pom, since a host
     * releases with the contract it pins (host is forced by the contract). Null in a development build.
     */
    static String hostContract() {
        String known = hostContract;
        if (known != null) return known.isEmpty() ? null : known;
        String found = null;
        try (InputStream in = ContractLinks.class.getResourceAsStream(
                "/META-INF/maven/com.github.BotMakerDev/botmaker-plugin-host/pom.xml")) {
            if (in != null) found = contractPin(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            found = null;
        }
        hostContract = found == null ? "" : found;
        return found;
    }

    private static String contractPin(String pom) {
        Matcher m = CONTRACT_PIN.matcher(pom);
        if (!m.find()) return null;
        String pin = m.group(1).trim();
        return pin.startsWith("${") || pin.endsWith("-SNAPSHOT") ? null : pin;
    }

    /**
     * Every contract reference in {@code entry}'s classes that {@code contract} cannot resolve, and every method
     * {@code contract} asks of them that they do not supply; empty when they fit.
     *
     * <p>Total: an unreadable jar or class file contributes nothing, because a plugin whose bytes cannot be
     * read will fail to load for that reason, and says so itself. A class that is itself in the contract's
     * package is skipped — a jar that carries the contract is not linking it.
     *
     * @param entry    a jar, or a directory of classes
     * @param contract the loader the host's own contract classes come from
     */
    public static List<Link> missing(Path entry, ClassLoader contract) {
        Map<String, ClassFile> own = new LinkedHashMap<>();
        try {
            if (Files.isDirectory(entry)) {
                try (Stream<Path> files = Files.walk(entry)) {
                    for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                        try (InputStream in = Files.newInputStream(file)) {
                            keep(ClassFile.read(in), own);
                        }
                    }
                }
            } else if (Files.isRegularFile(entry)) {
                try (ZipFile zip = new ZipFile(entry.toFile())) {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry each = entries.nextElement();
                        String name = each.getName();
                        if (!name.endsWith(".class") || name.startsWith("META-INF/")
                                || name.endsWith("module-info.class")) {
                            continue;
                        }
                        try (InputStream in = zip.getInputStream(each)) {
                            keep(ClassFile.read(in), own);
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // What could be read is still judged; the rest is the loader's to report.
        }

        Resolver resolver = new Resolver(own, contract);
        Set<Link> missing = new LinkedHashSet<>();
        for (ClassFile file : own.values()) {
            for (Reference reference : file.references()) {
                Link link = resolver.missing(reference);
                if (link != null) missing.add(link);
            }
            missing.addAll(resolver.unsupplied(file));
            for (Lambda lambda : file.lambdas()) missing.addAll(resolver.unsupplied(lambda));
        }
        return List.copyOf(missing);
    }

    private static void keep(ClassFile file, Map<String, ClassFile> own) {
        if (file != null && file.name() != null && !hostAnswers(file.name())) own.put(file.name(), file);
    }

    // ---- class files --------------------------------------------------------------------------------------

    /** A reference out of a class's constant pool: a class, or a member of one. */
    private record Reference(String owner, String name, String descriptor, boolean field) {
    }

    /**
     * A lambda or method reference: the interface it is written for and the method it supplies, whose descriptor is
     * null when it may supply that method under several.
     */
    private record Lambda(String type, String name, String descriptor) {
    }

    /**
     * What this check needs of one class file: its name, supertypes and members, the references its constant pool
     * makes, and its lambdas. {@code fields} and {@code methods} hold {@code name + descriptor}, each with its access
     * flags.
     */
    private record ClassFile(String name, int access, String superName, List<String> interfaces,
                             Map<String, Integer> fields, Map<String, Integer> methods,
                             List<Reference> references, List<Lambda> lambdas) {

        /** Null when the bytes are not a class file this reader understands. */
        static ClassFile read(InputStream raw) {
            try {
                DataInputStream in = new DataInputStream(raw);
                if (in.readInt() != 0xCAFEBABE) return null;
                in.readUnsignedShort();                                   // minor version
                in.readUnsignedShort();                                   // major version
                Pool pool = Pool.read(in);
                int access = in.readUnsignedShort();
                String name = pool.className(in.readUnsignedShort());
                String superName = pool.className(in.readUnsignedShort());
                int interfaceCount = in.readUnsignedShort();
                List<String> interfaces = new ArrayList<>(interfaceCount);
                for (int i = 0; i < interfaceCount; i++) interfaces.add(pool.className(in.readUnsignedShort()));
                Map<String, Integer> fields = members(in, pool);
                Map<String, Integer> methods = members(in, pool);
                return new ClassFile(name, access, superName, interfaces, fields, methods, pool.references(),
                        pool.lambdas(bootstraps(in, pool)));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }

        private static Map<String, Integer> members(DataInputStream in, Pool pool) throws IOException {
            int count = in.readUnsignedShort();
            Map<String, Integer> members = new HashMap<>();
            for (int i = 0; i < count; i++) {
                int access = in.readUnsignedShort();
                String name = pool.utf8[in.readUnsignedShort()];
                String descriptor = pool.utf8[in.readUnsignedShort()];
                int attributes = in.readUnsignedShort();
                for (int j = 0; j < attributes; j++) {
                    in.readUnsignedShort();
                    in.skipNBytes(Integer.toUnsignedLong(in.readInt()));
                }
                members.put(name + descriptor, access);
            }
            return members;
        }

        /** The {@code BootstrapMethods} attribute, among the class's own: each one's handle, then its arguments. */
        private static List<int[]> bootstraps(DataInputStream in, Pool pool) throws IOException {
            List<int[]> bootstraps = new ArrayList<>();
            int attributes = in.readUnsignedShort();
            for (int i = 0; i < attributes; i++) {
                String name = pool.utf8[in.readUnsignedShort()];
                long length = Integer.toUnsignedLong(in.readInt());
                if (!"BootstrapMethods".equals(name)) {
                    in.skipNBytes(length);
                    continue;
                }
                int count = in.readUnsignedShort();
                for (int j = 0; j < count; j++) {
                    int handle = in.readUnsignedShort();
                    int[] bootstrap = new int[1 + in.readUnsignedShort()];
                    bootstrap[0] = handle;
                    for (int k = 1; k < bootstrap.length; k++) bootstrap[k] = in.readUnsignedShort();
                    bootstraps.add(bootstrap);
                }
            }
            return bootstraps;
        }

        /** Whether this class itself declares {@code member}, visibly to another package when asked. */
        boolean declares(String member, boolean field, boolean visibleOnly) {
            Integer access = (field ? fields : methods).get(member);
            return access != null && (!visibleOnly || (access & (PUBLIC | PROTECTED)) != 0);
        }
    }

    /**
     * A class file's constant pool: each entry's tag, its UTF-8 text, and its one or two index operands.
     *
     * <p>An unrecognised tag throws, as in {@code SourceOrder}: a constant kind of unknown width makes every
     * later offset meaningless.
     */
    private record Pool(int[] tag, String[] utf8, int[] a, int[] b) {

        static Pool read(DataInputStream in) throws IOException {
            int count = in.readUnsignedShort();
            int[] tag = new int[count];
            String[] utf8 = new String[count];
            int[] a = new int[count];
            int[] b = new int[count];
            for (int i = 1; i < count; i++) {
                tag[i] = in.readUnsignedByte();
                switch (tag[i]) {
                    case 1 -> utf8[i] = in.readUTF();                                   // Utf8
                    case 7, 8, 16, 19, 20 -> a[i] = in.readUnsignedShort();             // Class, String, …
                    case 9, 10, 11, 12, 17, 18 -> {                          // refs, NameAndType, (Invoke)Dynamic
                        a[i] = in.readUnsignedShort();
                        b[i] = in.readUnsignedShort();
                    }
                    case 15 -> {                                                        // MethodHandle
                        in.skipNBytes(1);
                        a[i] = in.readUnsignedShort();
                    }
                    case 3, 4 -> in.skipNBytes(4);                                      // Integer, Float
                    case 5, 6 -> {                                                      // Long, Double
                        in.skipNBytes(8);
                        i++;                                    // eight-byte constants take two pool slots
                    }
                    default -> throw new IOException("unknown constant pool tag " + tag[i]);
                }
            }
            return new Pool(tag, utf8, a, b);
        }

        String className(int index) {
            return index > 0 && index < tag.length && tag[index] == 7 ? utf8[a[index]] : null;
        }

        /** Every class, field and method this pool refers to, array classes read as their element. */
        List<Reference> references() {
            List<Reference> references = new ArrayList<>();
            for (int i = 1; i < tag.length; i++) {
                if (tag[i] == 7) {
                    String owner = elementClass(utf8[a[i]]);
                    if (owner != null) references.add(new Reference(owner, null, null, false));
                } else if (tag[i] == 9 || tag[i] == 10 || tag[i] == 11) {
                    String owner = elementClass(className(a[i]));
                    int nameAndType = b[i];
                    if (owner != null) {
                        references.add(new Reference(owner, utf8[a[nameAndType]], utf8[b[nameAndType]], tag[i] == 9));
                    }
                }
            }
            return references;
        }

        /** Every lambda and method reference this pool makes, by what {@code LambdaMetafactory} is asked for. */
        List<Lambda> lambdas(List<int[]> bootstraps) {
            List<Lambda> lambdas = new ArrayList<>();
            for (int i = 1; i < tag.length; i++) {
                if (tag[i] != 18) continue;
                int[] bootstrap = bootstraps.get(a[i]);
                int factory = a[bootstrap[0]];
                if (!LAMBDAS.equals(className(a[factory]))) continue;
                String made = utf8[b[b[i]]];
                String type = made.substring(made.indexOf(')') + 2, made.length() - 1);
                // altMetafactory may also be given bridges, other descriptors of the one method.
                boolean one = "metafactory".equals(utf8[a[b[factory]]]);
                lambdas.add(new Lambda(type, utf8[a[b[i]]], one ? utf8[a[bootstrap[1]]] : null));
            }
            return lambdas;
        }

        /** The class an array class names, or the class itself; null for an array of primitives. */
        private static String elementClass(String name) {
            if (name == null || !name.startsWith("[")) return name;
            String element = name.substring(name.lastIndexOf('[') + 1);
            return element.startsWith("L") && element.endsWith(";")
                    ? element.substring(1, element.length() - 1) : null;
        }
    }

    // ---- resolving --------------------------------------------------------------------------------------

    /** Whether a member was found: {@code UNKNOWN} when the search reached a class it cannot read. */
    private enum Found { YES, NO, UNKNOWN }

    /** Resolves references against the entry's own classes, the host's contract and the JDK. */
    private static final class Resolver {

        private final Map<String, ClassFile> own;
        private final ClassLoader contract;
        private final Map<String, ClassFile> contractFiles = new HashMap<>();
        private final Map<String, Map<String, Boolean>> platformMembers = new HashMap<>();

        Resolver(Map<String, ClassFile> own, ClassLoader contract) {
            this.own = own;
            this.contract = contract;
        }

        /** The link {@code reference} makes into the contract when it does not resolve, else null. */
        Link missing(Reference reference) {
            String owner = reference.owner();
            if (reference.name() == null) {
                return hostAnswers(owner) && contractFile(owner) == null
                        ? new Link(owner, null, null, Kind.TYPE) : null;
            }
            if (!hostAnswers(owner) && !own.containsKey(owner)) return null;
            String member = reference.name() + reference.descriptor();
            if (reference.name().startsWith("<")) {
                // A constructor or initialiser is the class's own and is never inherited.
                if (!hostAnswers(owner)) return null;
                ClassFile file = contractFile(owner);
                return file != null && file.declares(member, false, true)
                        ? null : new Link(owner, reference.name(), reference.descriptor(), Kind.METHOD);
            }
            List<String> contractTypes = new ArrayList<>();
            Found found = find(owner, member, reference.field(), new HashSet<>(), contractTypes);
            return found == Found.NO && !contractTypes.isEmpty()
                    ? new Link(contractTypes.getFirst(), reference.name(), reference.descriptor(),
                            reference.field() ? Kind.FIELD : Kind.METHOD)
                    : null;
        }

        /** The abstract contract methods above {@code file} that nothing supplies; none for an abstract class. */
        List<Link> unsupplied(ClassFile file) {
            if ((file.access() & (ABSTRACT | INTERFACE)) != 0) return List.of();
            Map<String, Link> asked = new LinkedHashMap<>();
            Set<String> supplied = new HashSet<>();
            if (!gather(file.name(), new HashSet<>(), asked, supplied)) return List.of();
            asked.keySet().removeAll(supplied);
            return List.copyOf(asked.values());
        }

        /** The abstract contract methods of the interface {@code lambda} is written for that it does not supply. */
        List<Link> unsupplied(Lambda lambda) {
            Map<String, Link> asked = new LinkedHashMap<>();
            Set<String> supplied = new HashSet<>();
            if (!gather(lambda.type(), new HashSet<>(), asked, supplied)) return List.of();
            asked.keySet().removeAll(supplied);
            asked.values().removeIf(link -> link.name().equals(lambda.name())
                    && (lambda.descriptor() == null || lambda.descriptor().equals(link.descriptor())));
            return List.copyOf(asked.values());
        }

        /**
         * Adds what the contract types at and above {@code type} ask for, and every method declared there with a body.
         * False when one of them cannot be read.
         */
        private boolean gather(String type, Set<String> seen, Map<String, Link> asked, Set<String> supplied) {
            if (type == null || !seen.add(type)) return true;
            if (platform(type)) {
                Map<String, Boolean> members = platformMembers(type, false);
                if (members == null) return false;
                members.forEach((member, body) -> {
                    if (body) supplied.add(member);
                });
                return true;
            }
            boolean host = hostAnswers(type);
            ClassFile file = host ? contractFile(type) : own.get(type);
            if (file == null) return false;
            file.methods().forEach((member, access) -> {
                if ((access & (PUBLIC | PROTECTED)) == 0 || (access & STATIC) != 0) return;
                if ((access & ABSTRACT) == 0) {
                    supplied.add(member);
                } else if (host) {
                    int descriptor = member.indexOf('(');
                    asked.putIfAbsent(member, new Link(type, member.substring(0, descriptor),
                            member.substring(descriptor), Kind.UNSUPPLIED));
                }
            });
            boolean read = gather(file.superName(), seen, asked, supplied);
            for (String each : file.interfaces()) read &= gather(each, seen, asked, supplied);
            return read;
        }

        private static boolean platform(String owner) {
            return owner.startsWith("java/") || owner.startsWith("javax/");
        }

        /** Whether {@code owner} or a supertype declares {@code member}, as the JVM's resolution would. */
        private Found find(String owner, String member, boolean field, Set<String> seen, List<String> contractTypes) {
            if (owner == null || !seen.add(owner)) return Found.NO;
            ClassFile file;
            if (hostAnswers(owner)) {
                contractTypes.add(owner);
                file = contractFile(owner);
                if (file == null) return Found.NO;
                if (file.declares(member, field, true)) return Found.YES;
            } else if (own.containsKey(owner)) {
                file = own.get(owner);
                if (file.declares(member, field, false)) return Found.YES;
            } else if (platform(owner)) {
                Map<String, Boolean> members = platformMembers(owner, field);
                return members == null ? Found.UNKNOWN : members.containsKey(member) ? Found.YES : Found.NO;
            } else {
                return Found.UNKNOWN;                               // the toolkit, a library: not readable here
            }
            Found result = Found.NO;
            List<String> supertypes = new ArrayList<>(file.interfaces());
            supertypes.add(file.superName());
            for (String supertype : supertypes) {
                Found above = find(supertype, member, field, seen, contractTypes);
                if (above == Found.YES) return Found.YES;
                if (above == Found.UNKNOWN) result = Found.UNKNOWN;
            }
            return result;
        }

        private ClassFile contractFile(String owner) {
            if (contractFiles.containsKey(owner)) return contractFiles.get(owner);
            ClassFile file = null;
            try (InputStream in = contract.getResourceAsStream(owner + ".class")) {
                if (in != null) file = ClassFile.read(in);
            } catch (IOException e) {
                file = null;
            }
            contractFiles.put(owner, file);
            return file;
        }

        /**
         * The visible members of a JDK class and everything above it, by reflection — safe there, since a JDK
         * class names nothing a headless host lacks. Each is held with whether it is an instance method with a body.
         * Null when the class cannot be loaded.
         */
        private Map<String, Boolean> platformMembers(String owner, boolean field) {
            String key = (field ? "F:" : "M:") + owner;
            if (platformMembers.containsKey(key)) return platformMembers.get(key);
            Map<String, Boolean> members = new HashMap<>();
            try {
                Set<Class<?>> types = new LinkedHashSet<>();
                above(Class.forName(owner.replace('/', '.'), false, contract), types);
                for (Class<?> type : types) {
                    if (field) {
                        for (Field each : type.getDeclaredFields()) {
                            if (visible(each.getModifiers())) {
                                members.put(each.getName() + each.getType().descriptorString(), false);
                            }
                        }
                    } else {
                        for (Method each : type.getDeclaredMethods()) {
                            if (visible(each.getModifiers())) {
                                boolean body = (each.getModifiers() & (Modifier.ABSTRACT | Modifier.STATIC)) == 0;
                                members.merge(each.getName() + MethodType.methodType(each.getReturnType(),
                                        each.getParameterTypes()).toMethodDescriptorString(), body, Boolean::logicalOr);
                            }
                        }
                    }
                }
            } catch (ClassNotFoundException | LinkageError e) {
                members = null;
            }
            platformMembers.put(key, members);
            return members;
        }

        /** {@code type}, its superclasses, and every interface above any of them. */
        private static void above(Class<?> type, Set<Class<?>> types) {
            if (type == null || !types.add(type)) return;
            above(type.getSuperclass(), types);
            for (Class<?> each : type.getInterfaces()) above(each, types);
        }

        private static boolean visible(int modifiers) {
            return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
        }
    }
}
