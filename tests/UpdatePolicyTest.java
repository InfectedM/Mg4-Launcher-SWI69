package com.mg4.launcher.svc;

public final class UpdatePolicyTest {
    private static int checks;
    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
        checks++;
    }

    public static void main(String[] args) throws Exception {
        int unknown = Integer.MIN_VALUE;
        check(UpdatePolicy.allowed(4, 1, 0, false), "both report Park");
        check(UpdatePolicy.allowed(4, unknown, Float.NaN, false), "VehicleGear only");
        check(UpdatePolicy.allowed(unknown, 1, Float.NaN, false), "CarState only");
        check(UpdatePolicy.allowed(4, 1, .9f, false), "below threshold");
        check(!UpdatePolicy.allowed(unknown, unknown, Float.NaN, false), "no readings");
        check(!UpdatePolicy.allowed(unknown, unknown, 0, false), "stationary without confirmed Park");
        for (int other : new int[]{0, 1, 2, 8, 16})
            check(!UpdatePolicy.allowed(other, 1, 0, false), "conflicting VehicleGear " + other);
        for (int other : new int[]{0, 2, 3, 4, 11})
            check(!UpdatePolicy.allowed(4, other, 0, false), "conflicting CarState " + other);
        for (float speed : new float[]{1f, 20f, -3f, Float.POSITIVE_INFINITY})
            check(!UpdatePolicy.allowed(4, 1, speed, false), "speed veto " + speed);
        check(!UpdatePolicy.allowed(4, 1, 0, true), "workshop enabled during download");

        java.io.File apk = java.io.File.createTempFile("mg4-update", ".apk");
        try {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(apk)) {
                out.write(new byte[128]);
            }
            UpdatePolicy.Download pending = new UpdatePolicy.Download("1", "release.apk", apk.length(), "digest", apk);
            check(pending.forRelease("1", "release.apk", 128, "digest") == apk, "same APK, retry without download");
            check(pending.forRelease("2", "release.apk", 128, "digest") == null, "different release");
            check(pending.forRelease("1", "other.apk", 128, "digest") == null, "different URL");
            check(pending.forRelease("1", "release.apk", 256, "digest") == null, "different size");
            check(pending.forRelease("1", "release.apk", 128, "new") == null, "replaced file");
        } finally {
            java.nio.file.Files.deleteIfExists(apk.toPath());
        }
        System.out.println(checks + " update checks passed");
    }
}
