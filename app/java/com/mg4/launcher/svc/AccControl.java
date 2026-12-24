package com.mg4.launcher.svc;

/** Shared ACC/TJA policy. Gear codes are from SAIC CarState, never Android VehicleGear. */
final class AccControl {
    enum Source { MANUAL, APPLY_NOW, START }
    static final int CYCLE = -1;
    private long revision;
    private Source active;
    private long activeTicket;
    private boolean authorized;
    private int pending;
    private int profile = -1;

    static int next(int current) {
        return current == 4 ? 1 : current == 1 ? 2 : current == 2 ? 4 : 0;
    }

    static boolean manualAllowed(int gear) {
        return gear >= 1 && gear <= 11 && gear != 2;
    }

    static boolean parked(int ready, int gear, float speed) {
        return ready == 1 && gear == 1 && speed >= 0 && speed < 1f;
    }

    synchronized long revision() {
        return revision;
    }

    /** Invalidate queued work as well as an automatic request still waiting for P. */
    synchronized void cancel() {
        revision++;
        pending = 0;
        profile = -1;
    }

    synchronized boolean defer(long expected, int index, int mode) {
        if (expected != revision || next(mode) == 0 || index < 0) return false;
        profile = index;
        pending = mode;
        return true;
    }

    synchronized int pending(int index) {
        return profile == index ? pending : 0;
    }

    synchronized long begin(Source source, long expected) {
        if (expected != revision || (source == Source.START && pending == 0)) return -1;
        // A tap supersedes startup while the vehicle worker is still reading the car.
        // Once authorized, the write may already be in progress. Never overlap it.
        if (active != null && !(source == Source.MANUAL && active == Source.START && !authorized)) return -1;
        if (source != Source.START) cancel();
        active = source;
        authorized = false;
        activeTicket = revision;
        return activeTicket;
    }

    /** Recheck after the service calls. A newer choice may have arrived in the meantime. */
    synchronized boolean authorize(long ticket, Source source, int ready, int gear, float speed) {
        if (active != source || authorized || ticket != activeTicket || ticket != revision) return false;
        if (source == Source.MANUAL ? !manualAllowed(gear) : !parked(ready, gear, speed)) return false;
        authorized = true;
        if (source != Source.MANUAL) cancel(); // one attempt only, even when the car refuses
        return true;
    }

    synchronized void finish(long ticket) {
        if (activeTicket == ticket) active = null;
    }
}
