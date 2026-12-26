package ru.maxlauncher;

import android.bluetooth.*;
import android.content.*;
import android.database.ContentObserver;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.Settings;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

final class QuickShade extends FrameLayout {
    private static final int WIFI=0, BT=1, DATA=2, SOUND=3, LIGHT=4, VOLUME=5, FLASHLIGHT=6, SYSTEM=7, POWER=8;
    private static final int[] TITLES = {R.string.wifi,R.string.bluetooth,R.string.data,R.string.sound,
            R.string.brightness,R.string.volume,R.string.flashlight,R.string.system_settings,R.string.battery};
    private static final String[] PAGES = {Settings.ACTION_WIFI_SETTINGS,Settings.ACTION_BLUETOOTH_SETTINGS,
            Settings.ACTION_DATA_ROAMING_SETTINGS,Settings.ACTION_SOUND_SETTINGS,Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SOUND_SETTINGS,null,null,
            Settings.ACTION_BATTERY_SAVER_SETTINGS};
    private final HomeActivity home;
    private final WifiManager wifi;
    private final BluetoothAdapter bluetooth;
    private final AudioManager audio;
    private final TelephonyManager phone;
    private float unit, downY;
    private boolean closing, sliding;
    private int adjusting=-1;
    private SeekBar seek;
    private TextView value;
    private final Runnable refresh = () -> { if (opened() && adjusting<0) tiles(); };

    QuickShade(Context context) {
        super(context);
        home=(HomeActivity)context;
        wifi=home.getApplicationContext().getSystemService(WifiManager.class);
        BluetoothManager manager=home.getSystemService(BluetoothManager.class);
        bluetooth=manager==null ? null : manager.getAdapter();
        audio=home.getSystemService(AudioManager.class);
        phone=home.getSystemService(TelephonyManager.class);
        setVisibility(GONE);
        setBackgroundColor(0xff06090e);
        setClickable(true);
        float stored=home.catalog.prefs.getFloat("windowLight",-1);
        if (stored>=0) brightness(stored);
    }

    boolean opened() { return getVisibility()==VISIBLE; }

    void pull() {
        animate().cancel();
        unit=Math.min(home.grid.getWidth()/320f,home.grid.getHeight()/385f);
        closing=false;
        tiles();
        setTranslationY(-home.grid.getHeight());
        setVisibility(VISIBLE);
    }

    void expand() {
        animate().translationY(0).setDuration(185).start();
    }

    void dismiss(boolean animated) {
        if (!opened()) return;
        removeCallbacks(refresh);
        animate().cancel();
        closing=true;
        if (animated) {
            animate().translationY(-getHeight()).setDuration(175).withEndAction(() -> dismiss(false)).start();
        } else {
            setVisibility(GONE);
            removeAllViews();
            seek=null;
            value=null;
            adjusting=-1;
        }
    }

    void back() {
        if (adjusting>=0) tiles();
        else dismiss(true);
    }

    void rotate(int direction) {
        if (seek!=null) seek.setProgress(seek.getProgress()-direction*(adjusting==LIGHT ? 5 : 1));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (closing) return true;
        int action=e.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            downY=e.getY();
            sliding=false;
        }
        if (action==MotionEvent.ACTION_MOVE && !sliding && e.getY()<downY-px(22)) {
            MotionEvent cancel=MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            sliding=true;
        }
        if (sliding) {
            float distance=downY-(e.getY()+getTranslationY());
            if (action==MotionEvent.ACTION_MOVE) setTranslationY(Math.min(0,-distance));
            if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                sliding=false;
                if (distance>px(55) && action==MotionEvent.ACTION_UP) dismiss(true);
                else expand();
            }
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    private int px(int size) { return Math.round(unit*size); }

    private void place(View view,int x,int y,int w,int h) {
        LayoutParams params=new LayoutParams(px(w),px(h),Gravity.CENTER);
        params.leftMargin=px(x+w/2-160);
        params.topMargin=px(y+h/2-192);
        addView(view,params);
    }

    private TextView label(String text,int size,int color) {
        TextView label=new TextView(home);
        label.setText(text);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(color);
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(size));
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }

    private void action(int label,int y,Runnable click) {
        TextView view=label(home.getString(label),18,HomeActivity.ACCENT);
        GradientDrawable background=new GradientDrawable();
        background.setColor(0xff1c242d);
        background.setCornerRadius(px(24));
        view.setBackground(background);
        view.setOnClickListener(v -> click.run());
        place(view,35,y,250,54);
    }

    private void tiles() {
        adjusting=-1;
        seek=null;
        value=null;
        removeAllViews();
        TextClock time=new TextClock(home);
        time.setGravity(Gravity.CENTER);
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(18));
        time.setTextColor(Color.WHITE);
        place(time,15,23,104,32);
        place(new ShadeStatus(home),119,23,186,32);
        for (int i=0;i<9;i++) place(new Tile(i),11+i%3*100,58+i/3*101,98,97);
    }

    @SuppressWarnings("deprecation")
    private boolean enabled(int id) {
        try {
            switch (id) {
                case WIFI: return wifi!=null && wifi.isWifiEnabled();
                case BT: return bluetooth!=null && Build.VERSION.SDK_INT<31 && bluetooth.isEnabled();
                case POWER: return home.getSystemService(PowerManager.class).isPowerSaveMode();
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    // На Android 8.1 достаточно BLUETOOTH_ADMIN. На новых версиях открываем системный экран.
    @android.annotation.SuppressLint("MissingPermission")
    @SuppressWarnings("deprecation")
    private void tap(int id) {
        if (id==SYSTEM || id==FLASHLIGHT) {
            dismiss(false);
            if (id==SYSTEM) home.openSettings();
            else home.openFlashlight();
            return;
        }
        if (id==LIGHT || (id==VOLUME && audio!=null)) { adjust(id); return; }
        if (Build.VERSION.SDK_INT<29 && (id==WIFI || id==BT)) {
            try {
                boolean on=!enabled(id);
                boolean ok=id==WIFI ? wifi!=null && wifi.setWifiEnabled(on)
                        : bluetooth!=null && (on ? bluetooth.enable() : bluetooth.disable());
                if (ok) {
                    removeCallbacks(refresh);
                    postDelayed(refresh,1150);
                    postDelayed(refresh,3000);
                    Toast.makeText(home,home.getString(on ? R.string.turn_on : R.string.turn_off,
                            home.getString(TITLES[id])),Toast.LENGTH_SHORT).show();
                    return;
                }
            } catch (RuntimeException ignored) { }
        }
        systemPage(id);
    }

    private void systemPage(int id) {
        Intent intent=new Intent(PAGES[id]);
        ComponentName destination=intent.resolveActivity(home.getPackageManager());
        if (destination==null || destination.equals(home.systemSettings().resolveActivity(home.getPackageManager()))) {
            tap(SYSTEM);
            return;
        }
        for (Catalog.App app : home.catalog.all) {
            if (destination.getPackageName().equals(app.component.getPackageName()) && home.catalog.isHidden(app)) {
                Toast.makeText(home,R.string.settings_hidden,Toast.LENGTH_SHORT).show();
                return;
            }
        }
        dismiss(false);
        home.open(intent);
    }

    private void brightness(float setting) {
        WindowManager.LayoutParams attrs=home.getWindow().getAttributes();
        attrs.screenBrightness=setting;
        home.getWindow().setAttributes(attrs);
    }

    private void adjust(int id) {
        removeCallbacks(refresh);
        adjusting=id;
        removeAllViews();
        boolean light=id==LIGHT;
        place(label(home.getString(light ? R.string.screen_level : R.string.media_level),20,Color.WHITE),10,35,300,48);
        value=label("",39,HomeActivity.ACCENT);
        place(value,15,82,290,60);
        seek=new SeekBar(home);
        seek.setContentDescription(home.getString(TITLES[id]));
        seek.setMax(light ? 100 : audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        float setting=home.getWindow().getAttributes().screenBrightness;
        if (setting<0) setting=Settings.System.getInt(home.getContentResolver(),Settings.System.SCREEN_BRIGHTNESS,128)/255f;
        if (light) seek.setMin(7);
        seek.setProgress(light ? Math.round(setting*100) : audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        updateValue(seek.getProgress());
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean user) {
                if (light) {
                    brightness(progress/100f);
                    home.catalog.prefs.edit().putFloat("windowLight",progress/100f).apply();
                } else {
                    try { audio.setStreamVolume(AudioManager.STREAM_MUSIC,progress,0); }
                    catch (SecurityException ignored) { }
                    progress=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                }
                updateValue(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        place(seek,16,145,288,56);
        if (light) action(R.string.auto_light,210,() -> {
            brightness(-1);
            home.catalog.prefs.edit().remove("windowLight").apply();
            tiles();
        });
        action(light ? R.string.display_settings : R.string.sound_settings, light ? 274 : 215,() -> systemPage(id));
        TextView arrow=label("‹",40,HomeActivity.ACCENT);
        arrow.setOnClickListener(v -> tiles());
        arrow.setContentDescription(home.getString(R.string.back));
        place(arrow,8,25,50,58);
    }

    private void updateValue(int progress) {
        value.setText(home.getString(R.string.level,Math.round(100f*progress/Math.max(1,seek.getMax()))));
    }

    private final class Tile extends View {
        private final int id;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String label;
        private boolean on;
        private ContentObserver dataObserver;

        Tile(int id) {
            super(home);
            this.id=id;
            label=home.getString(TITLES[id]);
            setContentDescription(label);
            if (id==DATA) updateData();
            else on=enabled(id);
            setOnClickListener(v -> tap(id));
            setOnLongClickListener(v -> {
                if (PAGES[id]==null) tap(id);
                else systemPage(id);
                return true;
            });
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (id!=DATA) return;
            ContentObserver observer=new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override public void onChange(boolean selfChange, Uri uri) {
                    if (dataObserver!=this) return;
                    String key=uri==null ? null : uri.getLastPathSegment();
                    if (key==null || key.startsWith("mobile_data") || key.equals("multi_sim_data_call")) {
                        updateData();
                    }
                }
            };
            try {
                home.getContentResolver().registerContentObserver(Settings.Global.CONTENT_URI,true,observer);
                dataObserver=observer;
            } catch (SecurityException ignored) { }
            updateData();
        }

        @Override protected void onDetachedFromWindow() {
            if (dataObserver!=null) {
                home.getContentResolver().unregisterContentObserver(dataObserver);
                dataObserver=null;
            }
            super.onDetachedFromWindow();
        }

        private void updateData() {
            Boolean dataEnabled=null;
            try {
                if (phone!=null && SubscriptionManager.getDefaultDataSubscriptionId()>=0) {
                    dataEnabled=phone.isDataEnabled();
                }
            } catch (SecurityException | UnsupportedOperationException | IllegalStateException ignored) { }
            on=Boolean.TRUE.equals(dataEnabled);
            String dataState=home.getString(dataEnabled==null ? R.string.data_unavailable
                    : on ? R.string.data_on : R.string.data_off);
            setContentDescription(home.getString(R.string.data_description,label,dataState));
            invalidate();
        }

        @Override protected void dispatchSetPressed(boolean pressed) { invalidate(); }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(unit,unit);
            c.translate(49,35);
            p.setColor(isPressed() ? 0xff405969 : on ? HomeActivity.ACCENT : 0xff202934);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(0,0,31,p);
            p.setColor(on && !isPressed() ? 0xff082325 : 0xffebf3ff);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            switch (id) {
                case WIFI:
                    for (int r=9;r<=23;r+=7) c.drawArc(-r,10-r,r,10+r,227,86,false,p);
                    c.drawCircle(0,10,1.5f,p);
                    break;
                case BT:
                    lines(c,-10,-10,9,7,0,15,0,-15,9,-7,-10,10);
                    break;
                case DATA:
                    lines(c,-13,-6,-7,-13,-1,-6);
                    c.drawLine(-7,-13,-7,12,p);
                    lines(c,1,6,7,13,13,6);
                    c.drawLine(7,13,7,-12,p);
                    break;
                case SOUND:
                    lines(c,-12,8,-10,3,-10,-3);
                    c.drawArc(-10,-13,10,7,180,180,false,p);
                    lines(c,10,-3,10,3,12,8,-12,8);
                    c.drawLine(-2,13,2,13,p);
                    break;
                case LIGHT:
                case SYSTEM:
                    c.drawCircle(0,0,id==LIGHT ? 7 : 11,p);
                    if (id==SYSTEM) c.drawCircle(0,0,4,p);
                    for (int i=0;i<8;i++) {
                        c.drawLine(0,12,0,16,p);
                        c.rotate(45);
                    }
                    break;
                case VOLUME:
                    lines(c,-14,-5,-8,-5,0,-12,0,12,-8,5,-14,5,-14,-5);
                    for (int r=8;r<=15;r+=7) c.drawArc(-r,-r,r,r,-46,92,false,p);
                    break;
                case FLASHLIGHT:
                    c.rotate(32);
                    p.setStrokeWidth(2.5f);
                    c.drawRoundRect(-10,-10,10,-5,1,1,p);
                    lines(c,-9,-5,-5,1,-5,15,5,15,5,1,9,-5);
                    c.drawLine(0,4,0,7,p);
                    c.drawLine(0,-15,0,-19,p);
                    c.drawLine(-7,-14,-9,-17,p);
                    c.drawLine(7,-14,9,-17,p);
                    break;
                case POWER:
                    c.drawRoundRect(-14,-9,12,9,3,3,p);
                    c.drawLine(16,-3,16,3,p);
                    lines(c,-2,-5,-6,0,3,0,-1,5);
                    break;
            }
            c.restore();
            p.setColor(0xffe7eef7);
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(14*unit);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(label,getWidth()/2f,86*unit,p);
        }

        private void lines(Canvas c,int... a) {
            for (int i=2;i<a.length;i+=2) c.drawLine(a[i-2],a[i-1],a[i],a[i+1],p);
        }
    }
}
