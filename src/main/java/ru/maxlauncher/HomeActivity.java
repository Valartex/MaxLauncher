package ru.maxlauncher;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.*;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.function.Consumer;

public final class HomeActivity extends Activity {
    private static WeakReference<HomeActivity> current = new WeakReference<>(null);
    static final int ACCENT = 0xff67ead1;
    private static final int WHITE = 0xfff4f7fb, MUTED = 0xffadb9c9, RED = 0xffff7386;
    private static final int BACKGROUND = 0xff191e26;
    Catalog catalog;
    AppGrid grid;
    private WatchView watch;
    private Crown crown;
    private TextView goalValue;
    private boolean replaceGoal;
    private static final int GOAL_STEP = 1000, MAX_GOAL = 999999;
    private QuickShade shade;
    private Flashlight flashlight;
    private final Runnable releaseScreen = () -> getWindow().getDecorView().setKeepScreenOn(false);
    private boolean transitioning, enteringMenu, trackingShade, pullingShade;
    private float shadeX,shadeY;
    Weather weather;
    private static final int LOCATION_REQUEST=3, APP_INFO_REQUEST=4;
    private static final int GRID_PHOTO_REQUEST = 5;
    private static final String GRID_BACKGROUND = "grid_background";
    private static final int PHOTO_BACKGROUND = -1;
    private static final int[] GRID_COLORS = {Color.BLACK, 0xff30343d, 0xff192f60, 0xff173e34};
    private static final int[] GRID_COLOR_NAMES = {R.string.background_black, R.string.background_graphite,
            R.string.background_blue, R.string.background_green};
    private GridPhoto gridPhoto;
    private Bitmap backgroundPhoto;
    private LinearLayout backgroundOptions;
    private boolean pickingBackground, importingBackground;
    private boolean askingLocation, resumeLocation;
    private FrameLayout panel;
    private Badges badges;
    private PinStore pin;
    private ScrollView scroll;
    private Runnable previous;
    private boolean unlocked, entering, busy;
    private boolean viewingAppInfo, listingApps;
    private String editingId;
    private String digits = "", pending;
    private int session, listPosition;
    private TextView title, dots;
    private float unit;
    private boolean dirty = true, loading;
    private final BroadcastReceiver changes = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                stopCrownHold();
                flashlight.turnOff();
                weather.location.cancel();
                resumeLocation=false;
                closePanel();
                watch.active(false);
                crown.active(false);
                shade.dismiss(false);
                showClock(false);
                badges.stop();
                return;
            }
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                if (hasWindowFocus()) {
                    crown.active(true);
                    watch.active(!flashlight.lit());
                    badges.start();
                }
                return;
            }
            if (Intent.ACTION_TIME_CHANGED.equals(intent.getAction()) ||
                    Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction()) ||
                    Intent.ACTION_DATE_CHANGED.equals(intent.getAction())) {
                watch.timeChanged();
                return;
            }
            dirty = true;
            if (hasWindowFocus()) refresh();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Android может открыть HOME и LAUNCHER в разных задачах даже при singleTask.
        HomeActivity old = current.get();
        Catalog previousCatalog = null;
        if (old != null && !old.isFinishing() && !old.isDestroyed()) {
            if (!old.dirty && !old.loading && !old.catalog.all.isEmpty()) previousCatalog = old.catalog;
            old.finish();
        }
        current = new WeakReference<>(this);
        catalog = new Catalog(getApplicationContext(), previousCatalog);
        badges = new Badges(this);
        pin = new PinStore(catalog.prefs);
        setContentView(R.layout.home);
        // Без фокуса Android после касания тратит первый шаг колёсика на выбор элемента.
        View content = findViewById(android.R.id.content);
        content.setFocusableInTouchMode(true);
        content.requestFocus();
        panel = findViewById(R.id.panel);
        flashlight = findViewById(R.id.flashlight);
        grid = findViewById(R.id.apps);
        gridPhoto = new GridPhoto(this);
        applyGridBackground();
        catalog.worker.execute(() -> {
            Bitmap saved = gridPhoto.read();
            if (saved != null) runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                backgroundPhoto = saved;
                applyGridBackground();
                refreshBackgroundOptions();
            });
        });
        watch = findViewById(R.id.watch);
        weather = new Weather(this,catalog.prefs,watch::weatherChanged);
        watch.init(this);
        crown = new Crown(this);
        shade = new QuickShade(this);
        addContentView(shade,new ViewGroup.LayoutParams(-1,-1));
        showClock(false);
        if (previousCatalog != null) {
            dirty = false;
            redraw(true);
        }
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        IntentFilter screen = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        screen.addAction(Intent.ACTION_TIME_CHANGED);
        screen.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        screen.addAction(Intent.ACTION_DATE_CHANGED);
        screen.addAction("android.telecom.action.DEFAULT_DIALER_CHANGED");
        screen.addAction("android.provider.action.DEFAULT_SMS_PACKAGE_CHANGED");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(changes, packages, RECEIVER_NOT_EXPORTED);
            registerReceiver(changes, screen, RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(changes, packages);
            registerReceiver(changes, screen);
        }
    }

    private void refresh() {
        if (dirty) {
            dirty = false;
            loading = true;
            catalog.load(this);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumeCityLookup();
        crown.active(getSystemService(PowerManager.class).isInteractive() && hasWindowFocus());
        watch.active(!flashlight.lit() && getSystemService(PowerManager.class).isInteractive());
        refresh();
        badges.start();
        if (getSystemService(PowerManager.class).isInteractive()) badges.requestAccessOnce();
    }

    @Override protected void onPause() {
        stopCrownHold();
        flashlight.turnOff();
        weather.location.cancel();
        crown.active(false);
        shade.dismiss(false);
        finishTransition();
        watch.active(false);
        if (!askingLocation && !viewingAppInfo && !pickingBackground) closePanel();
        badges.stop();
        super.onPause();
    }

    @Override protected void onStop() {
        if (!viewingAppInfo && !pickingBackground) closePanel();
        super.onStop();
    }

    @Override protected void onDestroy() {
        watch.release();
        weather.close();
        unregisterReceiver(changes);
        catalog.worker.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        stopCrownHold();
        if (flashlight.lit()) closeFlashlight();
        closePanel();
        shade.dismiss(false);
        showClock(false);
        grid.go(0, false);
        refresh();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        crown.active(focus && getSystemService(PowerManager.class).isInteractive());
        if (focus) {
            resumeCityLookup();
            watch.active(!flashlight.lit() && getSystemService(PowerManager.class).isInteractive());
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN |
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            refresh();
        } else stopCrownHold();
    }

    void catalogChanged() {
        loading = false;
        redraw(false);
        if (!unlocked) return;
        if (editingId != null) {
            // После возврата из Android объекты каталога могут измениться.
            for (Catalog.App app : catalog.all) {
                if (app.id.equals(editingId)) {
                    int offset = scroll.getScrollY();
                    edit(app);
                    restoreScroll(offset);
                    return;
                }
            }
            apps();
        } else if (listingApps) {
            listPosition = scroll.getScrollY();
            apps();
        }
    }

    private void redraw(boolean first) {
        grid.display(catalog.visible(), first);
    }

    void launch(Catalog.App app) {
        open(Intent.makeMainActivity(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    void open(Intent intent) {
        closePanel();
        try { startActivity(intent); }
        catch (RuntimeException e) {
            Toast.makeText(this, getString(R.string.not_available), Toast.LENGTH_SHORT).show();
            dirty = true;
            refresh();
        }
    }

    private boolean inPanel() { return panel.getVisibility() == View.VISIBLE; }

    private boolean clockEnabled() {
        return catalog.prefs.getBoolean("watch", true) && watch.available();
    }

    void showClock() { showClock(true); }

    private void showClock(boolean animate) {
        if (!clockEnabled() || inPanel()) return;
        finishTransition();
        boolean slide = animate && !watch.showing() && grid.getWidth()>0;
        watch.showClock();
        if (slide) transition(watch,grid,-1);
        else grid.setVisibility(View.INVISIBLE);
    }

    void showMenu() {
        if (transitioning || !watch.showing()) return;
        grid.setVisibility(View.VISIBLE);
        transition(grid,watch,1);
    }

    private void transition(View incoming, View outgoing, int direction) {
        transitioning = true;
        enteringMenu = incoming == grid;
        int width = grid.getWidth();
        incoming.setTranslationX(direction*width);
        incoming.animate().translationX(0).setDuration(225).start();
        outgoing.animate().translationX(-direction*width).setDuration(225)
                .withEndAction(this::finishTransition).start();
    }

    private void finishTransition() {
        if (!transitioning) return;
        transitioning=false;
        watch.animate().cancel();
        grid.animate().cancel();
        if (enteringMenu) watch.hideClock();
        else grid.setVisibility(View.INVISIBLE);
        watch.setTranslationX(0);
        grid.setTranslationX(0);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Касания не должны попадать на циферблат или значки под фонариком.
        if (flashlight.lit()) return true;
        int action=event.getActionMasked();
        if (transitioning) return true;
        if (action==MotionEvent.ACTION_DOWN) {
            shadeX=event.getX();
            shadeY=event.getY();
            pullingShade=false;
            trackingShade=!inPanel() && !shade.opened() && !watch.gallery() && shadeY<grid.getHeight()*.19f;
        }
        if (action==MotionEvent.ACTION_POINTER_DOWN) trackingShade=false;
        if (action==MotionEvent.ACTION_MOVE && trackingShade) {
            float x=Math.abs(event.getX()-shadeX), y=event.getY()-shadeY;
            if (inPanel() || watch.gallery() || x>grid.getWidth()*.09f || y< -12) trackingShade=false;
            else if (y>grid.getHeight()*.055f && y>x*1.4f) {
                MotionEvent cancel=MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                pullingShade=true;
                trackingShade=false;
                shade.pull();
            }
        }
        if (pullingShade) {
            float distance=event.getY()-shadeY;
            shade.setTranslationY(Math.min(0,distance-grid.getHeight()));
            if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                pullingShade=false;
                if (action==MotionEvent.ACTION_UP && distance>grid.getHeight()*.15f) shade.expand();
                else shade.dismiss(true);
            }
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    void shortcut(String... packages) {
        for (String pkg : packages) {
            for (Catalog.App app : catalog.all) {
                if (pkg.equals(app.component.getPackageName()) && !catalog.isHidden(app)) {
                    launch(app);
                    return;
                }
            }
        }
        Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    @Override public void onBackPressed() {
        if (transitioning) return;
        if (flashlight.lit()) closeFlashlight();
        else if (shade.opened()) shade.back();
        else if (inPanel()) previous.run();
        else if (watch.showing()) {
            if (watch.gallery()) watch.showClock();
            else showMenu();
        }
        else if (clockEnabled()) showClock();
        else if (getIntent().hasCategory(Intent.CATEGORY_HOME)) grid.go(0, true);
        else finish();
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return crown.motion(event) || super.dispatchGenericMotionEvent(event);
    }

    void openFlashlight() {
        stopCrownHold();
        watch.active(false);
        flashlight.turnOn();
    }

    private void closeFlashlight() {
        flashlight.turnOff();
        watch.active(hasWindowFocus() && getSystemService(PowerManager.class).isInteractive());
    }

    private void stopCrownHold() {
        getWindow().getDecorView().removeCallbacks(releaseScreen);
        releaseScreen.run();
    }

    void rotate(int direction) {
        if (flashlight.lit()) {
            flashlight.rotate(direction);
            return;
        }
        // Прошивка может передавать вращение датчиком, без сброса таймера сна Android.
        View decor = getWindow().getDecorView();
        decor.setKeepScreenOn(true);
        decor.removeCallbacks(releaseScreen);
        decor.postDelayed(releaseScreen, 2000);
        if (transitioning) return;
        if (goalValue != null) changeGoal(-direction);
        else if (shade.opened()) shade.rotate(direction);
        else if (watch.showing() && !inPanel()) watch.step(direction);
        else if (!inPanel()) grid.turnPage(direction);
        else if (scroll!=null) scroll.smoothScrollBy(0,px(58)*direction);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (crown.key(event)) return true;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (goalValue != null) {
            char key = event.getNumber();
            if (event.getKeyCode() == KeyEvent.KEYCODE_DEL) key = '⌫';
            if (event.getKeyCode() == KeyEvent.KEYCODE_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER)
                key = '✓';
            if (key == '⌫' || key == '✓' || (key >= '0' && key <= '9')) {
                if (down) goalKey(key);
                return true;
            }
        }
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_STEM_PRIMARY:
                if (flashlight.lit()) {
                    if (down && event.getRepeatCount() == 0) closeFlashlight();
                    return true;
                }
                if (transitioning) return true;
                if (shade.opened()) return super.dispatchKeyEvent(event);
                if (watch.showing() && !inPanel()) {
                    if (down && event.getRepeatCount() == 0) {
                        if (watch.gallery()) watch.choose();
                        else showMenu();
                    }
                    return true;
                }
                break;
        }
        return super.dispatchKeyEvent(event);
    }

    void openSettings() {
        if (inPanel()) return;
        unit = Math.min(grid.getWidth()/320f, grid.getHeight()/370f);
        session++;
        panel.setVisibility(View.VISIBLE);
        panel.setClickable(true);
        grid.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        watch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        listPosition = 0;
        showPin();
    }

    private void closePanel() {
        if (!inPanel()) return;
        session++;
        unlocked = entering = busy = viewingAppInfo = listingApps = false;
        pickingBackground = false;
        backgroundOptions = null;
        editingId = null;
        pending = null;
        digits = "";
        scroll = null;
        title = dots = goalValue = null;
        previous = null;
        panel.removeAllViews();
        panel.setVisibility(View.GONE);
        grid.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        watch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private int px(float value) { return Math.round(unit * value); }

    private LinearLayout layout(boolean column) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER);
        return box;
    }

    private TextView label(String value, int color, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView button(String value, int color, int size, Runnable action) {
        TextView view = label(value, color, size);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(BACKGROUND);
        shape.setCornerRadius(px(20));
        view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x4467ead1),
                shape, null));
        view.setOnClickListener(v -> action.run());
        view.setFocusable(true);
        return view;
    }

    private LinearLayout page(String heading, Runnable back, boolean scrolling) {
        panel.removeAllViews();
        previous = back;
        backgroundOptions = null;
        goalValue = null;
        listingApps = false;
        editingId = null;
        LinearLayout body = layout(true);
        int pad = px(16);
        body.setPadding(pad, px(12), pad, px(14));
        panel.addView(body, -1, -1);
        LinearLayout header = layout(false);
        TextView arrow = button("‹", ACCENT, 34, back);
        arrow.setContentDescription(getString(R.string.back));
        header.addView(arrow, px(50), px(48));
        title = label(heading, WHITE, 20);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(px(6),0,px(14),0);
        header.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        body.addView(header, -1, px(54));
        scroll = null;
        if (!scrolling) return body;
        scroll = new ScrollView(this);
        LinearLayout list = layout(true);
        list.setGravity(Gravity.TOP);
        scroll.addView(list, -1, -2);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        return list;
    }

    private TextView row(LinearLayout list, String caption, int color, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(55));
        params.topMargin = px(6);
        TextView item = button(caption, color, 18, action);
        item.setPadding(px(10),0,px(10),0);
        item.setMaxLines(2);
        item.setEllipsize(android.text.TextUtils.TruncateAt.END);
        list.addView(item, params);
        return item;
    }

    private void note(LinearLayout list, String caption) {
        TextView info = label(caption, MUTED, 16);
        info.setPadding(px(6),px(10),px(6),px(6));
        list.addView(info, -1, -2);
    }

    private void showPin() {
        entering = true;
        pending = null;
        digits = "";
        LinearLayout body = page(unlocked || !pin.exists() ? getString(R.string.set_pin) : getString(R.string.enter_pin),
                () -> { if (!busy) { if (unlocked) settings(); else closePanel(); } }, false);
        dots = label("", ACCENT, 24);
        body.addView(dots, -1, px(43));
        keypad(body, new String[]{"123","456","×0⌫"}, this::press);
        updateDots();
        if (pin.delay() > 0) cooldown();
    }

    private void keypad(LinearLayout body, String[] rows, Consumer<Character> action) {
        for (String line : rows) {
            LinearLayout keys = layout(false);
            for (char c : line.toCharArray()) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
                lp.setMargins(px(3),px(3),px(3),px(3));
                TextView key = button(String.valueOf(c), Character.isDigit(c) ? WHITE : ACCENT,
                        27, () -> action.accept(c));
                if (c == '✓') key.setContentDescription(getString(R.string.save));
                if (c == '×') key.setContentDescription(getString(R.string.cancel));
                if (c == '⌫') key.setContentDescription(getString(R.string.erase));
                keys.addView(key, lp);
            }
            body.addView(keys, new LinearLayout.LayoutParams(-1, 0, 1));
        }
    }

    private void updateDots() {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i > 0) value.append("  ");
            value.append(i < digits.length() ? '●' : '○');
        }
        dots.setText(value);
    }

    private void cooldown() {
        long wait = pin.delay();
        if (wait <= 0) { title.setText(getString(R.string.enter_pin)); return; }
        title.setText(getString(R.string.wait_seconds, (wait+999)/1000));
        int token = session;
        title.postDelayed(() -> { if (token == session && entering) cooldown(); }, 1000);
    }

    private void press(char key) {
        if (busy) return;
        if (key == '×') { previous.run(); return; }
        if (pin.delay() > 0) return;
        if (key == '⌫') {
            if (!digits.isEmpty()) digits = digits.substring(0,digits.length()-1);
        } else digits += key;
        updateDots();
        if (digits.length() != 4) return;
        String code = digits;
        digits = "";
        boolean creating = unlocked || !pin.exists();
        if (creating && pending == null) {
            pending = code;
            title.setText(getString(R.string.repeat_pin));
            updateDots();
            return;
        }
        if (creating && !code.equals(pending)) {
            pending = null;
            title.setText(getString(R.string.mismatch));
            updateDots();
            return;
        }
        pending = null;
        busy = true;
        title.setText(creating ? getString(R.string.saving) : getString(R.string.checking));
        int token = session;
        catalog.worker.execute(() -> {
            boolean ok;
            try { ok = creating ? pin.save(code) : pin.check(code); }
            catch (Exception e) { ok = false; }
            boolean passed = ok;
            runOnUiThread(() -> {
                if (session != token) return;
                busy = false;
                if (passed) {
                    if (unlocked) settings();
                    else {
                        unlocked = true;
                        chooseSettings();
                    }
                } else {
                    updateDots();
                    if (pin.delay() > 0) cooldown();
                    else title.setText(creating ? getString(R.string.save_error) : getString(R.string.wrong_pin));
                }
            });
        });
    }

    Intent systemSettings() {
        Intent vendor = new Intent().setClassName("com.dw.setting", "com.dw.setting.activities.Settings");
        android.content.pm.ResolveInfo info = getPackageManager().resolveActivity(vendor, 0);
        if (info != null && info.activityInfo != null && info.activityInfo.exported) return vendor;
        return new Intent(Settings.ACTION_SETTINGS);
    }

    private void chooseSettings() {
        if (!unlocked) return;
        entering = false;
        LinearLayout body = page(getString(R.string.system_settings), this::closePanel, false);
        body.setGravity(Gravity.TOP);
        LinearLayout choices = layout(true);
        body.addView(choices, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView system = button(getString(R.string.android_settings), WHITE, 20, () -> {
            if (unlocked) open(systemSettings());
        });
        choices.addView(system, -1, px(84));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(84));
        params.topMargin = px(14);
        choices.addView(button(getString(R.string.launcher_settings), ACCENT, 20, this::settings), params);
    }

    private void settings() {
        if (!unlocked) return;
        entering = false;
        pending = null;
        digits = "";
        LinearLayout list = page(getString(R.string.app_name), this::chooseSettings, true);
        row(list, getString(R.string.apps), WHITE, this::apps);
        row(list, getString(R.string.grid_background), WHITE, this::backgroundPage);
        row(list, getString(R.string.watch), WHITE, this::watchPage);
        row(list, getString(R.string.weather), WHITE, this::weatherPage);
        row(list, getString(R.string.step_goal), WHITE, this::goalPage);
        if (watch.hasPulseSensor()) {
            boolean pulse = watch.pulseEnabled();
            row(list, getString(pulse ? R.string.pulse_on : R.string.pulse_off), WHITE, () -> {
                catalog.prefs.edit().putBoolean("pulse", !pulse).apply();
                if (pulse) watch.forgetPulse();
                if (!pulse && !watch.pulseEnabled()) {
                    closePanel();
                    requestPermissions(new String[]{android.Manifest.permission.BODY_SENSORS}, 2);
                } else settings();
            });
            note(list, getString(R.string.pulse_notice));
        }
        row(list, getString(R.string.change_pin), WHITE, this::showPin);
    }

    private int gridBackground() {
        return catalog.prefs.getInt(GRID_BACKGROUND, Color.BLACK);
    }

    private Drawable photoDrawable() {
        BitmapDrawable photo = new BitmapDrawable(getResources(), backgroundPhoto);
        photo.setFilterBitmap(true);
        return new LayerDrawable(new Drawable[]{photo, new ColorDrawable(0x88000000)});
    }

    private void applyGridBackground() {
        int selected = gridBackground();
        if (selected == PHOTO_BACKGROUND && backgroundPhoto != null) grid.setBackground(photoDrawable());
        else grid.setBackgroundColor(selected == PHOTO_BACKGROUND ? Color.BLACK : selected);
    }

    private void backgroundPage() {
        if (!unlocked) return;
        LinearLayout list = page(getString(R.string.grid_background), this::settings, true);
        backgroundOptions = list;
        int selected = gridBackground();
        if (selected == PHOTO_BACKGROUND && backgroundPhoto == null) selected = Color.BLACK;
        for (int i = 0; i < GRID_COLORS.length; i++) {
            int color = GRID_COLORS[i];
            GradientDrawable sample = new GradientDrawable();
            sample.setCornerRadius(px(6));
            sample.setColor(color);
            sample.setStroke(px(1), MUTED);
            backgroundRow(list, GRID_COLOR_NAMES[i], color, color == selected, sample);
        }
        if (backgroundPhoto != null) {
            backgroundRow(list, R.string.background_saved_photo, PHOTO_BACKGROUND,
                    selected == PHOTO_BACKGROUND, photoDrawable());
        }
        TextView selectPhoto = row(list, getString(importingBackground
                ? R.string.background_importing : R.string.background_choose_photo), ACCENT, this::pickBackgroundPhoto);
        selectPhoto.setEnabled(!importingBackground);
    }

    private void backgroundRow(LinearLayout list, int name, int color, boolean selected, Drawable sample) {
        String caption = getString(name);
        TextView item = row(list, selected ? getString(R.string.background_selected, caption) : caption,
                selected ? ACCENT : WHITE, () -> {
                    if (!unlocked || importingBackground) return;
                    catalog.prefs.edit().putInt(GRID_BACKGROUND, color).apply();
                    applyGridBackground();
                    refreshBackgroundOptions();
                });
        sample.setBounds(0, 0, px(28), px(28));
        item.setCompoundDrawablesRelative(sample, null, null, null);
    }

    private void refreshBackgroundOptions() {
        if (backgroundOptions == null) return;
        int offset = scroll.getScrollY();
        backgroundPage();
        restoreScroll(offset);
    }

    private void pickBackgroundPhoto() {
        if (!unlocked || pickingBackground || importingBackground) return;
        pickingBackground = true;
        Intent choose = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try {
            startActivityForResult(choose, GRID_PHOTO_REQUEST);
        } catch (ActivityNotFoundException e) {
            try {
                startActivityForResult(choose.setAction(Intent.ACTION_GET_CONTENT), GRID_PHOTO_REQUEST);
            } catch (ActivityNotFoundException unavailable) {
                pickingBackground = false;
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void importBackgroundPhoto(Uri uri) {
        importingBackground = true;
        refreshBackgroundOptions();
        catalog.worker.execute(() -> {
            Bitmap saved = null;
            try {
                saved = gridPhoto.save(uri);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                // Старый фон остаётся доступен при неудачном импорте.
            }
            Bitmap photo = saved;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                importingBackground = false;
                if (photo != null) {
                    backgroundPhoto = photo;
                    catalog.prefs.edit().putInt(GRID_BACKGROUND, PHOTO_BACKGROUND).apply();
                    applyGridBackground();
                } else {
                    Toast.makeText(this, R.string.photo_error, Toast.LENGTH_SHORT).show();
                }
                refreshBackgroundOptions();
            });
        });
    }

    private void watchPage() {
        LinearLayout body = page(getString(R.string.watch), this::settings, false);
        body.setGravity(Gravity.TOP);
        if (!watch.available()) {
            note(body, getString(R.string.dial_missing));
            return;
        }
        Switch toggle = new Switch(this);
        toggle.setChecked(clockEnabled());
        toggle.setText(toggle.isChecked() ? R.string.watch_on : R.string.watch_off);
        toggle.setTextColor(WHITE);
        toggle.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(21));
        toggle.setPadding(px(22), 0, px(22), 0);
        GradientDrawable background = new GradientDrawable();
        background.setColor(BACKGROUND);
        background.setCornerRadius(px(20));
        toggle.setBackground(background);
        toggle.setOnCheckedChangeListener((view, enabled) -> {
            catalog.prefs.edit().putBoolean("watch", enabled).apply();
            view.setText(enabled ? R.string.watch_on : R.string.watch_off);
            if (enabled) watch.showClock();
            else watch.hideClock();
            grid.setVisibility(enabled ? View.INVISIBLE : View.VISIBLE);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(86));
        params.topMargin = px(34);
        body.addView(toggle, params);
    }

    private void goalPage() {
        LinearLayout body = page(getString(R.string.step_goal), this::settings, false);
        LinearLayout controls = layout(false);
        TextView down = button("↓", ACCENT, 32, () -> changeGoal(-1));
        TextView up = button("↑", ACCENT, 32, () -> changeGoal(1));
        down.setContentDescription(getString(R.string.goal_less));
        up.setContentDescription(getString(R.string.goal_more));
        controls.addView(down, px(62), px(51));
        goalValue = label("", ACCENT, 31);
        displayGoal(catalog.prefs.getInt("step_goal", 10000));
        goalValue.setHint("0");
        goalValue.setHintTextColor(MUTED);
        replaceGoal = true;
        controls.addView(goalValue, new LinearLayout.LayoutParams(0, -1, 1));
        controls.addView(up, px(62), px(51));
        body.addView(controls, -1, px(68));
        keypad(body, new String[]{"123","456","789","⌫0✓"}, this::goalKey);
    }

    private void displayGoal(int value) {
        // Используем те же цифры, что на встроенной клавиатуре.
        goalValue.setText(String.format(Locale.ROOT, "%d", value));
    }

    private int goalNumber() {
        return goalValue.length() == 0 ? 0 : Integer.parseInt(goalValue.getText().toString());
    }

    private void changeGoal(int direction) {
        int next = goalNumber() + direction * GOAL_STEP;
        if (next < 1 || next > MAX_GOAL) return;
        displayGoal(next);
        replaceGoal = true;
    }

    private void goalKey(char key) {
        if (goalValue == null || !unlocked) return;
        if (key == '✓') {
            int goal = goalNumber();
            if (goal == 0) {
                Toast.makeText(this, R.string.goal_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            catalog.prefs.edit().putInt("step_goal", goal).apply();
            watch.timeChanged();
            settings();
            return;
        }
        if (key == '⌫') {
            if (goalValue.length() > 0) goalValue.setText(goalValue.getText().subSequence(0, goalValue.length()-1));
        } else {
            int next = (replaceGoal ? 0 : goalNumber()) * 10 + (key - '0');
            if (next > MAX_GOAL) return;
            displayGoal(next);
        }
        replaceGoal = false;
    }

    private void weatherPage() {
        if (!unlocked) return;
        LinearLayout list=page(getString(R.string.city),this::settings,true);
        boolean auto=weather.automatic();
        if (auto) {
            note(list,weather.name().isEmpty() ? getString(R.string.weather_unknown) :
                    getString(weather.locationError()!=0 ? R.string.weather_last : R.string.weather_auto_name,weather.name()));
            if (weather.locationError()!=0) note(list,getString(weather.locationError()));
        } else if (!weather.name().isEmpty()) note(list,weather.name());
        if (weather.timestamp()>0) note(list,getString(R.string.weather_time,
                android.text.format.DateFormat.format("dd.MM HH:mm",weather.timestamp())));
        row(list,getString(auto ? R.string.weather_find : R.string.weather_auto),ACCENT,
                auto ? this::askLocation : this::locationInfo);
        row(list,getString(R.string.weather_manual),WHITE,this::manualCity);
        if (auto && weather.manual()!=null) {
            Weather.City saved=weather.manual();
            row(list,getString(R.string.weather_restore,saved.label),WHITE,() -> {
                weather.select(saved);
                fetchWeather();
            });
        }
        if (auto && weather.locationError()!=0)
            row(list,getString(R.string.weather_location_settings),WHITE,this::locationSettings);
        if (!auto && !weather.name().isEmpty()) row(list,getString(R.string.weather_refresh),WHITE,this::fetchWeather);
        if (auto || !weather.name().isEmpty())
            row(list,getString(R.string.weather_clear),WHITE,() -> { weather.select(null); settings(); });
        note(list,getString(R.string.weather_attribution));
    }

    private void locationInfo() {
        LinearLayout list=page(getString(R.string.weather_auto),this::weatherPage,true);
        note(list,getString(R.string.weather_auto_info));
        row(list,getString(R.string.weather_auto_enable),ACCENT,this::askLocation);
        if (!weather.location.allowed())
            row(list,getString(R.string.weather_location_settings),WHITE,this::locationSettings);
    }

    private void locationSettings() {
        if (weather.location.allowed()) open(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
        else open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));
    }

    private void resumeCityLookup() {
        if (resumeLocation && getSystemService(PowerManager.class).isInteractive()) {
            resumeLocation=false;
            locateCity();
        }
    }

    private void askLocation() {
        if (weather.location.allowed()) {
            locateCity();
            return;
        }
        askingLocation=true;
        requestPermissions(new String[]{android.Manifest.permission.ACCESS_COARSE_LOCATION,
                android.Manifest.permission.ACCESS_FINE_LOCATION},LOCATION_REQUEST);
    }

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if (request!=LOCATION_REQUEST) return;
        askingLocation=false;
        if (weather.location.allowed()) {
            if (hasWindowFocus()) locateCity();
            else resumeLocation=true;
        } else {
            Toast.makeText(this,R.string.weather_no_permission,Toast.LENGTH_LONG).show();
            if (unlocked) weatherPage();
        }
    }

    private void locateCity() {
        LinearLayout list=unlocked ? page(getString(R.string.city),this::weatherPage,true) : null;
        if (list!=null) {
            note(list,getString(R.string.weather_detecting));
            row(list,getString(R.string.weather_manual),WHITE,this::manualCity);
        }
        weather.locate(true,error -> {
            if (list!=null && list.isAttachedToWindow() && unlocked) weatherPage();
            if (error==R.string.weather_error || list==null) Toast.makeText(this,
                    error!=0 ? getString(error) : getString(R.string.weather_auto_name,weather.name()),
                    Toast.LENGTH_LONG).show();
        });
    }

    private void manualCity() {
        if (!unlocked) return;
        LinearLayout list=page(getString(R.string.weather_manual),this::weatherPage,true);
        EditText query=new EditText(this);
        query.setHint(R.string.city);
        query.setTextColor(WHITE);
        query.setHintTextColor(MUTED);
        query.setSingleLine(true);
        query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(64)});
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(20));
        list.addView(query,-1,px(56));
        Runnable search=() -> {
            String city=query.getText().toString().trim();
            if (city.length()<2) { query.requestFocus(); return; }
            android.view.inputmethod.InputMethodManager keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard!=null) keyboard.hideSoftInputFromWindow(query.getWindowToken(),0);
            LinearLayout results=page(getString(R.string.city),this::manualCity,true);
            note(results,getString(R.string.weather_loading));
            weather.search(city,items -> {
                if (!unlocked || !results.isAttachedToWindow()) return;
                results.removeAllViews();
                if (items==null || items.isEmpty()) {
                    note(results,getString(items==null ? R.string.weather_error : R.string.city_empty));
                    row(results,getString(R.string.search),ACCENT,this::manualCity);
                    return;
                }
                for (Weather.City item : items) row(results,item.label,WHITE,() -> {
                    weather.select(item);
                    fetchWeather();
                });
            });
        };
        query.setOnEditorActionListener((v,action,event) -> {
            if (event!=null && event.getAction()!=KeyEvent.ACTION_DOWN) return true;
            search.run();
            return true;
        });
        row(list,getString(R.string.search),ACCENT,search);
        note(list,getString(R.string.weather_notice));
    }

    private void fetchWeather() {
        LinearLayout list=page(getString(R.string.city),this::weatherPage,true);
        note(list,getString(R.string.weather_loading));
        weather.update(ok -> {
            if (!unlocked || !list.isAttachedToWindow()) return;
            weatherPage();
            if (!ok) Toast.makeText(this,R.string.weather_error,Toast.LENGTH_LONG).show();
        });
    }

    void pickPhoto(int id) {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), id);
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == GRID_PHOTO_REQUEST) {
            boolean canImport = pickingBackground && unlocked;
            pickingBackground = false;
            if (canImport && result == RESULT_OK && data != null && data.getData() != null) {
                importBackgroundPhoto(data.getData());
            }
            return;
        }
        if (request == APP_INFO_REQUEST) {
            viewingAppInfo = false;
            dirty = true;
            return;
        }
        if ((request == 5240 || request == 5245) && result == RESULT_OK && data != null && data.getData() != null)
            watch.setPhoto(request, data.getData());
    }

    private void apps() {
        LinearLayout list = page(getString(R.string.apps), this::settings, true);
        listingApps = true;
        for (Catalog.App app : catalog.all) {
            boolean hidden = catalog.isHidden(app);
            TextView item = row(list, app.label, WHITE, () -> {
                listPosition = scroll.getScrollY();
                edit(app);
            });
            if (hidden) item.setAlpha(.55f);
        }
        restoreScroll(listPosition);
    }

    private void restoreScroll(int offset) {
        ScrollView current = scroll;
        current.post(() -> current.scrollTo(0, offset));
    }

    private void edit(Catalog.App app) {
        LinearLayout list = page(app.label, this::apps, true);
        editingId = app.id;
        row(list, catalog.isHidden(app) ? getString(R.string.show_app) : getString(R.string.hide_app), ACCENT, () -> {
            catalog.toggle(app);
            redraw(false);
            apps();
        });
        int position = catalog.all.indexOf(app);
        if (position > 0) row(list, getString(R.string.first), WHITE, () -> move(app, 0));
        if (position > 1) row(list, getString(R.string.up), WHITE, () -> move(app, position-1));
        if (position+1 < catalog.all.size()) row(list, getString(R.string.down), WHITE, () -> move(app, position+1));
        if (!app.system) {
            row(list, getString(R.string.uninstall), RED, () -> {
                Intent remove = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                        Uri.fromParts("package", app.component.getPackageName(), null));
                dirty = true;
                open(remove);
            });
        } else {
            row(list, getString(R.string.app_info), WHITE, () -> {
                if (!unlocked || viewingAppInfo) return;
                Intent details = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", app.component.getPackageName(), null));
                try {
                    viewingAppInfo = true;
                    startActivityForResult(details, APP_INFO_REQUEST);
                } catch (RuntimeException e) {
                    viewingAppInfo = false;
                    Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
                }
            });
        }
        note(list, getString(R.string.position, position+1, catalog.all.size()));
    }

    private void move(Catalog.App app, int to) {
        catalog.move(app, to);
        listPosition = Math.max(0, px(61)*(to-1));
        redraw(false);
        edit(app);
    }
}
