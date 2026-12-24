package com.mg4.launcher.svc;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** GitHub tags may have a v prefix. A stable release follows every beta of its own version. */
final class UpdateVersion {
    private static final Pattern TAG = Pattern.compile(
            "[vV]?([0-9]{1,9}(?:[.][0-9]{1,9}){0,3})(-beta(?:[.]([1-9][0-9]{0,8}))?)?");

    private UpdateVersion() {}

    static boolean stable(String tag) {
        Matcher m = TAG.matcher(tag);
        return m.matches() && m.group(2) == null;
    }

    static boolean beta(String tag) {
        Matcher m = TAG.matcher(tag);
        return m.matches() && m.group(2) != null;
    }

    static boolean published(String tag, boolean draft, boolean prerelease, boolean optIn) {
        return !draft && (prerelease ? optIn && beta(tag) : stable(tag));
    }

    static int compare(String a, String b) {
        Matcher x = TAG.matcher(a), y = TAG.matcher(b);
        if (!x.matches() || !y.matches()) return 0; // never infer an upgrade from an unknown version
        String[] left = x.group(1).split("[.]"), right = y.group(1).split("[.]");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int p = i < left.length ? Integer.parseInt(left[i]) : 0;
            int q = i < right.length ? Integer.parseInt(right[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return Integer.compare(rank(x), rank(y));
    }

    private static int rank(Matcher m) {
        if (m.group(2) == null) return Integer.MAX_VALUE;
        return m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
    }
}
