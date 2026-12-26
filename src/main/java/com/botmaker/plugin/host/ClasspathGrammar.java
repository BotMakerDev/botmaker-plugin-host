// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;
import com.botmaker.plugin.api.value.ComponentType;
import com.botmaker.plugin.api.value.PluginType;
import com.botmaker.java.grammar.ValueGrammar;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The value grammar of a process that is itself on its plugins' classpath: a running bot, which writes its own
 * during-a-run parameters (2026-11-04).
 *
 * <p>{@link PluginLoader} makes a classpath's plugins in one loader of its own, so their classes are not the ones a
 * bot's values are made of. Here each plugin is made in the bot's own loader instead, so a value the bot holds is one
 * the grammar can write.
 */
public final class ClasspathGrammar {

    /** What was said already: a run builds the grammar for its values and again for its calls. */
    private static final Set<String> SAID = ConcurrentHashMap.newKeySet();

    private ClasspathGrammar() {}

    /**
     * The grammar of every plugin {@code classpath} declares, each made in {@code loader}. A plugin that cannot be
     * made or cannot say its types is left out, and so is an entry that does not declare exactly one, as
     * {@link PluginLoader} has it: each is said once on the error stream. JDK literals and enums need no plugin. Of
     * two plugins declaring one type, the first keeps it.
     */
    public static ValueGrammar of(List<String> classpath, ClassLoader loader) {
        List<PluginType<?>> types = new ArrayList<>();
        List<ComponentType<?>> components = new ArrayList<>();
        Set<String> claimed = new HashSet<>();
        for (String entry : classpath) {
            Path path = Path.of(entry);
            if (entry.isBlank() || !Files.exists(path)) continue;
            PluginPoms.Found found = PluginPoms.find(path);
            String file = String.valueOf(path.getFileName());
            if (found.poms().size() != 1) {
                found.problems().forEach(problem -> leftOut(file, new IllegalStateException(problem)));
                if (!found.poms().isEmpty()) {
                    leftOut(file, new IllegalStateException(PluginPoms.several(found.poms())));
                }
                continue;
            }
            String name = found.poms().getFirst().pluginClass();
            try {
                StudioPlugin plugin = (StudioPlugin) Class.forName(name, true, loader).getConstructor().newInstance();
                List<PluginType<?>> offered = plugin.types();
                List<ComponentType<?>> parts = plugin.componentTypes();
                if (offered != null) {
                    for (PluginType<?> type : offered) {
                        if (type != null && claimed.add(type.type().getName())) types.add(type);
                    }
                }
                if (parts != null) parts.stream().filter(part -> part != null).forEach(components::add);
            } catch (InvocationTargetException thrown) {
                leftOut(name, thrown.getCause() == null ? thrown : thrown.getCause());
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unusable) {
                leftOut(name, unusable);
            }
        }
        return ValueGrammar.of(types, components);
    }

    /** Says that {@code provider}'s values are neither read nor written here, and why. */
    private static void leftOut(String provider, Throwable why) {
        String said = new PluginLoader.PluginFailure(provider, why).describe();
        if (SAID.add(said)) System.err.println("[BotMaker] a plugin's values are left out: " + said);
    }
}
