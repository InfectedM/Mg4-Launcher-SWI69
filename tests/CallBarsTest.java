package com.mg4.launcher.svc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The car's phone app added to and taken out of Android's full screen rule, checked with a model of Android 9's PolicyControl. */
public final class CallBarsTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    /** Android 9 PolicyControl.setFilters + Filter.matches: is this bar hidden / the full screen message off for this window? */
    private static boolean[] android(String value, String pkg, boolean app) {
        String status = null, nav = null, message = null;
        if (value != null) {
            for (String part : value.split(":")) {
                int i = part.indexOf('=');
                if (i == -1) continue;
                String n = part.substring(0, i), v = part.substring(i + 1);
                if (n.equals("immersive.full")) {
                    status = nav = v;
                    if (message == null) message = v;
                } else if (n.equals("immersive.status")) {
                    status = v;
                } else if (n.equals("immersive.navigation")) {
                    nav = v;
                    if (message == null) message = v;
                } else if (n.equals("immersive.preconfirms")) {
                    message = v;
                }
            }
        }
        return new boolean[]{matches(status, pkg, app), matches(nav, pkg, app), matches(message, pkg, app)};
    }

    private static boolean matches(String filter, String pkg, boolean app) {
        if (filter == null) return false;
        List<String> tokens = new ArrayList<>();
        for (String x : filter.split(",")) tokens.add(x.trim());
        if (app && tokens.contains("-apps") || tokens.contains("-" + pkg) || tokens.contains("-*")) return false;
        return app && tokens.contains("apps") || tokens.contains(pkg) || tokens.contains("*");
    }

    public static void main(String[] args) {
        String p = CallBars.PHONE;
        check(("immersive.full=" + p).equals(CallBars.add(null)), "nothing before: only the phone");
        check(("immersive.full=" + p).equals(CallBars.add("")), "empty before");
        check(CallBars.remove("immersive.full=" + p) == null, "nothing left: the setting goes away");
        check(CallBars.remove(null) == null, "nothing to remove");
        check("null*".equals(CallBars.remove("null*")), "what is not understood is left as it is");
        String out = "immersive.full=*,-" + p;
        check(out.equals(CallBars.add(out)), "left out on purpose by someone: respected");

        String[] lists = {null, "", "a", "a,b", "*", "apps", "*,-a", "a," + p};
        String[] others = {"a", "b", "com.mg4.launcher", "com.allgo.app.androidauto"};
        for (String full : lists) for (String status : lists) for (String nav : lists) for (String message : lists) {
            for (int order = 0; order < 2; order++) {
                List<String> parts = new ArrayList<>();
                if (full != null) parts.add("immersive.full=" + full);
                if (status != null) parts.add("immersive.status=" + status);
                if (nav != null) parts.add("immersive.navigation=" + nav);
                if (message != null) parts.add("immersive.preconfirms=" + message);
                if (order == 1) java.util.Collections.reverse(parts);
                String before = parts.isEmpty() ? null : String.join(":", parts);
                String added = CallBars.add(before), removed = CallBars.remove(added);
                boolean[] phone = android(added, p, false);
                check(phone[0] && phone[1] && phone[2], "phone not full screen: " + before + " -> " + added);
                check(added.equals(CallBars.add(added)), "added twice: " + before + " -> " + added);
                boolean had = before != null && before.contains(p);
                for (String o : others) for (int app = 0; app < 2; app++) {
                    boolean[] was = android(before, o, app == 1);
                    check(Arrays.equals(was, android(added, o, app == 1)), "adding changed " + o + ": " + before + " -> " + added);
                    check(Arrays.equals(was, android(removed, o, app == 1)), "removing changed " + o + ": " + added + " -> " + removed);
                }
                check(removed == null || !removed.contains(p), "still there: " + removed);
                if (!had) check(Arrays.equals(android(before, p, false), android(removed, p, false)), "phone not as before: " + before + " -> " + removed);
            }
        }

        check(CallBars.claims("app.mg4dash, " + p, p) && CallBars.claims(p + "/status", p), "claimed by another app");
        check(!CallBars.claims(null, p) && !CallBars.claims("app.mg4dash," + p + "x", p), "not claimed");
        System.out.println(checks + " checks passed");
    }
}
