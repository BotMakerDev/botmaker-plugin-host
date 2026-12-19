// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host.exprs;

/**
 * A control pressed, as {@code CallSchemaTest} edits one: pressed by a gesture, a hold or a drag, one at a time; a
 * drag's time; a glow that lights it.
 */
public record Pad(Nodes at, String gesture, int hold, Nodes onto, int dragTime, boolean wasTried, boolean glows,
                  boolean shining) implements Control {

    public static Pad of(Nodes at) {
        return new Pad(at, null, 0, null, 0, false, false, false);
    }

    /** A pad found near a node: a factory no slot pairs. */
    public static Pad near(Nodes at) {
        return of(at);
    }

    public Pad gesture(String gesture) {
        return new Pad(at, gesture, 0, null, 0, wasTried, glows, shining);
    }

    public Pad hold(int seconds) {
        return new Pad(at, null, seconds, null, 0, wasTried, glows, shining);
    }

    public Pad drag(Nodes onto) {
        return new Pad(at, null, 0, onto, dragTime, wasTried, glows, shining);
    }

    public Pad dragTime(int seconds) {
        return new Pad(at, gesture, hold, onto, seconds, wasTried, glows, shining);
    }

    @Override
    public Pad tried() {
        return new Pad(at, gesture, hold, onto, dragTime, true, glows, shining);
    }

    public Pad glow() {
        return new Pad(at, gesture, hold, onto, dragTime, wasTried, true, true);
    }

    public Pad lit() {
        return new Pad(at, gesture, hold, onto, dragTime, wasTried, glows, true);
    }

    /** No glow and no light: what a pad is before either. */
    public Pad dark() {
        return new Pad(at, gesture, hold, onto, dragTime, wasTried, false, false);
    }
}
