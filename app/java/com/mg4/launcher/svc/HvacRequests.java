package com.mg4.launcher.svc;

/** A climate request belongs to the connection from which the user saw the reading.
 * Recheck it after remote reads, without holding the UI lock across Binder calls. */
final class HvacRequests {
    enum Kind { TEMPERATURE, FAN, POWER }

    static final class Request {
        final Kind kind;
        final int value;
        private final long expires;
        private final Object connection;

        Request(Kind kind, int value, long now, Object connection) {
            this.kind = kind;
            this.value = value;
            this.connection = connection;
            expires = now + 5000;
        }
    }

    private final Request[] pending = new Request[Kind.values().length];

    synchronized Request submit(Kind kind, int value, long now, Object connection) {
        if (kind == Kind.POWER) clear();
        if (kind == Kind.FAN) pending[Kind.POWER.ordinal()] = null;
        return pending[kind.ordinal()] = new Request(kind, value, now, connection);
    }

    synchronized boolean valid(Request r, long now, Object connection) {
        return pending[r.kind.ordinal()] == r && now < r.expires && connection != null && r.connection == connection;
    }

    synchronized void finish(Request r) {
        if (pending[r.kind.ordinal()] == r) pending[r.kind.ordinal()] = null;
    }

    synchronized void clear() {
        java.util.Arrays.fill(pending, null);
    }
}
