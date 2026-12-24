package com.mg4.launcher.svc;

/** Which fog light buttons the car really has. */
public class FogLightsTest {
    public static void main(String[] args) {
        // the user's MG4: configuration 0, the system lists only the rear light
        check(!CarFeatures.frontFog(0, "1", "-"), "rear only");
        check(!CarFeatures.frontFog(0, "1", "0"), "front declared missing");
        check(CarFeatures.frontFog(0, "1", "1"), "both fitted");
        // no list from the system: the configuration decides
        check(CarFeatures.frontFog(0, "-", "-"), "configuration only");
        check(!CarFeatures.frontFog(1, "1", "1"), "not configured");
        check(!CarFeatures.frontFog(Integer.MIN_VALUE, "-", "-"), "not read");
        System.out.println("Fog light checks passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
