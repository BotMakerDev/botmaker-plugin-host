// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.bot.params.ValueSpeller;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A call's value spelled as Java by the run's grammar. */
class RunSpellerTest {

    private final ValueSpeller speller = new RunSpeller();

    @Test
    void jdkValuesAreSpelled() {
        assertEquals(Optional.of("-3"), speller.java(-3));
        assertEquals(Optional.of("\"a\""), speller.java("a"));
        String list = speller.java(List.of("a", "b")).orElseThrow();
        assertTrue(list.contains("List.of(\"a\",\"b\")"), list);
    }
}
