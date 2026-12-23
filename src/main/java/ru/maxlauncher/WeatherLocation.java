package ru.maxlauncher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

// Поиск выполняется только по запросу настроек или видимого циферблата.
// История перемещений не ведётся. Наружу возвращаем только точку для прогноза.
final class WeatherLocation {
    private static final long MINUTE=60000L;
    private final Context context;
    private final LocationManager manager;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService lookup=Executors.newSingleThreadExecutor();
    private LocationListener listener;
    private int generation;
    private long nextAttempt;
    private boolean requested, running;
    private BiConsumer<Weather.City,Integer> callback;
    private final Runnable timeout=() -> finish(null,R.string.weather_no_location);

    WeatherLocation(Context app) {
        context=app;
        manager=app.getSystemService(LocationManager.class);
    }

    boolean allowed() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED ||
                precise();
    }

    private boolean precise() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }

    private static boolean usable(Location fix,long maxAge) {
        if (fix==null || !Double.isFinite(fix.getLatitude()) || !Double.isFinite(fix.getLongitude())) return false;
        long age=SystemClock.elapsedRealtime()-fix.getElapsedRealtimeNanos()/1000000L;
        return age>=-1000 && age<=maxAge && (!fix.hasAccuracy() || fix.getAccuracy()<=10000);
    }

    boolean pending() { return running; }
    boolean due() { return !running && SystemClock.elapsedRealtime()>=nextAttempt; }

    @SuppressLint("MissingPermission")
    void find(boolean explicit,BiConsumer<Weather.City,Integer> result) {
        cancel();
        // Частое пробуждение экрана не должно каждый раз включать GPS заново.
        nextAttempt=SystemClock.elapsedRealtime()+5*MINUTE;
        requested=explicit;
        running=true;
        callback=result;
        if (!allowed()) {
            finish(null,R.string.weather_no_permission);
            return;
        }
        final int token=generation;
        listener=new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                if (token==generation && listener==this && usable(location,MINUTE)) resolve(location);
            }
            @Override public void onProviderDisabled(String provider) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onStatusChanged(String provider,int status,Bundle extras) {}
        };
        java.util.ArrayList<String> enabled=new java.util.ArrayList<>(2);
        Location best=null;
        for (String provider : new String[]{LocationManager.NETWORK_PROVIDER,LocationManager.GPS_PROVIDER}) {
            if (LocationManager.GPS_PROVIDER.equals(provider) && !precise()) continue;
            try {
                if (manager==null || !manager.isProviderEnabled(provider)) continue;
                enabled.add(provider);
                Location last=manager.getLastKnownLocation(provider);
                if (usable(last,explicit ? 3000L : 5*MINUTE) && (best==null ||
                        last.getElapsedRealtimeNanos()>best.getElapsedRealtimeNanos())) best=last;
            } catch (RuntimeException ignored) {}
        }
        if (best!=null) {
            resolve(best);
            return;
        }
        boolean subscribed=false;
        for (String provider : enabled) {
            try {
                manager.requestLocationUpdates(provider,0L,0f,listener,Looper.getMainLooper());
                subscribed=true;
            } catch (RuntimeException ignored) {}
        }
        if (subscribed) ui.postDelayed(timeout,20000L);
        else finish(null,R.string.weather_location_off);
    }

    private void resolve(Location fix) {
        unsubscribe();
        int token=generation;
        double lat=fix.getLatitude(),lon=fix.getLongitude();
        lookup.execute(() -> {
            Weather.City match;
            try { match=nearest(lat,lon); }
            catch (IOException e) { match=area(lat,lon); }
            Weather.City city=match;
            ui.post(() -> {
                if (generation!=token) return;
                if (allowed()) finish(city,0);
                else finish(null,R.string.weather_no_permission);
            });
        });
    }

    private Weather.City area(double lat,double lon) {
        return new Weather.City(context.getString(R.string.weather_area),
                Math.round(lat*10)/10.0,Math.round(lon*10)/10.0);
    }

    private Weather.City nearest(double lat,double lon) throws IOException {
        // В файле GeoNames координаты хранятся в сотых долях градуса.
        // Записи упорядочены по широте. Радиус поиска ограничен 20 км.
        double scale=Math.cos(Math.toRadians(lat)), best=20*20;
        Weather.City result=null;
        try (DataInputStream in=new DataInputStream(new BufferedInputStream(
                context.getAssets().open("cities.bin"),32768))) {
            int count=in.readInt();
            for (int i=0;i<count;i++) {
                double y=in.readShort()/100.0, x=in.readShort()/100.0;
                int length=in.readUnsignedByte();
                if (y>lat+.19) break;
                double dy=(lat-y)*111.2, dx=Math.abs(lon-x);
                dx=Math.min(dx,360-dx)*scale*111.2;
                double distance=dx*dx+dy*dy;
                if (distance<best) {
                    byte[] name=new byte[length];
                    in.readFully(name);
                    result=new Weather.City(new String(name,java.nio.charset.StandardCharsets.UTF_8),y,x);
                    best=distance;
                } else if (in.skipBytes(length)!=length) throw new EOFException();
            }
        }
        return result==null ? area(lat,lon) : result;
    }

    private void unsubscribe() {
        ui.removeCallbacks(timeout);
        if (listener!=null && manager!=null) {
            try { manager.removeUpdates(listener); } catch (RuntimeException ignored) {}
        }
        listener=null;
    }

    private void finish(Weather.City city,int error) {
        BiConsumer<Weather.City,Integer> done=callback;
        cancel();
        nextAttempt=SystemClock.elapsedRealtime()+(city!=null ? 30 : 5)*MINUTE;
        if (done!=null) done.accept(city,error);
    }

    void hideFace() { if (!requested) cancel(); }

    void cancel() {
        generation++;
        unsubscribe();
        callback=null;
        running=requested=false;
    }

    void close() {
        cancel();
        lookup.shutdownNow();
    }
}
