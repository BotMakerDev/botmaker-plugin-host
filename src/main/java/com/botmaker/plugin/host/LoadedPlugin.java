// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.StudioPlugin;

import java.nio.file.Path;
import java.util.List;

/**
 * One plugin {@link PluginLoader} constructed, with what its pom said and the classpath entry it came from — so
 * no host has to work the jar out again from the instance's {@code CodeSource}.
 *
 * @param coordinate its identity, the declaring pom's {@code groupId:artifactId}
 * @param name       the pom's {@code <name>}, or the artifactId when it has none: what a user reads
 * @param jar        the classpath entry, a jar or a class directory, absolute and normalised
 * @param plugin     the instance
 * @param formerly   the coordinates it was published under before ({@link PluginPoms#FORMERLY}), which a bot's
 *                   values on this PC kept under follow it to {@code coordinate}; empty for most
 */
public record LoadedPlugin(PluginCoordinate coordinate, String name, Path jar, StudioPlugin plugin,
                           List<PluginCoordinate> formerly) {

    public LoadedPlugin {
        formerly = List.copyOf(formerly);
    }

    /** A plugin that names no former coordinate. */
    public LoadedPlugin(PluginCoordinate coordinate, String name, Path jar, StudioPlugin plugin) {
        this(coordinate, name, jar, plugin, List.of());
    }
}
