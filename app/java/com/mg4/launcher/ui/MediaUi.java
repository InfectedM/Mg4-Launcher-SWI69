package com.mg4.launcher.ui;

import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.MediaClient.State;

/** UI decisions for successive snapshots. Playback position never changes source buttons or guidance. */
final class MediaUi {
    private MediaUi() {}

    static boolean sameSources(State a, State b, boolean previousUsbBoth, boolean usbBoth) {
        return a != null && a.sources.equals(b.sources)
                && (a.deviceType == MediaClient.DEV_CARPLAY) == (b.deviceType == MediaClient.DEV_CARPLAY)
                && a.appLabel.equals(b.appLabel) && previousUsbBoth == usbBoth;
    }

    static boolean sameTrackDetails(State a, State b) {
        return b.sameTrack(a) && b.artist.equals(a.artist) && b.appLabel.equals(a.appLabel)
                && b.radioBand == a.radioBand && b.radioFreq.equals(a.radioFreq) && b.radioUnit.equals(a.radioUnit)
                && b.art == a.art && b.logo == a.logo;
    }

    static boolean samePhone(State a, State b) {
        return a != null && a.deviceType == b.deviceType && a.deviceName.equals(b.deviceName)
                && a.tbtActive == b.tbtActive && a.tbtDistance.equals(b.tbtDistance)
                && a.tbtRoad.equals(b.tbtRoad) && a.tbtArrival.equals(b.tbtArrival);
    }

    /** Only a different embedded window or an interaction starts a new countdown. */
    static final class Tabs {
        private Object panel;

        boolean changed(Object current, boolean interaction) {
            if (panel == current && !(interaction && current != null)) return false;
            panel = current;
            return true;
        }
    }
}
