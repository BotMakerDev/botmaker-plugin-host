// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.bot.params.ValueSpeller;
import com.botmaker.java.grammar.ValueGrammar;

import java.io.File;
import java.util.List;
import java.util.Optional;

/**
 * bot-api's {@link ValueSpeller} for a run: a value spelled as Java by the grammar of the run's classpath, which a
 * call carries to the bot it calls. Found by {@code ServiceLoader} (2026-12-04; {@code RunParams} until then, which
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

    private static synchronized ValueGrammar grammar() {
        if (grammar == null) {
            grammar = ClasspathGrammar.of(List.of(System.getProperty("java.class.path", "").split(File.pathSeparator)),
                    RunSpeller.class.getClassLoader());
        }
        return grammar;
    }
}
