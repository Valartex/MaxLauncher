package ru.maxlauncher;

import android.graphics.*;
import android.os.SystemClock;
import java.io.*;
import java.util.*;

// Ресурсы одной модели. Декодирование и разбор XML выполняются вне потока интерфейса.
final class WatchFace {
    // У обоих компасов ширина полосы цифр 433 пикселя, ячейки неравномерны.
    private static final int[] COMPASS_DIGITS = {0,43,86,129,172,216,258,302,344,389,433};
    private static final String[] LEVELS = {"normal_0","normal_1","normal_2","normal_3","normal_4",
            "normal_5","normal_6","normal_7","normal_8","normal_9","normal_10"};
    private static final String[] SCALES = {"compass_degree_1","compass_degree_2","compass_degree_3"};
    private static final String[] BUTTONS = {"btn_alarm","step","heart","btn_music"};
    private static final int FADE_MS = 500;
    final int id, variants;
    final boolean animated, compass, steps, heart, battery;
    private final DialConfig cfg;
    private final LiveDial live;
    private final Map<String,Bitmap> images = new HashMap<>();
    private final Map<String,Rect> buttons = new LinkedHashMap<>();
    private final Bitmap background;
    private final Movie movie;
    private final Bitmap[] frames;
    private final int frameInterval, period;
    private final boolean digital, analog, smooth, blink, format24;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect(), dst = new Rect();
    private final Calendar time = Calendar.getInstance();
    private final long started = SystemClock.uptimeMillis();
    private Bitmap previous;
    private long transition;
    private Canvas canvas;

    static Bitmap decode(File file, int maxWidth, int maxHeight) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), o);
        if (o.outWidth < 1 || o.outWidth > maxWidth || o.outHeight < 1 || o.outHeight > maxHeight)
            throw new IOException(file.toString());
        o.inJustDecodeBounds = false;
        Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
        if (b == null) throw new IOException(file.toString());
        return b;
    }

    private Movie animation(File f) throws IOException {
        if (!f.isFile()) return null;
        if (f.length() > 6000000) throw new IOException(f.toString());
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            Movie result;
            if (id == 1903) {
                // У «Контура» только первый кадр задаёт задержку. Для Movie указываем
                // тот же интервал (8 сотых секунды) в остальных блоках управления.
                byte[] gif = new byte[(int)f.length()];
                in.readFully(gif);
                for (int i=0; i+7<gif.length; i++) {
                    if (gif[i]==33 && gif[i+1]==(byte)0xf9 && gif[i+2]==4 &&
                            gif[i+4]==0 && gif[i+5]==0 && gif[i+7]==0) gif[i+4]=8;
                }
                result = Movie.decodeByteArray(gif,0,gif.length);
            } else result = Movie.decodeStream(in);
            if (result == null || result.width() > 320 || result.height() > 385) throw new IOException(f.toString());
            return result;
        }
    }

    WatchFace(File root, int id, int variant, File photo, boolean format24) throws Exception {
        this.id = id;
        this.format24 = format24;
        cfg = new DialConfig(root,id);
        File dir = cfg.file("res/bg");
        movie = cfg.get("bg_type")==2 ? animation(cfg.file("res/bg/bg.gif")) : null;
        if (movie==null) {
            File[] list = dir.listFiles((parent,name) -> name.matches("b(g[0-9]*)?[.]png"));
            if (list==null || list.length==0) throw new IOException(dir.toString());
            Arrays.sort(list);
            variants = cfg.get("bg_type")==3 && cfg.on("bg_btn_change") ? list.length : 1;
            File source = (id==5240 || id==5245) && photo.isFile() ? photo : list[Math.floorMod(variant,variants)];
            background = decode(source,320,385);
        } else {
            background = null;
            variants = 1;
        }
        // Одну полосу цифр могут одновременно использовать несколько полей.
        Map<File,Bitmap> cache = new HashMap<>();
        for (String name : new String[]{"week_num","date","date_month_splt","date_year_splt",
                "time_hour","time_min","time_splt","am_and_pm","hour_pointer","minute_pointer",
                "second_pointer","power_num","power_sign","special_1","heart_num","step_num",
                "kcal_num","compass","compass_2","compass_direction","compass_direction_2",
                "compass_direction_3","compass_direction_degree","compass_direction_degree_unit"})
            load(cache,name);
        for (String name : SCALES) load(cache,name);
        if (cfg.on("show_power")) for (String name : LEVELS) load(cache,name);
        for (String name : BUTTONS) {
            if (!cfg.on("show_"+name)) continue;
            load(cache,name);
            String flag = name.startsWith("btn_") ? name : "btn_"+name;
            Bitmap b = images.get(name);
            if (b!=null && cfg.on("show_"+flag)) {
                int x=cfg.x(name), y=cfg.y(name);
                buttons.put(name,new Rect(x-5,y-5,x+b.getWidth()+5,y+b.getHeight()+5));
            }
        }
        digital = cfg.get("dialtype")!=1 && images.containsKey("time_hour");
        analog = cfg.get("dialtype")!=0 && images.containsKey("hour_pointer") && images.containsKey("minute_pointer");
        if (!digital && !analog) throw new IOException("DialConf: "+id);
        if (digital && !images.containsKey("time_min")) images.put("time_min",images.get("time_hour"));
        smooth = analog && cfg.on("second_pointer_type");
        blink = digital && cfg.on("time_splt_need_jump") && images.containsKey("time_splt");
        compass = cfg.on("support_compass") && images.containsKey("compass");
        live = LiveDial.supported(id) && background!=null ? new LiveDial(id,background) : null;
        battery = (live!=null && id!=2490) || cfg.on("show_power") || (cfg.on("show_power_num") && images.containsKey("power_num"));
        steps = (live!=null && id!=2490) || (cfg.on("show_step") && images.containsKey("step_num")) ||
                (cfg.on("show_kcal") && images.containsKey("kcal_num"));
        heart = id==2500 || id==2501 || (cfg.on("show_heart") && images.containsKey("heart_num"));
        if (compass && variant%2==1 && images.containsKey("compass_2")) images.put("compass",images.get("compass_2"));
        frameInterval = Math.max(20,cfg.get("action_interval"));
        int count = cfg.on("show_action") && cfg.on("open_action_1") ? cfg.get("action_1_count") : 0;
        frames = new Bitmap[Math.max(0,Math.min(32,count))];
        for (int i=0; i<frames.length; i++)
            frames[i] = decode(cfg.file(String.format(Locale.US,"res/action1/%02d.png",i+1)),320,385);
        animated = movie!=null;
        int interval = smooth ? 40 : analog || blink ? 1000 : 60000;
        if (movie!=null) interval=Math.min(interval,id==2206 ? 100 : id==1903 ? 80 : 40);
        period = frames.length>0 ? Math.min(interval,frameInterval) : interval;
    }

    private void load(Map<File,Bitmap> cache,String name) throws IOException {
        File f = cfg.resource(name);
        if (f==null) return;
        Bitmap b = cache.get(f);
        if (b==null) cache.put(f,b=decode(f,2000,385));
        images.put(name,b);
    }

    int nextId() { return cfg.on("support_click_change") ? cfg.get("next_id") : id; }

    String button(int x,int y) {
        if ((id==2500 || id==2501) && x>=228 && x<=304 && y>=7 && y<=66) return "heart";
        if ((id==2505 || id==2506) && x>=25 && x<105 && y>=274 && y<350) return "step";
        if ((id==2495 || id==2500 || id==2501) && x>=232 && x<308 && y>=310 && y<374) return "step";
        if (id==2540 && x>=30 && x<290 && y>=203 && y<=283) return "step";
        if (id==2468 && Math.hypot(x-58,y-48)<32) return "step";
        if (id==2540 && Math.hypot(x-70,y-61)<35) return "step";
        for (Map.Entry<String,Rect> entry : buttons.entrySet())
            if (entry.getValue().contains(x,y)) return entry.getKey();
        return "";
    }

    void fadeFrom(WatchFace old) {
        if (old!=null && id==old.id && variants>1) {
            previous=old.background;
            transition=SystemClock.uptimeMillis();
        }
    }

    long delay() {
        if (previous!=null) return 20;
        return period<1000 ? period : period-System.currentTimeMillis()%period;
    }

    private int draw(String key,int x,int y) {
        Bitmap b=images.get(key);
        if (b==null) return x;
        canvas.drawBitmap(b,x,y,paint);
        return x+b.getWidth();
    }

    private void place(String name) { draw(name,cfg.x(name),cfg.y(name)); }

    private int width(String name) {
        Bitmap b=images.get(name);
        return b==null ? 0 : b.getWidth();
    }

    private int cell(String name,int index,int count,int x,int y) {
        Bitmap b=images.get(name);
        if (b==null) return x;
        int w=b.getWidth()/count, h=b.getHeight();
        if (count==10 && b.getWidth()==433)
            src.set(COMPASS_DIGITS[index],0,COMPASS_DIGITS[index+1],h);
        else src.set(index*w,0,(index+1)*w,h);
        dst.set(x,y,x+w,y+h);
        canvas.drawBitmap(b,src,dst,paint);
        return x+w;
    }

    private int digits(String name,int value,int length,int x,int y) {
        if (value<0 || !images.containsKey(name)) return x;
        int divisor=1;
        for (int i=1; i<length; i++) divisor*=10;
        while (divisor>0) {
            x=cell(name,value/divisor%10,10,x,y);
            divisor/=10;
        }
        return x;
    }

    private void date() {
        int weekX=cfg.x("week");
        // В 2469 прошивка задаёт x=223. Полоса шириной 56 заходит на «03».
        // Центр поля на штатной миниатюре находится на отметке 226.
        if (id==2469 && weekX==223) weekX=226-width("week_num")/14;
        cell("week_num",time.get(Calendar.DAY_OF_WEEK)-1,7,weekX,cfg.y("week"));
        if (!images.containsKey("date")) return;
        int x=cfg.x("date"), y=cfg.y("date");
        if (cfg.on("show_year")) {
            x=digits("date",time.get(Calendar.YEAR),4,x,y);
            x=draw("date_year_splt",x,y);
        }
        if (cfg.on("show_month")) {
            x=digits("date",time.get(Calendar.MONTH)+1,2,x,y);
            x=draw("date_month_splt",x,y);
        }
        if (cfg.on("need_reset_day")) {
            x=cfg.x("day");
            y=cfg.y("day");
        }
        if (cfg.on("show_day")) digits("date",time.get(Calendar.DAY_OF_MONTH),2,x,y);
    }

    private void pointer(String name,float angle) {
        Bitmap b=images.get(name);
        if (b==null) return;
        canvas.save();
        canvas.translate(cfg.x(name),cfg.y(name));
        canvas.rotate(angle);
        canvas.drawBitmap(b,-b.getWidth()/2f,-b.getHeight()/2f,paint);
        canvas.restore();
    }

    private void clock() {
        int minute=time.get(Calendar.MINUTE), second=time.get(Calendar.SECOND);
        if (analog) {
            pointer("hour_pointer",time.get(Calendar.HOUR)*30+minute*.5f-90);
            pointer("minute_pointer",minute*6+second*.1f-90);
            pointer("second_pointer",second*6+(smooth ? time.get(Calendar.MILLISECOND)*.006f : 0)-90);
        }
        if (!digital) return;
        int x=cfg.x("time"), y=cfg.y("time");
        x=digits("time_hour",time.get(format24 ? Calendar.HOUR_OF_DAY : Calendar.HOUR),2,x,y);
        if (!blink || second%2==0) draw("time_splt",x,y);
        x+=width("time_splt");
        if (cfg.on("need_reset_min")) {
            x=cfg.x("reset_min");
            y=cfg.y("reset_min");
        }
        digits("time_min",minute,2,x,y);
        if (!format24 && cfg.on("show_am_or_pm"))
            cell("am_and_pm",time.get(Calendar.AM_PM),2,cfg.x("am_or_pm"),cfg.y("am_or_pm"));
    }

    private void reading(String name,int value,int alignment,int minimum,boolean percent) {
        if (value<0 || !images.containsKey(name)) return;
        int length=1;
        for (int n=value; n>=10; n/=10) length++;
        length=Math.max(minimum,length);
        int total=length*(width(name)/10)+(percent ? width("power_sign") : 0);
        int x=cfg.x(name)-(alignment==2 ? total/2 : alignment==1 ? total : 0);
        int end=digits(name,value,length,x,cfg.y(name));
        if (percent) draw("power_sign",end,cfg.y(name));
    }

    private void direction(String name,int angle) {
        int index=(int)((angle+22.5f)/45)%8;
        cell(name,index,8,cfg.x(name)-width(name)/16,cfg.y(name));
    }

    private void compass(float bearing) {
        boolean known=!Float.isNaN(bearing);
        pointer("compass",known ? -bearing : 0);
        if (!known || !cfg.on("compass_show_detail_degree")) return;
        int angle=(int)bearing%360;
        String degrees="compass_direction_degree";
        int end=digits(degrees,angle,3,cfg.x(degrees)-3*(width(degrees)/10)/2,cfg.y(degrees));
        draw("compass_direction_degree_unit",end,cfg.y(degrees));
        direction("compass_direction",angle);
        int middle=angle==0 ? 0 : (angle-1)/5*5;
        for (int i=0; i<SCALES.length; i++) {
            String name=SCALES[i];
            int value=(middle+(i-1)*30+360)%360;
            digits(name,value,3,cfg.x(name)-3*(width(name)/10)/2,cfg.y(name));
        }
        direction("compass_direction_2",(middle+330)%360);
        direction("compass_direction_3",(middle+30)%360);
    }

    Bitmap photoPreview() {
        Bitmap result=Bitmap.createBitmap(320,385,Bitmap.Config.ARGB_8888);
        canvas=new Canvas(result);
        canvas.drawBitmap(background,0,0,paint);
        if (cfg.on("show_special_1")) draw("special_1",cfg.x("special"),cfg.y("special"));
        time.setTimeInMillis(System.currentTimeMillis());
        date();
        clock();
        canvas=null;
        return result;
    }

    void render(Canvas c,WatchData data) {
        canvas=c;
        long now=SystemClock.uptimeMillis(), elapsed=now-started;
        time.setTimeInMillis(System.currentTimeMillis());
        if (movie!=null) {
            movie.setTime((int)(elapsed%Math.max(1,movie.duration())));
            movie.draw(c,0,0,paint);
        } else {
            if (now-transition>=FADE_MS) previous=null;
            if (previous!=null) {
                c.drawBitmap(previous,0,0,paint);
                paint.setAlpha((int)((now-transition)*255/FADE_MS));
            }
            c.drawBitmap(background,0,0,paint);
            paint.setAlpha(255);
        }
        if (cfg.on("show_special_1") && cfg.on("special_1_position")) draw("special_1",cfg.x("special"),cfg.y("special"));
        if (frames.length>0) c.drawBitmap(frames[(int)(elapsed/frameInterval%frames.length)],
                cfg.x("action_1"),cfg.y("action_1"),paint);
        if (battery && data.battery>=0) {
            draw(LEVELS[Math.round(data.battery/10f)],cfg.x("power"),cfg.y("power"));
            if (cfg.on("show_power_num")) reading("power_num",data.battery,cfg.get("power_show_type"),1,true);
        }
        if (live!=null && id!=2540) live.draw(c,data,time);
        date();
        clock();
        if (id==2500 || id==2501) {
            Bitmap heartIcon=images.get("heart");
            if (heartIcon!=null) {
                dst.set(235,14,259,36);
                c.drawBitmap(heartIcon,null,dst,paint);
            }
        } else place("heart");
        if (heart) reading("heart_num",data.pulse,cfg.get("heart_show_type"),3,false);
        place("step");
        if (steps && data.steps>=0) {
            if (cfg.on("show_step")) reading("step_num",data.steps,cfg.get("step_show_type"),1,false);
            if (cfg.on("show_kcal")) {
                float km=data.steps*63f/100f/1000f;
                reading("kcal_num",(int)(33f*km*.4f),cfg.get("kcal_show_type"),1,false);
            }
        }
        place("btn_alarm");
        place("btn_music");
        if (live!=null && id==2540) live.draw(c,data,time);
        if (compass) compass(data.bearing);
        if (cfg.on("show_special_1") && !cfg.on("special_1_position")) draw("special_1",cfg.x("special"),cfg.y("special"));
        if (live!=null && (id==2505 || id==2506)) live.compassValues(c,data);
        canvas=null;
    }
}
