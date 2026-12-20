package com.mg4.launcher.svc;

import java.util.HashMap;
import java.util.Map;

public final class GuidanceTraceTest {
    public static void main(String[] args) {
        Map<String, Object> event = new HashMap<>();
        event.put("DESTINATION", "Sensitive");
        if (!"no known fields".equals(GuidanceTrace.types(event::get))) throw new AssertionError();
        event.put("ROAD_AFTER_JUNCTION", "Private street");
        event.put("IS_TBT_ACTIVE", 1);
        event.put("ETA", 9876543210L);
        event.put("DIST_TO_NEXT_JUNCTION", new Object() {
            @Override public String toString() { throw new AssertionError("value read"); }
        });
        String trace = GuidanceTrace.types(event::get);
        if (!"IS_TBT_ACTIVE=Integer, ROAD_AFTER_JUNCTION=Text, DIST_TO_NEXT_JUNCTION=other, ETA=Long".equals(trace))
            throw new AssertionError("only known field names and types allowed");
        System.out.println("Projection diagnostics omit values and unknown keys");
    }
}
