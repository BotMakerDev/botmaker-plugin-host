// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.bot.params.ParamsWriter;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.time.DayOfWeek;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A call's value is read from the Java its caller wrote, as the called parameter's declared type. */
class RunParamsReadTest {

    private final ParamsWriter writer = new RunParams();

    @SuppressWarnings("unused") // its generic type is what the test reads
    private static List<String> names() {
        return List.of();
    }

    @Test
    void whatIsWrittenIsReadBack() throws Exception {
        Type names = RunParamsReadTest.class.getDeclaredMethod("names").getGenericReturnType();
        assertRoundTrip(int.class, -3);
        assertRoundTrip(long.class, 5L);
        assertRoundTrip(double.class, 1.5);
        assertRoundTrip(boolean.class, true);
        assertRoundTrip(char.class, 'x');
        assertRoundTrip(String.class, "a \"quoted\" line\nand another");
        assertRoundTrip(names, List.of("a", "b"));
    }

    @Test
    void anotherTypesValueOrCodeIsNoValue() {
        assertEquals(Optional.empty(), writer.read(int.class, "\"three\""));
        assertEquals(Optional.empty(), writer.read(String.class, "3"));
        assertEquals(Optional.empty(), writer.read(String.class, "System.getProperty(\"x\")"));
    }

    /** No plugin here declares the enum: it is written, and not read, so a call setting one fails. */
    @Test
    void anEnumNoPluginDeclaresIsNotRead() {
        String java = writer.java(DayOfWeek.MONDAY).orElseThrow();
        assertEquals(Optional.empty(), writer.read(DayOfWeek.class, java));
    }

    private void assertRoundTrip(Type type, Object value) {
        String java = writer.java(value).orElseThrow(() -> new AssertionError("not written: " + value));
        assertEquals(Optional.of(value), writer.read(type, java), java);
    }
}
