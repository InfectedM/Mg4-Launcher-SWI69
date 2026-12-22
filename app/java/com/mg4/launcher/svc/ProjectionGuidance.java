package com.mg4.launcher.svc;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumMap;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** One projected phone at a time. Never store a Bundle, event name or an unknown key. */
final class ProjectionGuidance {
    enum Source {
        REMOTE_EVENT("remote", 4), REMOTE_EXTRAS("remote.extras", 3), REMOTE_PLAYBACK("remote.playback", 2),
        ALLGO_EVENT("allgo", 3), ALLGO_EXTRAS("allgo.extras", 2), ALLGO_PLAYBACK("allgo.playback", 1),
        STATUS("status", 1);

        final String key;
        final int priority;
        Source(String key, int priority) {
            this.key = key;
            this.priority = priority;
        }
    }

    /** Only for display. Diagnostics never format this object or any of its fields. */
    static final class Directions {
        final String road, distance, arrival;

        Directions(Function<String, Object> read, Locale locale) {
            road = field(read, "ROAD_AFTER_JUNCTION");
            String value = field(read, "DIST_TO_NEXT_JUNCTION");
            distance = value.isEmpty() || value.startsWith("-") ? ""
                    : (value + " " + field(read, "DIST_TO_NEXT_JUNCTION_UNIT")).trim();
            arrival = arrivalTime(read, locale);
        }

        private static String field(Function<String, Object> read, String key) {
            Object value = read.apply(key);
            return value instanceof CharSequence || value instanceof Number ? value.toString().trim() : "";
        }

        private static String arrivalTime(Function<String, Object> read, Locale locale) {
            for (String key : new String[]{"ESTIMATED_TIME_OF_ARRIVAL", "ARRIVAL_TIME", "ETA"}) {
                String time = field(read, key);
                if (time.matches("([01]?[0-9]|2[0-3]):[0-5][0-9]")) return time;
                if (time.matches("[0-9]{10}|[0-9]{13}")) {
                    long ms = Long.parseLong(time) * (time.length() == 10 ? 1000L : 1L);
                    long delta = ms - System.currentTimeMillis();
                    if (delta >= -60_000 && delta < 86_400_000)
                        return new SimpleDateFormat("HH:mm", locale).format(new Date(ms));
                }
            }
            return "";
        }
    }

    private static final class Counts {
        int reads, callbacks, accepted;
        String fields = "";
    }

    private static final String PREFIX = "carplay.tbt.";
    private final BiConsumer<String, String> log;
    private final EnumMap<Source, Counts> counts = new EnumMap<>(Source.class);
    private int device, session = -1, probes;
    private long nextRead, retryAt;
    private boolean refresh;
    private Source owner;
    private Directions directions;
    private int endedPriority, missing;

    ProjectionGuidance(BiConsumer<String, String> log) {
        this.log = log;
    }

    synchronized void reset() {
        device = 0;
        session = -1;
        probes = 0;
        nextRead = retryAt = 0;
        refresh = false;
        endedPriority = missing = 0;
        directions = null;
        owner = null;
        for (Source source : Source.values()) {
            counts.put(source, new Counts());
            log.accept(PREFIX + source.key, "0 reads · 0 callbacks");
        }
        log.accept(PREFIX + "remote.metadata", "not read");
        log.accept(PREFIX + "allgo.metadata", "not read");
        log.accept(PREFIX + "session", "disconnected");
        log.accept(PREFIX + "display", "none");
    }

    synchronized void refresh() {
        refresh = true;
    }

    /** Called by the existing media poll. No extra timers survive a disconnect or a pause. */
    synchronized boolean probe(int type, int id, boolean remote, boolean allgo, long now) {
        if (type != device || (id >= 0 && session >= 0 && session != id)) {
            reset();
            device = type;
        }
        if (id >= 0) session = id;
        if (device == 0 || (!refresh && now < nextRead)) return false;
        String trigger = probes == 0 ? "connected" : refresh ? "refresh" : retryAt != 0 ? "retry" : "periodic";
        refresh = false;
        probes++;
        if (probes == 1) retryAt = now + 3000;
        else if (now >= retryAt) retryAt = 0;
        nextRead = retryAt != 0 ? retryAt : now + 15000;
        log.accept(PREFIX + "session", (device == MediaClient.DEV_AAUTO ? "AA" : "CarPlay") + " · " + trigger + " " + probes
                + " · RemoteUI " + (remote ? "present" : "absent") + " · AllGo " + (allgo ? "present" : "absent"));
        return true;
    }

    synchronized Directions current() {
        return directions;
    }

    synchronized void metadata(boolean allgo, Predicate<String> contains) {
        if (device == 0) return;
        log.accept(PREFIX + (allgo ? "allgo" : "remote") + ".metadata",
                contains == null ? "unavailable" : GuidanceTrace.present(contains));
    }

    synchronized void failed(Source source) {
        if (device == 0) return;
        Counts c = counts.get(source);
        c.reads++;
        missed(source);
        report(source, c, "read failed");
    }

    /** Only probes of the source currently on screen can expire a fallback. */
    private void missed(Source source) {
        if (owner == source && ++missing >= 2) {
            directions = null;
            owner = null;
            log.accept(PREFIX + "display", "lost · " + source.key);
        }
    }

    /** A single missing payload or an unrelated audio event is not an end of route. */
    synchronized void sample(Source source, boolean callback, Function<String, Object> read, Locale locale) {
        if (device == 0) return;
        Counts c = counts.get(source);
        if (callback) c.callbacks++;
        else c.reads++;
        int accepted = c.accepted;
        String result;
        try {
            result = read == null ? "extras absent" : decode(source, callback, read, locale, c);
        } catch (RuntimeException malformed) {
            result = "unreadable extras";
        }
        if (!callback && accepted == c.accepted) missed(source);
        report(source, c, result);
    }

    private String decode(Source source, boolean callback, Function<String, Object> read, Locale locale, Counts c) {
        // Keep plain and namespaced fields separate, even when both sets are present.
        Function<String, Object> fields = read;
        if (read.apply("IS_TBT_ACTIVE") == null && read.apply(GuidanceTrace.ALLGO + "IS_TBT_ACTIVE") != null)
            fields = key -> read.apply(GuidanceTrace.ALLGO + key);
        String types = GuidanceTrace.types(fields);
        if (!GuidanceTrace.NONE.equals(types)) c.fields = " · last fields " + types;
        Object active = fields.apply("IS_TBT_ACTIVE");
        if (active == null) return "indicator absent";

        // Live session extras and custom events can update or end each other's routes.
        // Snapshots must not roll back an event or revive a route that just ended.
        int priority = source.priority;
        if (callback && (source == Source.REMOTE_EXTRAS || source == Source.ALLGO_EXTRAS)) priority++;
        if (Boolean.FALSE.equals(active) || Integer.valueOf(0).equals(active) || Long.valueOf(0).equals(active)) {
            if (source == owner || (callback && owner != null && priority >= owner.priority)) {
                directions = null;
                owner = null;
                endedPriority = callback ? priority : 0;
                log.accept(PREFIX + "display", "inactive · " + source.key);
            }
            return "inactive";
        }
        if (!Boolean.TRUE.equals(active) && !Integer.valueOf(1).equals(active) && !Long.valueOf(1).equals(active))
            return "unsupported indicator";
        if ((endedPriority != 0 && (!callback || priority < endedPriority)) || (owner != null && owner.priority > priority))
            return "active, lower priority or stale";
        Directions candidate = new Directions(fields, locale);
        if (candidate.distance.isEmpty() && candidate.road.isEmpty() && candidate.arrival.isEmpty())
            return "active, no usable fields";
        owner = source;
        directions = candidate;
        endedPriority = missing = 0;
        c.accepted++;
        log.accept(PREFIX + "display", source.key);
        return "accepted";
    }

    private void report(Source source, Counts c, String result) {
        log.accept(PREFIX + source.key, c.reads + " reads · " + c.callbacks + " callbacks · "
                + c.accepted + " accepted · " + result + c.fields);
    }
}
