// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.bot.params.ParamsMemory;
import com.botmaker.bot.params.ParamsWriter;
import com.botmaker.java.grammar.JavaValue;
import com.botmaker.java.grammar.ParamValues;
import com.botmaker.java.grammar.ParamsFitter;
import com.botmaker.java.grammar.ValueGrammar;
import com.botmaker.java.parse.JavaLevel;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Writes what a run keeps of its during-a-run parameters into the bot's {@code params/} folder (2026-11-04, plan
 * {@code 2026-11-04-private-values.md} phases 6b and 7): each value with its time ({@code @Param.Kept}) into the
 * parameter's group, so the next compile reads both. bot-api's {@link ParamsWriter}, found by {@code ServiceLoader};
 * the memory is bot-api's {@link ParamsMemory} (2026-11-29).
 *
 * <p>The folder is found from the run's working directory, which is the bot's. A write that cannot happen leaves the
 * value in memory, with one warning per parameter.
 */
@SuppressWarnings("removal")
public final class RunParams implements ParamsWriter {

    private static final String SOURCES = "src/main/java";
    private static final String PARAMS_SEGMENT = "." + ParamsFitter.PARAMS + ".";
    /** Where a fit copies what it changes: the place Studio's own fit uses. */
    private static final String BACKUPS = ".botmaker/values-removed";

    /** The parameters warned of, by group and method name: a reloaded class is warned of once too. */
    private static final Set<String> WARNED = new HashSet<>();

    private static Path project = Path.of(System.getProperty("user.dir", "."));
    private static ValueGrammar grammar;
    private static boolean fitted;

    /** A group's file: {@code relative} under the bot's {@code params} folder. */
    private record GroupFile(Path params, Path relative) {

        Path file() {
            return params.resolve(relative);
        }
    }

    /** Found by {@code ServiceLoader}; its state is the run's. */
    public RunParams() {}

    @Override
    public void keep(Method parameter, Object value, Instant at) {
        try {
            write(parameter, value, at);
        } catch (IOException | RuntimeException | LinkageError unwritable) {
            warnOnce(parameter, " stays in memory for this run: " + unwritable.getMessage());
        }
    }

    @Override
    public Optional<String> java(Object value) {
        try {
            return grammar().initializerOfAny(value).map(written -> written.node().toString());
        } catch (RuntimeException | LinkageError unwritable) {
            warn("a " + value.getClass().getSimpleName() + " could not be written for a call: "
                    + unwritable.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<Object> read(Type type, String java) {
        try {
            // The grammar keeps what it cannot read of some declared types as source text: that is no value.
            Class<?> raw = type instanceof ParameterizedType generic ? (Class<?>) generic.getRawType()
                    : type instanceof Class<?> plain ? plain : null;
            if (raw == null) return Optional.empty();
            Class<?> boxed = MethodType.methodType(raw).wrap().returnType();
            return grammar().read(type, java).filter(boxed::isInstance);
        } catch (RuntimeException | LinkageError unreadable) {
            warn("a call's value could not be read as " + type.getTypeName() + ": " + unreadable.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void forget(Method parameter) {
        try {
            GroupFile group = groupFile(parameter.getDeclaringClass());
            String source = Files.readString(group.file());
            String starting = Files.readString(project.resolve(ParamsFitter.STARTING).resolve(group.relative()));
            writeAtomically(group.file(), source,
                    ParamsFitter.withValue(JavaLevel.running(), source, starting, parameter.getName()));
        } catch (IOException | RuntimeException | LinkageError unwritable) {
            warnOnce(parameter, " stays written for the next run: " + unwritable.getMessage());
        }
    }

    private static synchronized void write(Method parameter, Object value, Instant at) throws IOException {
        Class<?> type = parameter.getDeclaringClass();
        GroupFile group = groupFile(type);
        Path file = group.file();
        if (!fitted) {
            fitted = true;
            ParamsFitter.onDisk(JavaLevel.running(), group.params(), project.resolve(ParamsFitter.STARTING),
                    project.resolve(BACKUPS));
        }
        if (!Files.isRegularFile(file)) throw new IOException(file + " does not exist");
        JavaValue spelled = grammar().spellData(parameter.getGenericReturnType(), value)
                .orElseThrow(() -> new IOException("no plugin can write a " + parameter.getReturnType().getSimpleName()));
        String source = Files.readString(file);
        String written = ParamValues.withReturned(JavaLevel.running(), source, type.getSimpleName(), parameter.getName(),
                        spelled, at)
                .orElseThrow(() -> new IOException("its method in " + file + " is not one return"));
        writeAtomically(file, source, written);
    }

    /** Where {@code group} sits under the bot's {@code params} folder. */
    private static GroupFile groupFile(Class<?> group) throws IOException {
        String binary = group.getName();
        int at = binary.lastIndexOf(PARAMS_SEGMENT);
        if (at < 0 || group.isMemberClass()) {
            throw new IOException(binary + " is not a top-level class of a params package");
        }
        Path params = project.resolve(SOURCES).resolve(binary.substring(0, at).replace('.', '/'))
                .resolve(ParamsFitter.PARAMS);
        return new GroupFile(params, Path.of(binary.substring(at + PARAMS_SEGMENT.length()).replace('.', '/') + ".java"));
    }

    private static void writeAtomically(Path file, String source, String written) throws IOException {
        if (written.equals(source)) return;
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.writeString(temporary, written);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
            Files.deleteIfExists(temporary);
            throw failed;
        }
    }

    private static synchronized ValueGrammar grammar() {
        if (grammar == null) {
            grammar = ClasspathGrammar.of(List.of(System.getProperty("java.class.path", "").split(File.pathSeparator)),
                    RunParams.class.getClassLoader());
        }
        return grammar;
    }

    private static void warnOnce(Method parameter, String why) {
        String name = parameter.getDeclaringClass().getSimpleName() + "." + parameter.getName();
        boolean first;
        synchronized (WARNED) {
            first = WARNED.add(parameter.getDeclaringClass().getName() + "." + parameter.getName());
        }
        if (first) warn(name + why);
    }

    /** To the run's output, which is what a bot with no plugin has. */
    private static void warn(String message) {
        System.err.println("[BotMaker] " + message);
    }

    /** Starts over against the bot at {@code folder}: what a new run is, for a test in one JVM. */
    public static synchronized void startOver(Path folder) {
        project = folder;
        fitted = false;
        synchronized (WARNED) {
            WARNED.clear();
        }
        ParamsMemory.startOver();
    }
}
