package com.mg4.launcher.energy;

/**
 * Action available for the current BMS connection, shared by Energy and the cockpit.
 * Only use BMS_CHRG_STS here. The EV service's status is a different signal
 * (notably code 11) and remains the source for legacy vehicle display data.
 */
public enum Transfer {
    UNKNOWN, UNPLUGGED, PREPARING, IDLE, LOW_CHARGE, START, STOP;

    public static boolean v2l(int status) {
        return status == 11 || status == 13 || status == 14 || status == 15;
    }

    static boolean charging(int status) {
        return status == 1 || status == 3 || status == 10 || status == 12 || status == 16;
    }

    static boolean plugged(int status) {
        return charging(status) || status == 2 || status == 4 || status == 5
                || status == 7 || status == 8 || status == 9;
    }

    public static Transfer action(int status, int charge, int discharge, int plug, float soc, int limitPercent) {
        if (status == 0) return UNPLUGGED;
        boolean out = v2l(status);
        if (!out && !plugged(status)) return UNKNOWN;
        int other = out ? charge : discharge;
        if (other == 1 || other == 3) return UNKNOWN;
        int control = out ? discharge : charge;
        if (control == 3) return PREPARING;
        boolean running = out ? status == 13 : charging(status);
        if (running) return control == 1 ? STOP : UNKNOWN;
        if (control != 2 && !(out && control == 0)) return UNKNOWN;
        // A direct "disconnected" socket signal vetoes a stale start. Never block a stop on that signal.
        if (plug == 1) return UNPLUGGED;
        if (out) {
            if (status != 11) return IDLE;
            if (limitPercent < 20 || limitPercent > 80 || !(soc >= 0 && soc <= 100)) return UNKNOWN;
            return soc > limitPercent ? START : LOW_CHARGE;
        }
        // A fault, ongoing connection or completed charge is not a request to start.
        return status == 7 || status == 8 || status == 9 ? START : IDLE;
    }

    public boolean available() {
        return this == START || this == STOP;
    }

    static boolean confirms(boolean connected, boolean out, int request, int status, int charge, int discharge) {
        if (!connected) return false;
        int control = out ? discharge : charge;
        int other = out ? charge : discharge;
        if (other == 1 || other == 3) return false;
        if (request == 1) return control == 1 && (out ? status == 13 : charging(status));
        if (request != 2) return false;
        // A reset to zero alone does not confirm a stop. Accept it only with an explicit V2L end state.
        if (out && control == 0) return status == 14 || status == 15;
        if (control != 2) return false;
        // Require an explicit non-running status as well as a stopped controller.
        if (status == 0) return true;
        if (out) return status == 11 || status == 14 || status == 15;
        return status == 2 || status == 7 || status == 8 || status == 9;
    }
}
