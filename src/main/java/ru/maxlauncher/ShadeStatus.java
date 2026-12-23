package ru.maxlauncher;

import android.content.*;
import android.graphics.*;
import android.os.BatteryManager;
import android.os.Build;
import android.telephony.*;
import android.view.View;

// Строка существует только на главной странице открытой шторки.
@SuppressWarnings("deprecation")
final class ShadeStatus extends View {
    private static final int BACKGROUND = 0xff06090e;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private final TelephonyManager phone;
    private int level = -1, bars, service = -1, radio = TelephonyManager.NETWORK_TYPE_UNKNOWN;
    private boolean charging, receivingBattery, listening;
    private String percent = "—", network = "—";

    ShadeStatus(Context context) {
        super(context);
        phone = context.getSystemService(TelephonyManager.class);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setStrokeJoin(Paint.Join.ROUND);
        bolt.moveTo(15,-10);
        bolt.lineTo(6,1);
        bolt.lineTo(12,1);
        bolt.lineTo(10,10);
        bolt.lineTo(20,-2);
        bolt.lineTo(14,-2);
        bolt.close();
    }

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            updateBattery(intent);
        }
    };

    private void updateBattery(Intent intent) {
        level = WatchData.batteryLevel(getContext(),intent);
        charging = intent != null && intent.getIntExtra(BatteryManager.EXTRA_STATUS,
                BatteryManager.BATTERY_STATUS_UNKNOWN) == BatteryManager.BATTERY_STATUS_CHARGING;
        percent = level < 0 ? "—" : getResources().getString(R.string.level,level);
        refresh();
    }

    private final PhoneStateListener mobile = new PhoneStateListener() {
        @Override public void onSignalStrengthsChanged(SignalStrength strength) {
            bars = strength == null ? 0 : Math.max(0, Math.min(4,strength.getLevel()));
            refresh();
        }

        @Override public void onServiceStateChanged(ServiceState state) {
            service = state == null ? -1 : state.getState();
            radio = currentRadio(radio);
            refresh();
        }

        @Override public void onDataConnectionStateChanged(int state, int type) {
            radio = type == TelephonyManager.NETWORK_TYPE_UNKNOWN ? currentRadio(type) : type;
            refresh();
        }
    };

    // В Android 8.1 тип сети доступен и при подключении к Wi-Fi. На новых
    // версиях используем только данные обратного вызова без запроса прав.
    @android.annotation.SuppressLint("MissingPermission")
    private int currentRadio(int fallback) {
        if (phone != null && Build.VERSION.SDK_INT < 29) {
            try {
                int type = phone.getNetworkType();
                if (type != TelephonyManager.NETWORK_TYPE_UNKNOWN) return type;
            } catch (RuntimeException ignored) { }
        }
        return fallback;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Intent initial = null;
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            initial = getContext().registerReceiver(battery,filter);
            receivingBattery = true;
        } catch (RuntimeException ignored) { }
        updateBattery(initial);
        if (phone == null) return;
        try {
            phone.listen(mobile,PhoneStateListener.LISTEN_SERVICE_STATE
                    | PhoneStateListener.LISTEN_SIGNAL_STRENGTHS
                    | PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);
            listening = true;
        } catch (RuntimeException unavailable) {
            radio = currentRadio(TelephonyManager.NETWORK_TYPE_UNKNOWN);
            refresh();
        }
    }

    @Override protected void onDetachedFromWindow() {
        if (receivingBattery) getContext().unregisterReceiver(battery);
        if (listening) {
            try { phone.listen(mobile,PhoneStateListener.LISTEN_NONE); }
            catch (RuntimeException ignored) { }
        }
        super.onDetachedFromWindow();
    }

    static String generation(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT:
            case TelephonyManager.NETWORK_TYPE_IDEN:
            case TelephonyManager.NETWORK_TYPE_GSM:
                return "2G";
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_EHRPD:
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA:
                return "3G";
            case TelephonyManager.NETWORK_TYPE_LTE:
            case 19: // LTE с агрегацией частот
                return "4G";
            case TelephonyManager.NETWORK_TYPE_NR:
                return "5G";
            default:
                return "—";
        }
    }

    private int unavailable() {
        if (service == ServiceState.STATE_POWER_OFF) return R.string.radio_off;
        try {
            if (phone == null || phone.getSimState() == TelephonyManager.SIM_STATE_ABSENT)
                return R.string.no_sim;
        } catch (RuntimeException ignored) { }
        if (service == ServiceState.STATE_OUT_OF_SERVICE ||
                service == ServiceState.STATE_EMERGENCY_ONLY) return R.string.no_service;
        return 0;
    }

    private boolean hasService;

    private void refresh() {
        int reason = unavailable();
        hasService = reason == 0;
        network = hasService ? generation(radio) : getResources().getString(reason);
        String signal = hasService ? getResources().getString(R.string.signal,network,bars) : network;
        setContentDescription(signal + ", " + getResources().getString(
                charging ? R.string.charging : R.string.charge,percent));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.scale(getWidth()/186f,getHeight()/32f);
        canvas.translate(0,16);
        paint.setStyle(Paint.Style.FILL);
        if (hasService) {
            for (int i=0; i<4; i++) {
                paint.setColor(i<bars ? Color.WHITE : 0xff485460);
                float left = 10 + 6*i;
                canvas.drawRoundRect(left,3-4*i,left+4,8,1,1,paint);
            }
        }
        paint.setColor(hasService ? Color.WHITE : 0xffb7c1ce);
        paint.setTextSize(hasService ? 18 : 15);
        canvas.drawText(network,hasService ? 39 : (82-paint.measureText(network))/2,
                -(paint.ascent()+paint.descent())/2,paint);

        paint.setTextSize(19);
        canvas.translate((272-paint.measureText(percent)-35)/2,0);
        paint.setColor(HomeActivity.ACCENT);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        canvas.drawRoundRect(1,-7,24,7,3,3,paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(26,-3,28,3,1,1,paint);
        if (level>0) canvas.drawRoundRect(3,-5,3+Math.max(1,19*level/100f),5,1,1,paint);
        canvas.drawText(percent,35,-(paint.ascent()+paint.descent())/2,paint);
        if (charging) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(BACKGROUND);
            canvas.drawPath(bolt,paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffffda59);
            canvas.drawPath(bolt,paint);
        }
        canvas.restore();
    }
}
