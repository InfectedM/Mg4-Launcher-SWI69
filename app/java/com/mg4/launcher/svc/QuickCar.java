package com.mg4.launcher.svc;

/**
 * What the car says about the quick settings tiles that belong to it. -1 = the car does not say: the tile is not offered.
 * The property numbers and values were identified by MG4Dash (Skittle6938) and are rewritten here.
 */
public final class QuickCar {
    /** Result of a command: the car reads back what was asked, the car must be stopped in P, or nothing changed. */
    public static final String DONE = "confirmed", NOT_PARKED = "not in P", NOT_CONFIRMED = "not confirmed";

    /** 0x11403805: reads 1 active, 0 off; writing 1 is a press of the ESC switch (it toggles). */
    static final int PROP_ESC = 0x11403805, ESC_PRESS = 1;
    /** 0x11403800: reads 0 unlocked, 1 to 4 locked; writing 1 locks, 2 unlocks. */
    static final int PROP_DOORS = 0x11403800;

    /** 1 active / locked, 0 off / unlocked, -1 unknown. */
    public final int esc, doors;
    /** The service that switches the central screen answers. */
    public final boolean display;

    QuickCar(int esc, int doors, boolean display) {
        this.esc = esc;
        this.doors = doors;
        this.display = display;
    }

    public static int escState(int raw) {
        return raw == 0 || raw == 1 ? raw : -1;
    }

    public static int doorState(int raw) {
        return raw == 0 ? 0 : raw >= 1 && raw <= 4 ? 1 : -1;
    }

    public static int doorValue(boolean lock) {
        return lock ? 1 : 2;
    }

    /** Stopped in P, with both readings available. */
    public static boolean parked(int gear, float speedKmh) {
        return gear == DrivePolicy.CAR_STATE_P && speedKmh >= 0f && speedKmh < 1f;
    }
}
