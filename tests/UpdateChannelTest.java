package com.mg4.launcher.svc;

import com.mg4.launcher.svc.Updater.Channel;
import com.mg4.launcher.svc.Updater.Release;

public final class UpdateChannelTest {
    private static int checks;

    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
        checks++;
    }

    private static Release apk(String tag) {
        Release r = new Release();
        r.tag = tag;
        r.apkName = "MG4Launcher-SWI69-" + tag + ".apk";
        r.apkSize = 2048;
        r.apkUrl = "https://api.github.com/repos/example/app/releases/assets/123";
        return r;
    }

    public static void main(String[] args) throws Exception {
        String[] inOrder = {"v0.5.8", "0.5.9-beta", "v0.5.9-beta.1", "0.5.9-beta.2",
                "v0.5.9-beta.10", "0.5.9", "0.5.10-beta.1", "v0.5.10", "0.6.0", "1.0"};
        for (int i = 0; i < inOrder.length; i++) {
            for (int j = 0; j < inOrder.length; j++) {
                check(Updater.compare(inOrder[i], inOrder[j]) == Integer.compare(i, j),
                        inOrder[i] + " versus " + inOrder[j]);
            }
        }
        check(Updater.compare("v1.0", "1.0.0") == 0, "missing patch");
        check(Updater.sameVersion("0.5.9-beta.1", "v0.5.9-beta.1"), "beta APK matches tag");
        check(!Updater.sameVersion("0.5.9", "v0.5.9-beta.1"), "stable APK cannot be staged as beta");
        for (String invalid : new String[]{"", "beta", "latest", "v1.0-rc.3", "0.5.9-beta.0",
                "v0.5.9-beta.-1", "0.5.9-beta.99999999999", "0.5.9-beta.1-dev", ".0.5.9"}) {
            check(!UpdateVersion.published(invalid, false, true, true), invalid);
            check(!UpdateVersion.published(invalid, false, false, true), invalid);
        }
        Release stable = apk("v0.5.8"), beta = apk("v0.5.9-beta.1"), graduation = apk("v0.5.9");
        for (boolean optIn : new boolean[]{false, true}) {
            check(UpdateVersion.published(stable.tag, false, false, optIn), "stable in both channels");
            check(!UpdateVersion.published(stable.tag, false, true, optIn), "unlabelled prerelease");
            check(!UpdateVersion.published(beta.tag, false, false, optIn), "beta marked stable");
            check(!UpdateVersion.published(beta.tag, true, true, optIn), "draft");
            check(UpdateVersion.published(beta.tag, false, true, optIn) == optIn, "explicit opt-in");
        }
        check(Updater.select(() -> stable, () -> beta) == beta, "newer beta");
        check(Updater.select(() -> graduation, () -> beta) == graduation, "stable follows beta");
        beta.raw = true;
        check(Updater.select(() -> beta, () -> stable) == stable, "beta in stable manifest is ignored");
        beta.raw = false;
        beta.apkSize = 0;
        check(Updater.select(() -> stable, () -> beta) == stable, "incomplete prerelease");
        beta.apkSize = 2048;
        Channel enabled = new Channel(true), disabled = new Channel(false);
        beta.channel = enabled;
        check(enabled.accepts(beta) && disabled.accepts(stable), "current channel");
        check(!disabled.accepts(beta), "opt-out cancels Wi-Fi retry");
        check(!new Channel(true).accepts(beta), "opt-out and re-entry cancel stale popup");
        check(enabled.accepts(graduation), "stable after beta");
        check(!enabled.accepts(null), "missing release");
        System.out.println(checks + " channel and release checks passed");
    }
}
