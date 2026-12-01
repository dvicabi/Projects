package com.feurstagram.extension;

import android.content.Context;
import android.content.SharedPreferences;

/** One install-local guide decision. No account, media or session data is stored. */
final class OnboardingProgress {
    static final int INVALID = -1, UNSEEN = 0, DEFERRED = 1, COMPLETE = 2;
    private static final String PREFS = "cabessa_onboarding_v1";
    private static final String KEY = "decision";
    private static boolean uncertain;

    private OnboardingProgress() {}

    private static SharedPreferences prefs(Context supplied) {
        Context app = supplied == null ? null : supplied.getApplicationContext();
        Context context = app == null ? supplied : app;
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int read(SharedPreferences prefs) {
        int value = prefs.getInt(KEY, UNSEEN);
        return value >= UNSEEN && value <= COMPLETE ? value : INVALID;
    }

    static synchronized int read(Context context) {
        if (uncertain) return INVALID;
        try {
            SharedPreferences prefs = prefs(context);
            return prefs == null ? INVALID : read(prefs);
        } catch (RuntimeException ignored) {
            return INVALID;
        }
    }

    static synchronized boolean restartRequired() { return uncertain; }

    /** A failed commit may already have changed Android's memory map. Restore before retry. */
    static synchronized boolean save(Context context, int decision) {
        if (uncertain || (decision != DEFERRED && decision != COMPLETE)) return false;
        SharedPreferences prefs = null;
        int previous = INVALID;
        boolean attempted = false;
        try {
            prefs = prefs(context);
            if (prefs == null || (previous = read(prefs)) == INVALID) return false;
            // Replaying a completed guide and closing it early must not undo completion.
            if (previous == COMPLETE || previous == decision) return true;
            attempted = true;
            if (prefs.edit().putInt(KEY, decision).commit()) return true;
        } catch (RuntimeException ignored) { /* restore below if memory may have changed */ }
        if (attempted) {
            uncertain = true;
            try {
                if (prefs.edit().putInt(KEY, previous).commit()) uncertain = false;
            } catch (RuntimeException ignored) { /* never trust an ambiguous in-memory decision */ }
        }
        return false;
    }
}
