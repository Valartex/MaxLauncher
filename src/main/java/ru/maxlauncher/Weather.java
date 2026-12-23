package ru.maxlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.io.*;
import java.net.URL;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;

// Сетевые запросы отделены от чтения датчиков и отрисовки. Пока город не выбран,
// автоматических запросов нет. В запрос прогноза входят только координаты города.
final class Weather {
    static final int MISSING = Integer.MIN_VALUE;
    static final class Reading {
        int temperature=MISSING, low=MISSING, high=MISSING, uv=MISSING;
        String sunset="–:–";
    }
    static final class City {
        final String label, point;
        City(String label,double latitude,double longitude) {
            this(label,String.format(Locale.US,"latitude=%.4f&longitude=%.4f",latitude,longitude));
        }
        City(String label,String point) {
            this.label=label;
            this.point=point;
        }
        City(JSONObject item) throws JSONException {
            String name=item.getString("name"), region=item.optString("admin1","");
            label=name+(region.isEmpty() || region.equals(name) ? "" : ", "+region)+
                    " · "+item.optString("country_code","");
            point=String.format(Locale.US,"latitude=%.4f&longitude=%.4f",
                    item.getDouble("latitude"),item.getDouble("longitude"));
        }
    }

    private final SharedPreferences prefs;
    final WeatherLocation location;
    private boolean automatic;
    private int locationError;
    private final ExecutorService queue=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private String point;
    private long downloaded, retry;
    private JSONObject forecast;
    private int generation;
    private boolean busy, closed;
    private static final long HOUR=3600000L;

    Weather(Context context,SharedPreferences prefs,Runnable changed) {
        location=new WeatherLocation(context.getApplicationContext());
        automatic=prefs.getBoolean("weather_auto",false);
        if (prefs.getBoolean("weather_location_missing",false)) locationError=R.string.weather_no_location;
        this.prefs=prefs;
        this.changed=changed;
        point=prefs.getString("weather_point","");
        downloaded=prefs.getLong("weather_time",0);
        try { forecast=new JSONObject(prefs.getString("weather_data","")); }
        catch (JSONException ignored) { downloaded=0; }
    }

    String name() { return prefs.getString("weather_city",""); }
    long timestamp() { return downloaded; }

    boolean automatic() { return automatic; }
    int locationError() {
        return automatic && !location.allowed() ? R.string.weather_no_permission : locationError;
    }

    City manual() {
        String saved=prefs.getString("weather_manual_point","");
        return saved.isEmpty() ? null : new City(prefs.getString("weather_manual_name",""),saved);
    }

    void select(City city) {
        location.cancel();
        automatic=false;
        locationError=0;
        prefs.edit().remove("weather_manual_name").remove("weather_manual_point")
                .remove("weather_location_missing").remove("weather_auto").apply();
        setCity(city);
    }

    void locate(boolean explicit,Consumer<Integer> finished) {
        if (closed) return;
        if (!automatic) {
            if (!explicit || !location.allowed()) {
                if (finished!=null) finished.accept(R.string.weather_no_permission);
                return;
            }
            prefs.edit().putBoolean("weather_auto",true).putString("weather_manual_name",name())
                    .putString("weather_manual_point",point).apply();
            automatic=true;
        }
        location.find(explicit,(city,error) -> {
            if (closed || !automatic) return;
            locationError=error;
            prefs.edit().putBoolean("weather_location_missing",error!=0).apply();
            if (city==null) {
                if (finished!=null) finished.accept(error);
                return;
            }
            if (!city.point.equals(point) || !city.label.equals(name())) setCity(city);
            if (finished==null) update(null);
            else update(ok -> finished.accept(ok ? 0 : R.string.weather_error));
        });
    }

    private void setCity(City city) {
        generation++;
        busy=false;
        point=city==null ? "" : city.point;
        downloaded=retry=0;
        forecast=null;
        prefs.edit().putString("weather_point",point).putString("weather_city",city==null ? "" : city.label)
                .remove("weather_data").remove("weather_time").apply();
        changed.run();
    }

    private static JSONObject request(String url) throws Exception {
        HttpsURLConnection connection=(HttpsURLConnection)new URL(url).openConnection();
        connection.setConnectTimeout(6500);
        connection.setReadTimeout(8500);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent","MaxLauncher/1.3.1 (Android)");
        try {
            if (connection.getResponseCode()!=200) throw new IOException();
            try (InputStream in=connection.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] buffer=new byte[4096];
                int n;
                while ((n=in.read(buffer))!=-1) {
                    if (out.size()+n>131072) throw new IOException();
                    out.write(buffer,0,n);
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        } finally { connection.disconnect(); }
    }

    void search(String query,Consumer<List<City>> result) {
        queue.execute(() -> {
            List<City> cities=new ArrayList<>();
            try {
                JSONArray items=request("https://geocoding-api.open-meteo.com/v1/search?name="+
                        Uri.encode(query)+"&count=8&language=ru&format=json").optJSONArray("results");
                if (items!=null) for (int i=0; i<items.length(); i++) cities.add(new City(items.getJSONObject(i)));
                ui.post(() -> { if (!closed) result.accept(cities); });
            } catch (Exception e) { ui.post(() -> { if (!closed) result.accept(null); }); }
        });
    }

    void update(Consumer<Boolean> result) {
        long now=System.currentTimeMillis();
        if (closed) return;
        if (automatic && result==null) {
            if (location.pending()) return;
            if (location.due()) {
                locate(false,null);
                return;
            }
            if (locationError()!=0) return;
        }
        if (point.isEmpty()) return;
        if (busy) {
            if (result!=null) result.accept(false);
            return;
        }
        if (result==null && ((downloaded<=now && now-downloaded<HOUR) ||
                (now<retry && retry-now<=600000))) return;
        busy=true;
        String city=point;
        int token=generation;
        queue.execute(() -> {
            JSONObject received=null;
            try {
                JSONObject json=request("https://api.open-meteo.com/v1/forecast?"+city+
                        "&hourly=temperature_2m,uv_index&daily=sunset,temperature_2m_min,temperature_2m_max"+
                        "&timezone=auto&forecast_days=2");
                if (parse(json,System.currentTimeMillis()).temperature!=MISSING) received=json;
            } catch (Exception ignored) {}
            JSONObject data=received;
            ui.post(() -> {
                if (closed || token!=generation) return;
                busy=false;
                retry=System.currentTimeMillis()+600000L;
                if (data!=null) {
                    forecast=data;
                    downloaded=System.currentTimeMillis();
                    prefs.edit().putString("weather_data",data.toString()).putLong("weather_time",downloaded).apply();
                    changed.run();
                }
                if (result!=null) result.accept(data!=null);
            });
        });
    }

    private static int number(JSONObject object,String key,int index) {
        JSONArray values=object.optJSONArray(key);
        double value=values==null ? Double.NaN : values.optDouble(index,Double.NaN);
        return Double.isFinite(value) ? (int)Math.round(value) : MISSING;
    }

    static Reading parse(JSONObject data,long now) throws JSONException {
        Reading r=new Reading();
        ZoneId zone;
        try { zone=ZoneId.of(data.getString("timezone")); }
        catch (DateTimeException ex) { zone=ZoneOffset.ofTotalSeconds(data.getInt("utc_offset_seconds")); }
        ZonedDateTime local=Instant.ofEpochMilli(now).atZone(zone);
        String date=local.toLocalDate().toString();
        String hour=local.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH':00'",Locale.US));
        JSONObject hourly=data.getJSONObject("hourly"), daily=data.getJSONObject("daily");
        JSONArray times=hourly.getJSONArray("time");
        for (int i=0; i<times.length(); i++) if (hour.equals(times.optString(i))) {
            r.temperature=number(hourly,"temperature_2m",i);
            r.uv=number(hourly,"uv_index",i);
            break;
        }
        JSONArray dates=daily.getJSONArray("time");
        for (int i=0; i<dates.length(); i++) if (date.equals(dates.optString(i))) {
            r.low=number(daily,"temperature_2m_min",i);
            r.high=number(daily,"temperature_2m_max",i);
            JSONArray sunsets=daily.optJSONArray("sunset");
            String value=sunsets==null ? "" : sunsets.optString(i);
            if (value.startsWith(date+"T") && value.length()>=16) r.sunset=value.substring(11,16);
            break;
        }
        return r;
    }

    Reading current() {
        long now=System.currentTimeMillis();
        if (forecast!=null && !point.isEmpty() && now>=downloaded && now-downloaded<12*HOUR) {
            try { return parse(forecast,now); } catch (Exception ignored) {}
        }
        return new Reading();
    }

    void close() {
        closed=true;
        location.close();
        queue.shutdownNow();
        ui.removeCallbacksAndMessages(null);
    }
}
