// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.bot.params.ValueSpeller;
import com.botmaker.java.grammar.ValueGrammar;

import java.io.File;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Optional;

/**
 * bot-api's {@link ValueSpeller} for a run: a value spelled as Java by the grammar of the run's classpath, which a
 * call carries to the bot it calls, and read back for a reading another run kept (2026-12-05). Found by {@code ServiceLoader} (2026-12-04; {@code RunParams} until then, which
 * also wrote a kept value into the bot's {@code params/}).
 */
public final class RunSpeller implements ValueSpeller {

    private static ValueGrammar grammar;

    /** Found by {@code ServiceLoader}. */
    public RunSpeller() {}

    @Override
    public Optional<String> java(Object value) {
        try {
            return grammar().initializerOfAny(value).map(written -> written.node().toString());
        } catch (RuntimeException | LinkageError unwritable) {
            System.err.println("[BotMaker] a " + value.getClass().getSimpleName() + " could not be written for a call: "
                    + unwritable.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<Object> value(Type type, String java) {
        try {
            return grammar().valueOf(type, java);
        } catch (RuntimeException | LinkageError unreadable) {
            System.err.println("[BotMaker] a pushed " + type.getTypeName() + " could not be read: "
                    + unreadable.getMessage());
            return Optional.empty();
        }
    }

    private static synchronized ValueGrammar grammar() {
        if (grammar == null) {
            grammar = ClasspathGrammar.of(List.of(System.getProperty("java.class.path", "").split(File.pathSeparator)),
                    RunSpeller.class.getClassLoader());
        }
        return grammar;
    }
}
