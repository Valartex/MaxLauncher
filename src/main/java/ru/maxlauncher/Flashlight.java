package ru.maxlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AttributeSet;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

public final class Flashlight extends View {
    private static final String LEVEL_KEY = "flashlightLevel";
    private static final int MAX_LEVEL = 10;
    private final Window window;
    private final SharedPreferences prefs;
    private float previousBrightness;
    private int level;

    public Flashlight(Context context, AttributeSet attrs) {
        super(context, attrs);
        HomeActivity home = (HomeActivity) context;
        window = home.getWindow();
        prefs = home.catalog.prefs;
    }

    boolean lit() { return getVisibility() == VISIBLE; }

    void turnOn() {
        if (lit()) return;
        previousBrightness = window.getAttributes().screenBrightness;
        level = prefs.getInt(LEVEL_KEY, MAX_LEVEL);
        setVisibility(VISIBLE);
        brightness((float) level / MAX_LEVEL);
    }

    void rotate(int direction) {
        int next = Math.max(1, Math.min(MAX_LEVEL, level - direction));
        if (next == level) return;
        level = next;
        brightness((float) level / MAX_LEVEL);
        prefs.edit().putInt(LEVEL_KEY, level).apply();
    }

    void turnOff() {
        if (!lit()) return;
        setVisibility(GONE);
        brightness(previousBrightness);
    }

    // Яркость меняется только для окна лаунчера, включая возврат к системному значению -1.
    private void brightness(float value) {
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.screenBrightness = value;
        window.setAttributes(attributes);
    }
}
