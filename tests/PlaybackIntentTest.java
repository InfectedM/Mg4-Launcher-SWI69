package com.mg4.launcher.svc;

/** Time independent checks for delayed source actions. */
public final class PlaybackIntentTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    private static void scenario(int... sources) {
        PlaybackIntent intent = new PlaybackIntent();
        long[] old = new long[sources.length];
        for (int i = 0; i < sources.length; i++) {
            old[i] = intent.change();
            check(intent.isCurrent(old[i]));
        }
        // Simulate arbitrarily late callbacks: only the current intention may take effect.
        for (int i = 0; i < old.length - 1; i++) check(!intent.isCurrent(old[i]));
        check(intent.isCurrent(old[old.length - 1]));
        // Returning to the original source is still a new revision; an old callback cannot revive.
        long first = old[0];
        intent.change();
        check(!intent.isCurrent(first));
    }

    public static void main(String[] args) {
        scenario(4, 1);       // Bluetooth → radio
        scenario(6, 4);       // Android Auto → Bluetooth
        scenario(4, 1, 4);    // return to Bluetooth remains a new intent
        check(new PlaybackIntent().isCurrent(0));
    }
}
