package com.mg4.launcher.svc;

import com.mg4.launcher.svc.ProjectionGuidance.Source;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ProjectionGuidanceTest {
    private static int checks;
    private static final Map<String, String> log = new HashMap<>();
    private static final ProjectionGuidance nav = new ProjectionGuidance(log::put);
    private static final int AA = MediaClient.DEV_AAUTO;
    private static final Map<String, Object> data = new HashMap<>();

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static void sample(Source source, boolean callback) {
        nav.sample(source, callback, data::get, Locale.ROOT);
    }

    public static void main(String[] args) {
        check(!nav.probe(0, -1, true, false, 0), "browser alone is not a projection");
        data.put("IS_TBT_ACTIVE", 1);
        data.put("ROAD_AFTER_JUNCTION", "Secret Road");
        data.put("DIST_TO_NEXT_JUNCTION", 573);
        data.put("DIST_TO_NEXT_JUNCTION_UNIT", "m");
        data.put("ETA", "23:47");
        data.put("UnknownKey", "Secret Destination");
        sample(Source.REMOTE_EVENT, true);
        check(nav.current() == null, "ignore pre-connection events");
        check(nav.probe(AA, 2, true, false, 23000), "phone arrived 23 s after browser");
        nav.sample(Source.REMOTE_EXTRAS, false, null, Locale.ROOT);
        check(log.get("carplay.tbt.remote.extras").contains("1 reads · 0 callbacks"), "snapshot is not an event");
        check(!nav.probe(AA, 2, true, false, 23500), "no repeated binder call per audio update");
        nav.refresh();
        check(nav.probe(AA, 2, true, false, 24000), "foreground refresh");
        check(!nav.probe(AA, 2, true, false, 25999), "no premature retry");
        check(nav.probe(AA, 2, true, false, 26000), "late data retry survived foreground refresh");
        check(!nav.probe(AA, 2, true, false, 40999), "periodic throttle");
        check(nav.probe(AA, -1, true, false, 41000), "poll missing session ID does not create a new phone");
        sample(Source.REMOTE_PLAYBACK, false);
        check("573 m".equals(nav.current().distance) && "23:47".equals(nav.current().arrival), "playback guidance");
        nav.metadata(false, data::containsKey);
        check(log.get("carplay.tbt.remote.metadata").contains("ROAD_AFTER_JUNCTION"), "allowlisted metadata presence");
        data.put("DIST_TO_NEXT_JUNCTION", 51);
        sample(Source.REMOTE_EVENT, true);
        data.put("DIST_TO_NEXT_JUNCTION", 999);
        for (Source s : new Source[]{Source.REMOTE_PLAYBACK, Source.ALLGO_PLAYBACK, Source.STATUS, Source.REMOTE_EXTRAS})
            sample(s, false);
        check("51 m".equals(nav.current().distance), "stale snapshot cannot overwrite event");
        nav.sample(Source.REMOTE_EVENT, true, null, Locale.ROOT);
        nav.sample(Source.REMOTE_EVENT, true, k -> { throw new IllegalArgumentException("Secret exception"); }, Locale.ROOT);
        nav.failed(Source.STATUS);
        check("51 m".equals(nav.current().distance), "malformed extras and failed queries leave route alone");
        check(log.get("carplay.tbt.remote").contains("3 callbacks · 1 accepted"), "callback count kept after bad payload");
        data.put("IS_TBT_ACTIVE", false);
        sample(Source.REMOTE_EXTRAS, true);
        check(nav.current() == null, "extras signal end of event route");
        data.put("IS_TBT_ACTIVE", true);
        sample(Source.REMOTE_PLAYBACK, true);
        sample(Source.REMOTE_EXTRAS, false);
        check(nav.current() == null, "old playback and session snapshots cannot revive route");
        sample(Source.REMOTE_EVENT, true);
        check(nav.current() != null, "new event starts next route");
        String all = log.toString();
        for (String secret : new String[]{"Secret", "UnknownKey", "573", "23:47", "999"})
            check(!all.contains(secret), "values and unknown names excluded");
        check(nav.probe(AA, 3, true, true, 41200) && nav.current() == null, "same protocol, new phone session");
        check(!log.toString().contains("ROAD_AFTER_JUNCTION"), "session counters and field histories reset");
        for (Source s : Source.values()) {
            sample(s, true);
            check("Secret Road".equals(nav.current().road), "route via " + s);
            nav.reset();
            check(nav.current() == null, "no retained directions " + s);
            nav.probe(AA, 3, true, true, 41500);
        }
        data.remove("IS_TBT_ACTIVE");
        sample(Source.REMOTE_EXTRAS, true);
        check(nav.current() == null, "no flag");
        data.put("IS_TBT_ACTIVE", "yes");
        sample(Source.REMOTE_EXTRAS, true);
        check(nav.current() == null, "no implicit flag coercion");
        data.clear();
        data.put("IS_TBT_ACTIVE", true);
        data.put("DIST_TO_NEXT_JUNCTION", -1);
        data.put("ARRIVAL_TIME", "28:97");
        sample(Source.REMOTE_EXTRAS, false);
        check(nav.current() == null, "no usable fields");
        data.put("DIST_TO_NEXT_JUNCTION", 0);
        sample(Source.REMOTE_EXTRAS, false);
        check("0".equals(nav.current().distance), "zero distance is valid");
        nav.sample(Source.REMOTE_EXTRAS, false, null, Locale.ROOT);
        nav.failed(Source.STATUS);
        check(nav.current() != null, "one missing read or another source failing does not hide a turn");
        nav.failed(Source.REMOTE_EXTRAS);
        check(nav.current() == null, "lost fallback expires");
        data.clear();
        data.put("com.allgo.extra.IS_TBT_ACTIVE", 1L);
        data.put("ROAD_AFTER_JUNCTION", "Secret Road");
        sample(Source.STATUS, false);
        check(nav.current() == null, "do not combine fields from different namespaces");
        data.put("com.allgo.extra.DIST_TO_NEXT_JUNCTION", 85);
        sample(Source.STATUS, false);
        check("85".equals(nav.current().distance) && nav.current().road.isEmpty(), "known namespaced field");
        check(nav.probe(MediaClient.DEV_CARPLAY, 3, true, false, 43000) && nav.current() == null,
                "switching to CarPlay clears Android Auto");
        sample(Source.REMOTE_EVENT, true);
        check(!nav.probe(0, -1, true, false, 44000) && nav.current() == null, "disconnect clears guidance");
        System.out.println("Projection guidance: " + checks + " checks passed");
    }
}
