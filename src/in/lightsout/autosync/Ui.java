package in.lightsout.autosync;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Design system (v1.1.2) — React Bits-style effects recreated natively in Java.
 * v1.1.1 added manual swipe paging, custom-drawn icons and the storage ring.
 * Tokens: 8-point spacing grid, 4-step type scale, layered glass, ambient light.
 * No React/WebView, no blur: translucent gradients + highlight strokes keep 60fps
 * and the APK small. Reusable as the app grows: every screen builds from these.
 */
final class Ui {
    private Ui(){}

    // ---- Spacing: 8-point grid (4 = micro) ----
    static final int S1=4, S2=8, S3=16, S4=24, S5=32, S6=40, S7=48, S8=64;
    /** Snap any legacy dp value onto the 8pt grid (4pt micro steps). */
    static int grid(int v){ return Math.max(S1, Math.round(v/4f)*4); }

    // ---- Type scale: exactly four sizes app-wide ----
    static final int DISPLAY=40, TITLE=20, BODY=15, CAPTION=12;
    static int type(int legacy){
        if(legacy>=28) return DISPLAY;
        if(legacy>=17) return TITLE;
        if(legacy>=14) return BODY;
        return CAPTION;
    }

    // ---- Colour / ambient palette ----
    static final int BG=0xFF070D0C, TEAL=0xFF5EEAD4, MINT=0xFF34D399,
        DEEP=0xFF0F766E, TEXT=0xFFF2F5F4, MUTED=0xFF9DB3AD;

    static int dp(Context c,int v){
        return (int)(grid(v)*c.getResources().getDisplayMetrics().density);
    }

    /** Layered glass: translucent vertical gradient + 1dp highlight edge. */
    static GradientDrawable glass(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xE61B2926,0xD9111B19});
        g.setCornerRadius(dp(c,radiusDp));
        g.setStroke(Math.max(1,dp(c,1)/2),0x335EEAD4);
        return g;
    }
    /** Recessed glass (inputs, chips, stat cards). */
    static GradientDrawable glassDeep(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xCC0D1715,0xCC0A1210});
        g.setCornerRadius(dp(c,radiusDp));
        g.setStroke(Math.max(1,dp(c,1)/2),0x245EEAD4);
        return g;
    }
    /** Primary action: teal→mint gradient with soft top highlight. */
    static GradientDrawable primary(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{TEAL,MINT});
        g.setCornerRadius(dp(c,radiusDp));
        g.setStroke(Math.max(1,dp(c,1)/2),0x66FFFFFF);
        return g;
    }
    /** App background: deep ambient vertical wash. */
    static GradientDrawable ambientBg(){
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF0A1512,BG,0xFF050908});
    }

    /** Press micro-interaction: quick scale-down, spring back (React Bits feel). */
    static void pressable(View v){
        v.setOnTouchListener((view,ev)->{
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start(); break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(new DecelerateInterpolator()).start(); break;
            }
            return false; // keep click handling
        });
    }

    /** Card entrance: fade + rise, staggered by index. */
    static void enter(View v,int index){
        v.setAlpha(0f); v.setTranslationY(24f);
        v.animate().alpha(1f).translationY(0f)
            .setStartDelay(Math.min(index,8)*45L).setDuration(320)
            .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Count-up for the hero's one key number. */
    static void countUp(TextView t,long target,String suffix){
        Object prev=t.getTag();
        if(prev instanceof ValueAnimator) ((ValueAnimator)prev).cancel();
        if(target<=0){ t.setText("0"+suffix); return; }
        ValueAnimator a=ValueAnimator.ofFloat(0f,1f);
        t.setTag(a);
        a.setDuration(700); a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an->{
            float f=(Float)an.getAnimatedValue();
            t.setText(String.format(java.util.Locale.US,"%,d",Math.round(target*f))+suffix);
        });
        a.start();
    }

    /**
     * Full-bleed hero with ambient light: slow aurora radial glows + a periodic
     * shine sweep, drawn on Canvas behind the hero content. Animation pauses
     * automatically when detached/off-screen; gradients are cheap (no blur).
     */
    static class HeroView extends LinearLayout {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator anim; private float phase=0f;

        HeroView(Context c){
            super(c); setOrientation(VERTICAL); setWillNotDraw(false);
            setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF0C201B,0xFF081310,BG}));
        }
        protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            anim=ValueAnimator.ofFloat(0f,1f);
            anim.setDuration(9000); anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.addUpdateListener(a->{ phase=(Float)a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        protected void onDetachedFromWindow(){
            if(anim!=null){ anim.cancel(); anim=null; }
            super.onDetachedFromWindow();
        }
        protected void onDraw(Canvas cv){
            super.onDraw(cv);
            int w=getWidth(), h=getHeight(); if(w==0||h==0) return;
            float d=getResources().getDisplayMetrics().density;
            // ambient aurora glows drifting slowly
            glow(cv,w*0.82f+phase*40*d,h*0.05f,w*0.75f,0x665EEAD4);
            glow(cv,w*0.08f-phase*30*d,h*0.55f,w*0.65f,0x4034D399);
            glow(cv,w*0.55f,h*1.05f,w*0.8f,0x2E0F766E);
            // shine sweep across the hero
            float sx=(phase*1.6f-0.3f)*w;
            paint.setShader(new android.graphics.LinearGradient(sx-90*d,0,sx+90*d,0,
                new int[]{0x00FFFFFF,0x14FFFFFF,0x00FFFFFF},
                new float[]{0f,0.5f,1f},Shader.TileMode.CLAMP));
            cv.drawRect(0,0,w,h,paint);
            paint.setShader(null);
        }
        private void glow(Canvas cv,float x,float y,float r,int color){
            paint.setShader(new RadialGradient(x,y,r,
                new int[]{color,0x00000000},new float[]{0f,1f},Shader.TileMode.CLAMP));
            cv.drawCircle(x,y,r,paint);
            paint.setShader(null);
        }
    }

    /** Active-tab pill behind the bottom nav (slides with swipe progress). */
    static GradientDrawable navIndicator(Context c){
        GradientDrawable g=new GradientDrawable();
        g.setColor(0x2E2EE6B8);
        g.setCornerRadius(dp(c,24));
        g.setStroke(Math.max(1,dp(c,1)/2),0x405EEAD4);
        return g;
    }

    /**
     * Custom-drawn icons (24-unit grid, Canvas paths). No emoji, no icon font:
     * every glyph is stroked/filled here so nav, cards and rows stay crisp and
     * fixed-size at any density.
     */
    static class IconView extends View {
        static final int OVERVIEW=0, ACTIVITY=1, FOLDER=2, MORE=3, UP=4, DOWN=5,
            CHECK=6, WARN=7, TRASH=8, PAUSE=9, BLOCK=10, SYNC=11, SCAN=12,
            INFO=13, CLOUD=14, PHONE=15, FOLDER_FILL=16, FILTER=17;
        private final int kind; private int color;
        private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
        IconView(Context c,int kind,int color){
            super(c); this.kind=kind; this.color=color;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND); stroke.setStrokeJoin(Paint.Join.ROUND);
            fill.setStyle(Paint.Style.FILL);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void setColor(int c){ if(c!=color){ color=c; invalidate(); } }
        protected void onDraw(Canvas cv){
            float u=Math.min(getWidth(),getHeight())/24f;
            if(u<=0) return;
            cv.save();
            cv.translate((getWidth()-24*u)/2f,(getHeight()-24*u)/2f);
            cv.scale(u,u);
            stroke.setColor(color); fill.setColor(color);
            stroke.setStrokeWidth(1.8f);
            Path p=new Path();
            switch(kind){
                case OVERVIEW:
                    roundRect(cv,3,3,11,11); roundRect(cv,13,3,21,11);
                    roundRect(cv,3,13,11,21); roundRect(cv,13,13,21,21); break;
                case ACTIVITY:
                    p.moveTo(4,7); p.lineTo(17,7); p.moveTo(13,3); p.lineTo(17,7); p.lineTo(13,11);
                    p.moveTo(20,17); p.lineTo(7,17); p.moveTo(11,13); p.lineTo(7,17); p.lineTo(11,21);
                    cv.drawPath(p,stroke); break;
                case FOLDER:
                    p.moveTo(3,19); p.lineTo(3,7); p.quadTo(3,5,5,5); p.lineTo(9,5);
                    p.lineTo(11,7); p.lineTo(19,7); p.quadTo(21,7,21,9); p.lineTo(21,17);
                    p.quadTo(21,19,19,19); p.lineTo(5,19); p.quadTo(3,19,3,17); p.close();
                    cv.drawPath(p,stroke); break;
                case MORE:
                    cv.drawCircle(5,12,1.8f,fill); cv.drawCircle(12,12,1.8f,fill);
                    cv.drawCircle(19,12,1.8f,fill); break;
                case UP:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(12,19); p.lineTo(12,5); p.moveTo(5,12); p.lineTo(12,5); p.lineTo(19,12);
                    cv.drawPath(p,stroke); break;
                case DOWN:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(12,5); p.lineTo(12,19); p.moveTo(5,12); p.lineTo(12,19); p.lineTo(19,12);
                    cv.drawPath(p,stroke); break;
                case CHECK:
                    stroke.setStrokeWidth(2.4f);
                    p.moveTo(4,12.5f); p.lineTo(9.5f,18); p.lineTo(20,6);
                    cv.drawPath(p,stroke); break;
                case WARN:
                    p.moveTo(12,4); p.lineTo(21,20); p.lineTo(3,20); p.close();
                    cv.drawPath(p,stroke);
                    p.reset(); p.moveTo(12,10); p.lineTo(12,15); cv.drawPath(p,stroke);
                    cv.drawCircle(12,17.6f,1f,fill); break;
                case TRASH:
                    p.moveTo(4,7); p.lineTo(20,7);
                    p.moveTo(9,7); p.lineTo(9,4); p.lineTo(15,4); p.lineTo(15,7);
                    p.moveTo(6,7); p.lineTo(7,20); p.lineTo(17,20); p.lineTo(18,7);
                    p.moveTo(10,11); p.lineTo(10,17); p.moveTo(14,11); p.lineTo(14,17);
                    cv.drawPath(p,stroke); break;
                case PAUSE:
                    cv.drawRoundRect(new RectF(6.5f,5,9.5f,19),1.5f,1.5f,fill);
                    cv.drawRoundRect(new RectF(14.5f,5,17.5f,19),1.5f,1.5f,fill); break;
                case BLOCK:
                    cv.drawCircle(12,12,8.5f,stroke);
                    p.moveTo(6,6); p.lineTo(18,18); cv.drawPath(p,stroke); break;
                case SYNC:
                    cv.drawArc(new RectF(5,5,19,19),-35,295,false,stroke);
                    p.moveTo(18.6f,4.6f); p.lineTo(18.2f,9); p.lineTo(14.2f,7.2f);
                    cv.drawPath(p,stroke); break;
                case SCAN:
                    cv.drawCircle(11,11,6.5f,stroke);
                    p.moveTo(16,16); p.lineTo(21,21); cv.drawPath(p,stroke); break;
                case INFO:
                    cv.drawCircle(12,12,9,stroke);
                    cv.drawCircle(12,8,1.1f,fill);
                    p.moveTo(12,11.5f); p.lineTo(12,16.5f); cv.drawPath(p,stroke); break;
                case CLOUD:
                    cv.drawCircle(9,14.5f,4.5f,fill); cv.drawCircle(14.5f,11,5,fill);
                    cv.drawCircle(17.5f,14.5f,3.5f,fill);
                    cv.drawRect(7,13.5f,19,18.5f,fill); break;
                case PHONE:
                    cv.drawRoundRect(new RectF(7,3,17,21),2.5f,2.5f,stroke);
                    p.moveTo(10.5f,18.2f); p.lineTo(13.5f,18.2f); cv.drawPath(p,stroke); break;
                case FOLDER_FILL: {
                    fill.setColor(0xCC0E9F7A);
                    p.moveTo(2,9); p.lineTo(2,6); p.quadTo(2,4,4,4); p.lineTo(8.5f,4);
                    p.lineTo(10.5f,6.5f); p.lineTo(20,6.5f); p.quadTo(22,6.5f,22,8.5f);
                    p.lineTo(22,9); p.close(); cv.drawPath(p,fill);
                    Path front=new Path();
                    front.moveTo(2,9); front.lineTo(22,9); front.lineTo(20.4f,18.1f);
                    front.quadTo(20.1f,20,18.4f,20); front.lineTo(5.2f,20);
                    front.quadTo(3.6f,20,3.2f,18.5f); front.close();
                    fill.setShader(new LinearGradient(2,9,22,20,
                        new int[]{0xFF7DFFD4,0xFF0E9F7A},null,Shader.TileMode.CLAMP));
                    cv.drawPath(front,fill); fill.setShader(null);
                    stroke.setColor(0xFF03251C); stroke.setStrokeWidth(1.4f);
                    p.reset();
                    p.moveTo(8.5f,13); p.lineTo(15.5f,13);
                    p.moveTo(13.5f,11); p.lineTo(15.5f,13); p.lineTo(13.5f,15);
                    p.moveTo(15.5f,16.8f); p.lineTo(8.5f,16.8f);
                    p.moveTo(10.5f,14.8f); p.lineTo(8.5f,16.8f); p.lineTo(10.5f,18.8f);
                    cv.drawPath(p,stroke); break; }
                case FILTER:
                    p.moveTo(4,5); p.lineTo(20,5); p.lineTo(13.5f,12.5f);
                    p.lineTo(13.5f,19); p.lineTo(10.5f,17.5f); p.lineTo(10.5f,12.5f);
                    p.close(); cv.drawPath(p,stroke); break;
            }
            cv.restore();
        }
        private void roundRect(Canvas cv,float l,float t,float r,float b){
            cv.drawRoundRect(new RectF(l,t,r,b),2,2,stroke);
        }
    }

    /**
     * Cloud storage ring (variant B): gradient arc, animated sweep the first
     * time it becomes visible. Centre label is overlaid by the caller.
     */
    static class RingView extends View {
        private float target=0f, shown=0f; private boolean animated=false;
        private ValueAnimator anim;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        RingView(Context c){ super(c); paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND); }
        void setFraction(float f){
            target=Math.max(0f,Math.min(1f,f));
            if(isShown()) startSweep(); else { shown=0f; animated=false; invalidate(); }
        }
        private void startSweep(){
            if(animated){ shown=target; invalidate(); return; }
            animated=true;
            if(anim!=null) anim.cancel();
            anim=ValueAnimator.ofFloat(0f,target);
            anim.setDuration(900); anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(a->{ shown=(Float)a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        protected void onAttachedToWindow(){
            super.onAttachedToWindow();
            if(isShown()) startSweep();
        }
        protected void onVisibilityChanged(View changed,int visibility){
            super.onVisibilityChanged(changed,visibility);
            if(visibility==VISIBLE&&isShown()) startSweep();
        }
        protected void onDetachedFromWindow(){
            if(anim!=null){ anim.cancel(); anim=null; }
            super.onDetachedFromWindow();
        }
        protected void onDraw(Canvas cv){
            int w=getWidth(),h=getHeight(); if(w==0||h==0) return;
            float d=getResources().getDisplayMetrics().density;
            float strokeW=12*d, pad=strokeW/2f+2*d;
            RectF rect=new RectF(pad,pad,w-pad,h-pad);
            // Calm ring (v1.1.2, user-approved preview): filled arc solid
            // #0e9f7a, slightly darker/richer than pale unfilled #33544c.
            // No gradient, glow or shimmer.
            paint.setStrokeWidth(strokeW); paint.setShader(null);
            paint.setColor(0xFF33544C);
            cv.drawArc(rect,0,360,false,paint);
            if(shown>0f){
                paint.setColor(0xFF0E9F7A);
                cv.drawArc(rect,-90,Math.max(10f,360f*shown),false,paint);
            }
        }
    }

    /**
     * Manual tab pager: drag-follow + snap/fling between full-screen pages.
     * Direction lock keeps vertical scrolling in pages untouched; the bottom
     * nav indicator is driven from onProgress. No AndroidX/ViewPager.
     */
    static class Pager extends FrameLayout {
        interface Listener {
            boolean canSwipe();
            void onDragStart(int neighbor);
            void onProgress(float progress);
            void onSettled(int index);
        }
        private Listener listener;
        private int current=0, pending=-1, animSettle=-1;
        private float offset=0f, downX=0f, downY=0f;
        private boolean dragging=false, decided=false, vertical=false, animating=false;
        private int pointerId=-1;
        private VelocityTracker velocity;
        private final int touchSlop; private final float density;
        private ValueAnimator animator;

        Pager(Context c){
            super(c);
            touchSlop=ViewConfiguration.get(c).getScaledTouchSlop();
            density=c.getResources().getDisplayMetrics().density;
        }
        void setListener(Listener l){ listener=l; }
        int current(){ return current; }
        boolean isAnimating(){ return animating; }

        void setCurrent(int index){
            ValueAnimator a=animator; animator=null;
            if(a!=null) a.cancel();
            animating=false; dragging=false; pending=-1; offset=0f; current=index;
            for(int i=0;i<getChildCount();i++){
                View v=getChildAt(i);
                v.setTranslationX(0f);
                v.setVisibility(i==index?VISIBLE:GONE);
            }
            if(listener!=null) listener.onProgress(index);
        }

        /** Slide to a tab (nav tap); direction follows index order. */
        void goTo(int index){
            int w=getWidth();
            if(index==current){ setCurrent(index); return; }
            if(w==0){ settle(index); return; }
            finishAnimation();
            if(index==current){ setCurrent(index); return; }
            pending=index;
            View target=getChildAt(index);
            target.setVisibility(VISIBLE);
            int dir=index>current?1:-1;
            offset=0f; apply();
            animateTo(-dir*w,index);
        }

        private void finishAnimation(){
            if(animator==null||!animating) return;
            ValueAnimator a=animator; animator=null; a.cancel();
            settle(animSettle>=0?animSettle:current);
        }

        public boolean onInterceptTouchEvent(MotionEvent ev){
            if(listener!=null&&!listener.canSwipe()) return false;
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(animating) return true; // swallow taps mid-slide
                    downX=ev.getX(); downY=ev.getY(); pointerId=ev.getPointerId(0);
                    decided=false; vertical=false; dragging=false;
                    recycleVelocity(); velocity=VelocityTracker.obtain();
                    velocity.addMovement(ev);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    if(vertical||pointerId<0) return false;
                    int idx=ev.findPointerIndex(pointerId);
                    if(idx<0) return false;
                    if(velocity!=null) velocity.addMovement(ev);
                    float dx=ev.getX(idx)-downX, dy=ev.getY(idx)-downY;
                    if(Math.abs(dx)>touchSlop&&Math.abs(dx)>Math.abs(dy)*1.3f){
                        decided=true; dragging=true;
                        int neighbor=dx<0?current+1:current-1;
                        if(listener!=null&&neighbor>=0&&neighbor<getChildCount())
                            listener.onDragStart(neighbor);
                        if(getParent()!=null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    if(Math.abs(dy)>touchSlop&&Math.abs(dy)>=Math.abs(dx)) vertical=true;
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    recycleVelocity(); pointerId=-1;
                    return false;
            }
            return false;
        }

        public boolean onTouchEvent(MotionEvent ev){
            if(animating&&!dragging) return true;
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    downX=ev.getX(); downY=ev.getY(); pointerId=ev.getPointerId(0);
                    recycleVelocity(); velocity=VelocityTracker.obtain();
                    velocity.addMovement(ev);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if(!dragging) return true;
                    int idx=ev.findPointerIndex(pointerId);
                    if(idx<0) return true;
                    if(velocity!=null) velocity.addMovement(ev);
                    float dx=ev.getX(idx)-downX, w=getWidth();
                    if(w==0) return true;
                    boolean atEdge=(current==0&&dx>0)||(current==getChildCount()-1&&dx<0);
                    offset=atEdge?dx*0.35f:Math.max(-w,Math.min(w,dx));
                    apply();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if(!dragging){ recycleVelocity(); return true; }
                    dragging=false;
                    float vx=0f;
                    if(velocity!=null&&ev.getActionMasked()==MotionEvent.ACTION_UP){
                        velocity.computeCurrentVelocity(1000);
                        vx=velocity.getXVelocity(pointerId);
                    }
                    recycleVelocity(); pointerId=-1;
                    int w=getWidth(); if(w==0){ settle(current); return true; }
                    int target=current;
                    float fling=420f*density;
                    if(vx<-fling&&current<getChildCount()-1) target=current+1;
                    else if(vx>fling&&current>0) target=current-1;
                    else if(offset<-w*0.3f&&current<getChildCount()-1) target=current+1;
                    else if(offset>w*0.3f&&current>0) target=current-1;
                    pending=target==current?-1:target;
                    float to=target==current?0f:(target>current?-w:w);
                    animateTo(to,target);
                    return true;
                }
            }
            return true;
        }

        private void apply(){
            int w=getWidth(); if(w==0) return;
            int neighbor=pending>=0?pending:(offset<0?current+1:current-1);
            for(int i=0;i<getChildCount();i++){
                View v=getChildAt(i);
                if(i==current){ v.setVisibility(VISIBLE); v.setTranslationX(offset); }
                else if(i==neighbor&&neighbor>=0&&neighbor<getChildCount()){
                    v.setVisibility(VISIBLE);
                    v.setTranslationX(offset+(neighbor>current?w:-w));
                } else { v.setVisibility(GONE); v.setTranslationX(0f); }
            }
            if(listener!=null){
                float p;
                if(pending>=0&&pending!=current)
                    p=current+(pending-current)*(Math.abs(offset)/w);
                else p=current-offset/w; // drag-follow
                listener.onProgress(Math.max(0f,Math.min(getChildCount()-1f,p)));
            }
        }

        private void animateTo(float to,int settleIndex){
            int w=Math.max(1,getWidth());
            animSettle=settleIndex; animating=true;
            ValueAnimator old=animator; animator=null;
            if(old!=null) old.cancel();
            animator=ValueAnimator.ofFloat(offset,to);
            long dur=(long)Math.max(160,Math.min(340,160+220*Math.abs(to-offset)/w));
            animator.setDuration(dur);
            animator.setInterpolator(new DecelerateInterpolator(1.5f));
            animator.addUpdateListener(a->{ offset=(Float)a.getAnimatedValue(); apply(); });
            animator.addListener(new android.animation.AnimatorListenerAdapter(){
                public void onAnimationEnd(android.animation.Animator a){
                    if(animator==a){ animator=null; settle(settleIndex); }
                }
            });
            animator.start();
        }

        private void settle(int index){
            animating=false; dragging=false; pending=-1; animSettle=-1; offset=0f;
            current=index;
            for(int i=0;i<getChildCount();i++){
                View v=getChildAt(i);
                v.setTranslationX(0f);
                v.setVisibility(i==index?VISIBLE:GONE);
            }
            if(listener!=null){ listener.onProgress(index); listener.onSettled(index); }
        }

        private void recycleVelocity(){
            if(velocity!=null){ velocity.recycle(); velocity=null; }
        }
        protected void onDetachedFromWindow(){
            ValueAnimator a=animator; animator=null;
            if(a!=null) a.cancel();
            recycleVelocity();
            super.onDetachedFromWindow();
        }
    }
}
