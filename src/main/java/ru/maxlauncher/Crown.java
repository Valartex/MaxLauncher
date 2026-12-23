package ru.maxlauncher;

import android.content.Context;
import android.hardware.*;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;

final class Crown implements SensorEventListener {
    // На Tiger_X12 датчик энкодера передаёт направление во втором элементе.
    static final int TYPE_ENCODER = 0x1003d;
    private final HomeActivity home;
    private final SensorManager manager;
    private Sensor encoder;
    private boolean active, listening;
    private long registeredAt, lastAt;
    private int lastSource;
    private static final int SENSOR = 1, KEY = 2, AXIS = 3;

    Crown(HomeActivity home) {
        this.home = home;
        manager = (SensorManager) home.getSystemService(Context.SENSOR_SERVICE);
    }

    void active(boolean enabled) {
        if (enabled == active) return;
        active = enabled;
        if (!active) {
            if (listening) manager.unregisterListener(this);
            listening = false;
            return;
        }
        if (manager == null) return;
        try {
            encoder = manager.getDefaultSensor(TYPE_ENCODER);
            if (encoder == null) {
                for (Sensor sensor : manager.getSensorList(TYPE_ENCODER)) {
                    if (sensor.getType() == TYPE_ENCODER) { encoder = sensor; break; }
                }
            }
            registeredAt = SystemClock.uptimeMillis();
            listening = encoder != null && manager.registerListener(this, encoder, SensorManager.SENSOR_DELAY_NORMAL);
        } catch (RuntimeException unavailable) {
            listening = false;
        }
    }

    static int sensorDirection(float[] values) {
        if (values == null || values.length < 2 || !Float.isFinite(values[1])) return 0;
        return values[1] > 0 ? -1 : 1;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!listening || event.sensor == null || event.sensor.getType() != TYPE_ENCODER || SystemClock.uptimeMillis()-registeredAt <= 100) return;
        int direction = sensorDirection(event.values);
        if (direction != 0) emit(SENSOR, direction);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    boolean motion(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_SCROLL) return false;
        float value = event.getAxisValue(MotionEvent.AXIS_SCROLL);
        if (value == 0) value = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (value == 0) value = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
        if (value == 0) return false;
        emit(AXIS, value < 0 ? 1 : -1);
        return true;
    }

    boolean key(KeyEvent event) {
        int direction;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                direction = 1;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_PAGE_UP:
                direction = -1;
                break;
            default: return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN)
            emit(KEY, direction);
        return true;
    }

    private void emit(int source, int direction) {
        if (!active) return;
        long now = SystemClock.uptimeMillis();
        // Часть прошивок дублирует один поворот клавишей и событием датчика.
        if (now-lastAt < (source == lastSource ? 30 : 65)) return;
        lastAt = now;
        lastSource = source;
        home.rotate(direction);
    }
}
