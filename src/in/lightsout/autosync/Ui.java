package in.lightsout.autosync;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Design system (v1.1.0) — React Bits-style effects recreated natively in Java.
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
        if(target<=0){ t.setText("0"+suffix); return; }
        ValueAnimator a=ValueAnimator.ofFloat(0f,1f);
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
}
