// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host.exprs;

/** A control typed into, the other kind {@link Pad#of} converts to. */
public record Slot(Nodes at, boolean wasTried) implements Control {

    public static Slot of(Nodes at) {
        return new Slot(at, false);
    }

    @Override
    public Slot tried() {
        return new Slot(at, true);
    }
}
