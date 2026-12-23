package ru.maxlauncher;

import android.graphics.*;
import java.util.*;

// Дополнительные поля для макетов Tiger_X12. Слои существуют только в памяти
// активной модели. Исходные ресурсы часов остаются без изменений.
final class LiveDial {
    private static final int WHITE=Color.WHITE, BLACK=Color.BLACK, DIM=0xff373739;
    private static final int RED=0xffff1547, LIME=0xffd5fb13, CYAN=0xff00ecdb;
    private static final int[] RAINBOW={0xff6bf2b6,0xffaeff00,0xffffdd00,0xffff7623,0xffff004e,0xff9900ff};
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Bitmap layer=Bitmap.createBitmap(320,385,Bitmap.Config.ARGB_8888);
    private final Canvas c=new Canvas(layer);
    private final Bitmap bg;
    private Bitmap ticks;
    private final int id, accent;
    private final Path path=new Path();
    private final RectF bounds=new RectF();
    private long minute=-1;
    private int revision=-1, lastTilt=Weather.MISSING, lastHeading=-1;
    private String tilt="–°", left="",right="";
    private final boolean red;

    static boolean supported(int id) {
        switch (id) {
            case 2467: case 2468: case 2490: case 2495: case 2500: case 2501:
            case 2505: case 2506: case 2540: return true;
            default: return false;
        }
    }

    LiveDial(int id,Bitmap bg) {
        this.id=id;
        this.bg=bg;
        red=id==2506;
        accent=red ? 0xffff2100 : 0xffff570c;
        if (id==2540) ticks=minuteTicks();
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    // Сохраняем форму делений штатного ободка, включая скруглённые углы.
    private Bitmap minuteTicks() {
        int[] pixels=new int[320*385];
        bg.getPixels(pixels,0,320,0,0,320,385);
        for (int i=0; i<pixels.length; i++) {
            int x=i%320,y=i/320;
            if (x>=28 && x<292 && y>=27 && y<358) pixels[i]=0;
            else {
                int level=Color.red(pixels[i]);
                pixels[i]=Color.argb(level>42 ? 255 : level*5,255,255,255);
            }
        }
        return Bitmap.createBitmap(pixels,320,385,Bitmap.Config.ARGB_8888);
    }

    void draw(Canvas canvas, WatchData data, Calendar time) {
        long stamp=time.getTimeInMillis()/60000;
        if (revision!=data.revision || stamp!=minute) {
            revision=data.revision;
            minute=stamp;
            layer.eraseColor(Color.TRANSPARENT);
            float day=(time.get(Calendar.HOUR_OF_DAY)*60+time.get(Calendar.MINUTE))/1440f;
            switch (id) {
                case 2495: case 2500: case 2501: rim(data,time,day); break;
                case 2505: case 2506: explorer(data,day); break;
                case 2540: modules(data,time,day); break;
                case 2467: tracker(data,day); break;
                case 2468:
                    disk(58,48,30,bg.getPixel(58,48));
                    rings(58,48,25,5,data,day,true);
                    break;
                case 2490:
                    eye(96,149,time.get(Calendar.DAY_OF_WEEK)/7f);
                    eye(224,149,time.get(Calendar.DAY_OF_MONTH)/(float)time.getActualMaximum(Calendar.DAY_OF_MONTH));
                    break;
            }
        }
        canvas.drawBitmap(layer,0,0,null);
    }

    private static float ratio(float n) { return Math.max(0f,Math.min(1f,n)); }
    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
    }
    private void box(int x,int y,int r,int b) {
        fill(BLACK);
        c.drawRect(x,y,r,b,paint);
    }
    private void disk(float x,float y,float radius,int color) {
        fill(color);
        c.drawCircle(x,y,radius,paint);
    }
    private void arc(float x,float y,float r,float start,float span,float w,int color) {
        fill(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(w);
        c.drawArc(x-r,y-r,x+r,y+r,start,span,false,paint);
    }
    private void marker(float x,float y,float radius,float angle,float r,int color) {
        double a=Math.toRadians(angle);
        disk(x+radius*(float)Math.cos(a),y+radius*(float)Math.sin(a),r,color);
    }
    private void text(Canvas target,String value,float x,float y,int size,float angle,int color,float limit) {
        fill(color);
        paint.setTextSize(size);
        float width=paint.measureText(value);
        if (width>limit) paint.setTextSize(size*limit/width);
        target.save();
        target.translate(x,y);
        if (angle!=0) target.rotate(angle);
        target.drawText(value,0,-(paint.ascent()+paint.descent())/2f,paint);
        target.restore();
    }
    private void label(String value,float x,float y,int size,float angle,int color,float limit) {
        text(c,value,x,y,size,angle,color,limit);
    }
    private static String value(int n) { return n<0 ? "–" : Integer.toString(n); }
    private static String temp(int n) { return (n==Weather.MISSING ? "–" : Integer.toString(n))+"°"; }
    private static String uv(int n) { return n==Weather.MISSING ? "–" : Integer.toString(n); }
    private static int kcal(int steps) { return steps<0 ? -1 : (int)(33f*(steps*63f/100f/1000f)*.4f); }

    private void rings(float x,float y,float r,float w,WatchData data,float day,boolean mono) {
        for (int i=0;i<3;i++) {
            float fraction=i==0 ? data.steps/(float)data.goal : i==1 ? data.battery/100f : day;
            int color=mono ? WHITE : red ? accent : i==0 ? RED : i==1 ? LIME : CYAN;
            arc(x,y,r,-90,360,w,color & 0x42ffffff);
            if (fraction>=0) arc(x,y,r,-90,Math.max(.5f,ratio(fraction)*360),w,color);
            r-=w+1;
        }
    }

    // Верхний и нижний край цветных моделей имеют разный оттенок.
    // Закрываем старые подписи только за пределами диска со стрелками.
    private void rim(WatchData d,Calendar t,float day) {
        boolean sphere=id==2495;
        int base=bg.getPixel(160,10);
        int ink=sphere && Color.blue(base)>150 ? 0xfff5ff96 : WHITE;
        c.save();
        path.reset();
        path.addCircle(160,193,141.5f,Path.Direction.CW);
        c.clipOutPath(path);
        fill(base);
        if (!sphere) {
            paint.setShader(new LinearGradient(54,40,245,359,base,bg.getPixel(255,374),Shader.TileMode.CLAMP));
        }
        c.drawRect(0,0,320,385,paint);
        c.restore();
        Weather.Reading w=d.weather;
        float uv=w.uv==Weather.MISSING ? -1 : w.uv/11f;
        gauge(218,34,uv,ink);
        label("UVI",26,116,14,-62,ink,29);
        if (sphere) label(uv(w.uv),54,40,29,-35,ink,51);
        else {
            disk(42,37,8,ink);
            for (int i=0;i<8;i++) marker(42,37,14,i*45,2,ink);
            label(uv(w.uv),72,24,20,-24,ink,34);
        }

        int lo=sphere ? w.low : d.pulse<0 ? -1 : d.lowPulse;
        int hi=sphere ? w.high : d.pulse<0 ? -1 : d.highPulse;
        int current=sphere ? w.temperature : d.pulse;
        boolean known=sphere ? current!=Weather.MISSING && lo!=Weather.MISSING && hi!=Weather.MISSING : current>0;
        gauge(290,34,known ? (hi==lo ? .5f : ratio((current-lo)/(float)(hi-lo))) : -1,ink);
        label(sphere ? temp(lo) : value(lo),195,40,14,15,ink,27);
        label(sphere ? temp(hi) : value(hi),301,122,14,61,ink,28);
        if (sphere) label(temp(current),272,40,28,35,ink,62);
        else label(value(current),277,42,24,35,ink,47);

        String alarm="–:–";
        long delay=d.nextAlarm-t.getTimeInMillis();
        if (delay>0) alarm=android.text.format.DateFormat.format("HH:mm",d.nextAlarm).toString();
        gauge(108,30,delay>0 ? delay/86400000f : -1,ink);
        label(alarm,23,274,14,60,ink,42);
        // В ресурсе кнопки будильника только прозрачная область нажатия.
        float alarmX=sphere ? 52 : 48;
        arc(alarmX,343,15,-90,315,3.6f,ink);
        fill(ink);
        paint.setStrokeWidth(3.8f);
        c.drawLine(alarmX,343,alarmX-3.5f,336,paint);
        disk(alarmX,343,2.5f,ink);
        String metrics=value(kcal(d.steps))+"  •  "+value(d.steps)+"  •  "+value(d.battery)+"%";
        fill(ink);
        paint.setTextSize(15);
        float width=paint.measureText(metrics);
        if (width>119) paint.setTextSize(15*119/width);
        path.reset();
        bounds.set(1,34,319,352);
        path.arcTo(bounds,77,-45);
        c.drawTextOnPath(metrics,path,0,5,paint);
        rings(272,343,17,4,d,day,true);
    }

    private void gauge(float start,float span,float progress,int ink) {
        arc(160,193,156,start,span,11,progress<0 ? 0x88ffffff : ink);
        if (progress<0) return;
        float angle=start+span*ratio(progress);
        marker(160,193,156,angle,8,bg.getPixel(160,10));
        marker(160,193,156,angle,5,ink);
    }

    private void eye(float x,float y,float fraction) {
        if (fraction<1) arc(x,y,34,270+fraction*360,(1-fraction)*360,9,0xc0222222);
    }

    private void tracker(WatchData d,float day) {
        for (int i=0;i<2;i++) {
            float start=i==0 ? 216 : 289;
            float p=i==0 ? d.battery/100f : day;
            arc(160,192,164,start,35,18,BLACK);
            arc(160,192,164,start,35,11,i==0 ? 0xffaded26 : 0xffff9d00);
            if (i==0) {
                float[] hsv={0,.95f,1};
                for (int j=0;j<35;j++) {
                    hsv[0]=147-j*3.9f+(j>22 ? (j-22)*21 : 0);
                    arc(160,192,164,start+j,1,11,Color.HSVToColor(hsv));
                }
            }
            if (p>=0) {
                marker(160,192,164,start+35*ratio(p),8,BLACK);
                marker(160,192,164,start+35*ratio(p),6,i==0 ? WHITE : 0xffff9d00);
            }
        }
        for (int i=0;i<4;i++) disk(136+i*16,153,6.7f,d.steps*4>=(i+1)*d.goal ? 0xff00ff96 : DIM);
    }

    private void colorScale(float x,float y,float radius,float w,float fraction) {
        arc(x,y,radius,150,240,w,DIM);
        if (fraction<0) return;
        paint.setColor(WHITE);
        if (red) paint.setColor(accent);
        else {
            SweepGradient sweep=new SweepGradient(x,y,RAINBOW,new float[]{0,.13f,.27f,.4f,.54f,.67f});
            Matrix matrix=new Matrix();
            matrix.setRotate(150,x,y);
            sweep.setLocalMatrix(matrix);
            paint.setShader(sweep);
        }
        c.drawArc(x-radius,y-radius,x+radius,y+radius,150,240,false,paint);
        float angle=150+240*ratio(fraction);
        marker(x,y,radius,angle,w*.52f,BLACK);
        marker(x,y,radius,angle,w*.32f,WHITE);
    }

    private void modules(WatchData d,Calendar time,float day) {
        c.save();
        c.clipOutRect(28,27,292,358);
        c.drawColor(BLACK);
        fill(WHITE);
        paint.setAlpha(82);
        c.drawBitmap(ticks,0,0,paint);
        if (d.battery>0) {
            path.reset();
            path.moveTo(160,192);
            bounds.set(-160,-128,480,512);
            path.arcTo(bounds,-90,Math.min(359.99f,3.6f*d.battery));
            path.close();
            c.clipPath(path);
            c.drawBitmap(ticks,0,0,null);
        }
        c.restore();
        disk(70,61,35,BLACK);
        rings(70,61,29,8,d,day,false);
        c.save();
        c.clipOutRect(234,81,267,94);
        arc(250,61,29,130,280,15,BLACK);
        colorScale(250,61,29,8,time.get(Calendar.DAY_OF_MONTH)/(float)time.getActualMaximum(Calendar.DAY_OF_MONTH));
        c.restore();
        box(29,206,291,270);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i=0;i<7;i++) {
            int x=53+i*36;
            int n=d.week==null ? -1 : d.week[i];
            fill(0xff28282c);
            c.drawRoundRect(x-5,208,x+5,268,5,5,paint);
            if (n<0) continue;
            float height=10+50*ratio(n/(float)d.goal);
            fill(WHITE);
            paint.setShader(new LinearGradient(0,208,0,268,new int[]{0xffff008e,0xffffe72b,0xff14ffb2},null,Shader.TileMode.CLAMP));
            c.drawRoundRect(x-5,268-height,x+5,268,5,5,paint);
            disk(x,273-height,4,0xff74fbe4);
        }
    }

    private void explorer(WatchData d,float day) {
        int ink=red ? accent : WHITE;
        Weather.Reading w=d.weather;
        box(0,0,113,111);
        box(211,0,320,40);
        box(283,0,320,50);
        box(23,273,112,352);
        box(126,316,194,341);
        arc(254,310,28,130,280,15,BLACK);
        box(232,295,276,322);
        box(24,181,300,229);
        box(25,229,294,259);
        // Сохраняем солнце, пиктограмму заката, метки FT и M и исходную стрелку.
        box(0,47,25,352);
        box(295,47,320,352);
        box(0,316,36,354);
        box(284,316,320,354);
        for (int i=0;i<5;i++) {
            for (int edge=0;edge<2;edge++) {
                int x=8+i*i, y=41-i*5;
                c.save();
                c.translate(edge==0 ? x : 320-x,y);
                c.rotate((edge==0 ? 1 : -1)*(18+i*10));
                boolean full=edge==0 ? d.steps>=d.goal : d.battery>=100;
                fill(full ? ink : DIM);
                c.drawRoundRect(-5,-2,5,2,2,2,paint);
                c.restore();
                c.save();
                c.translate(edge==0 ? x : 320-x,320+i*5);
                c.rotate((edge==0 ? -1 : 1)*(18+i*10));
                fill((edge==0 ? d.steps : d.battery)>0 ? accent : DIM);
                c.drawRoundRect(-5,-2,5,2,2,2,paint);
                c.restore();
            }
        }
        for (int i=0;i<45;i++) {
            int y=47+i*6;
            int length=i%5==0 ? 21 : 11;
            fill(d.steps>=0 && (45-i)*d.goal<=45L*d.steps ? (red ? accent : i>=23 ? accent : WHITE) : DIM);
            c.drawRoundRect(2,y,2+length,y+4,2,2,paint);
            fill(d.battery>=0 && (45-i)*100<=45*d.battery ? (red ? accent : i>=23 ? accent : WHITE) : DIM);
            c.drawRoundRect(318-length,y,318,y+4,2,2,paint);
        }

        long metres=d.steps<0 ? -1 : Math.round(d.steps*.63);
        long feet=d.steps<0 ? -1 : Math.round(d.steps*.63/.3048);
        label(feet<0 ? "–" : Long.toString(feet),56,22,13,-25,ink,49);
        label(metres<0 ? "–" : Long.toString(metres),264,22,13,25,ink,49);
        float range=w.high==Weather.MISSING || w.low==Weather.MISSING || w.temperature==Weather.MISSING
                ? -1 : w.high==w.low ? .5f : (w.temperature-w.low)/(float)(w.high-w.low);
        colorScale(67,76,32,10,range);
        label(temp(w.temperature),67,72,23,0,ink,52);
        label(w.low==Weather.MISSING ? "–" : Integer.toString(w.low),52,99,12,0,red ? accent : 0xff75fa77,29);
        label(w.high==Weather.MISSING ? "–" : Integer.toString(w.high),83,99,12,0,accent,29);
        rings(68,309,29,8,d,day,false);
        label(w.sunset,160,324,14,0,ink,63);
        colorScale(254,310,28,9,w.uv==Weather.MISSING ? -1 : w.uv/11f);
        label(uv(w.uv),254,309,19,0,ink,40);
        for (int x=28,i=0;x<=292;x+=11,i++) {
            fill(ink);
            c.drawRoundRect(x-1,230+(i%3==0 ? 0 : 9),x+1,254,1,1,paint);
        }
    }

    void compassValues(Canvas canvas,WatchData d) {
        if (lastTilt!=d.tilt) {
            lastTilt=d.tilt;
            tilt=temp(lastTilt);
        }
        text(canvas,tilt,274,198,19,0,accent,51);
        if (Float.isNaN(d.bearing)) {
            text(canvas,"–°",64,198,19,0,accent,47);
            return;
        }
        int a=(int)d.bearing;
        int middle=a==0 ? 0 : (a-1)/5*5;
        if (lastHeading!=middle) {
            lastHeading=middle;
            left=Integer.toString((middle+300)%360);
            right=Integer.toString((middle+60)%360);
        }
        int faded=red ? 0xffa62215 : 0xffa5a5a5;
        text(canvas,left,35,222,12,0,faded,25);
        text(canvas,right,282,222,12,0,faded,25);
    }
}
