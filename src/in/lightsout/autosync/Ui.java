package in.lightsout.autosync;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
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
 * Design system (v1.3.0) — Earthy Minimal, 1:1 with earthy-preview.html.
 * Deep green #2E3A2F, sage #6B7F5B, sand #D9C9B2, terracotta #C96F4F,
 * cream #F8F6EE; dark green-charcoal. Flat cards, thin borders, 8-point
 * grid, four-step type scale, original hand-drawn icons, multi-colour
 * accents rotated across tiles/icons/bars. Tokens are semantic and mutable
 * so System/Light/Dark repoints every
 * component without touching screens. Native Java only: no AndroidX/Material.
 */
final class Ui {
    private Ui(){}

    // ---- Spacing: 8-point grid (4 = micro) ----
    static final int S1=4, S2=8, S3=16, S4=24, S5=32, S6=40, S7=48, S8=64;
    /** Preview spacing is literal (18/13/14dp…): no grid snapping. */
    static int grid(int v){ return v; }

    // ---- Type scale: exactly four sizes app-wide ----
    static final int DISPLAY=32, TITLE=20, BODY=15, CAPTION=12;
    /** Preview type sizes are literal (11.5–30sp at call sites). */
    static int type(int legacy){ return Math.max(11,Math.min(40,legacy)); }

    // ---- Earthy Minimal semantic tokens (set by applyTheme) ----
    static boolean dark=false;
    static int BG, BG2, SURFACE, ELEVATED, MUTED_SURFACE, TEXT, MUTED, FAINT,
        PRIMARY, PRIMARY_PRESSED, ON_PRIMARY, SECONDARY, ACCENT, SAND, BORDER, DIVIDER,
        SUCCESS, WARNING, ERROR, INFO, SUCCESS_BG, WARNING_BG, ERROR_BG, INFO_BG;
    // Legacy aliases kept for existing call sites; repointed per theme.
    static int TEAL, MINT, DEEP;
    // Exact preview palette + tints (light) / derived (dark).
    static int DEEP_GREEN=0xFF2E3A2F, SAGE=0xFF6B7F5B, SAND_DARK=0xFFB49B72,
        TERRA=0xFFC96F4F, CREAM=0xFFF8F6EE, NAV_BG=0xFF2E3A2F,
        NAV_MUTED=0xFFB9C2AE, SAGE_TINT, SAND_TINT, TERRA_TINT, GREEN_TINT,
        SAGE_TEXT, TERRA_TEXT;
    static { applyPalette(false); }

    /** mode: "system" | "light" | "dark". System follows the device night mode. */
    static void applyTheme(Context c,String mode){
        boolean d;
        if("dark".equals(mode)) d=true;
        else if("light".equals(mode)) d=false;
        else d=(c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        applyPalette(d);
    }
    private static void applyPalette(boolean d){
        dark=d;
        if(!d){
            BG=0xFFF8F6EE; BG2=0xFFF1EBDC; SURFACE=0xFFFFFDF6;
            ELEVATED=0xFFF1EBDC; MUTED_SURFACE=0xFFEFE6D4;
            TEXT=0xFF2E3A2F; MUTED=0xFF66715F; FAINT=0xFF8A927F;
            PRIMARY=0xFF2E3A2F; PRIMARY_PRESSED=0xFF22301F; ON_PRIMARY=0xFFF8F6EE;
            SECONDARY=0xFF6B7F5B; ACCENT=0xFFC96F4F; SAND=0xFFD9C9B2;
            BORDER=0xFFE4D9C5; DIVIDER=0xFFE4D9C5;
            SAGE_TINT=0xFFE4E9D9; SAND_TINT=0xFFEFE6D4;
            TERRA_TINT=0xFFF4DFD4; GREEN_TINT=0xFFDFE5DC;
            SAGE_TEXT=0xFF54664A; TERRA_TEXT=0xFFA85436;
            SUCCESS=0xFF54664A; WARNING=0xFFA85436; ERROR=0xFFA85436; INFO=0xFF54664A;
            SUCCESS_BG=SAGE_TINT; WARNING_BG=TERRA_TINT;
            ERROR_BG=TERRA_TINT; INFO_BG=GREEN_TINT;
        } else {
            BG=0xFF1C241E; BG2=0xFF263028; SURFACE=0xFF263028;
            ELEVATED=0xFF2E3A2F; MUTED_SURFACE=0xFF2E3A2F;
            TEXT=0xFFF8F6EE; MUTED=0xFFCFC6B2; FAINT=0xFF9AA58F;
            PRIMARY=0xFFD9C9B2; PRIMARY_PRESSED=0xFFE7DAC4; ON_PRIMARY=0xFF2E3A2F;
            SECONDARY=0xFF9DB48A; ACCENT=0xFFC96F4F; SAND=0xFFD9C9B2;
            BORDER=0xFF3B483D; DIVIDER=0xFF3B483D;
            SAGE_TINT=0xFF33402F; SAND_TINT=0xFF3D382C;
            TERRA_TINT=0xFF46302A; GREEN_TINT=0xFF303D32;
            SAGE_TEXT=0xFFB3C69E; TERRA_TEXT=0xFFE8A98E;
            SUCCESS=0xFFB3C69E; WARNING=0xFFE8A98E; ERROR=0xFFE8A98E; INFO=0xFFB3C69E;
            SUCCESS_BG=SAGE_TINT; WARNING_BG=TERRA_TINT;
            ERROR_BG=TERRA_TINT; INFO_BG=GREEN_TINT;
        }
        TEAL=PRIMARY; MINT=SECONDARY; DEEP=PRIMARY_PRESSED;
    }
    /** Preview rotation: sage, terracotta, sand-brown, deep green. */
    static int accentAt(int i){
        int[] c={SAGE,TERRA,SAND_DARK,dark?SAND:DEEP_GREEN};
        return c[((i%c.length)+c.length)%c.length];
    }
    static int tintAt(int i){
        int[] c={SAGE_TINT,TERRA_TINT,SAND_TINT,GREEN_TINT};
        return c[((i%c.length)+c.length)%c.length];
    }
    static int accentTextAt(int i){
        int[] c={SAGE_TEXT,TERRA_TEXT,dark?SAND:0xFF8A6F47,SAGE_TEXT};
        return c[((i%c.length)+c.length)%c.length];
    }
    static boolean reducedMotion(Context c){
        try{ return Settings.Global.getFloat(c.getContentResolver(),
            Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;
        }catch(Exception e){ return false; }
    }
    static int lerp(int a,int b,float f){
        f=Math.max(0f,Math.min(1f,f));
        return Color.rgb(
            (int)(Color.red(a)+(Color.red(b)-Color.red(a))*f),
            (int)(Color.green(a)+(Color.green(b)-Color.green(a))*f),
            (int)(Color.blue(a)+(Color.blue(b)-Color.blue(a))*f));
    }

    static int dp(Context c,int v){
        return Math.round(v*c.getResources().getDisplayMetrics().density);
    }
    static float dpf(Context c,float v){
        return v*c.getResources().getDisplayMetrics().density;
    }

    /** Preview radii are literal: cards 26, tiles 24, rows 20, pills 999. */
    static int radius(int legacy){ return legacy; }
    /** Flat card: solid surface + thin border, no glass, no gradient. */
    static GradientDrawable glass(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(SURFACE); g.setCornerRadius(dp(c,radius(radiusDp)));
        g.setStroke(Math.max(1,dp(c,1)/2),BORDER);
        return g;
    }
    /** Recessed surface (inputs, chips, stat cards). */
    static GradientDrawable glassDeep(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(ELEVATED); g.setCornerRadius(dp(c,radius(radiusDp)));
        g.setStroke(Math.max(1,dp(c,1)/2),BORDER);
        return g;
    }
    /** Primary action: solid deep green (sand in dark), pill. */
    static GradientDrawable primary(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(PRIMARY); g.setCornerRadius(dp(c,radiusDp));
        return g;
    }
    /** Terracotta action (Sync now, secondary accents). */
    static GradientDrawable terra(Context c,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(TERRA); g.setCornerRadius(dp(c,radiusDp));
        return g;
    }
    static GradientDrawable solid(Context c,int color,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(c,radiusDp));
        return g;
    }
    static GradientDrawable dashed(Context c,int color,int radiusDp){
        GradientDrawable g=new GradientDrawable();
        g.setColor(Color.TRANSPARENT); g.setCornerRadius(dp(c,radiusDp));
        g.setStroke(dp(c,2),color,dpf(c,7),dpf(c,5));
        return g;
    }
    /** App background: cream / deep green-charcoal, flat. */
    static GradientDrawable ambientBg(){
        GradientDrawable g=new GradientDrawable(); g.setColor(BG); return g;
    }

    /** Press micro-interaction: quick scale-down, spring back (React Bits feel). */
    static void pressable(View v){
        v.setOnTouchListener((view,ev)->{
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(!reducedMotion(view.getContext())) view.animate().scaleX(0.98f).scaleY(0.98f).setDuration(100).start(); break;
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
        if(reducedMotion(v.getContext())) return;
        v.setAlpha(0f); v.setTranslationY(16f);
        v.animate().alpha(1f).translationY(0f)
            .setStartDelay(Math.min(index,8)*35L).setDuration(240)
            .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Count-up for the hero's one key number. */
    static void countUp(TextView t,long target,String suffix){
        Object prev=t.getTag();
        if(prev instanceof ValueAnimator) ((ValueAnimator)prev).cancel();
        if(target<=0||reducedMotion(t.getContext())){
            t.setText(String.format(java.util.Locale.US,"%,d",target)+suffix); return; }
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
     * Calm editorial header (Earthy Minimal): flat cream surface, one key
     * number first, no ambient glow, aurora or shine sweep.
     */
    static class HeroView extends LinearLayout {
        HeroView(Context c){
            super(c); setOrientation(VERTICAL);
            setBackgroundColor(BG);
        }
    }

    /** Selected-tab pill: cream on the deep-green nav bar (preview). */
    static GradientDrawable navIndicator(Context c){
        GradientDrawable g=new GradientDrawable();
        g.setColor(CREAM); g.setCornerRadius(dp(c,20));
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
            INFO=13, CLOUD=14, PHONE=15, FOLDER_FILL=16, FILTER=17,
            PHOTO=18, VIDEO=19, DOC=20, AUDIO=21, STAR=22, WIFI=23, BELL=24,
            SLIDERS=25, CHEV=26, PLUS=27, X=28, CLOUD_CHECK=29, HOME=0,
            BACK=30, CLOUD_UP=31, UP_TRAY=32, SHIELD=33, WARN_TRI=34;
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
            // Paths traced 1:1 from earthy-preview.html SVG (24-unit grid).
            switch(kind){
                case OVERVIEW: // house outline
                    stroke.setStrokeWidth(2.1f);
                    p.moveTo(4,11); p.lineTo(12,4); p.lineTo(20,11);
                    p.moveTo(6.5f,9.5f); p.lineTo(6.5f,20); p.lineTo(17.5f,20); p.lineTo(17.5f,9.5f);
                    cv.drawPath(p,stroke); break;
                case ACTIVITY: // pulse / heartbeat
                    stroke.setStrokeWidth(2.1f);
                    p.moveTo(3.5f,12); p.lineTo(7.5f,12); p.lineTo(10,6);
                    p.lineTo(14,18); p.lineTo(16.5f,12); p.lineTo(20.5f,12);
                    cv.drawPath(p,stroke); break;
                case FOLDER: case FOLDER_FILL: // preview folder outline
                    stroke.setStrokeWidth(2f);
                    p.moveTo(3.5f,7.5f); p.quadTo(3.5f,5,6,5); p.lineTo(10,5);
                    p.lineTo(12,7.5f); p.lineTo(18,7.5f);
                    p.quadTo(20.5f,7.5f,20.5f,10); p.lineTo(20.5f,16.5f);
                    p.quadTo(20.5f,19,18,19); p.lineTo(6,19);
                    p.quadTo(3.5f,19,3.5f,16.5f); p.close();
                    cv.drawPath(p,stroke); break;
                case MORE:
                    cv.drawCircle(5,12,2,fill); cv.drawCircle(12,12,2,fill);
                    cv.drawCircle(19,12,2,fill); break;
                case UP:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(12,19); p.lineTo(12,6);
                    p.moveTo(6.5f,11); p.lineTo(12,5.5f); p.lineTo(17.5f,11);
                    p.moveTo(5,20.5f); p.lineTo(19,20.5f);
                    cv.drawPath(p,stroke); break;
                case DOWN:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(12,5); p.lineTo(12,18);
                    p.moveTo(6.5f,13); p.lineTo(12,18.5f); p.lineTo(17.5f,13);
                    p.moveTo(5,20.5f); p.lineTo(19,20.5f);
                    cv.drawPath(p,stroke); break;
                case CHECK:
                    stroke.setStrokeWidth(3f);
                    p.moveTo(5,12.5f); p.lineTo(9.5f,17); p.lineTo(19,7.5f);
                    cv.drawPath(p,stroke); break;
                case WARN:
                    stroke.setStrokeWidth(2.2f);
                    cv.drawCircle(12,12,9,stroke);
                    p.moveTo(12,5); p.lineTo(12,14); cv.drawPath(p,stroke);
                    cv.drawCircle(12,18.5f,1.1f,fill); break;
                case TRASH:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(4.5f,6.5f); p.lineTo(19.5f,6.5f);
                    p.moveTo(9.5f,6); p.lineTo(9.5f,4); p.lineTo(14.5f,4); p.lineTo(14.5f,6);
                    p.moveTo(6.5f,6.5f); p.lineTo(7.5f,20); p.lineTo(16.5f,20); p.lineTo(17.5f,6.5f);
                    p.moveTo(10,10.5f); p.lineTo(10,16.5f);
                    p.moveTo(14,10.5f); p.lineTo(14,16.5f);
                    cv.drawPath(p,stroke); break;
                case PAUSE:
                    cv.drawRoundRect(new RectF(6.5f,5,9.5f,19),1.5f,1.5f,fill);
                    cv.drawRoundRect(new RectF(14.5f,5,17.5f,19),1.5f,1.5f,fill); break;
                case BLOCK:
                    cv.drawCircle(12,12,8.5f,stroke);
                    p.moveTo(6,6); p.lineTo(18,18); cv.drawPath(p,stroke); break;
                case SYNC: // two clean arcs, arrowheads on the arc ends
                    stroke.setStrokeWidth(2.3f);
                    cv.drawArc(new RectF(5,5,19,19),-60,240,false,stroke);
                    cv.drawArc(new RectF(5,5,19,19),120,240,false,stroke);
                    p.moveTo(19.2f,4.6f); p.lineTo(19.4f,9.2f); p.lineTo(14.9f,8.6f);
                    p.moveTo(4.8f,19.4f); p.lineTo(4.6f,14.8f); p.lineTo(9.1f,15.4f);
                    cv.drawPath(p,stroke); break;
                case SCAN: // search
                    stroke.setStrokeWidth(2.3f);
                    cv.drawCircle(11,11,6.5f,stroke);
                    p.moveTo(16,16); p.lineTo(20.5f,20.5f); cv.drawPath(p,stroke); break;
                case INFO:
                    cv.drawCircle(12,12,9,stroke);
                    cv.drawCircle(12,8,1.1f,fill);
                    p.moveTo(12,11.5f); p.lineTo(12,16.5f); cv.drawPath(p,stroke); break;
                case CLOUD: case CLOUD_CHECK: case CLOUD_UP:
                    // Cloud traced from scan-preview.html SVG; CLOUD_UP leaves
                    // the base open for the upload arrow underneath.
                    stroke.setStrokeWidth(1.9f);
                    p.moveTo(7,18.5f);
                    p.cubicTo(4.2f,18.5f,2.5f,16.6f,2.5f,14.2f);
                    p.cubicTo(2.5f,11.8f,4.4f,10f,6.9f,9.8f);
                    p.cubicTo(7.8f,6.9f,10.3f,5f,13f,5.2f);
                    p.cubicTo(16f,5.4f,18.2f,7.6f,18.5f,10.5f);
                    p.cubicTo(20.2f,11.2f,21.5f,13f,21.5f,15f);
                    p.cubicTo(21.5f,17f,19.8f,18.5f,17.5f,18.5f);
                    if(kind!=CLOUD_UP) p.lineTo(7,18.5f);
                    cv.drawPath(p,stroke);
                    if(kind==CLOUD_CHECK){
                        stroke.setStrokeWidth(2f); p.reset();
                        p.moveTo(9.3f,14.6f); p.lineTo(11.3f,16.6f);
                        p.lineTo(14.9f,12.8f);
                        cv.drawPath(p,stroke);
                    }
                    if(kind==CLOUD_UP){
                        stroke.setStrokeWidth(1.9f); p.reset();
                        p.moveTo(12,21); p.lineTo(12,14.5f);
                        p.moveTo(8.8f,17.3f); p.lineTo(12,14.1f);
                        p.lineTo(15.2f,17.3f);
                        cv.drawPath(p,stroke);
                    }
                    break;
                case BACK: // scan-preview back arrow
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(20,12); p.lineTo(5,12);
                    p.moveTo(11,5.5f); p.lineTo(4.5f,12); p.lineTo(11,18.5f);
                    cv.drawPath(p,stroke); break;
                case UP_TRAY: // new-files tile: arrow into a tray
                    stroke.setStrokeWidth(1.9f);
                    p.moveTo(12,15.5f); p.lineTo(12,4.5f);
                    p.moveTo(7.5f,8.5f); p.lineTo(12,4); p.lineTo(16.5f,8.5f);
                    p.moveTo(4,16.5f); p.lineTo(4,18.5f);
                    p.quadTo(4,21,6.5f,21); p.lineTo(17.5f,21);
                    p.quadTo(20,21,20,18.5f); p.lineTo(20,16.5f);
                    cv.drawPath(p,stroke); break;
                case SHIELD: // safety card, safe state
                    stroke.setStrokeWidth(1.9f);
                    p.moveTo(12,3.5f); p.lineTo(5,5.8f); p.lineTo(5,11.2f);
                    p.cubicTo(5,15.6f,7.9f,18.8f,12,20.5f);
                    p.cubicTo(16.1f,18.8f,19,15.6f,19,11.2f);
                    p.lineTo(19,5.8f); p.close();
                    p.moveTo(9,11.8f); p.lineTo(11.2f,14); p.lineTo(15.2f,9.8f);
                    cv.drawPath(p,stroke); break;
                case WARN_TRI: // safety card, deletions state
                    stroke.setStrokeWidth(1.9f);
                    p.moveTo(12,4); p.lineTo(3.8f,18.5f);
                    p.quadTo(3.2f,21,5.2f,21); p.lineTo(18.8f,21);
                    p.quadTo(20.8f,21,20.2f,18.5f); p.close();
                    p.moveTo(12,10); p.lineTo(12,14.2f);
                    cv.drawPath(p,stroke);
                    cv.drawCircle(12,17.4f,1.05f,fill); break;
                case PHONE:
                    cv.drawRoundRect(new RectF(7,3,17,21),2.5f,2.5f,stroke);
                    p.moveTo(10.5f,18.2f); p.lineTo(13.5f,18.2f); cv.drawPath(p,stroke); break;
                case FILTER: // sliders
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(4,7); p.lineTo(17,7); p.moveTo(4,12); p.lineTo(13,12);
                    p.moveTo(4,17); p.lineTo(19,17);
                    cv.drawPath(p,stroke);
                    cv.drawCircle(19.5f,7,2,stroke); cv.drawCircle(15.5f,12,2,stroke);
                    cv.drawCircle(21,17,1.6f,stroke); break;
                case PHOTO:
                    stroke.setStrokeWidth(2f);
                    cv.drawRoundRect(new RectF(3.5f,5,20.5f,19),3,3,stroke);
                    cv.drawCircle(9,10,1.8f,stroke);
                    p.moveTo(5,17); p.lineTo(9.5f,12.5f); p.lineTo(12.5f,15.5f);
                    p.lineTo(16,12); p.lineTo(19,15.5f); cv.drawPath(p,stroke); break;
                case VIDEO:
                    stroke.setStrokeWidth(2f);
                    cv.drawRoundRect(new RectF(3.5f,6,16.5f,18),3,3,stroke);
                    p.moveTo(16.5f,10.5f); p.lineTo(20.5f,8); p.lineTo(20.5f,16);
                    p.lineTo(16.5f,13.5f); cv.drawPath(p,stroke); break;
                case DOC:
                    stroke.setStrokeWidth(2f);
                    p.moveTo(7,3.5f); p.lineTo(14,3.5f); p.lineTo(19,8);
                    p.lineTo(19,20.5f); p.lineTo(7,20.5f); p.close();
                    p.moveTo(13.5f,3.5f); p.lineTo(13.5f,8.5f); p.lineTo(19,8.5f);
                    p.moveTo(10,13); p.lineTo(15,13);
                    p.moveTo(10,16.5f); p.lineTo(15,16.5f);
                    cv.drawPath(p,stroke); break;
                case AUDIO:
                    stroke.setStrokeWidth(2f);
                    p.moveTo(9,18.5f); p.lineTo(9,6); p.lineTo(19,4);
                    p.lineTo(19,15.5f); cv.drawPath(p,stroke);
                    cv.drawCircle(6.5f,18.5f,2.8f,stroke);
                    cv.drawCircle(16.5f,15.5f,2.8f,stroke); break;
                case STAR:
                    stroke.setStrokeWidth(2f);
                    p.moveTo(12,3.5f); p.lineTo(14,9); p.lineTo(19.5f,9.5f);
                    p.lineTo(15.3f,13); p.lineTo(16.5f,18.5f); p.lineTo(12,15.8f);
                    p.lineTo(7.5f,18.5f); p.lineTo(8.7f,13); p.lineTo(4.5f,9.5f);
                    p.lineTo(10,9); p.close(); cv.drawPath(p,stroke); break;
                case WIFI: // arcs centred on the dot, tips inside the grid
                    stroke.setStrokeWidth(2.2f);
                    cv.drawArc(new RectF(1.5f,8.5f,22.5f,29.5f),218,104,false,stroke);
                    cv.drawArc(new RectF(5,12,19,26),218,104,false,stroke);
                    cv.drawArc(new RectF(8.5f,15.5f,15.5f,22.5f),218,104,false,stroke);
                    cv.drawCircle(12,19.6f,1.4f,fill); break;
                case BELL:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(6,16); p.lineTo(6,11);
                    p.arcTo(new RectF(6,3,18,15),180,180,false);
                    p.lineTo(18,16); p.lineTo(19.5f,19); p.lineTo(4.5f,19); p.close();
                    cv.drawPath(p,stroke);
                    cv.drawArc(new RectF(10,17.6f,14,21.6f),25,130,false,stroke); break;
                case SLIDERS:
                    stroke.setStrokeWidth(2.2f);
                    p.moveTo(4,7); p.lineTo(17,7); p.moveTo(4,12); p.lineTo(13,12);
                    p.moveTo(4,17); p.lineTo(19,17); cv.drawPath(p,stroke);
                    cv.drawCircle(19.5f,7,2,stroke); cv.drawCircle(15.5f,12,2,stroke);
                    cv.drawCircle(21,17,1.6f,stroke); break;
                case CHEV:
                    stroke.setStrokeWidth(2.6f);
                    p.moveTo(9,5); p.lineTo(16,12); p.lineTo(9,19);
                    cv.drawPath(p,stroke); break;
                case PLUS:
                    stroke.setStrokeWidth(2.4f);
                    p.moveTo(12,5); p.lineTo(12,19); p.moveTo(5,12); p.lineTo(19,12);
                    cv.drawPath(p,stroke); break;
                case X:
                    stroke.setStrokeWidth(2.6f);
                    p.moveTo(6,6); p.lineTo(18,18); p.moveTo(18,6); p.lineTo(6,18);
                    cv.drawPath(p,stroke); break;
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
        private int trackColor=0x40D9C9B2; private float strokeDp=13f;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        RingView(Context c){ super(c); paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND); }
        /** Scan-overview ring: thinner stroke, visible sage track. */
        void setRingStyle(int track,float strokeDp){
            trackColor=track; this.strokeDp=strokeDp; invalidate();
        }
        void setFraction(float f){
            target=Math.max(0f,Math.min(1f,f));
            if(isShown()) startSweep(); else { shown=0f; animated=false; invalidate(); }
        }
        private void startSweep(){
            if(animated){ shown=target; invalidate(); return; }
            animated=true;
            if(anim!=null) anim.cancel();
            anim=ValueAnimator.ofFloat(0f,target);
            anim.setDuration(reducedMotion(getContext())?0:700); anim.setInterpolator(new DecelerateInterpolator());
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
            float strokeW=strokeDp*d, pad=strokeW/2f+1*d;
            RectF rect=new RectF(pad,pad,w-pad,h-pad);
            paint.setStrokeWidth(strokeW); paint.setShader(null);
            paint.setColor(trackColor);
            cv.drawArc(rect,0,360,false,paint);
            if(shown>0f){
                // Filled storage highlighted in terracotta (user request).
                paint.setShader(null); paint.setColor(TERRA);
                cv.drawArc(rect,-90,Math.max(10f,360f*shown),false,paint);
            }
        }
    }

    /** Wrapping chip row (scan overview cloud folders). Wrap-content
        children only; never MATCH_PARENT height inside a wrap parent. */
    static class FlowLayout extends android.view.ViewGroup {
        private final int gap;
        FlowLayout(Context c,int gapDp){ super(c); gap=dp(c,gapDp); }
        protected void onMeasure(int wSpec,int hSpec){
            int maxW=MeasureSpec.getSize(wSpec)-getPaddingLeft()-getPaddingRight();
            int x=0,y=0,rowH=0;
            for(int i=0;i<getChildCount();i++){
                View v=getChildAt(i);
                if(v.getVisibility()==GONE) continue;
                measureChild(v,
                    MeasureSpec.makeMeasureSpec(maxW,MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
                int cw=v.getMeasuredWidth(), ch=v.getMeasuredHeight();
                if(x>0&&x+cw>maxW){ x=0; y+=rowH+gap; rowH=0; }
                x+=cw+gap; rowH=Math.max(rowH,ch);
            }
            setMeasuredDimension(MeasureSpec.getSize(wSpec),
                y+rowH+getPaddingTop()+getPaddingBottom());
        }
        protected void onLayout(boolean changed,int l,int t,int r,int b){
            int maxW=(r-l)-getPaddingLeft()-getPaddingRight();
            int x=getPaddingLeft(), y=getPaddingTop(), rowH=0;
            for(int i=0;i<getChildCount();i++){
                View v=getChildAt(i);
                if(v.getVisibility()==GONE) continue;
                int cw=v.getMeasuredWidth(), ch=v.getMeasuredHeight();
                if(x>getPaddingLeft()&&x+cw>getPaddingLeft()+maxW){
                    x=getPaddingLeft(); y+=rowH+gap; rowH=0;
                }
                v.layout(x,y,x+cw,y+ch);
                x+=cw+gap; rowH=Math.max(rowH,ch);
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

    /**
     * Toggle Squash (liquid toggle): custom switch whose thumb stretches
     * horizontally and squashes vertically mid-travel, then settles with a
     * spring overshoot. Tap or drag the thumb. Accessible as a Switch;
     * reduced-motion makes it instant. Used for every toggle in the app.
     */
    static class SquashToggle extends View {
        interface Listener { void onChanged(boolean on); }
        private boolean checked=false;
        private int onColor=SAGE;
        void setOnColor(int c){ onColor=c; invalidate(); }
        private float pos=0f;          // 0 = off, 1 = on
        private float stretch=0f;      // liquid squash amount 0..1
        private Listener listener;
        private ValueAnimator anim;
        private float downX=0f, startPos=0f;
        private boolean dragging=false, moved=false;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        SquashToggle(Context c){
            super(c);
            density=c.getResources().getDisplayMetrics().density;
            setFocusable(true); setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        boolean isChecked(){ return checked; }
        void setOnChangedListener(Listener l){ listener=l; }
        void setChecked(boolean on){ setChecked(on,false); }
        void setChecked(boolean on,boolean animate){
            boolean changed=checked!=on;
            checked=on;
            if(anim!=null){ anim.cancel(); anim=null; }
            if(animate&&isAttachedToWindow()&&!reducedMotion(getContext())){
                float from=pos, to=on?1f:0f;
                anim=ValueAnimator.ofFloat(from,to);
                anim.setDuration(340);
                anim.setInterpolator(new android.view.animation.OvershootInterpolator(1.6f));
                anim.addUpdateListener(a->{
                    float v=(Float)a.getAnimatedValue();
                    // Liquid: stretch peaks mid-travel, settles at the ends.
                    float travel=Math.abs(to-from)<0.01f?0f
                        :Math.abs(v-from)/Math.abs(to-from);
                    stretch=(float)Math.sin(Math.PI*Math.min(1f,travel));
                    pos=Math.max(-0.06f,Math.min(1.06f,v));
                    invalidate();
                });
                anim.addListener(new android.animation.AnimatorListenerAdapter(){
                    public void onAnimationEnd(android.animation.Animator a){
                        if(anim==a){ anim=null; pos=checked?1f:0f; stretch=0f; invalidate(); }
                    }
                });
                anim.start();
            } else { pos=on?1f:0f; stretch=0f; invalidate(); }
            if(changed) sendAccessibilityEvent(
                android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
        }
        private void toggle(){
            setChecked(!checked,true);
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if(listener!=null) listener.onChanged(checked);
        }
        public boolean performClick(){
            super.performClick(); toggle(); return true;
        }
        public boolean onTouchEvent(MotionEvent ev){
            float trackW=58*density;
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    downX=ev.getX(); startPos=pos; dragging=true; moved=false;
                    if(getParent()!=null)
                        getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if(!dragging) return true;
                    float dx=ev.getX()-downX;
                    if(Math.abs(dx)>6*density) moved=true;
                    if(moved){
                        if(anim!=null){ anim.cancel(); anim=null; }
                        pos=Math.max(0f,Math.min(1f,startPos+dx/(trackW-26*density)));
                        stretch=0.55f; // thumb elongates while dragged
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging=false;
                    if(!moved){ performClick(); }
                    else {
                        boolean on=pos>0.5f;
                        boolean changed=on!=checked;
                        setChecked(on,true);
                        if(changed){
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            if(listener!=null) listener.onChanged(checked);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging=false; setChecked(checked,true); return true;
            }
            return super.onTouchEvent(ev);
        }
        protected void onMeasure(int wSpec,int hSpec){
            // Preview track 58x34 in a 48dp touch target.
            setMeasuredDimension((int)(62*density),(int)(48*density));
        }
        protected void onDraw(Canvas cv){
            float trackW=58*density, trackH=34*density;
            float left=(getWidth()-trackW)/2f, top=(getHeight()-trackH)/2f;
            float clamped=Math.max(0f,Math.min(1f,pos));
            // Track morphs muted -> sage as the thumb travels.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(lerp(dark?0xFF46523F:SAND,onColor,clamped));
            cv.drawRoundRect(new RectF(left,top,left+trackW,top+trackH),
                trackH/2f,trackH/2f,paint);

            // Thumb: circle that stretches wide + squashes flat (liquid).
            float thumb=26*density;
            float tw=thumb+stretch*12*density;
            float th=thumb-stretch*5*density;
            float travel=trackW-8*density-thumb;
            float cx=left+4*density+thumb/2f+travel*pos;
            // Keep the stretched thumb inside the track at the ends.
            cx=Math.max(left+tw/2f+2*density,
                 Math.min(left+trackW-tw/2f-2*density,cx));
            float cy=getHeight()/2f;
            paint.setColor(0xFFFFFDF6);
            cv.drawRoundRect(new RectF(cx-tw/2f,cy-th/2f,cx+tw/2f,cy+th/2f),
                th/2f,th/2f,paint);
        }
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Switch");
            info.setCheckable(true); info.setChecked(checked);
        }
        protected void onDetachedFromWindow(){
            if(anim!=null){ anim.cancel(); anim=null; }
            super.onDetachedFromWindow();
        }
    }

    /** Label + SquashToggle row (replaces checkboxes in forms). */
    static class CheckRow extends LinearLayout {
        private final SquashToggle toggle;
        CheckRow(Context c,String label,boolean value){
            super(c); setOrientation(HORIZONTAL);
            setGravity(android.view.Gravity.CENTER_VERTICAL);
            setPadding(0,dp(c,6),0,dp(c,6));
            TextView t=new TextView(c); t.setText(label); t.setTextSize(BODY);
            t.setTextColor(TEXT);
            addView(t,new LinearLayout.LayoutParams(0,-2,1f));
            toggle=new SquashToggle(c); toggle.setChecked(value);
            toggle.setContentDescription(label);
            addView(toggle);
            setOnClickListener(v->toggle.performClick());
        }
        boolean isChecked(){ return toggle.isChecked(); }
    }

    /**
     * Hold to Confirm: destructive actions need a deliberate press-and-hold
     * (~1.2s). A fill sweeps across while holding; releasing early cancels
     * and the fill drains back. Completion fires haptics + the action once.
     */
    static class HoldButton extends Button {
        static final long HOLD_MS=1200;
        private Runnable action;
        private float progress=0f;
        private ValueAnimator anim;
        private boolean fired=false;
        private final Paint fillPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        HoldButton(Context c,String label){
            super(c);
            setText(label); setAllCaps(false); setTextSize(BODY);
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            setTextColor(TERRA_TEXT);
            GradientDrawable bg=new GradientDrawable();
            bg.setColor(TERRA_TINT); bg.setCornerRadius(dp(c,999));
            setBackground(bg);
            setMinHeight(dp(c,52));
            setPadding(dp(c,S4),dp(c,S2),dp(c,S4),dp(c,S2));
            setContentDescription(label+". Press and hold to confirm.");
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        void setHoldAction(Runnable r){ action=r; }
        public boolean onTouchEvent(MotionEvent ev){
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    fired=false; startHold(); return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if(!fired) cancelHold();
                    return true;
            }
            return super.onTouchEvent(ev);
        }
        private void startHold(){
            if(anim!=null) anim.cancel();
            anim=ValueAnimator.ofFloat(progress,1f);
            anim.setDuration((long)(HOLD_MS*(1f-progress)));
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.addUpdateListener(a->{ progress=(Float)a.getAnimatedValue(); invalidate(); });
            anim.addListener(new android.animation.AnimatorListenerAdapter(){
                public void onAnimationEnd(android.animation.Animator a){
                    if(anim!=a||progress<0.999f) return;
                    anim=null; fired=true; progress=0f; invalidate();
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    if(action!=null) action.run();
                }
            });
            anim.start();
        }
        private void cancelHold(){
            if(anim!=null){ anim.cancel(); anim=null; }
            if(progress<=0f) return;
            ValueAnimator back=ValueAnimator.ofFloat(progress,0f);
            back.setDuration(180);
            back.addUpdateListener(a->{ progress=(Float)a.getAnimatedValue(); invalidate(); });
            anim=back; back.start();
        }
        protected void onDraw(Canvas cv){
            if(progress>0f){
                float r=getHeight()/2f;
                fillPaint.setColor(TERRA);
                cv.save();
                Path clip=new Path();
                clip.addRoundRect(new RectF(0,0,getWidth(),getHeight()),r,r,Path.Direction.CW);
                cv.clipPath(clip);
                cv.drawRect(0,0,getWidth()*progress,getHeight(),fillPaint);
                cv.restore();
            }
            super.onDraw(cv);
        }
        protected void onDetachedFromWindow(){
            if(anim!=null){ anim.cancel(); anim=null; }
            super.onDetachedFromWindow();
        }
    }
}
