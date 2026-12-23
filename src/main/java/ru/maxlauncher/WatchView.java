package ru.maxlauncher;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.util.*;
import android.view.*;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class WatchView extends View {
    // Порядок watchfaceList для 320×385. У компаса второй режим переключается касанием.
    private static final int[] IDS = {1772,1903,2206,2285,2467,2468,2469,2471,2472,2474,2475,
            2476,2478,2479,2485,2490,2495,2500,2501,2505,2540,5240,5245};
    private static final String[] TITLES = {"Лотос","Контур","Северный олень","Фейерверк","Следопыт",
            "Лошадь","Механизм","Портрет","Крупные цифры","Пульс","Шестерни","Механика","Мазок кисти",
            "Два ряда","Снупи","Настроение","Сфера","Коралловый","Мятный","Компас","Модули","Горы","Лучи"};
    private final ArrayList<Integer> order = new ArrayList<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final Path clip = new Path();
    private final Runnable tick = this::invalidate;
    private HomeActivity home;
    private SharedPreferences prefs;
    private File root;
    private WatchData data;
    private boolean active, gallery, moved, held, released;
    private volatile int generation;
    private int selected, cursor;
    private long lastStep;
    private float downX,downY;
    private WatchFace face;
    private Bitmap preview, outgoing;
    private int slideDirection;
    private long slideStart;
    private final Paint slidePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final int slop;
    private final Runnable hold = () -> {
        if (!gallery && !moved && active && showing() && outgoing==null) {
            held = true;
            performLongClick();
        }
    };

    public WatchView(Context context, AttributeSet attrs) {
        super(context,attrs);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        setOnLongClickListener(v -> {
            cursor = selected;
            gallery = true;
            load();
            return true;
        });
    }

    void init(HomeActivity owner) {
        home = owner;
        prefs = home.catalog.prefs;
        data = new WatchData(home,this);
        root = new File(Environment.getRootDirectory(),"dw_config/dial");
        if (!root.isDirectory()) {
            File files = home.getExternalFilesDir(null);
            if (files != null) root = new File(files,"dw_config/dial");
        }
        int saved = prefs.contains("face_id") ? prefs.getInt("face_id",2505) : DialConfig.defaultId(root);
        order.addAll(DialConfig.order(root,IDS));
        selected = Math.max(0,order.indexOf(saved));
    }

    boolean hasPulseSensor() { return data.hasPulseSensor(); }
    void weatherChanged() { data.updateWeather(); }
    void forgetPulse() { data.forgetPulse(); }
    boolean pulseEnabled() { return data.pulseEnabled(); }
    boolean available() { return !order.isEmpty(); }
    boolean gallery() { return gallery; }
    boolean showing() { return getVisibility() == VISIBLE; }
    private int id() { return order.get(gallery ? cursor : selected); }
    private int variant(int id) { return prefs.getInt("variant_"+id,0); }
    private File photo(int id) { return new File(home.getFilesDir(),"dial-"+id+".jpg"); }
    private String title(int id) {
        for (int i=0; i<IDS.length; i++) if (IDS[i]==id) return TITLES[i];
        return String.valueOf(id);
    }

    void active(boolean enabled) {
        if (active == enabled) return;
        active = enabled;
        if (!enabled) {
            cancel();
            outgoing=null;
            data.stop();
        } else if (showing()) load();
    }

    void release() {
        released = true;
        cancel();
        data.release();
        loader.shutdownNow();
    }

    private void cancel() {
        generation++;
        ui.removeCallbacks(tick);
        ui.removeCallbacks(hold);
        held = moved = true;
    }

    void timeChanged() {
        if (active && showing() && !gallery) load();
    }

    void showClock() {
        gallery = false;
        setVisibility(VISIBLE);
        load();
    }

    void hideClock() {
        outgoing=null;
        cancel();
        data.stop();
        gallery = false;
        setVisibility(GONE);
        preview = null;
        face = null;
    }

    void step(int by) {
        long now = SystemClock.uptimeMillis();
        if (now-lastStep < 120) return;
        lastStep = now;
        if (getWidth()>0 && getHeight()>0 && (face!=null || preview!=null)) {
            outgoing=null;
            try {
                Bitmap old=Bitmap.createBitmap(getWidth(),getHeight(),Bitmap.Config.RGB_565);
                draw(new Canvas(old));
                outgoing=old;
                slideStart=0;
                slideDirection=by;
            } catch (OutOfMemoryError ignored) { }
        }
        if (gallery) {
            cursor = Math.floorMod(cursor+by, order.size());
            load();
        } else {
            selected = Math.floorMod(selected+by, order.size());
            saveSelection();
        }
    }

    private void saveSelection() {
        prefs.edit().putInt("face_id", order.get(selected)).apply();
        showClock();
    }

    void choose() {
        selected = cursor;
        saveSelection();
    }

    private Bitmap thumb(int id) throws Exception {
        if ((id==5240 || id==5245) && photo(id).isFile())
            return new WatchFace(root,id,0,photo(id),android.text.format.DateFormat.is24HourFormat(home)).photoPreview();
        String[] paths = "zh".equals(Locale.getDefault().getLanguage())
                ? new String[]{"thumb.png","thumb.jpg"} : new String[]{"en/thumb.jpg","en/thumb.png","thumb.png","thumb.jpg"};
        for (String path : paths) {
            File f = new File(root,id+"/"+path);
            if (f.isFile()) return WatchFace.decode(f,640,770);
        }
        return null;
    }

    private void load() { load(false); }

    private void load(boolean fade) {
        cancel();
        data.stop();
        if (!showing() || !active || released || !available()) return;
        int token = generation;
        int base = id(), variant = variant(base);
        int target = base==2505 && variant==1 && new File(root,"2506/DialConf.xml").canRead() ? 2506 : base;
        boolean browsing = gallery;
        setContentDescription(title(base));
        if (browsing) {
            preview = null;
            face = null;
            invalidate();
        }
        loader.execute(() -> {
            if (token != generation) return;
            try {
                boolean staticPreview=browsing && !LiveDial.supported(target) && target!=2474 && target!=2469;
                Bitmap image = staticPreview ? thumb(target) : null;
                WatchFace loaded = staticPreview ? null : new WatchFace(root,target,variant,photo(base),
                        android.text.format.DateFormat.is24HourFormat(home));
                ui.post(() -> {
                    if (token != generation) return;
                    if (outgoing!=null) slideStart=SystemClock.uptimeMillis();
                    preview = image;
                    if (fade && loaded!=null) loaded.fadeFrom(face);
                    face = loaded;
                    setLayerType(loaded != null && loaded.animated ? LAYER_TYPE_SOFTWARE : LAYER_TYPE_NONE,null);
                    if (loaded != null) data.start(loaded);
                    invalidate();
                });
            } catch (Exception | OutOfMemoryError error) {
                Log.w("MaxLauncher","Циферблат " + target,error);
                ui.post(() -> {
                    if (token != generation) return;
                    outgoing=null;
                    preview = null;
                    face = null;
                    invalidate();
                });
            }
        });
    }

    @Override protected void onDraw(Canvas c) {
        if (!available()) return;
        if (outgoing!=null && slideStart==0) {
            slidePaint.setAlpha(255);
            c.drawBitmap(outgoing,0,0,slidePaint);
            return;
        }
        float offset = 0;
        if (outgoing!=null) {
            float left = 1-(SystemClock.uptimeMillis()-slideStart)/190f;
            if (left<=0) outgoing=null;
            else {
                offset = left*left*getWidth()*slideDirection;
                slidePaint.setAlpha((int)(255*left));
                c.drawBitmap(outgoing,offset-getWidth()*slideDirection,0,slidePaint);
                postInvalidateOnAnimation();
            }
        }
        c.save();
        c.translate(offset,0);
        c.scale(getWidth()/320f,getHeight()/385f);
        if (gallery) {
            drawGallery(c);
        } else {
            if (face != null) face.render(c,data);
            else {
                label(c,android.text.format.DateFormat.format("HH:mm",System.currentTimeMillis()).toString(),
                        160,210,76,Color.WHITE);
            }
            ui.removeCallbacks(tick);
            if (active) ui.postDelayed(tick,face==null ? 1000 : face.delay());
        }
        c.restore();
    }

    private void label(Canvas c,String str,float x,float y,float size,int color) {
        paint.setTextSize(size);
        paint.setColor(color);
        c.drawText(str,x,y,paint);
    }

    private void drawGallery(Canvas c) {
        int id = id();
        boolean album = id==5240 || id==5245;
        label(c,title(id),160,35,22,Color.WHITE);
        label(c,(cursor+1)+" / "+order.size(),160,59,15,0xffa8b6bf);
        box.set(65,73,255,302);
        paint.setColor(0xff181e23);
        c.drawRoundRect(box,36,36,paint);
        if (preview != null || face!=null) {
            clip.reset();
            clip.addRoundRect(box,36,36,Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (face!=null) {
                c.translate(box.left,box.top);
                c.scale(box.width()/320f,box.height()/385f);
                face.render(c,data);
            } else c.drawBitmap(preview,null,box,paint);
            c.restore();
        } else label(c,"№ "+id,160,196,20,Color.WHITE);
        label(c,"‹",32,202,44,HomeActivity.ACCENT);
        label(c,"›",288,202,44,HomeActivity.ACCENT);
        paint.setColor(HomeActivity.ACCENT);
        c.drawRoundRect(album ? 16 : 52,316,album ? 153 : 268,367,25,25,paint);
        label(c,home.getString(selected==cursor ? R.string.selected_face : R.string.select_face),
                album ? 84 : 160,348,18,0xff0b1b18);
        if (album) {
            paint.setColor(0xff202931);
            c.drawRoundRect(160,316,304,367,25,25,paint);
            label(c,home.getString(photo(id).isFile() ? R.string.reset_photo : R.string.photo),232,348,16,Color.WHITE);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float dx=event.getX()-downX, dy=event.getY()-downY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX=event.getX();
                downY=event.getY();
                moved=held=false;
                if (!gallery) ui.postDelayed(hold,600);
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(dx)>slop || Math.abs(dy)>slop) {
                    moved=true;
                    ui.removeCallbacks(hold);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                held=true;
                ui.removeCallbacks(hold);
                break;
            case MotionEvent.ACTION_UP:
                ui.removeCallbacks(hold);
                if (held) break;
                if (Math.abs(dx)>getWidth()*.16f && Math.abs(dx)>Math.abs(dy)) {
                    if (gallery) step(dx<0 ? 1 : -1);
                    else if (dx<0) home.showMenu();
                } else if (!moved && Math.abs(dx)<=slop && Math.abs(dy)<=slop) performClick();
                break;
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        if (!showing() || !available()) return false;
        int x=(int)(downX*320/getWidth()),y=(int)(downY*385/getHeight());
        int id=id();
        if (gallery) {
            if (y>309 && x>=160 && (id==5240 || id==5245)) {
                if (photo(id).isFile()) {
                    if (photo(id).delete()) choose();
                } else home.pickPhoto(id);
            } else if (y>309 || x>=60 && x<=260) choose();
            else step(x<60 ? -1 : 1);
        } else if (face!=null && (face.id==id || (id==2505 && face.id==2506))) {
            switch (face.button(x,y)) {
                case "btn_alarm": home.shortcut("com.android.deskclock","com.google.android.deskclock"); break;
                case "step": home.shortcut("com.dwiot.dwstep","com.dwiot.iotstepcounter"); break;
                case "heart": home.shortcut("com.divo.heartrate","com.dw.heartrate"); break;
                case "btn_music": home.shortcut("com.android.music","com.google.android.music"); break;
                default:
                    if (id==2505 && face.nextId()!=face.id && (face.nextId()==2505 || face.nextId()==2506)
                            && new File(root,face.nextId()+"/DialConf.xml").canRead()) {
                        prefs.edit().putInt("variant_"+id,face.nextId()==2506 ? 1 : 0).apply();
                        load();
                    } else if (face.variants>1) {
                        prefs.edit().putInt("variant_"+id,(variant(id)+1)%face.variants).apply();
                        load(true);
                    }
            }
        }
        return true;
    }

    void setPhoto(int id, Uri uri) {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return;
        loader.execute(() -> {
            AtomicFile out = new AtomicFile(photo(id));
            FileOutputStream stream = null;
            try {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds=true;
                try (InputStream input=home.getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(input,null,opts);
                }
                if (opts.outWidth<=0 || opts.outHeight<=0) throw new IOException();
                opts.inJustDecodeBounds=false;
                opts.inSampleSize=1;
                while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1024) opts.inSampleSize*=2;
                Bitmap source;
                try (InputStream input=home.getContentResolver().openInputStream(uri)) {
                    source=BitmapFactory.decodeStream(input,null,opts);
                }
                if (source==null) throw new IOException();
                Bitmap result=android.media.ThumbnailUtils.extractThumbnail(source,320,385);
                stream=out.startWrite();
                if (!result.compress(Bitmap.CompressFormat.JPEG,92,stream)) throw new IOException();
                out.finishWrite(stream);
                ui.post(() -> {
                    if (released || !order.contains(id)) return;
                    selected=order.indexOf(id);
                    saveSelection();
                });
            } catch (Exception | OutOfMemoryError e) {
                if (stream!=null) out.failWrite(stream);
                ui.post(() -> Toast.makeText(home,R.string.photo_error,Toast.LENGTH_SHORT).show());
            }
        });
    }
}
