// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.java.grammar.BotNames;
import com.botmaker.java.grammar.JavaValue;
import com.botmaker.java.grammar.SourceNode;
import com.botmaker.java.grammar.ValueGrammar;
import com.botmaker.plugin.api.value.Expr;

/**
 * A plugin's test of an edit it makes to an {@link Expr}: the value read from Java as the bot would write it, edited
 * by the plugin's own code, and written back as the host would write it, with no Studio and no bot.
 *
 * <pre>{@code
 * Expr<Tree> tree = Exprs.read(Tree.class, "Tree.of(Nodes.A).dragged()");
 * assertEquals("Tree.of(Nodes.A).wheel(5)", Exprs.write(TreeEditor.scrolled(tree, 5)));
 * }</pre>
 *
 * <p>The Java names the plugin's types by their simple names, as a bot that imports them does; a constant or a
 * parameter of a bot reads as nothing here, so a test builds those parts with {@link Expr#of} and {@link Expr#call}.
 * A plugin's pom has this module and {@code botmaker-java} at {@code test} scope through {@code botmaker-plugin-parent},
 * and the latter's host is what makes {@link Expr#of} and {@link Expr#call} work in a test.
 */
public final class Exprs {

    private static final ValueGrammar GRAMMAR = ValueGrammar.empty();

    private Exprs() {
    }

    /**
     * {@code java} read as the expression of {@code type} a plugin's window or tool is handed.
     *
     * @throws IllegalArgumentException when {@code java} is not one expression, or does not read as a {@code type}
     */
    public static <T> Expr<T> read(Class<T> type, String java) {
        SourceNode node = SourceNode.parse(java)
                .orElseThrow(() -> new IllegalArgumentException("Not one Java expression: " + java));
        return GRAMMAR.expression(type, node, BotNames.NONE)
                .orElseThrow(() -> new IllegalArgumentException("Does not read as a " + type.getSimpleName() + ": "
                        + java));
    }

    /**
     * {@code expr} written whole, every type by its simple name: what the bot's file would hold once its imports are
     * added.
     *
     * @throws IllegalArgumentException when a part of it cannot be written
     */
    public static String write(Expr<?> expr) {
        return written(expr, null);
    }

    /**
     * {@code expr} written as an edit of {@code readFrom}, the Java it was read from: only the parts the plugin
     * changed are written anew, the rest kept as written, its spaces and comments included — as the host writes an
     * editor's answer into the bot.
     *
     * @throws IllegalArgumentException when {@code readFrom} is not one expression, or a part cannot be written
     */
    public static String write(Expr<?> expr, String readFrom) {
        SourceNode old = SourceNode.parse(readFrom)
                .orElseThrow(() -> new IllegalArgumentException("Not one Java expression: " + readFrom));
        return written(expr, old);
    }

    private static String written(Expr<?> expr, SourceNode old) {
        return GRAMMAR.write(expr, old, BotNames.NONE).map(JavaValue::source)
                .orElseThrow(() -> new IllegalArgumentException("Cannot be written as Java: " + expr));
    }
}
