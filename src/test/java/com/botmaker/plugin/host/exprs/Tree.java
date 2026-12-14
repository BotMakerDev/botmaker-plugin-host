// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host.exprs;

import java.util.Objects;

/** A plugin's chained type, as {@code ExprsTest} edits one: a tree of nodes, browsed by dragging or by the wheel. */
public final class Tree {

    /** How a tree is scrolled. */
    public enum Scroll { DRAG, WHEEL }

    private final Nodes root;
    private final Scroll scroll;
    private final int steps;

    private Tree(Nodes root, Scroll scroll, int steps) {
        this.root = root;
        this.scroll = scroll;
        this.steps = steps;
    }

    public static Tree of(Nodes root) {
        return new Tree(root, Scroll.WHEEL, 1);
    }

    public Tree dragged() {
        return new Tree(root, Scroll.DRAG, steps);
    }

    public Tree wheel(int steps) {
        return new Tree(root, Scroll.WHEEL, steps);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Tree tree && tree.root == root && tree.scroll == scroll && tree.steps == steps;
    }

    @Override
    public int hashCode() {
        return Objects.hash(root, scroll, steps);
    }
}
