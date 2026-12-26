// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import com.botmaker.plugin.api.value.CallSchema;
import com.botmaker.plugin.api.value.Expr;
import com.botmaker.plugin.api.value.Ref;
import com.botmaker.plugin.host.exprs.Control;
import com.botmaker.plugin.host.exprs.Nodes;
import com.botmaker.plugin.host.exprs.Pad;
import com.botmaker.plugin.host.exprs.Slot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A plugin's edits written once from a {@link CallSchema}, read from Java and written back as the host would. */
class CallSchemaTest {

    static final Ref.Of1<Nodes, Pad> PAD_OF = Pad::of;
    static final Ref.Of1<Nodes, Slot> SLOT_OF = Slot::of;

    static final Ref.Of2<Pad, String, Pad> GESTURE = Pad::gesture;
    static final Ref.Of2<Pad, Integer, Pad> HOLD = Pad::hold;
    static final Ref.Of2<Pad, Nodes, Pad> DRAG = Pad::drag;
    static final Ref.Of2<Pad, Integer, Pad> DRAG_TIME = Pad::dragTime;
    static final Ref.Of1<Pad, Pad> GLOW = Pad::glow;
    static final Ref.Of1<Pad, Pad> LIT = Pad::lit;
    static final Ref.Of1<Pad, Pad> TRIED = Pad::tried;
    static final Ref.Of1<Pad, Pad> DARK = Pad::dark;

    static final CallSchema<Pad> PADS = CallSchema.of(Pad.class)
            .exclusive(GESTURE, HOLD, DRAG)
            .after(DRAG_TIME, DRAG)
            .implies(GLOW, LIT)
            .clearedOn(PAD_OF, TRIED);

    static final CallSchema<Control> CONTROLS = CallSchema.of(Control.class).converts(PAD_OF, SLOT_OF);

    private static Expr<Pad> pad(String java) {
        return Exprs.read(Pad.class, java);
    }

    @Test
    void settingOneOfAnExclusiveGroupTakesTheOthersOff() {
        Expr<Pad> held = PADS.set(pad("Pad.of(Nodes.A).gesture(\"tap\")"), Pad::hold, Expr.of(2));
        assertEquals("Pad.of(Nodes.A).hold(2)", Exprs.write(held));
        assertEquals(Pad.of(Nodes.A).hold(2), held.value());
    }

    @Test
    void anAfterCallIsMovedAfterTheCallItHangsOn() {
        Expr<Pad> dragged = PADS.set(pad("Pad.of(Nodes.A).dragTime(3)"), Pad::drag, Expr.of(Nodes.B));
        assertEquals("Pad.of(Nodes.A).drag(Nodes.B).dragTime(3)", Exprs.write(dragged));
    }

    @Test
    void anAfterCallGoesWithTheLastCallItHangsOn() {
        Expr<Pad> tapped = PADS.set(pad("Pad.of(Nodes.A).drag(Nodes.B).dragTime(3)"), Pad::gesture, Expr.of("tap"));
        assertEquals("Pad.of(Nodes.A).gesture(\"tap\")", Exprs.write(tapped));
    }

    @Test
    void unsettingTheAnchorTakesItsAfterCallOff() {
        assertEquals("Pad.of(Nodes.A)", Exprs.write(PADS.unset(pad("Pad.of(Nodes.A).drag(Nodes.B).dragTime(3)"), DRAG)));
    }

    @Test
    void anImpliedCallIsAddedWhenAbsent() {
        assertEquals("Pad.of(Nodes.A).glow().lit()", Exprs.write(PADS.set(pad("Pad.of(Nodes.A)"), Pad::glow)));
    }

    @Test
    void clearingTakesOffWhatNoLongerHolds() {
        assertEquals("Pad.of(Nodes.A).hold(2)",
                Exprs.write(PADS.clear(pad("Pad.of(Nodes.A).tried().hold(2)"), PAD_OF)));
    }

    @Test
    void convertingRemakesByThePairedFactory() {
        Expr<Control> control = pad("Pad.of(Nodes.A).tried()").as(Control.class);
        assertEquals("Slot.of(Nodes.A).tried()", Exprs.write(CONTROLS.convert(control)));
    }

    @Test
    void aValueMadeByNoPairedFactoryIsRefused() {
        Expr<Control> control = pad("Pad.near(Nodes.A)").as(Control.class);
        assertThrows(Expr.Refused.class, () -> CONTROLS.convert(control));
    }

    @Test
    void unsettingKeepsACallTheBotWroteAfterNothing() {
        // The bot's dragTime hangs on no drag before the edit: unsetting the glow is no reason to take it off.
        assertEquals("Pad.of(Nodes.A).dragTime(3).lit()",
                Exprs.write(PADS.unset(pad("Pad.of(Nodes.A).dragTime(3).glow().lit()"), GLOW)));
    }

    @Test
    void aFactOnASupertypesStepHoldsForTheSubtypesCall() {
        Ref.Of1<Control, Control> tried = Control::tried;
        CallSchema<Pad> pads = CallSchema.of(Pad.class).implies(tried, LIT);
        assertEquals("Pad.of(Nodes.A).tried().lit()", Exprs.write(pads.set(pad("Pad.of(Nodes.A)"), Pad::tried)));
    }

    @Test
    void anImpliedCallThatChangesTheValueStillKeepsTheRewrite() {
        // lit() alone changes the value; the check counts it, so the rewrite stands and nothing is written twice.
        CallSchema<Pad> pads = CallSchema.of(Pad.class).implies(TRIED, LIT);
        assertEquals("Pad.of(Nodes.A).tried().lit()",
                Exprs.write(pads.set(pad("Pad.of(Nodes.A).tried()"), Pad::tried)));
    }

    @Test
    void settingACallTakesOffWhatIsClearedOnItOneWayOnly() {
        CallSchema<Pad> pads = CallSchema.of(Pad.class).clearedOn(GESTURE, DRAG);
        assertEquals("Pad.of(Nodes.A).gesture(\"tap\")",
                Exprs.write(pads.set(pad("Pad.of(Nodes.A).drag(Nodes.B)"), Pad::gesture, Expr.of("tap"))));
        // A drag clears no gesture: the bot's gesture stays as written.
        assertEquals("Pad.of(Nodes.A).gesture(\"tap\").drag(Nodes.B)",
                Exprs.write(pads.set(pad("Pad.of(Nodes.A).gesture(\"tap\")"), Pad::drag, Expr.of(Nodes.B))));
    }

    @Test
    void aFlagTheCallsTakenOffAlreadySayIsNotWritten() {
        CallSchema<Pad> pads = CallSchema.of(Pad.class).exclusive(GLOW, DARK);
        assertEquals("Pad.of(Nodes.A).tried()", Exprs.write(pads.set(pad("Pad.of(Nodes.A).glow().tried()"), Pad::dark)));
        assertEquals("Pad.of(Nodes.A)", Exprs.write(pads.set(pad("Pad.of(Nodes.A)"), Pad::dark)));
        // A light glow() did not make still needs the call.
        assertEquals("Pad.of(Nodes.A).lit().dark()", Exprs.write(pads.set(pad("Pad.of(Nodes.A).lit()"), Pad::dark)));
    }

    @Test
    void aRewriteThatMakesAnotherValueFallsBackToAppending() {
        // A wrong fact: a glow says nothing of the gesture, so taking it off would lose it.
        CallSchema<Pad> wrong = CallSchema.of(Pad.class).exclusive(GESTURE, GLOW);
        Expr<Pad> tapped = wrong.set(pad("Pad.of(Nodes.A).glow()"), Pad::gesture, Expr.of("tap"));
        assertEquals("Pad.of(Nodes.A).glow().gesture(\"tap\")", Exprs.write(tapped));
        assertEquals(Pad.of(Nodes.A).glow().gesture("tap"), tapped.value());
    }

    @Test
    void aVarargsCallIsCheckedWhateverItsNumberOfElements() {
        Ref.Of2<Pad, String[], Pad> gestures = Pad::gestures;
        // A wrong fact again: only a check that ran the call finds the glow lost, and appends.
        CallSchema<Pad> wrong = CallSchema.of(Pad.class).exclusive(gestures, GLOW);
        for (List<String> each : List.of(List.of("a"), List.<String>of(), List.of("a", "b", "c", "d", "e", "f"))) {
            Expr<Pad> set = wrong.set(pad("Pad.of(Nodes.A).glow()"), gestures, each.stream().map(Expr::of).toList());
            assertEquals("Pad.of(Nodes.A).glow().gestures(" + each.stream().map(one -> '"' + one + '"')
                    .collect(Collectors.joining(", ")) + ")", Exprs.write(set));
            assertEquals(Pad.of(Nodes.A).glow().gestures(each.toArray(String[]::new)), set.value());
        }
    }

    @Test
    void aVarargsCallTakesItsElementsAsOneArrayToo() {
        Ref.Of2<Pad, String[], Pad> gestures = Pad::gestures;
        Expr<String[]> both = Expr.of(new String[]{"a", "b"});
        assertEquals(Pad.of(Nodes.A).gestures("a", "b"), PADS.set(pad("Pad.of(Nodes.A)"), gestures, both).value());
    }

    @Test
    void aCallThatThrowsThrowsItsOwnException() {
        Ref.Of2<Pad, Integer, Pad> dim = Pad::dim;
        assertEquals("no dimmer than 0", assertThrows(IllegalArgumentException.class,
                () -> PADS.set(pad("Pad.of(Nodes.A)"), dim, Expr.of(-1))).getMessage());
    }

    @Test
    void aLambdaIsRefusedWhereTheSchemaIsBuilt() {
        Ref.Of1<Pad, Pad> lambda = p -> p;
        assertThrows(IllegalArgumentException.class, () -> CallSchema.of(Pad.class).exclusive(lambda, LIT));
    }
}
