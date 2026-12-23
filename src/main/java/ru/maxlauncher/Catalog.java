package ru.maxlauncher;

import android.content.*;
import android.content.pm.*;
import android.content.res.Resources;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.util.LruCache;

import org.json.JSONArray;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Catalog {
    private static final String BACK_APP = "backApp";

    static final class App {
        final ComponentName component;
        final String id, label;
        final boolean system;
        final int resource;

        App(ResolveInfo info, PackageManager pm) {
            ActivityInfo activity = info.activityInfo;
            component = new ComponentName(activity.packageName, activity.name);
            id = component.flattenToString();
            label = info.loadLabel(pm).toString().trim();
            system = (activity.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            resource = info.getIconResource();
        }
    }

    final List<App> all = new ArrayList<>();
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final SharedPreferences prefs;
    private final Context context;
    private final Set<String> hidden;
    private final LruCache<String, Bitmap> icons;
    String phone, sms;
    private int generation;

    Catalog(Context context, Catalog previous) {
        this.context = context;
        prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        hidden = new HashSet<>(prefs.getStringSet("hidden", Collections.emptySet()));
        if (previous == null) {
            icons = new LruCache<>(32);
        } else {
            // При переходе в режим домашнего экрана не читаем повторно ресурсы чужих APK.
            icons = previous.icons;
            all.addAll(previous.all);
            phone = previous.phone;
            sms = previous.sms;
        }
    }

    void load(HomeActivity activity) {
        int current = ++generation;
        icons.evictAll();
        worker.execute(() -> {
            PackageManager pm = context.getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Map<String, App> found = new LinkedHashMap<>();
            for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
                if (!info.activityInfo.exported ||
                        context.getPackageName().equals(info.activityInfo.packageName)) continue;
                App app = new App(info, pm);
                found.put(app.id, app);
            }
            String dialer = null, messages = null;
            try {
                TelecomManager telecom = context.getSystemService(TelecomManager.class);
                if (telecom != null) dialer = telecom.getDefaultDialerPackage();
                messages = Telephony.Sms.getDefaultSmsPackage(context);
            } catch (RuntimeException ignored) { }
            final String callPackage = resolve(pm, dialer, new Intent(Intent.ACTION_DIAL));
            final String smsPackage = resolve(pm, messages,
                    new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")));
            List<App> sorted = new ArrayList<>(found.values());
            Collator collator = Collator.getInstance();
            sorted.sort((a, b) -> collator.compare(a.label, b.label));
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || current != generation) return;
                phone = callPackage;
                sms = smsPackage;
                all.clear();
                try {
                    JSONArray order = new JSONArray(prefs.getString("order", "[]"));
                    for (int i = 0; i < order.length(); ++i) {
                        App app = found.remove(order.optString(i));
                        if (app != null) all.add(app);
                    }
                } catch (org.json.JSONException ignored) { }
                // Телефон и сообщения сразу видны, пока пользователь не задал свой порядок.
                if (all.isEmpty()) {
                    for (String pkg : new String[]{phone, sms})
                        for (App app : sorted)
                            if (app.component.getPackageName().equals(pkg) && found.remove(app.id) != null)
                                all.add(app);
                }
                for (App app : sorted) if (found.containsKey(app.id)) all.add(app);
                if (prefs.contains(BACK_APP) && backApp() == null) setBackApp(null);
                activity.catalogChanged();
            });
        });
    }

    private static String resolve(PackageManager pm, String pkg, Intent intent) {
        if (pkg != null) return pkg;
        ComponentName component = intent.resolveActivity(pm);
        return component == null ? null : component.getPackageName();
    }

    List<App> visible() {
        List<App> apps = new ArrayList<>();
        for (App app : all) if (!isHidden(app)) apps.add(app);
        return apps;
    }

    boolean isHidden(App app) { return hidden.contains(app.id); }

    App backApp() {
        String id = prefs.getString(BACK_APP, null);
        if (id == null || hidden.contains(id)) return null;
        for (App app : all) if (app.id.equals(id)) return app;
        return null;
    }

    void setBackApp(App app) {
        prefs.edit().putString(BACK_APP, app == null ? null : app.id).apply();
    }

    void toggle(App app) {
        if (!hidden.remove(app.id)) hidden.add(app.id);
        SharedPreferences.Editor editor = prefs.edit().putStringSet("hidden", new HashSet<>(hidden));
        if (hidden.contains(app.id) && app.id.equals(prefs.getString(BACK_APP, null))) editor.remove(BACK_APP);
        editor.apply();
    }

    void move(App app, int to) {
        if (to < 0 || to >= all.size() || !all.remove(app)) return;
        all.add(to, app);
        JSONArray order = new JSONArray();
        for (App entry : all) order.put(entry.id);
        prefs.edit().putString("order", order.toString()).apply();
    }

    Bitmap cached(App app) { return icons.get(app.id); }

    private Drawable artwork(App app) {
        PackageManager pm = context.getPackageManager();
        try {
            Resources resources = pm.getResourcesForApplication(app.component.getPackageName());
            if (app.resource != 0)
                return resources.getDrawableForDensity(app.resource, 320, null);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
        try {
            return pm.getActivityIcon(app.component);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return pm.getDefaultActivityIcon();
        }
    }

    Bitmap icon(App app) {
        Bitmap cached = icons.get(app.id);
        if (cached != null) return cached;
        Drawable drawable = artwork(app);
        int size = 96;
        Bitmap image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(0xff202631);
        try {
            if (drawable instanceof AdaptiveIconDrawable) {
                AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) drawable;
                draw(canvas, adaptive.getBackground(), -24);
                draw(canvas, adaptive.getForeground(), -24);
            } else {
                draw(canvas, drawable, 6);
            }
        } catch (RuntimeException e) {
            draw(canvas, context.getPackageManager().getDefaultActivityIcon(), 6);
        }
        Path outside = new Path();
        outside.addCircle(48, 48, 48, Path.Direction.CW);
        outside.setFillType(Path.FillType.INVERSE_WINDING);
        Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        canvas.drawPath(outside, mask);
        icons.put(app.id, image);
        return image;
    }

    private static void draw(Canvas canvas, Drawable drawable, int inset) {
        if (drawable == null) return;
        drawable.setBounds(inset, inset, 96 - inset, 96 - inset);
        drawable.draw(canvas);
    }
}
