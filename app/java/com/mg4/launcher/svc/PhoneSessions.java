package com.mg4.launcher.svc;

/** A Bluetooth address is not a connection. A later connection gets its own identity,
 * even if the same phone reconnects before a delayed profile runs. */
final class PhoneSessions {
    static final class Link {
        final String address, name;

        private Link(String address, String name) {
            this.address = address;
            this.name = name == null ? "" : name;
        }
    }

    private volatile Link active;
    private long revision;

    Link current() {
        return active;
    }

    synchronized Link connect(String address, String name) {
        // HFP and A2DP can both report the same physical connection.
        if (active == null || !active.address.equals(address)) {
            revision++;
            active = new Link(address, name);
        }
        return active;
    }

    synchronized void disconnect(String address) {
        if (active == null || active.address.equals(address)) {
            revision++;
            active = null;
        }
    }

    synchronized long beforeScan() {
        return revision;
    }

    synchronized void discovered(long scan, String address, String name) {
        if (revision == scan && active == null) connect(address, name);
    }
}
