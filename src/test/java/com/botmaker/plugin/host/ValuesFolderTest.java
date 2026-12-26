// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The layout is on users' disks: a change of it is a change of where their values are. */
class ValuesFolderTest {

    private static final Path ROOT = Path.of("config");

    @Test
    void a_plugins_folder_its_classes_and_its_lock() {
        ValuesFolder folder = ValuesFolder.of(ROOT, new PluginCoordinate("com.example", "my-notes"));

        assertEquals(Path.of("config/plugins/com_example/my_notes"), folder.folder());
        assertEquals(Path.of("config/plugins/com_example/my_notes/src/main/java/com_example/my_notes"),
                folder.sources());
        assertEquals(Path.of("config/plugins/com_example/my_notes/.lock"), folder.lock());
    }

    @Test
    void botmakers_older_group_is_kept_under_the_current_one() {
        PluginCoordinate now = new PluginCoordinate("com.github.BotMakerDev", "sdk");

        assertEquals(ValuesFolder.of(ROOT, now),
                ValuesFolder.of(ROOT, new PluginCoordinate("com.github.LiQiyeDev", "sdk")));
        assertEquals(now, ValuesFolder.canonical(now));
    }
}
