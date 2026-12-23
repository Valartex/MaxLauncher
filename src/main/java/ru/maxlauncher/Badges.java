package ru.maxlauncher;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.CallLog.Calls;
import android.provider.Telephony.Sms;
import java.util.ArrayList;

final class Badges {
    private static final String CALLS = Manifest.permission.READ_CALL_LOG;
    private static final String MESSAGES = Manifest.permission.READ_SMS;
    private final HomeActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::read;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean self) {
            handler.removeCallbacks(refresh);
            handler.postDelayed(refresh, 250);
        }
    };
    private int generation;
    private boolean active;

    Badges(HomeActivity activity) { this.activity = activity; }

    void requestAccessOnce() {
        SharedPreferences prefs = activity.catalog.prefs;
        if (prefs.getBoolean("badgeAccessAsked", false)) return;
        ArrayList<String> missing = new ArrayList<>(2);
        if (!granted(CALLS)) missing.add(CALLS);
        if (!granted(MESSAGES)) missing.add(MESSAGES);
        prefs.edit().putBoolean("badgeAccessAsked", true).apply();
        if (!missing.isEmpty()) activity.requestPermissions(missing.toArray(new String[0]), 1);
    }

    private boolean granted(String permission) {
        return activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    void start() {
        stop();
        boolean calls = granted(CALLS), sms = granted(MESSAGES);
        if (!calls && !sms) {
            activity.grid.setCounts(0, 0);
            return;
        }
        active = true;
        if (calls) observe(Calls.CONTENT_URI);
        if (sms) observe(Sms.CONTENT_URI);
        read();
    }

    void stop() {
        if (active) activity.getContentResolver().unregisterContentObserver(observer);
        active = false;
        generation++;
        handler.removeCallbacks(refresh);
    }

    private void observe(Uri uri) {
        try {
            activity.getContentResolver().registerContentObserver(uri, true, observer);
        } catch (RuntimeException ignored) { }
    }

    private void read() {
        if (!active) return;
        int current = ++generation;
        activity.catalog.worker.execute(() -> {
            int calls = granted(CALLS) ? count(Calls.CONTENT_URI,
                    Calls.TYPE + "=" + Calls.MISSED_TYPE + " AND (" + Calls.IS_READ +
                    "=0 OR (" + Calls.IS_READ + " IS NULL AND " + Calls.NEW + "=1))") : 0;
            int sms = granted(MESSAGES) ? count(Sms.Inbox.CONTENT_URI, Sms.READ + "=0") : 0;
            handler.post(() -> {
                if (current == generation) activity.grid.setCounts(calls, sms);
            });
        });
    }

    private int count(Uri uri, String where) {
        try (Cursor cursor = activity.getContentResolver().query(uri,
                new String[]{"_id"}, where, null, null)) {
            return cursor == null ? 0 : cursor.getCount();
        } catch (RuntimeException unavailable) {
            return 0;
        }
    }
}
