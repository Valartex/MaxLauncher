package ru.maxlauncher;

import android.content.Context;
import android.graphics.*;
import android.text.*;
import android.util.AttributeSet;
import android.view.*;
import android.widget.OverScroller;
import java.util.List;

public final class AppGrid extends ViewGroup {
    private final HomeActivity home;
    private final OverScroller scroller;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final int slop;
    private static final int PAGE_SIZE = 9;
    private int page, calls, messages;
    private boolean dragging, loaded, multi;
    private float startY, startX;
    private long started;

    public AppGrid(Context context, AttributeSet attrs) {
        super(context, attrs);
        home = (HomeActivity) context;
        scroller = new OverScroller(context,new android.view.animation.DecelerateInterpolator(1.25f));
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        text.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
    }

    void display(List<Catalog.App> apps, boolean firstPage) {
        scroller.forceFinished(true);
        loaded = true;
        removeAllViews();
        for (Catalog.App app : apps) addView(new Tile(app));
        page = firstPage ? 0 : Math.min(page, pages()-1);
        scrollTo(page*getWidth(),0);
        requestLayout();
        invalidate();
    }

    void setCounts(int missed, int unread) {
        if (calls == missed && messages == unread) return;
        calls = missed;
        messages = unread;
        invalidateTiles();
    }

    private int pages() { return Math.max(1, (getChildCount()+PAGE_SIZE-1)/PAGE_SIZE); }

    void turnPage(int direction) {
        int target = page + direction;
        if (!dragging && target >= 0 && target < pages()) go(target,true);
    }

    void go(int target, boolean animated) {
        scroller.forceFinished(true);
        page = Math.max(0, Math.min(pages()-1, target));
        int x = page*getWidth();
        if (animated && x != getScrollX()) {
            scroller.startScroll(getScrollX(),0,x-getScrollX(),0,235);
            postInvalidateOnAnimation();
        } else slide(x);
    }

    private void slide(int x) {
        scrollTo(x,0);
        if (getWidth()==0) return;
        float offset = (float)x/getWidth();
        for (int i=0; i<getChildCount(); i++) {
            View child = getChildAt(i);
            float d = Math.min(1,Math.abs(i/PAGE_SIZE-offset));
            child.setAlpha(1-.46f*d);
            child.setScaleX(1-.14f*d);
            child.setScaleY(1-.14f*d);
        }
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            slide(scroller.getCurrX());
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onMeasure(int width, int height) {
        int w = MeasureSpec.getSize(width), h = MeasureSpec.getSize(height);
        setMeasuredDimension(w,h);
        for (int i=0;i<getChildCount();i++) {
            Tile tile = (Tile)getChildAt(i);
            tile.place(i,w,h);
            tile.measure(MeasureSpec.makeMeasureSpec(tile.area.width(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(tile.area.height(), MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i=0;i<getChildCount();i++) {
            Tile tile = (Tile)getChildAt(i);
            Rect a = tile.area;
            tile.layout(a.left,a.top,a.right,a.bottom);
        }
        if (scroller.isFinished()) slide(page*getWidth());
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int w=getWidth(),h=getHeight();
        if (loaded && getChildCount()==0) {
            text.setColor(Color.WHITE);
            text.setTextSize(w*.06f);
            canvas.drawText(home.getString(R.string.empty),w/2f,h*.46f,text);
            text.setColor(HomeActivity.ACCENT);
            text.setTextSize(w*.049f);
            canvas.drawText(home.getString(R.string.empty_hint),w/2f,h*.56f,text);
        } else if (pages()>1 && w>0) {
            float x = getScrollX()+w*.34f, length=w*.32f, segment=length/pages();
            paint.setColor(0xff30353c);
            canvas.drawRoundRect(x,h-13,x+length,h-9,2,2,paint);
            paint.setColor(HomeActivity.ACCENT);
            x += segment*getScrollX()/w;
            canvas.drawRoundRect(x,h-13,x+segment,h-9,2,2,paint);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            if (!scroller.isFinished()) go(page,false);
            dragging=multi=false;
            startX=e.getX();
            startY=e.getY();
            started=e.getEventTime();
        }
        if (action==MotionEvent.ACTION_POINTER_DOWN) multi=true;
        return super.dispatchTouchEvent(e);
    }

    private boolean moved(MotionEvent e) {
        return multi || Math.abs(startY-e.getY())>slop || Math.abs(startX-e.getX())>slop;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        return multi || (e.getActionMasked()==MotionEvent.ACTION_MOVE && moved(e));
    }

    // Нажатия обрабатывают сами значки. Контейнер отвечает за прокрутку.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        int action=e.getActionMasked();
        if (!dragging && (multi || (action==MotionEvent.ACTION_MOVE && moved(e)))) {
            cancelLongPress();
            setPressed(false);
            dragging=true;
        }
        if (!dragging) return super.onTouchEvent(e);
        float dx=e.getX()-startX, dy=e.getY()-startY;
        int w=getWidth();
        if (action==MotionEvent.ACTION_MOVE && !multi) {
            slide(Math.max(0, Math.min((pages()-1)*w, page*w-Math.round(dx))));
        } else if (action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
            dragging=false;
            boolean release=action==MotionEvent.ACTION_UP && !multi;
            if (release && page==0 && dx>w*.21f && dx>Math.abs(dy)) {
                go(0,false);
                home.showClock();
            } else {
                boolean quick=e.getEventTime()-started<350;
                boolean turn=release && Math.abs(dx)>Math.abs(dy) && Math.abs(dx)>w*(quick?.10f:.24f);
                go(page+(turn ? (dx<0 ? 1 : -1) : 0),true);
            }
        }
        return true;
    }

    private void invalidateTiles() {
        for (int i=0;i<getChildCount();++i) getChildAt(i).invalidate();
    }

    private final class Tile extends View {
        final Catalog.App app;
        final Rect area=new Rect(), icon=new Rect();
        float font;
        String label;
        boolean waiting;

        Tile(Catalog.App app) {
            super(home);
            this.app=app;
            setContentDescription(app.label);
            setFocusable(false);
            setOnClickListener(v -> home.launch(app));
            // После удержания не запускаем приложение при отпускании пальца.
            setHapticFeedbackEnabled(false);
            setOnLongClickListener(v -> true);
        }

        void place(int i,int w,int h) {
            int pos=i%PAGE_SIZE;
            float dx=w*.31f, dy=h*.30f;
            float cx=w*.5f+(pos%3-1)*dx+i/PAGE_SIZE*w;
            float cy=h*.488f+(pos/3-1)*dy;
            int size=Math.round(Math.min(dx*.81f,dy*.71f));
            area.set(Math.round(cx-dx/2),Math.round(cy-dy/2),Math.round(cx+dx/2),Math.round(cy+dy/2));
            int x=(area.width()-size)/2;
            int y=(area.height()-size)/2-Math.round(dy*.10f);
            icon.set(x,y,x+size,y+size);
            font=Math.min(w*.047f,dy*.136f);
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(font);
            label=TextUtils.ellipsize(app.label,text,dx-5,TextUtils.TruncateAt.END).toString();
        }

        @Override protected void dispatchSetPressed(boolean pressed) { invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            int s = icon.width();
            float cx = icon.exactCenterX(), cy = icon.exactCenterY();
            Bitmap image = home.catalog.cached(app);
            if (image == null) {
                paint.setColor(0xff202631);
                canvas.drawCircle(cx, cy, s*.50f, paint);
                if (!waiting && !home.catalog.worker.isShutdown()) {
                    waiting = true;
                    home.catalog.worker.execute(() -> {
                        home.catalog.icon(app);
                        home.runOnUiThread(() -> { waiting = false; invalidate(); });
                    });
                }
            } else {
                paint.setColor(Color.WHITE);
                canvas.drawBitmap(image, null, icon, paint);
            }
            if (isPressed()) {
                paint.setColor(0x66000000);
                canvas.drawCircle(cx, cy, s*.50f, paint);
            }
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(font);
            canvas.drawText(label, cx, icon.bottom+font*1.16f, text);
            String pkg = app.component.getPackageName();
            int count = pkg.equals(home.catalog.phone) ? calls : pkg.equals(home.catalog.sms) ? messages : 0;
            if (count > 0) {
                float x = cx+s*.32f, y = cy-s*.32f;
                float radius = s * .174f;
                paint.setColor(Color.BLACK);
                canvas.drawCircle(x, y, radius+2, paint);
                paint.setColor(0xffef354f);
                canvas.drawCircle(x, y, radius, paint);
                text.setColor(Color.WHITE);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setTextSize(radius * (count > 99 ? .86f : 1.16f));
                canvas.drawText(count > 99 ? "99+" : String.valueOf(count), x,
                        y-(text.ascent()+text.descent())/2, text);
            }
        }
    }
}
