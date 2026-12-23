package ru.maxlauncher;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.ContentObserver;
import android.provider.Settings;
import android.hardware.*;
import android.net.Uri;
import android.os.*;
import java.time.LocalDate;
import android.app.AlarmManager;
import java.util.*;
import java.util.concurrent.*;

final class WatchData implements SensorEventListener {
    private final HomeActivity home;
    private final WatchView view;
    private final SensorManager sensors;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final float[] rotation = new float[9], angles = new float[3];
    private final float[] gravity = new float[3], magnetic = new float[3];
    private boolean haveGravity, haveMagnetic;
    private int generation;
    private static final String STEPS = "last_step_value", HEART = "last_heart_value";
    private boolean measuring, readingPulse, watching, sensorPulse, listening;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) {
            if (!watching) return;
            handler.removeCallbacks(poll);
            handler.postDelayed(poll,100);
        }
    };
    int pulse = -1, steps = -1, battery = -1;
    float bearing = Float.NaN;
    int tilt = Weather.MISSING, lowPulse = -1, highPulse = -1, goal = 10000, revision;
    long nextAlarm;
    int[] week;
    Weather.Reading weather=new Weather.Reading();
    private boolean weekly, forecast, alarm, incline;
    private LocalDate pulseDay;

    void updateWeather() {
        weather=home.weather.current();
        revision++;
        view.invalidate();
    }

    private void setPulse(int value) {
        LocalDate today=LocalDate.now();
        if (!today.equals(pulseDay)) {
            lowPulse=highPulse=-1;
            pulseDay=today;
        }
        pulse=value;
        if (value>0) {
            if (lowPulse<0 || value<lowPulse) lowPulse=value;
            if (value>highPulse) highPulse=value;
        }
        revision++;
    }

    void forgetPulse() {
        pulse=lowPulse=highPulse=-1;
        revision++;
    }

    WatchData(HomeActivity home, WatchView view) {
        this.home = home;
        this.view = view;
        sensors = home.getSystemService(SensorManager.class);
    }

    boolean hasPulseSensor() {
        try { return global(HEART)>=0 || home.getPackageManager().hasSystemFeature(PackageManager.FEATURE_SENSOR_HEART_RATE)
                || sensors != null && sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE) != null; }
        catch (RuntimeException e) { return false; }
    }

    boolean pulseEnabled() {
        return home.catalog.prefs.getBoolean("pulse", false) &&
                (global(HEART)>=0 || sensorAllowed());
    }

    private boolean sensorAllowed() {
        return home.checkSelfPermission(android.Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED;
    }

    private int global(String name) {
        try { return Settings.Global.getInt(home.getContentResolver(),name,-1); }
        catch (RuntimeException ignored) { return -1; }
    }

    private void observe(String name) {
        try {
            home.getContentResolver().registerContentObserver(Settings.Global.getUriFor(name),false,observer);
            watching=true;
        } catch (RuntimeException ignored) {}
    }

    void stop() {
        home.weather.location.hideFace();
        generation++;
        if (watching) home.getContentResolver().unregisterContentObserver(observer);
        watching = readingPulse = measuring = listening = sensorPulse = false;
        haveGravity = haveMagnetic = false;
        handler.removeCallbacksAndMessages(null);
        if (sensors != null) sensors.unregisterListener(this);
        battery = pulse = steps = -1;
        bearing = Float.NaN;
        tilt=Weather.MISSING;
        nextAlarm=0;
        week=null;
        weekly=forecast=alarm=incline=false;
        revision++;
    }

    void release() {
        stop();
        reader.shutdownNow();
    }

    private boolean listen(int type, int interval) {
        try {
            Sensor sensor = sensors.getDefaultSensor(type);
            return sensor != null && sensors.registerListener(this, sensor, interval);
        } catch (RuntimeException e) { return false; }
    }

    void start(WatchFace face) {
        stop();
        goal=Math.max(1,home.catalog.prefs.getInt("step_goal",10000));
        weekly=face.id==2540;
        alarm=face.id==2495 || face.id==2500 || face.id==2501;
        incline=face.id==2505 || face.id==2506;
        forecast=alarm || incline;
        if (face.compass) {
            if (!listen(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR, SensorManager.SENSOR_DELAY_UI) &&
                    !listen(Sensor.TYPE_ROTATION_VECTOR, SensorManager.SENSOR_DELAY_UI) &&
                    !listen(Sensor.TYPE_ORIENTATION, SensorManager.SENSOR_DELAY_UI)) {
                boolean field=listen(Sensor.TYPE_MAGNETIC_FIELD, SensorManager.SENSOR_DELAY_UI);
                if ((field || incline) && !listen(Sensor.TYPE_ACCELEROMETER, SensorManager.SENSOR_DELAY_UI))
                    sensors.unregisterListener(this);
            }
        }
        measuring = face.steps;
        readingPulse = face.heart && pulseEnabled();
        if (measuring) observe(STEPS);
        if (readingPulse) observe(HEART);
        if (measuring || readingPulse || face.battery) poll.run();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            int token = generation;
            if (forecast) {
                updateWeather();
                home.weather.update(null);
            }
            boolean countSteps = measuring, readPulse = readingPulse, readWeek=weekly && week==null, readAlarm=alarm;
            reader.execute(() -> {
                int value = readBatteryStatus();
                LocalDate today=LocalDate.now();
                int count = countSteps ? readSteps(today) : -1;
                int[] history=readWeek ? readWeek(today) : null;
                long alarmTime=readAlarm ? readAlarm() : 0;
                int bpm = readPulse ? global(HEART) : -1;
                handler.post(() -> {
                    if (generation != token) return;
                    if (readPulse) {
                        sensorPulse = bpm<0 && sensorAllowed();
                        if (!sensorPulse) setPulse(bpm>0 && bpm<=999 ? bpm : -1);
                        if (sensorPulse && !listening) listening=listen(Sensor.TYPE_HEART_RATE,1000000);
                        else if (!sensorPulse && listening) {
                            sensors.unregisterListener(WatchData.this, sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE));
                            listening=false;
                        }
                    }
                    nextAlarm=alarmTime;
                    if (history!=null) week=history;
                    if (week!=null) week[today.getDayOfWeek().getValue()%7]=count;
                    revision++;
                    steps = count;
                    battery = value;
                    view.invalidate();
                    handler.removeCallbacks(this);
                    handler.postDelayed(this, 30000);
                });
            });
        }
    };

    private int readBatteryStatus() {
        try {
            return batteryLevel(home,home.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        } catch (RuntimeException ignored) { return -1; }
    }

    static int batteryLevel(Context home, Intent status) {
        try {
            if (status!=null) {
                int level=status.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);
                int scale=status.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
                if (scale>0 && level>=0 && level<=scale) return Math.round(100f*level/scale);
            }
            int level=home.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return level>=0 && level<=100 ? level : -1;
        } catch (RuntimeException ignored) { return -1; }
    }

    private long readAlarm() {
        try {
            AlarmManager.AlarmClockInfo info=home.getSystemService(AlarmManager.class).getNextAlarmClock();
            return info==null ? 0 : info.getTriggerTime();
        } catch (RuntimeException ignored) { return 0; }
    }

    // Семь ячеек переиспользуются по дню недели. Дата в старших битах
    // исключает перенос старых показаний на новую неделю.
    private int readSteps(LocalDate date) {
        int value=global(STEPS);
        if (value<0) value=stepsOn(date);
        if (value>=0) {
            String key="day_steps_"+date.getDayOfWeek().getValue();
            long saved=(date.toEpochDay()<<32) | value;
            if (home.catalog.prefs.getLong(key,-1)!=saved)
                home.catalog.prefs.edit().putLong(key,saved).apply();
        }
        return value;
    }

    private int[] readWeek(LocalDate today) {
        int[] result=new int[7];
        Arrays.fill(result,-1);
        int current=today.getDayOfWeek().getValue()%7;
        for (int day=0; day<current; day++) {
            LocalDate date=today.minusDays(current-day);
            int value=stepsOn(date);
            long saved=home.catalog.prefs.getLong("day_steps_"+date.getDayOfWeek().getValue(),-1);
            if (value<0 && (saved>>32)==date.toEpochDay()) value=(int)saved;
            result[day]=value;
        }
        return result;
    }

    // Штатный провайдер ожидает дату первым элементом selectionArgs.
    private int stepsOn(LocalDate date) {
        Uri uri = Uri.parse("content://com.dw.launcher.data.provider.StepDataContentProvider/step_data");
        String today = date.toString();
        try (Cursor cursor = home.getContentResolver().query(uri, new String[]{"step"},
                "date = ?", new String[]{today}, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex("step");
                if (column >= 0 && !cursor.isNull(column)) return cursor.getInt(column);
            }
        } catch (RuntimeException ignored) {}
        return -1;
    }

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor.getType() == Sensor.TYPE_HEART_RATE) {
            if (!sensorPulse) return;
            setPulse(e.accuracy>0 && e.values[0]>0 && e.values[0]<1000 ? Math.round(e.values[0]) : -1);
        } else {
            float degrees;
            if (e.sensor.getType() == Sensor.TYPE_ORIENTATION) {
                degrees=e.values[0];
                if (incline) updateTilt(e.values[2]);
            }
            else {
                int type=e.sensor.getType();
                if (type==Sensor.TYPE_MAGNETIC_FIELD || type==Sensor.TYPE_ACCELEROMETER) {
                    boolean field=type==Sensor.TYPE_MAGNETIC_FIELD;
                    System.arraycopy(e.values,0,field ? magnetic : gravity,0,3);
                    if (field) haveMagnetic=true;
                    else haveGravity=true;
                    if (incline && !field) updateTilt((float)Math.toDegrees(Math.atan2(-gravity[0],gravity[2])));
                    if (!haveMagnetic || !haveGravity ||
                            !SensorManager.getRotationMatrix(rotation,null,gravity,magnetic)) return;
                } else SensorManager.getRotationMatrixFromVector(rotation, e.values);
                SensorManager.getOrientation(rotation, angles);
                degrees = (float) Math.toDegrees(angles[0]);
                if (incline && type!=Sensor.TYPE_ACCELEROMETER && type!=Sensor.TYPE_MAGNETIC_FIELD)
                    updateTilt((float)Math.toDegrees(angles[2]));
            }
            float next=(degrees+360)%360;
            if (!Float.isNaN(bearing) && (int)bearing==(int)next) return;
            bearing = next;
        }
        view.invalidate();
    }

    private void updateTilt(float degrees) {
        int value=Math.round(degrees);
        if (value==tilt || !Float.isFinite(degrees)) return;
        tilt=value;
        view.invalidate();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
