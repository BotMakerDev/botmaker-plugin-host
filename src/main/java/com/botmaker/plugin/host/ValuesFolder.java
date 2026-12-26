// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.PluginState;

import java.nio.file.Path;

/**
 * Where one plugin's values of this PC are kept: {@code plugins/<group>/<artifact>/} under the host's config root, its
 * holder classes in {@code src/main/java/<group>/<artifact>/} below it, each part {@link PluginState#part}. A
 * run reads and writes the classes there. The core, which makes the folder, still has its own copy of this layout.
 *
 * @param plugin the plugin, as {@link #canonical} names it
 * @param folder its folder
 */
public record ValuesFolder(PluginCoordinate plugin, Path folder) {

    /** The file in the folder that whoever reads or writes its classes locks. */
    public static final String LOCK_FILE = ".lock";

    private static final String PLUGINS = "plugins";
    private static final String SOURCES = "src/main/java";
    /** BotMaker's groupId, and the one it had before 2026-10-05: one plugin's folder. */
    private static final String BOTMAKER_GROUP = "com.github.BotMakerDev";
    private static final String OLDER_GROUP = "com.github.LiQiyeDev";

    /** {@code plugin}'s folder under {@code root}, whichever of BotMaker's groupIds it has. */
    public static ValuesFolder of(Path root, PluginCoordinate plugin) {
        PluginCoordinate named = canonical(plugin);
        return new ValuesFolder(named, plugins(root).resolve(PluginState.part(named.groupId()))
                .resolve(PluginState.part(named.artifactId())));
    }

    /** The folder every plugin's folder is in, under {@code root}. */
    public static Path plugins(Path root) {
        return root.resolve(PLUGINS);
    }

    /** The coordinate a folder is named by: BotMaker's two groupIds are one plugin, kept under the current one. */
    public static PluginCoordinate canonical(PluginCoordinate plugin) {
        return plugin.groupId().equals(OLDER_GROUP)
                ? new PluginCoordinate(BOTMAKER_GROUP, plugin.artifactId()) : plugin;
    }

    /** The source root, which the holder classes' package is below. */
    public Path sourceRoot() {
        return folder.resolve(SOURCES);
    }

    /** The folder of the holder classes. */
    public Path sources() {
        return sourceRoot().resolve(PluginState.part(plugin.groupId())).resolve(PluginState.part(plugin.artifactId()));
    }

    /** The file to lock. */
    public Path lock() {
        return folder.resolve(LOCK_FILE);
    }
}
