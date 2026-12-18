package com.mg4.launcher.ui;

public final class RegenFlowTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        check(RegenFlow.eligible(true, 1, 4, 25, false));
        check(!RegenFlow.eligible(true, 1, 4, 0, false));
        check(!RegenFlow.eligible(true, 1, 4, Float.NaN, false));
        check(!RegenFlow.eligible(true, 1, 4, 25, true));
        check(!RegenFlow.eligible(false, 1, 4, 25, false));
        check(!RegenFlow.eligible(true, 0, 4, 25, false));
        for (int gear = -1; gear < 4; gear++) check(!RegenFlow.eligible(true, 1, gear, 25, false));
        RegenFlow flow = new RegenFlow();
        flow.sample(20, 0);
        check(flow.level(500) == 0);
        flow.sample(-25, 500);
        check(flow.level(650) == .25f && flow.level(900) == .5f);
        flow.sample(-80, 1000);
        check(flow.level(1400) == 1);
        flow.sample(0, 1500);
        check(flow.level(1720) == .5f && flow.level(1950) == 0);
        flow.sample(-10, 2000);
        check(flow.level(2400) == .2f);
        check(flow.level(4000) == 0);
        flow.sample(-20, 4500);
        flow.sample(Float.NaN, 5000);
        check(flow.level(5500) == 0);
        flow.sample(-45, 6000);
        flow.reset();
        check(flow.level(6400) == 0);
        System.out.println("Regeneration checks passed");
    }
}
