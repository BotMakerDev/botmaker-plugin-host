// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;
import com.botmaker.plugin.api.catalog.FacadeEntry;
import com.botmaker.plugin.api.catalog.PaletteCatalog;
import com.botmaker.plugin.api.palette.Fills;
import com.botmaker.plugin.api.palette.PaletteSteps;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The values a plugin's bot fills in, as a host reads them: every {@link Fills} method in the jar the plugin was
 * loaded from, each declaring its return type. The host turns each into a type whose fresh value is a call to the
 * method, drawn as a pill saying its label; this module has no JavaFX, so it hands over what it found and the
 * host draws.
 *
 * <p>Like {@link Palettes}, discovery reads the plugin's own jar (and the jars its palette's classes are in), links
 * nothing ({@link JarClasses}) and
 * degrades rather than throws: a method of the wrong shape, a class filled twice or an unreadable jar is a line in
 * {@link Found#problems()} and declares nothing. Found once per plugin class and kept, since every host asks
 * for a plugin's types many times and the jar does not change under a loaded class.
 */
public final class FilledTypes {

    /**
     * One {@link Fills} method: the class it fills, the call a fresh value is written as, and what the pill says
     * — the annotation's label, or the class's simple name.
     */
    public record Filled(Class<?> type, Method call, String label) {
    }

    /** What a plugin's jar fills, by class name, and what was refused. */
    public record Found(List<Filled> filled, List<String> problems) {
        public Found {
            filled = List.copyOf(filled);
            problems = List.copyOf(problems);
        }
    }

    /** What each plugin class fills, kept from its first ask. */
    private static final ClassValue<AtomicReference<Found>> FOUND = new ClassValue<>() {
        @Override
        protected AtomicReference<Found> computeValue(Class<?> plugin) {
            return new AtomicReference<>();
        }
    };

    private FilledTypes() {
    }

    /**
     * What {@code plugin} fills: what its palette's steps declare ({@link PaletteSteps#fills}), then its own jar's
     * {@link Fills} methods and those of each jar its palette's classes come from (a plugin over a library, as the SDK
     * is since 2026-12-19: the library carries the annotations). Found on the first ask for its class.
     */
    public static Found of(StudioPlugin plugin) {
        AtomicReference<Found> kept = FOUND.get(plugin.getClass());
        if (kept.get() == null) kept.compareAndSet(null, discover(declared(plugin), anchors(plugin)));
        return kept.get();
    }

    /** The fills {@code plugin}'s palette steps declare; none when its palette cannot be read. */
    private static List<PaletteSteps.Fill> declared(StudioPlugin plugin) {
        try {
            return plugin.palette().fills();
        } catch (RuntimeException | LinkageError unread) {
            return List.of(); // the palette's own problem, reported where it is read
        }
    }

    /** Every {@link Fills} method in the jar or class directory {@code anchor} was loaded from. */
    public static Found discover(Class<?> anchor) {
        return discover(List.of(anchor));
    }

    /** One class per jar to read: the plugin's own, then one of each other jar its palette's classes are in. */
    static List<Class<?>> anchors(StudioPlugin plugin) {
        Map<Object, Class<?>> bySource = new LinkedHashMap<>();
        Object own = source(plugin.getClass());
        bySource.put(own == null ? plugin.getClass() : own, plugin.getClass());
        PaletteCatalog palette;
        try {
            palette = Palettes.of(plugin);
        } catch (RuntimeException | LinkageError unread) {
            return List.copyOf(bySource.values()); // the palette's own problem, reported where it is read
        }
        for (FacadeEntry facade : palette.facades()) {
            Object source = source(facade.type());
            if (source != null) bySource.putIfAbsent(source, facade.type()); // a JDK class has no jar of the plugin's
        }
        return List.copyOf(bySource.values());
    }

    /** Where {@code type} was loaded from, or {@code null} when that cannot be told (a JDK class). */
    private static Object source(Class<?> type) {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        return source == null || source.getLocation() == null ? null : source.getLocation().toString();
    }

    private static Found discover(List<Class<?>> anchors) {
        return discover(List.of(), anchors);
    }

    /** The fills a palette's steps declare, then those its anchors' jars annotate. */
    private static Found discover(List<PaletteSteps.Fill> declared, List<Class<?>> anchors) {
        List<String> problems = new ArrayList<>();
        Map<String, Filled> byType = new HashMap<>();
        List<Filled> filled = new ArrayList<>();
        for (PaletteSteps.Fill fill : declared) add(fill.call(), fill.label(), byType, filled, problems);
        for (Class<?> anchor : anchors) discover(anchor, byType, filled, problems);
        return new Found(filled, problems);
    }

    private static void discover(Class<?> anchor, Map<String, Filled> byType, List<Filled> filled,
                                 List<String> problems) {
        for (Class<?> owner : JarClasses.naming(anchor, Fills.class, problems)) {
            Method[] methods;
            try {
                methods = owner.getDeclaredMethods();
            } catch (LinkageError e) {
                problems.add(owner.getName() + ": its methods cannot be read (" + e + ")");
                continue;
            }
            List<Method> marked = new ArrayList<>();
            for (Method method : methods) if (method.isAnnotationPresent(Fills.class)) marked.add(method);
            marked.sort(Comparator.comparing(Method::getName));
            for (Method method : marked) {
                String label = method.getAnnotation(Fills.class).label();
                add(method, label.isBlank() ? method.getReturnType().getSimpleName() : label.strip(), byType, filled,
                        problems);
            }
        }
    }

    /** {@code method} filling its return type, unless its shape is wrong or the type is filled already. */
    private static void add(Method method, String label, Map<String, Filled> byType, List<Filled> filled,
                            List<String> problems) {
        String name = method.getDeclaringClass().getName() + "." + method.getName() + "()";
        String why = shapeProblem(method);
        if (why != null) {
            problems.add("@Fills " + name + " " + why);
            return;
        }
        Class<?> type = method.getReturnType();
        Filled before = byType.get(type.getName());
        if (before != null) {
            // Declared by step and still annotated (until plugin engine phase 4): one fill, no problem.
            if (before.call().equals(method)) return;
            problems.add("@Fills " + name + ": " + type.getName() + " is already filled by "
                    + before.call().getDeclaringClass().getName() + "." + before.call().getName()
                    + "(); a class is filled by one method");
            return;
        }
        Filled found = new Filled(type, method, label);
        byType.put(type.getName(), found);
        filled.add(found);
    }

    /** Why {@code method} cannot fill its return type, or {@code null} when it can. */
    static String shapeProblem(Method method) {
        int modifiers = method.getModifiers();
        if (!Modifier.isPublic(modifiers) || !Modifier.isStatic(modifiers)) return "is not public static";
        if (!Modifier.isPublic(method.getDeclaringClass().getModifiers())) return "is on a class a bot cannot name";
        if (method.getParameterCount() != 0) return "takes parameters; a fresh value is a call with none";
        Class<?> type = method.getReturnType();
        if (type.isPrimitive() || type.isArray()) return "returns " + type.getName() + ", not a class it fills";
        return null;
    }
}
