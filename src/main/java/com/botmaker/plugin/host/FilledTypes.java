// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;
import com.botmaker.plugin.api.palette.PaletteSteps;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The values a plugin's bot fills in, as a host reads them: each {@link PaletteSteps#fills} step of the plugin's
 * palette, declaring the factory's return type. The host turns each into a type whose fresh value is a call to the
 * factory, drawn as a pill saying its label; this module has no JavaFX, so it hands over what it found and the host
 * draws.
 *
 * <p>It degrades rather than throws: a factory of the wrong shape or a class filled twice is a line in
 * {@link Found#problems()} and declares nothing, and a palette that cannot be read fills nothing (its problem is the
 * catalog's). Found once per plugin class and kept, since every host asks for a plugin's types many times.
 */
public final class FilledTypes {

    /**
     * One fill: the class it fills, the call a fresh value is written as, and what the pill says — the step's label,
     * or the class's simple name.
     */
    public record Filled(Class<?> type, Method call, String label) {
    }

    /** What a plugin fills, by class name, and what was refused. */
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

    /** What {@code plugin}'s palette steps fill. Read on the first ask for its class. */
    public static Found of(StudioPlugin plugin) {
        AtomicReference<Found> kept = FOUND.get(plugin.getClass());
        if (kept.get() == null) kept.compareAndSet(null, read(declared(plugin)));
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

    /** The fills declared, each checked; a refused one is a problem and fills nothing. */
    static Found read(List<PaletteSteps.Fill> declared) {
        List<String> problems = new ArrayList<>();
        Map<String, Filled> byType = new HashMap<>();
        List<Filled> filled = new ArrayList<>();
        for (PaletteSteps.Fill fill : declared) add(fill.call(), fill.label(), byType, filled, problems);
        return new Found(filled, problems);
    }

    /** {@code method} filling its return type, unless its shape is wrong or the type is filled already. */
    private static void add(Method method, String label, Map<String, Filled> byType, List<Filled> filled,
                            List<String> problems) {
        String name = method.getDeclaringClass().getName() + "." + method.getName() + "()";
        String why = shapeProblem(method);
        if (why != null) {
            problems.add("fills " + name + " " + why);
            return;
        }
        Class<?> type = method.getReturnType();
        Filled before = byType.get(type.getName());
        if (before != null) {
            if (before.call().equals(method)) return;
            problems.add("fills " + name + ": " + type.getName() + " is already filled by "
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
