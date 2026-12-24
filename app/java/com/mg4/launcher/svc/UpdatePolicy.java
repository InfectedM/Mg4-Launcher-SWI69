package com.mg4.launcher.svc;

import java.io.File;

/** Installation requires an explicit Park reading. Either gear source can veto the other. */
final class UpdatePolicy {
    private UpdatePolicy() {}

    static boolean allowed(int vehicleGear, int carStateGear, float speedKmh, boolean workshop) {
        if (workshop) return false;
        // CAR_SPEED may be unavailable even on cars that report Park reliably.
        if (!Float.isNaN(speedKmh) && !(speedKmh >= 0f && speedKmh < 1f)) return false;
        if (vehicleGear != Integer.MIN_VALUE && vehicleGear != DrivePolicy.VEHICLE_GEAR_P) return false;
        if (carStateGear != Integer.MIN_VALUE && carStateGear != DrivePolicy.CAR_STATE_P) return false;
        return vehicleGear == DrivePolicy.VEHICLE_GEAR_P || carStateGear == DrivePolicy.CAR_STATE_P;
    }

    /** At most one deferred download, without an Activity, a token or a network dependency. */
    static final class Download {
        private final String tag, url, digest;
        private final long size;
        private final File file;

        Download(String tag, String url, long size, String digest, File file) {
            this.tag = tag;
            this.digest = digest;
            this.url = url;
            this.size = size;
            this.file = file;
        }

        File forRelease(String tag, String url, long size, String digest) {
            return this.tag.equals(tag) && this.url.equals(url) && this.size == size && this.digest.equals(digest)
                    && file != null && file.isFile() && (size <= 0 || file.length() == size) ? file : null;
        }
    }
}
