package com.mg4.launcher.svc;

public final class StationIdentityTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    public static void main(String[] args) {
        MediaClient.Station a = new MediaClient.Station();
        a.band = MediaClient.BAND_FM; a.khz = 98100; a.name = "RFM"; a.key = "fm_rfm";
        MediaClient.Station b = new MediaClient.Station();
        b.band = MediaClient.BAND_FM; b.khz = 103800; b.name = "RFM"; b.key = "fm_rfm";
        check(!a.identityKey().equals(b.identityKey()));
        check(a.identityKey().equals(copy(a).identityKey()));
        java.util.List<MediaClient.Station> list = new java.util.ArrayList<>();
        list.add(a);
        list.add(b);
        check(copy(a).removeFrom(list));
        check(list.size() == 1 && list.get(0) == b && !a.removeFrom(list));

        MediaClient.Station d1 = new MediaClient.Station();
        d1.band = MediaClient.BAND_DAB; d1.sid = 7; d1.eid = 2; d1.name = "News";
        MediaClient.Station d2 = new MediaClient.Station();
        d2.band = MediaClient.BAND_DAB; d2.sid = 8; d2.eid = 2; d2.name = "News";
        check(!d1.identityKey().equals(d2.identityKey()));
        d1.sid = d2.sid = 0; d1.index = 4; d2.index = 5;
        check(!d1.identityKey().equals(d2.identityKey()));
        java.util.List<MediaClient.Station> dab = java.util.Arrays.asList(d1, d2);
        check(MediaClient.Station.findDab(dab, "News", null) == null);
        check(d2.forTune(dab) == d2);
        MediaClient.Station saved = copy(d2);
        check(saved.forTune(dab) == null); // ambiguous legacy title must not be sent to the tuner
        check(saved.forTune(java.util.Collections.emptyList()) == null);
        check(saved.forTune(java.util.Collections.singletonList(d1)) == d1);
        saved.eid = d2.eid; saved.index = d2.index;
        d2.sid = 9;
        check(saved.forTune(dab) == d2);
        d1.index = d2.index;
        d1.sid = 31;
        check(saved.forTune(dab) == null); // still ambiguous after matching all saved hints
        d1.sid = 0;
        saved.eid++;
        check(saved.forTune(dab) == saved);
        d2.sid = 0;
        d1.index = d2.index = 0; d1.name = "Legacy A"; d2.name = "Legacy B";
        check(!d1.identityKey().equals(d2.identityKey()));
        list.add(d1);
        list.add(d2);
        check(d1.removeFrom(list) && list.contains(d2));
        d1.eid = d2.eid = 0;
        check(!d1.identityKey().equals(d2.identityKey()));
        System.out.println("FM and DAB favorites, same names, absent IDs and removal passed");
    }

    private static MediaClient.Station copy(MediaClient.Station in) {
        MediaClient.Station out = new MediaClient.Station();
        out.band = in.band; out.khz = in.khz; out.name = in.name; out.key = in.key;
        return out;
    }
}
