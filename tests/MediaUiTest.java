package com.mg4.launcher.ui;

import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.MediaClient.State;

public final class MediaUiTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static State sample(int second) {
        State state = new State();
        state.source = MediaClient.SRC_BT;
        state.sources.add(MediaClient.SRC_RADIO);
        state.sources.add(MediaClient.SRC_BT);
        state.title = "Music";
        state.artist = "Artist";
        state.playing = true;
        state.positionMs = second * 1000L;
        state.durationMs = 180000;
        return state;
    }

    public static void main(String[] args) {
        MediaUi.Tabs tabs = new MediaUi.Tabs();
        Object panel = new Object();
        int due = -1, changes = 0;
        State last = null;
        for (int i = 0; i <= 60; i++) {
            State now = sample(i);
            if (tabs.changed(panel, false)) due = i + 3;
            if (!MediaUi.sameSources(last, now, false, false)) changes++;
            check(MediaUi.sameTrackDetails(last, now) == (i > 0));
            check(MediaUi.samePhone(last, now) == (i > 0));
            last = now;
        }
        check(changes == 1 && due == 3);
        check(tabs.changed(panel, true) && !tabs.changed(panel, false));
        check(tabs.changed(new Object(), false) && tabs.changed(null, false) && !tabs.changed(null, false));
        State now = sample(61);
        now.tbtRoad = "Route";
        check(!MediaUi.samePhone(last, now) && MediaUi.sameTrackDetails(last, now));
        now.artist = "Another artist";
        check(!MediaUi.sameTrackDetails(last, now));
        check(!MediaUi.sameSources(last, now, true, false));
        now.deviceType = MediaClient.DEV_CARPLAY;
        check(!MediaUi.sameSources(last, now, false, false));
        now.deviceType = 0;
        now.sources.clear();
        check(!MediaUi.sameSources(last, now, false, false));
        System.out.println("60 playback updates, panel timer, source and navigation changes passed");
    }
}
