// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.value.Expr;
import com.botmaker.plugin.host.exprs.Nodes;
import com.botmaker.plugin.host.exprs.Tree;
import org.junit.jupiter.api.Test;

import static com.botmaker.plugin.host.exprs.Tree.Scroll.DRAG;
import static com.botmaker.plugin.host.exprs.Tree.Scroll.WHEEL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A plugin's own edit of an {@link Expr}, tested as a plugin would: read from Java, edited, written back. */
class ExprsTest {

    /** The editor's edit under test: the tree scrolled the way picked, by {@code steps} for the wheel. */
    static Expr<Tree> scrolled(Expr<Tree> tree, Tree.Scroll way, int steps) {
        return way == DRAG
                ? tree.remove(Tree::wheel).ensure(Tree::dragged)
                : tree.remove(Tree::dragged).set(Tree::wheel, Expr.of(steps));
    }

    @Test
    void wheelBackToDragDropsTheWheel() {
        assertEquals("Tree.of(Nodes.A).dragged()",
                Exprs.write(scrolled(Exprs.read(Tree.class, "Tree.of(Nodes.A).wheel(5)"), DRAG, 0)));
    }

    @Test
    void anEditIsWrittenAsTheBotWouldHoldIt() {
        Expr<Tree> tree = Exprs.read(Tree.class, "Tree.of(Nodes.A).dragged()");
        assertEquals("Tree.of(Nodes.A).wheel(5)", Exprs.write(scrolled(tree, WHEEL, 5)));
    }

    @Test
    void anEditOfTheJavaItWasReadFromKeepsWhatItLeft() {
        String java = "Tree.of( Nodes.A )  // the root\n        .wheel(2)";
        Expr<Tree> tree = Exprs.read(Tree.class, java);
        assertEquals(java.replace("wheel(2)", "wheel(5)"), Exprs.write(scrolled(tree, WHEEL, 5), java));
    }

    @Test
    void theValueIsBuiltThroughThePluginsOwnMethods() {
        assertEquals(Tree.of(Nodes.B).dragged(), Exprs.read(Tree.class, "Tree.of(Nodes.B).dragged()").value());
    }

    @Test
    void javaThatIsNoExpressionIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> Exprs.read(Tree.class, "Tree.of("));
    }
}
