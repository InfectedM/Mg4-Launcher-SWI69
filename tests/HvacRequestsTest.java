package com.mg4.launcher.svc;

import static com.mg4.launcher.svc.HvacRequests.Kind.*;

public final class HvacRequestsTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        HvacRequests q = new HvacRequests();
        Object a = new Object(), b = new Object();
        HvacRequests.Request first = q.submit(FAN, 4, 0, a);
        HvacRequests.Request fan = q.submit(FAN, 5, 1, a);
        q.finish(first);
        HvacRequests.Request temp = q.submit(TEMPERATURE, 21, 2, a);
        check(!q.valid(first, 3, a) && q.valid(fan, 3, a) && q.valid(temp, 3, a));
        HvacRequests.Request off = q.submit(POWER, 0, 4, a);
        check(!q.valid(fan, 5, a) && !q.valid(temp, 5, a));
        check(q.valid(off, 5003, a) && !q.valid(off, 5004, a) && !q.valid(off, 6, b));
        q.clear();
        check(!q.valid(off, 6, a));
        HvacRequests.Request absent = q.submit(FAN, 2, 7, null);
        check(!q.valid(absent, 8, null) && !q.valid(absent, 8, b));
        HvacRequests.Request newer = q.submit(POWER, 1, 10, b);
        q.finish(off);
        check(q.valid(newer, 11, b));
        q.finish(newer);
        check(!q.valid(newer, 11, b));
        System.out.println("HVAC expiry, supersession, OFF and reconnection passed");
    }
}
