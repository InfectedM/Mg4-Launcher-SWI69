package com.mg4.launcher.svc;

import com.mg4.launcher.svc.AccControl.Source;

/** Run with javac -d build/tests app/java/com/mg4/launcher/svc/AccControl.java tests/AccControlTest.java
 * and java -cp build/tests com.mg4.launcher.svc.AccControlTest */
public final class AccControlTest {
    private static int checks;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        check(AccControl.next(4) == 1, "off to ACC");
        check(AccControl.next(1) == 2, "ACC to TJA");
        check(AccControl.next(2) == 4, "TJA to off");
        check(AccControl.next(-1) == 0, "unknown mode");
        for (int gear : new int[]{Integer.MIN_VALUE, 0, 2, 12, 17})
            check(!AccControl.manualAllowed(gear), "invalid or reverse " + gear);
        for (int gear : new int[]{1, 3, 4, 9, 11})
            check(AccControl.manualAllowed(gear), "valid gear " + gear);
        check(!AccControl.parked(1, 4, 0), "SAIC 4 is D");
        check(!AccControl.parked(0, 1, 0), "not ready");
        check(!AccControl.parked(1, 1, 1), "moving");
        check(!AccControl.parked(1, 1, Float.NaN), "unknown speed");
        check(AccControl.parked(1, 1, .9f), "ready in P");

        AccControl a = new AccControl();
        long start = a.revision();
        check(!a.defer(start, 0, -1), "keep unchanged");
        check(a.defer(start, 0, 2), "queue TJA");
        check(a.pending(1) == 0, "different profile");
        long ticket = a.begin(Source.START, start);
        check(!a.authorize(ticket, Source.START, 1, 2, 0), "shifted to R");
        a.finish(ticket);
        check(a.pending(0) == 2, "still deferred");
        ticket = a.begin(Source.START, start);
        check(a.authorize(ticket, Source.START, 1, 1, 0), "first stop");
        a.finish(ticket);
        check(a.begin(Source.START, a.revision()) < 0, "no automatic retry");
        start = a.revision();
        a.defer(start, 0, 1);
        ticket = a.begin(Source.MANUAL, start);
        check(a.begin(Source.MANUAL, a.revision()) < 0, "double tap");
        check(a.pending(0) == 0, "manual overrides pending");
        check(!a.defer(start, 0, 1), "late startup cannot overwrite tap");
        check(a.authorize(ticket, Source.MANUAL, 1, 4, 80), "manual in D");
        a.finish(ticket);
        a.defer(a.revision(), 1, 2);
        ticket = a.begin(Source.START, a.revision());
        a.cancel();
        check(!a.authorize(ticket, Source.START, 1, 1, 0), "trip ended or profile changed");
        check(a.pending(1) == 0, "clear cancelled request");
        a.finish(ticket);
        ticket = a.begin(Source.APPLY_NOW, a.revision());
        check(!a.authorize(ticket, Source.APPLY_NOW, 1, 4, 0), "apply now requires P");
        a.finish(ticket);
        ticket = a.begin(Source.APPLY_NOW, a.revision());
        check(a.authorize(ticket, Source.APPLY_NOW, 1, 1, 0), "apply now without automation");
        a.finish(ticket);
        a.defer(a.revision(), 0, 2);
        start = a.begin(Source.START, a.revision());
        ticket = a.begin(Source.MANUAL, a.revision());
        check(ticket >= 0 && ticket != start, "manual preempts pending startup");
        check(!a.authorize(start, Source.START, 1, 1, 0), "superseded startup cannot write");
        a.finish(start);
        check(a.authorize(ticket, Source.MANUAL, 1, 1, 0), "late completion cannot clear the manual request");
        a.finish(ticket);
        check(a.pending(0) == 0, "no automatic retry after tap");
        a.defer(a.revision(), 0, 1);
        start = a.begin(Source.START, a.revision());
        check(a.authorize(start, Source.START, 1, 1, 0), "automatic write in progress");
        check(a.begin(Source.MANUAL, a.revision()) < 0, "reject tap once sending");
        a.finish(start);
        System.out.println(checks + " checks passed");
    }
}
