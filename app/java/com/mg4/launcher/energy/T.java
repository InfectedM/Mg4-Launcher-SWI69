package com.mg4.launcher.energy;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;

import com.mg4.launcher.L;

import java.util.Locale;

/**
 * Texts of the built-in energy screen. On screen they follow the launcher language ({@link L}); the same text can also
 * be produced in English for the launcher log, whatever the screen language (only for the calling thread).
 */
final class T {
    /** Text built with {@link #s} / {@link #f}: it can be evaluated in the screen language and in English. */
    interface Txt {
        String get();
    }

    private static volatile Resources en;
    private static final ThreadLocal<Boolean> english = new ThreadLocal<>();

    private T() {
    }

    static void init(Context c) {
        if (en != null) return;
        Configuration cfg = new Configuration(c.getApplicationContext().getResources().getConfiguration());
        cfg.setLocale(Locale.UK);
        en = c.getApplicationContext().createConfigurationContext(cfg).getResources();
    }

    private static boolean log() {
        return Boolean.TRUE.equals(english.get()) && en != null;
    }

    static Locale locale() {
        return log() ? Locale.UK : L.locale();
    }

    static String s(int id) {
        if (log()) {
            try {
                return en.getString(id);
            } catch (Throwable e) {
                return "";
            }
        }
        return L.s(id);
    }

    static String f(int id, Object... args) {
        return String.format(locale(), s(id), args);
    }

    /** One text in English, for the log. */
    static String en(int id) {
        english.set(Boolean.TRUE);
        try {
            return s(id);
        } finally {
            english.remove();
        }
    }

    /** { text for the screen, text in English for the log } */
    static String[] both(Txt t) {
        String screen = safe(t);
        english.set(Boolean.TRUE);
        try {
            return new String[]{screen, safe(t)};
        } finally {
            english.remove();
        }
    }

    private static String safe(Txt t) {
        try {
            String v = t.get();
            return v == null ? "" : v;
        } catch (Throwable e) {
            return "";
        }
    }
}
