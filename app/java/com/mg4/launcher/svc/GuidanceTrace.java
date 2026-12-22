package com.mg4.launcher.svc;

import java.util.function.Function;
import java.util.function.Predicate;

/** An explicit allowlist keeps Bundle values, unknown keys and event names out of diagnostics. */
final class GuidanceTrace {
    static final String ALLGO = "com.allgo.extra.";
    static final String NONE = "no known fields";
    private static final String[] KEYS = {"IS_TBT_ACTIVE", "ROAD_AFTER_JUNCTION", "DIST_TO_NEXT_JUNCTION",
            "DIST_TO_NEXT_JUNCTION_UNIT", "ESTIMATED_TIME_OF_ARRIVAL", "ARRIVAL_TIME", "ETA"};

    static String present(Predicate<String> contains) {
        StringBuilder fields = new StringBuilder();
        for (String key : KEYS) {
            if (!contains.test(key) && !contains.test(ALLGO + key)) continue;
            if (fields.length() > 0) fields.append(", ");
            fields.append(key);
        }
        return fields.length() == 0 ? NONE : fields.toString();
    }

    static String types(Function<String, Object> read) {
        StringBuilder fields = new StringBuilder();
        for (String key : KEYS) {
            Object value = read.apply(key);
            if (value == null) continue;
            if (fields.length() > 0) fields.append(", ");
            fields.append(key).append('=').append(value instanceof Boolean ? "Boolean"
                    : value instanceof Integer ? "Integer" : value instanceof Long ? "Long"
                    : value instanceof Number ? "Number" : value instanceof CharSequence ? "Text" : "other");
        }
        return fields.length() == 0 ? NONE : fields.toString();
    }

    private GuidanceTrace() {}
}
