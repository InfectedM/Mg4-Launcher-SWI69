package com.mg4.launcher.svc;

public final class PhoneSessionsTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        PhoneSessions phones = new PhoneSessions();
        long scan = phones.beforeScan();
        phones.disconnect("A");
        phones.discovered(scan, "A", "stale");
        check(phones.current() == null);
        PhoneSessions.Link a = phones.connect("A", "first");
        check(phones.connect("A", "first") == a); // same link, second Bluetooth profile
        phones.disconnect("B");
        check(phones.current() == a);
        phones.disconnect("A");
        check(phones.current() == null);
        phones.connect("A", "first");
        check(phones.current() != a);
        PhoneSessions.Link next = phones.current();
        phones.connect("B", "second");
        check(phones.current() != next);
        phones.connect("A", "first");
        check(phones.current() != a && phones.current() != next);
        System.out.println("Bluetooth disconnects, duplicate events, replacement and stale discovery passed");
    }
}
