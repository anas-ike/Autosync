package in.lightsout.autosync;

import android.app.Activity;
import android.app.Dialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
    // Warm Minimal tokens live in Ui; these aliases are repointed by
    // applyTheme() (System/Light/Dark) before any screen is built.
    static int BG, CARD, CARD2, TEAL, TEALD, TEXT, MUTED, RED, INFO, WARNING, SUCCESS;
    void applyTheme(){
        Ui.applyTheme(this,store.get("themeMode"));
        BG=Ui.BG; CARD=Ui.SURFACE; CARD2=Ui.ELEVATED;
        TEAL=Ui.PRIMARY; TEALD=Ui.PRIMARY_PRESSED;
        TEXT=Ui.TEXT; MUTED=Ui.MUTED; RED=Ui.ERROR;
        INFO=Ui.INFO; WARNING=Ui.WARNING; SUCCESS=Ui.SUCCESS;
        if(getWindow()!=null){
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
            int flags=getWindow().getDecorView().getSystemUiVisibility();
            if(Ui.dark) flags&=~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                |View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            else flags|=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                |View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }
    private int enterIndex=0;
    private Store store; private LinearLayout root, content;
    // Swipe pager: one page per tab, manual drag-follow/snap (Ui.Pager).
    static final String[] TABS={"Overview","Activity","Folders","More"};
    private Ui.Pager pager;
    private final LinearLayout[] pageContent=new LinearLayout[4];
    private final View[] pageRoot=new View[4];
    private final boolean[] pageDirty={true,true,true,true};
    private int tabIndex=0; private boolean subScreen=false;
    private float navProgress=0f;
    private View navIndicator; private FrameLayout navPill;
    private final Ui.IconView[] navIcons=new Ui.IconView[4];
    private final TextView[] navLabels=new TextView[4];
    private int activityFilter=0;
    static final String[] FILTERS={"All","Uploaded","Downloaded","Skipped","Errors"};
    private String activityDate=null; // null=all, TODAY/YESTERDAY/LAST7 or "dd MMM"
    private final java.util.Set<String> expandedDays=new java.util.HashSet<>();
    private final java.util.Set<String> collapsedDays=new java.util.HashSet<>();
    private String tab="Overview";
    private Models.Pair draftPair; private Models.Account draftAccount;
    private EditText remotePathField; private TextView localFolderView, driveStatusView;
    private BroadcastReceiver syncDone;
    // v1.1.3 sync-loop guards: one tap = one run, single refresh chain,
    // monotonic hero %, count-up only when the finished total changes.
    private long lastSyncTapMs=0, heroSyncStart=0, lastCountedEnd=-1;
    private int heroPctShown=-1;
    private boolean suppressEnter=false, refreshScheduled=false;
    private final Runnable overviewRefresh=()->{
        refreshScheduled=false;
        if(tab.equals("Overview")&&!subScreen&&SyncService.isRunning()) buildPage(0,true);
    };
    void scheduleOverviewRefresh(){
        if(refreshScheduled||root==null) return;
        refreshScheduled=true;
        root.postDelayed(overviewRefresh,1000);
    }
    void cancelOverviewRefresh(){
        refreshScheduled=false;
        if(root!=null) root.removeCallbacks(overviewRefresh);
    }
    private static final int REQ_TREE=10, REQ_KEY=11, REQ_NOTIF=12, REQ_DRIVE=13;
    static final int REQ_GOOGLE_CONSENT=14;

    protected void onCreate(Bundle b){
        super.onCreate(b);
        store=new Store(this);
        applyTheme();
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.ambientBg());
        // Bottom inset goes to the nav wrap so the pill floats above the
        // gesture bar and every tab (incl. More) stays fully on screen.
        final LinearLayout navWrap=new LinearLayout(this);
        navWrap.setOrientation(LinearLayout.VERTICAL);
        navWrap.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(0,insets.getSystemWindowInsetTop(),0,0);
            navWrap.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),
                insets.getSystemWindowInsetBottom()+dp(Ui.S2));
            return insets;
        });
        pager=new Ui.Pager(this);
        pager.setListener(new Ui.Pager.Listener(){
            public boolean canSwipe(){ return !subScreen; }
            public void onDragStart(int neighbor){
                if(pageDirty[neighbor]) buildPage(neighbor);
            }
            public void onProgress(float progress){ updateNav(progress); }
            public void onSettled(int index){
                tabIndex=index; tab=TABS[index]; subScreen=false;
                content=pageContent[index];
                updateNav(index);
                if(index==0&&SyncService.isRunning()) buildPage(0,true);
            }
        });
        for(int i=0;i<TABS.length;i++){
            LinearLayout page=new LinearLayout(this);
            page.setOrientation(LinearLayout.VERTICAL);
            pageContent[i]=page;
            if(i==1){ // Activity: fixed header/actions, own scrolling list
                pageRoot[i]=page;
            } else {
                ScrollView scroll=new ScrollView(this);
                scroll.setFillViewport(true);
                scroll.addView(page,new ViewGroup.LayoutParams(-1,-2));
                pageRoot[i]=scroll;
            }
            pager.addView(pageRoot[i],new FrameLayout.LayoutParams(-1,-1));
        }
        root.addView(pager,new LinearLayout.LayoutParams(-1,0,1f));
        buildNav(navWrap);
        root.addView(navWrap,new LinearLayout.LayoutParams(-1,-2));
        setContentView(root);
        pager.setCurrent(0);
        for(int i=0;i<TABS.length;i++) buildPage(i);
        content=pageContent[0]; tab="Overview"; tabIndex=0; updateNav(0);
        handleOAuth(getIntent());
        syncDone=new BroadcastReceiver(){
            public void onReceive(Context c,Intent i){
                cancelOverviewRefresh();
                heroPctShown=-1;
                for(int j=0;j<TABS.length;j++) if(j!=tabIndex) pageDirty[j]=true;
                if(!subScreen) buildPage(tabIndex,true);
            }
        };
        IntentFilter f=new IntentFilter("in.lightsout.autosync.SYNC_DONE");
        if(Build.VERSION.SDK_INT>=33) registerReceiver(syncDone,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(syncDone,f);
        Scheduler.apply(this);
        maybeRequestNotificationsOnce();
    }
    /** Ask for notification permission once, at launch — never mid-sync,
        and never again if denied (v1.1.3). */
    void maybeRequestNotificationsOnce(){
        if(Build.VERSION.SDK_INT<33) return;
        if(checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                ==android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        if(!store.get("notifAsked").isEmpty()) return;
        store.put("notifAsked","1");
        root.postDelayed(()->{
            try{ requestPermissions(
                new String[]{android.Manifest.permission.POST_NOTIFICATIONS},REQ_NOTIF);
            }catch(Exception ignored){}
        },800);
    }
    protected void onDestroy(){
        cancelOverviewRefresh();
        try{ unregisterReceiver(syncDone); }catch(Exception ignored){}
        super.onDestroy();
    }
    protected void onNewIntent(Intent i){ super.onNewIntent(i); setIntent(i); handleOAuth(i); }

    int dp(int v){ return Ui.dp(this,v); } // every size snaps to the 8pt grid
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(Ui.type(size)); t.setTextColor(color);
        t.setLineSpacing(0,1.15f);
        t.setFontFeatureSettings("tnum"); // tabular numbers: values never jitter
        if(bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    GradientDrawable round(int color,int radius){
        if(color==CARD) return Ui.glass(this,radius);
        if(color==CARD2) return Ui.glassDeep(this,radius);
        if(color==TEAL) return Ui.primary(this,radius);
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.glass(this,16)); c.setPadding(dp(Ui.S3),dp(Ui.S3),dp(Ui.S3),dp(Ui.S3));
        c.setElevation(0); // flat card, thin border
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2)); c.setLayoutParams(lp);
        if(!suppressEnter) Ui.enter(c,enterIndex++);
        return c;
    }
    Button button(String label,boolean primary){
        Button b=new Button(this); b.setText(label); b.setAllCaps(false); b.setTextSize(Ui.BODY);
        if(primary) b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary?Ui.ON_PRIMARY:TEXT);
        b.setBackground(primary?Ui.primary(this,12):Ui.glassDeep(this,12));
        b.setMinHeight(dp(Ui.S7)); b.setPadding(dp(Ui.S4),dp(Ui.S2),dp(Ui.S4),dp(Ui.S2));
        Ui.pressable(b);
        return b;
    }
    EditText input(String hint,String value,boolean password){
        EditText e=new EditText(this); e.setHint(hint); e.setText(value==null?"":value);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setTextSize(Ui.BODY);
        e.setBackground(round(CARD2,14)); e.setPadding(dp(14),dp(12),dp(14),dp(12));
        if(password) e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(5),0,dp(5)); e.setLayoutParams(lp);
        return e;
    }
    Spinner spinner(String[] items,String selected){
        Spinner s=new Spinner(this);
        ArrayAdapter<String> ad=new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,items){
            public View getView(int pos,View v,ViewGroup parent){
                TextView t=(TextView)super.getView(pos,v,parent); t.setTextColor(TEXT); t.setTextSize(Ui.BODY); return t;
            }
            public View getDropDownView(int pos,View v,ViewGroup parent){
                TextView t=(TextView)super.getDropDownView(pos,v,parent);
                t.setTextColor(TEXT); t.setBackgroundColor(CARD2); t.setPadding(dp(14),dp(12),dp(14),dp(12)); return t;
            }
        };
        s.setAdapter(ad); s.setBackground(round(CARD2,14)); s.setPadding(dp(8),dp(6),dp(8),dp(6));
        for(int i=0;i<items.length;i++) if(items[i].equals(selected)) s.setSelection(i);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(5),0,dp(5)); s.setLayoutParams(lp);
        return s;
    }
    Ui.CheckRow check(String label,boolean value){
        return new Ui.CheckRow(this,label,value);
    }
    LinearLayout row(View... views){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        for(View v:views) r.addView(v);
        return r;
    }
    /** Aligned label/value grid: label left, value right, tabular numbers. */
    void addRow(LinearLayout parent,String label,String value){ addRow(parent,label,value,TEXT); }
    void addRow(LinearLayout parent,String label,String value,int valueColor){
        boolean hasRow=false;
        for(int i=0;i<parent.getChildCount();i++)
            if(parent.getChildAt(i) instanceof LinearLayout) hasRow=true;
        if(hasRow){
            View div=new View(this); div.setBackgroundColor(Ui.DIVIDER);
            parent.addView(div,new LinearLayout.LayoutParams(-1,1));
        }
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0,dp(Ui.S2),0,dp(Ui.S2));
        TextView l=text(label,15,MUTED,false);
        TextView v=text(value,15,valueColor,true); v.setGravity(Gravity.END);
        v.setSingleLine(true); v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(-2,-2);
        vlp.leftMargin=dp(Ui.S3);
        r.addView(l,new LinearLayout.LayoutParams(0,-2,1f));
        r.addView(v,vlp);
        parent.addView(r);
    }
    static int lerpColor(int a,int b,float f){
        f=Math.max(0f,Math.min(1f,f));
        int r=(int)(Color.red(a)+(Color.red(b)-Color.red(a))*f);
        int g=(int)(Color.green(a)+(Color.green(b)-Color.green(a))*f);
        int bl=(int)(Color.blue(a)+(Color.blue(b)-Color.blue(a))*f);
        return Color.rgb(r,g,bl);
    }
    void toast(String m){ Toast.makeText(this,m,Toast.LENGTH_LONG).show(); }
    GradientDrawable roundStroke(int color,int radius,int strokeColor){
        GradientDrawable g=round(color,radius); g.setStroke(dp(1),strokeColor); return g;
    }
    /** App-themed dialog: dark teal card, matching buttons. Buttons stacked if >2. */
    Dialog themedDialog(String title,View body,String[] labels,boolean[] primary,Runnable[] actions){
        Dialog d=new Dialog(this);
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.glass(this,20)); box.setElevation(dp(Ui.S2));
        box.setPadding(dp(20),dp(18),dp(20),dp(16));
        if(title!=null&&!title.isEmpty()){
            TextView t=text(title,19,TEXT,true); t.setPadding(0,0,0,dp(10)); box.addView(t);
        }
        if(body!=null) box.addView(body);
        if(labels!=null&&labels.length>0){
            boolean stack=labels.length>2;
            LinearLayout btns=new LinearLayout(this);
            btns.setOrientation(stack?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            btns.setGravity(Gravity.END); btns.setPadding(0,dp(14),0,0);
            for(int i=0;i<labels.length;i++){
                final int idx=i;
                Button b=button(labels[i],primary!=null&&i<primary.length&&primary[i]);
                b.setOnClickListener(v->{ d.dismiss(); if(actions!=null&&idx<actions.length&&actions[idx]!=null) actions[idx].run(); });
                LinearLayout.LayoutParams lp=stack
                    ?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(-2,-2);
                lp.setMargins(stack?0:dp(8),stack?dp(6):0,0,0); b.setLayoutParams(lp);
                btns.addView(b);
            }
            box.addView(btns);
        }
        d.setContentView(box);
        box.setAlpha(0f); box.setScaleX(0.96f); box.setScaleY(0.96f);
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
        if(d.getWindow()!=null){
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout((int)(getResources().getDisplayMetrics().widthPixels*0.92),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return d;
    }
    void confirmDialog(String title,String msg,String positive,Runnable onPositive){
        TextView m=text(msg,14,MUTED,false);
        themedDialog(title,m,new String[]{"Cancel",positive},new boolean[]{false,true},
            new Runnable[]{null,onPositive}).show();
    }
    /** Destructive confirm: press-and-hold button, release cancels. */
    void holdConfirmDialog(String title,String msg,String holdLabel,Runnable onPositive){
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text(msg,14,MUTED,false));
        Ui.HoldButton hold=new Ui.HoldButton(this,holdLabel);
        LinearLayout.LayoutParams hlp=new LinearLayout.LayoutParams(-1,-2);
        hlp.setMargins(0,dp(Ui.S3),0,0); hold.setLayoutParams(hlp);
        body.addView(hold);
        TextView hint=text("Press and hold to confirm. Release to cancel.",12,MUTED,false);
        hint.setGravity(Gravity.CENTER); hint.setPadding(0,dp(Ui.S2),0,0);
        body.addView(hint);
        Dialog d=themedDialog(title,body,new String[]{"Cancel"},
            new boolean[]{false},new Runnable[]{null});
        hold.setHoldAction(()->{ d.dismiss(); onPositive.run(); });
        d.show();
    }
    void infoDialog(String title,String msg){
        TextView m=text(msg,14,MUTED,false);
        themedDialog(title,m,new String[]{"OK"},new boolean[]{true},new Runnable[]{null}).show();
    }
    void header(String title,String subtitle){
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(Ui.S4),dp(Ui.S4),dp(Ui.S4),dp(Ui.S2));
        TextView ht=text(title,40,TEXT,true); ht.setLetterSpacing(-0.02f); h.addView(ht);
        if(subtitle!=null){
            TextView st=text(subtitle.toUpperCase(Locale.US),12,TEAL,true);
            st.setLetterSpacing(0.14f); st.setPadding(0,dp(Ui.S1),0,0); h.addView(st);
        }
        content.addView(h);
    }
    /** Flat bottom nav: 4 equal cells, sliding indicator pill. */
    void buildNav(LinearLayout navWrap){
        navPill=new FrameLayout(this);
        navPill.setBackground(Ui.glass(this,20));
        navPill.setElevation(0);
        navPill.setContentDescription("Bottom navigation");
        int pad=dp(6);
        navPill.setPadding(pad,pad,pad,pad);
        navIndicator=new View(this);
        navIndicator.setBackground(Ui.navIndicator(this));
        // FIX (v1.1.1 re-release): indicator must NOT be MATCH_PARENT height inside a
        // wrap-content FrameLayout — Android measures a MATCH_PARENT child of
        // an AT_MOST parent as EXACTLY the full available height, which made
        // the nav pill fill the screen and squeezed the pager to 0 height.
        FrameLayout.LayoutParams indLp=new FrameLayout.LayoutParams(0,dp(60));
        indLp.gravity=Gravity.CENTER_VERTICAL;
        navPill.addView(navIndicator,indLp);
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        int[] kinds={Ui.IconView.OVERVIEW,Ui.IconView.ACTIVITY,
            Ui.IconView.FOLDER,Ui.IconView.MORE};
        for(int i=0;i<TABS.length;i++){
            final int idx=i;
            LinearLayout cell=new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0,dp(Ui.S2),0,dp(Ui.S2));
            cell.setContentDescription(TABS[i]+" tab");
            Ui.IconView icon=new Ui.IconView(this,kinds[i],MUTED);
            navIcons[i]=icon;
            cell.addView(icon,new LinearLayout.LayoutParams(dp(Ui.S4),dp(Ui.S4)));
            TextView label=text(TABS[i],12,MUTED,false);
            label.setGravity(Gravity.CENTER); label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            navLabels[i]=label;
            LinearLayout.LayoutParams llp=new LinearLayout.LayoutParams(-1,-2);
            llp.topMargin=dp(Ui.S1); label.setLayoutParams(llp);
            cell.addView(label);
            Ui.pressable(cell);
            cell.setOnClickListener(v->show(TABS[idx]));
            row.addView(cell,new LinearLayout.LayoutParams(0,-1,1f));
        }
        navPill.addView(row,new FrameLayout.LayoutParams(-1,dp(60)));
        navPill.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->{
            int inner=(r-l)-navPill.getPaddingLeft()-navPill.getPaddingRight();
            if(inner<=0) return;
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)navIndicator.getLayoutParams();
            lp.width=inner/TABS.length;
            navIndicator.setLayoutParams(lp);
            updateNav(navProgress);
        });
        navWrap.addView(navPill,new LinearLayout.LayoutParams(-1,dp(72))); // fixed height: content flexes, nav never stretches
    }
    /** Indicator + icon/label colours follow swipe progress (0..3). */
    void updateNav(float progress){
        navProgress=progress;
        if(navPill==null) return;
        int inner=navPill.getWidth()-navPill.getPaddingLeft()-navPill.getPaddingRight();
        if(inner>0&&navIndicator!=null)
            navIndicator.setTranslationX(progress*(inner/(float)TABS.length));
        for(int i=0;i<TABS.length;i++){
            float f=Math.max(0f,1f-Math.abs(progress-i));
            if(navIcons[i]!=null) navIcons[i].setColor(lerpColor(MUTED,TEAL,f));
            if(navLabels[i]!=null){
                navLabels[i].setTextColor(lerpColor(MUTED,TEXT,f));
                navLabels[i].setTypeface(f>0.5f?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
            }
        }
    }
    int tabIndexOf(String t){
        for(int i=0;i<TABS.length;i++) if(TABS[i].equals(t)) return i;
        return 0;
    }
    void buildPage(int index){ buildPage(index,false); }
    /** quiet=true for progress refreshes: no entrance animations, so text
        never ghosts/overlaps while sync numbers update (v1.1.3). */
    void buildPage(int index,boolean quiet){
        LinearLayout saved=content;
        content=pageContent[index]; enterIndex=0;
        for(int i=0;i<content.getChildCount();i++) content.getChildAt(i).animate().cancel();
        content.removeAllViews();
        boolean prevSuppress=suppressEnter; suppressEnter=quiet;
        switch(index){
            case 1: activityScreen(); break;
            case 2: foldersScreen(); break;
            case 3: moreScreen(); break;
            default: overviewScreen();
        }
        suppressEnter=prevSuppress;
        pageDirty[index]=false;
        content=pageContent[tabIndex];
        if(saved!=null&&subScreen) content=saved;
    }
    void markOthersDirty(int index){
        for(int j=0;j<TABS.length;j++) if(j!=index) pageDirty[j]=true;
    }
    /** Go to a tab: same tab rebuilds in place, another tab slides to it. */
    void show(String t){
        int index=tabIndexOf(t);
        if(index==tabIndex&&!pager.isAnimating()){
            subScreen=false; tab=t;
            buildPage(index); markOthersDirty(index);
            content=pageContent[index];
            updateNav(index);
            return;
        }
        if(subScreen) pageDirty[tabIndex]=true; // form abandoned: rebuild on return
        subScreen=false; tab=t;
        if(pageDirty[index]) buildPage(index);
        pager.goTo(index);
    }
    /** Sub-screens (forms) live inside their tab page; swipe is paused. */
    void enterSub(String t){
        int index=tabIndexOf(t);
        tab=t; tabIndex=index; subScreen=true;
        pager.setCurrent(index);
        content=pageContent[index];
        content.removeAllViews();
        if(pageRoot[index] instanceof ScrollView)
            ((ScrollView)pageRoot[index]).scrollTo(0,0);
        updateNav(index);
    }
    static String fmtBytes(long b){
        if(b<0) return "—";
        String[] u={"B","KB","MB","GB","TB"}; double v=b; int i=0;
        while(v>=1024&&i<u.length-1){ v/=1024; i++; }
        return String.format(Locale.US,i==0?"%.0f %s":"%.2f %s",v,u[i]);
    }
    /** Human duration: 45s, 23m 30s, 1h 5m. */
    static String fmtDuration(long sec){
        if(sec<0) return "—";
        if(sec<60) return sec+"s";
        if(sec<3600){
            long m=sec/60, r=sec%60;
            return r==0?m+"m":m+"m "+r+"s";
        }
        long h=sec/3600, m=(sec%3600)/60;
        return m==0?h+"h":h+"h "+m+"m";
    }
    static String fmtTime(long ms){
        if(ms<=0) return "—";
        return new SimpleDateFormat("EEE hh:mm a",Locale.US).format(new Date(ms));
    }

    // ---- Combined Home helpers (v1.2.1: A storage-first + B tiles + C editorial) ----
    long[] quotaOf(JSONObject st,Models.Account a){
        String q=st.optString("quota_"+a.id,"");
        if(q.contains(":")){
            String[] parts=q.split(":");
            try{ return new long[]{Long.parseLong(parts[0]),Long.parseLong(parts[1])}; }
            catch(Exception ignored){}
        }
        return new long[]{-1,-1};
    }
    /** Real synced size of a pair from its snapshot signatures (size:mtime). */
    long[] pairSnapshotSize(String pairId){
        JSONObject snap=store.snapshot(pairId);
        long bytes=0; int files=0;
        Iterator<String> keys=snap.keys();
        while(keys.hasNext()){
            String sig=snap.optString(keys.next(),"");
            int colon=sig.indexOf(':');
            if(colon>0){
                try{ bytes+=Long.parseLong(sig.substring(0,colon)); files++; }
                catch(Exception ignored){}
            }
        }
        return new long[]{bytes,files};
    }
    String nextSyncLabel(JSONObject st,Models.Settings s){
        if(!s.autosync) return "Off";
        long base=Math.max(st.optLong("lastEnd"),st.optLong("lastStart"));
        if(base<=0) return "Soon";
        long next=base+s.intervalMinutes*60000L;
        if(next<=System.currentTimeMillis()) return "Soon";
        return fmtTime(next);
    }
    TextView sectionTitle(String title){
        TextView t=text(title,20,TEXT,true);
        t.setPadding(dp(Ui.S4),dp(Ui.S4),dp(Ui.S4),0);
        return t;
    }
    /** Label + value + thin calm progress bar (storage breakdowns). */
    void addBarRow(LinearLayout parent,String label,String value,float frac,int barColor){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0,dp(Ui.S2),0,0);
        TextView l=text(label,15,TEXT,false);
        l.setSingleLine(true); l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(l,new LinearLayout.LayoutParams(0,-2,1f));
        TextView val=text(value,12,MUTED,true); val.setSingleLine(true);
        LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(-2,-2);
        vlp.leftMargin=dp(Ui.S2); r.addView(val,vlp);
        parent.addView(r);
        FrameLayout track=new FrameLayout(this);
        track.setBackground(round(Ui.MUTED_SURFACE,4));
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-1,dp(Ui.S2));
        tlp.setMargins(0,dp(Ui.S1),0,dp(Ui.S1)); track.setLayoutParams(tlp);
        if(frac>0.005f){
            View fill=new View(this);
            fill.setBackground(round(barColor,4));
            // Width set after layout: fraction of the measured track.
            track.addOnLayoutChangeListener((v,left,top,right,bottom,ol,ot,orr,ob)->{
                int w=right-left; if(w<=0) return;
                int fw=Math.max(dp(Ui.S2),Math.round(w*Math.min(1f,frac)));
                if(fill.getLayoutParams()==null||fill.getLayoutParams().width!=fw)
                    fill.setLayoutParams(new FrameLayout.LayoutParams(fw,-1));
            });
            track.addView(fill,new FrameLayout.LayoutParams(0,-1));
        }
        parent.addView(track);
    }
    View homeTile(String value,String label,String sub,int accent,Runnable onTap){
        LinearLayout t=new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL);
        t.setBackground(Ui.glass(this,16)); t.setElevation(0);
        t.setPadding(dp(Ui.S3),dp(Ui.S3),dp(Ui.S3),dp(Ui.S3));
        t.setContentDescription(label+": "+value+". "+sub);
        View dot=new View(this); dot.setBackground(round(accent,4));
        LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(Ui.S5),dp(Ui.S1));
        dlp.bottomMargin=dp(Ui.S2); dot.setLayoutParams(dlp); t.addView(dot);
        TextView v=text(value,20,accent,true); v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END); t.addView(v);
        t.addView(text(label,15,MUTED,false));
        TextView s=text(sub,12,accent,false); s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END); t.addView(s);
        Ui.pressable(t);
        t.setOnClickListener(x->onTap.run());
        return t;
    }
    void scanFromHome(List<Models.Pair> pairs){
        if(pairs.isEmpty()){ toast("Add a folder pair first"); pairForm(null); return; }
        if(pairs.size()==1){ scanPairDialog(pairs.get(0)); return; }
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        final Dialog[] holder=new Dialog[1];
        for(Models.Pair p:pairs){
            TextView opt=filterOption(p.name.isEmpty()?"Folder pair":p.name,false);
            opt.setOnClickListener(v->{ if(holder[0]!=null) holder[0].dismiss(); scanPairDialog(p); });
            body.addView(opt);
        }
        holder[0]=themedDialog("Scan which folder?",body,
            new String[]{"Cancel"},new boolean[]{false},new Runnable[]{null});
        holder[0].show();
    }

    /** Combined scrollable Home (v1.2.1). Cloud storage is the hero;
        recent changes + sync status live in Activity (status also in
        the Folders header) — deliberately not on Home. */
    void overviewScreen(){
        JSONObject st=store.status();
        Models.Settings s=store.settings();
        List<Models.Pair> pairs=store.pairs();
        List<Models.Account> accounts=store.accounts();
        long enabled=pairs.stream().filter(p->p.enabled).count();
        boolean running=SyncService.isRunning();

        // 1) Greeting/date + account chip
        LinearLayout head=new LinearLayout(this); head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(Ui.S4),dp(Ui.S4),dp(Ui.S4),0);
        String date=new SimpleDateFormat("EEEE, d MMMM",Locale.US).format(new Date());
        TextView dateView=text(date.toUpperCase(Locale.US),12,TEAL,true);
        dateView.setLetterSpacing(0.14f); head.addView(dateView);
        int hour=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting=hour<12?"Good morning":hour<17?"Good afternoon":"Good evening";
        TextView greet=text(greeting,32,TEXT,true); greet.setLetterSpacing(-0.02f);
        head.addView(greet);
        LinearLayout chipRow=new LinearLayout(this); chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0,dp(Ui.S2),0,0);
        TextView chip;
        if(accounts.isEmpty()){
            chip=text("+  Add account",12,TEAL,true);
            chip.setOnClickListener(v->providerPicker());
        } else {
            Models.Account first=accounts.get(0);
            String info=st.optString("accountInfo_"+first.id,"");
            chip=text(first.provider+"  ·  "+(info.isEmpty()?first.label():info)
                +(accounts.size()>1?"  +"+(accounts.size()-1):""),12,TEXT,true);
            chip.setOnClickListener(v->show("More"));
        }
        chip.setSingleLine(true); chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.setBackground(Ui.glassDeep(this,16));
        chip.setPadding(dp(12),dp(Ui.S2),dp(12),dp(Ui.S2));
        chip.setContentDescription(accounts.isEmpty()?"Add account":"Connected account, open More");
        Ui.pressable(chip);
        chipRow.addView(chip,new LinearLayout.LayoutParams(-2,-2));
        head.addView(chipRow);
        content.addView(head);

        // 2) Cloud storage hero: large centre ring, huge %
        long usedSum=0,totalSum=0; boolean anyUsed=false,anyTotal=false;
        for(Models.Account a:accounts){
            long[] q=quotaOf(st,a);
            if(q[0]>=0){ usedSum+=q[0]; anyUsed=true; }
            if(q[1]>0){ totalSum+=q[1]; anyTotal=true; }
        }
        LinearLayout storage=card();
        storage.addView(text("Cloud storage",20,TEXT,true));
        if(accounts.isEmpty()){
            TextView none=text("No account connected yet.",15,MUTED,false);
            none.setPadding(0,dp(Ui.S2),0,0); storage.addView(none);
            Button add=button("+  Add account",true);
            add.setOnClickListener(v->providerPicker());
            LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(-1,-2);
            alp.setMargins(0,dp(Ui.S3),0,0); add.setLayoutParams(alp); storage.addView(add);
        } else {
            float frac=(anyUsed&&anyTotal&&totalSum>0)?(float)usedSum/totalSum:0f;
            FrameLayout ringBox=new FrameLayout(this);
            Ui.RingView ring=new Ui.RingView(this);
            ring.setContentDescription(anyTotal
                ?"Cloud storage used "+Math.round(frac*100)+"%":"Cloud storage, quota not read yet");
            ringBox.addView(ring,new FrameLayout.LayoutParams(-1,-1));
            LinearLayout centre=new LinearLayout(this);
            centre.setOrientation(LinearLayout.VERTICAL); centre.setGravity(Gravity.CENTER);
            TextView pct=text(anyTotal?Math.round(frac*100)+"%":"—",32,TEXT,true);
            pct.setGravity(Gravity.CENTER); pct.setLetterSpacing(-0.02f); centre.addView(pct);
            TextView usedLbl=text("USED",12,MUTED,false);
            usedLbl.setGravity(Gravity.CENTER); usedLbl.setLetterSpacing(0.12f);
            centre.addView(usedLbl);
            ringBox.addView(centre,new FrameLayout.LayoutParams(-1,-1));
            LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(dp(176),dp(176));
            rlp.gravity=Gravity.CENTER_HORIZONTAL;
            rlp.setMargins(0,dp(Ui.S3),0,dp(Ui.S2));
            storage.addView(ringBox,rlp);
            ring.setFraction(frac);
            if(anyUsed){
                addRow(storage,"Used",fmtBytes(usedSum));
                if(anyTotal){
                    addRow(storage,"Free",fmtBytes(Math.max(0,totalSum-usedSum)));
                    addRow(storage,"Total",fmtBytes(totalSum));
                } else {
                    addRow(storage,"Free","—");
                    addRow(storage,"Total","—");
                }
            } else {
                TextView note=text("Sync once to read quota",12,MUTED,false);
                note.setGravity(Gravity.CENTER); storage.addView(note);
            }
        }
        content.addView(storage);

        // 3) Quick actions: Sync now + Add folder + Scan
        LinearLayout actions=new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2));
        String syncLabel="Sync now";
        if(running){
            long ls=st.optLong("lastStart");
            if(ls!=heroSyncStart){ heroSyncStart=ls; heroPctShown=0; }
            int tf=Math.max(1,st.optInt("progTotalFiles"));
            int pct=st.optInt("progTotalFiles")<=0?0
                :Math.min(100,st.optInt("progDoneFiles")*100/tf);
            heroPctShown=Math.max(heroPctShown,pct);
            syncLabel="Syncing "+heroPctShown+"%";
            scheduleOverviewRefresh();
        }
        Button sync=button(syncLabel,true);
        sync.setEnabled(!running); sync.setSingleLine(true);
        sync.setOnClickListener(v->{ v.setEnabled(false); startSync(); });
        Button addFolder=button("Add folder",false); addFolder.setSingleLine(true);
        addFolder.setOnClickListener(v->pairForm(null));
        Button scan=button("Scan",false); scan.setSingleLine(true);
        scan.setOnClickListener(v->scanFromHome(pairs));
        Button[] quick={sync,addFolder,scan};
        for(int i=0;i<quick.length;i++){
            LinearLayout.LayoutParams qlp=new LinearLayout.LayoutParams(0,-2,i==0?1.4f:1f);
            if(i>0) qlp.leftMargin=dp(Ui.S2);
            quick[i].setLayoutParams(qlp); actions.addView(quick[i]);
        }
        content.addView(actions);
        if(running){
            long spd=st.optLong("progSpeedBps"); long eta=st.optLong("progEtaSec",-1);
            TextView prog=text(st.optInt("progDoneFiles")+" / "+st.optInt("progTotalFiles")+" files"
                +(spd>1024?"  •  "+fmtBytes(spd)+"/s":"")
                +(eta>0?"  •  ETA "+fmtDuration(eta):""),12,MUTED,false);
            prog.setGravity(Gravity.CENTER);
            content.addView(prog);
        }

        // 4) Dashboard tiles (2-col, tappable)
        LinearLayout tileRow1=new LinearLayout(this); tileRow1.setOrientation(LinearLayout.HORIZONTAL);
        tileRow1.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),0);
        View t1=homeTile(String.valueOf(pairs.size()),"Folder pairs",
            enabled+" on",Ui.accentAt(0),()->show("Folders"));
        View t2=homeTile(String.valueOf(accounts.size()),"Accounts",
            accounts.isEmpty()?"Add one":"Connected",Ui.accentAt(1),()->show("More"));
        tileRow1.addView(t1,new LinearLayout.LayoutParams(0,-2,1f));
        LinearLayout.LayoutParams t2lp=new LinearLayout.LayoutParams(0,-2,1f);
        t2lp.leftMargin=dp(Ui.S2); tileRow1.addView(t2,t2lp);
        content.addView(tileRow1);
        LinearLayout tileRow2=new LinearLayout(this); tileRow2.setOrientation(LinearLayout.HORIZONTAL);
        tileRow2.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2));
        View t3=homeTile(nextSyncLabel(st,s),"Next sync",
            s.autosync?"every "+s.intervalMinutes+" min":"Autosync off",Ui.accentAt(2),()->show("More"));
        View t4=homeTile(String.valueOf(s.parallelTransfers),"Parallel uploads",
            "at once",Ui.accentAt(3),()->show("More"));
        tileRow2.addView(t3,new LinearLayout.LayoutParams(0,-2,1f));
        LinearLayout.LayoutParams t4lp=new LinearLayout.LayoutParams(0,-2,1f);
        t4lp.leftMargin=dp(Ui.S2); tileRow2.addView(t4,t4lp);
        content.addView(tileRow2);

        // 5a) Storage by folder (real snapshot sizes)
        content.addView(sectionTitle("Storage by folder"));
        LinearLayout byFolder=card();
        List<Object[]> folderSizes=new ArrayList<>();
        long maxFolder=0;
        for(Models.Pair p:pairs){
            long[] sz=pairSnapshotSize(p.id);
            folderSizes.add(new Object[]{p,sz[0],sz[1]});
            if(sz[0]>maxFolder) maxFolder=sz[0];
        }
        folderSizes.sort((a,b)->Long.compare((Long)b[1],(Long)a[1]));
        boolean anyFolder=false; int folderBar=0;
        for(Object[] e:folderSizes){
            long bytes=(Long)e[1]; if(bytes<=0) continue;
            anyFolder=true;
            Models.Pair p=(Models.Pair)e[0];
            addBarRow(byFolder,p.name.isEmpty()?"Folder pair":p.name,
                fmtBytes(bytes)+" · "+e[2]+" files",
                maxFolder>0?(float)bytes/maxFolder:0f,Ui.accentAt(folderBar++));
        }
        if(!anyFolder)
            byFolder.addView(text(pairs.isEmpty()?"No folder pairs yet."
                :"Sync once to see folder sizes here.",15,MUTED,false));
        content.addView(byFolder);

        // 5b) Storage by account (real quotas)
        content.addView(sectionTitle("Storage by account"));
        LinearLayout byAccount=card();
        if(accounts.isEmpty()){
            byAccount.addView(text("No account connected yet.",15,MUTED,false));
        }
        int accountBar=0;
        for(Models.Account a:accounts){
            int barColor=Ui.accentAt(accountBar++);
            long[] q=quotaOf(st,a);
            String info=st.optString("accountInfo_"+a.id,"");
            String label=a.provider+" · "+(info.isEmpty()?a.label():info);
            if(q[0]>=0&&q[1]>0)
                addBarRow(byAccount,label,fmtBytes(q[0])+" / "+fmtBytes(q[1])
                    +" · "+Math.round(100f*q[0]/q[1])+"%",(float)q[0]/q[1],barColor);
            else if(q[0]>=0)
                addBarRow(byAccount,label,fmtBytes(q[0])+" used",0f,barColor);
            else
                addBarRow(byAccount,label,"Sync once to read quota",0f,barColor);
        }
        content.addView(byAccount);

        // 6) Folder pairs with liquid toggles
        content.addView(sectionTitle("Folder pairs"));
        LinearLayout pairCard=card();
        if(pairs.isEmpty()){
            pairCard.addView(text("No folder pairs yet.",15,MUTED,false));
            Button add=button("+  Add folder pair",true);
            add.setOnClickListener(v->pairForm(null));
            LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(-1,-2);
            alp.setMargins(0,dp(Ui.S3),0,0); add.setLayoutParams(alp); pairCard.addView(add);
        }
        for(int i=0;i<pairs.size();i++){
            Models.Pair p=pairs.get(i);
            if(i>0){
                View div=new View(this); div.setBackgroundColor(Ui.DIVIDER);
                pairCard.addView(div,new LinearLayout.LayoutParams(-1,1));
            }
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0,dp(Ui.S2),0,dp(Ui.S2));
            Ui.IconView icon=new Ui.IconView(this,Ui.IconView.FOLDER_FILL,TEAL);
            row.addView(icon,new LinearLayout.LayoutParams(dp(Ui.S6),dp(Ui.S6)));
            LinearLayout names=new LinearLayout(this); names.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(0,-2,1f);
            nlp.leftMargin=dp(12); nlp.rightMargin=dp(Ui.S2); names.setLayoutParams(nlp);
            TextView name=text(p.name.isEmpty()?"Folder pair":p.name,15,TEXT,true);
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(name);
            Models.Account a=store.account(p.accountId);
            TextView sub=text(p.method+" · "+(a==null?"account missing":a.provider)
                +" "+p.remotePath,12,MUTED,false);
            sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(sub);
            row.addView(names);
            Ui.SquashToggle sw=new Ui.SquashToggle(this); sw.setChecked(p.enabled);
            sw.setContentDescription((p.name.isEmpty()?"Folder pair":p.name)+" enabled");
            sw.setOnChangedListener(on->{
                List<Models.Pair> l=store.pairs();
                for(Models.Pair x:l) if(x.id.equals(p.id)) x.enabled=on;
                store.savePairs(l);
                store.log(new SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(new Date())
                    +"  "+(on?"Pair turned ON: ":"Skipped (pair is OFF): ")+p.name);
                toast(on?"Pair on — will sync":"Pair OFF — uploads stopped");
                markOthersDirty(0);
                content.postDelayed(()->{ if(tab.equals("Overview")&&!subScreen) buildPage(0,true); },450);
            });
            row.addView(sw);
            pairCard.addView(row);
        }
        content.addView(pairCard);

        // 7) Next scheduled sync + autosync toggle
        LinearLayout next=card();
        LinearLayout nextRow=new LinearLayout(this); nextRow.setOrientation(LinearLayout.HORIZONTAL);
        nextRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout nextText=new LinearLayout(this); nextText.setOrientation(LinearLayout.VERTICAL);
        nextText.addView(text("Next scheduled sync",20,TEXT,true));
        nextText.addView(text(s.autosync
            ?nextSyncLabel(st,s)+" · every "+s.intervalMinutes+" min"
            :"Autosync is off",15,MUTED,false));
        nextRow.addView(nextText,new LinearLayout.LayoutParams(0,-2,1f));
        Ui.SquashToggle autoSw=new Ui.SquashToggle(this); autoSw.setChecked(s.autosync);
        autoSw.setContentDescription("Autosync");
        autoSw.setOnChangedListener(on->{
            Models.Settings ns=store.settings(); ns.autosync=on;
            store.saveSettings(ns); Scheduler.apply(this);
            toast(on?"Autosync on":"Autosync off");
            markOthersDirty(0);
            content.postDelayed(()->{ if(tab.equals("Overview")&&!subScreen) buildPage(0,true); },450);
        });
        nextRow.addView(autoSw);
        next.addView(nextRow);
        content.addView(next);

        Space tail=new Space(this);
        content.addView(tail,new LinearLayout.LayoutParams(-1,dp(Ui.S4)));
    }
    void startSync(){
        long now=System.currentTimeMillis();
        if(SyncService.isRunning()||now-lastSyncTapMs<2500) return; // one tap = one run
        lastSyncTapMs=now;
        if(!Scheduler.startSync(this)) return; // already running/debounced: no toast, no queue
        heroPctShown=0; heroSyncStart=0;
        toast("Sync started");
        root.postDelayed(()->{ if(tab.equals("Overview")&&!subScreen) buildPage(0,true);
            else pageDirty[0]=true; },600);
    }

    /** Sync status + recent changes summary — moved off Home (v1.2.1),
        now at the top of Activity's scrolling list. */
    LinearLayout syncStatusCard(){
        JSONObject st=store.status();
        Models.Settings s=store.settings();
        LinearLayout c=card();
        c.addView(text("Sync status",20,TEXT,true));
        addRow(c,"Last sync",fmtTime(st.optLong("lastStart")));
        addRow(c,"Ended",fmtTime(st.optLong("lastEnd")));
        addRow(c,"Duration",fmtDuration(st.optLong("durationSec")));
        addRow(c,"Status",SyncService.isRunning()?"Syncing\u2026":st.optString("state","Ready"),TEAL);
        addRow(c,"Autosync",s.autosync?("every "+s.intervalMinutes+" min"):"Off");
        if(SyncService.isRunning()){
            int df=st.optInt("progDoneFiles"), tf=st.optInt("progTotalFiles");
            long db=st.optLong("progDoneBytes"), tb=st.optLong("progTotalBytes");
            addRow(c,"Files",df+" / "+tf+" done \u2022 "+Math.max(0,tf-df)+" left");
            addRow(c,"Data",fmtBytes(db)+" / "+fmtBytes(tb));
            addRow(c,"Remaining",fmtBytes(Math.max(0,tb-db))+" left");
            addRow(c,"Already synced (skip)",st.optInt("progSkipped")+" files");
            long spd=st.optLong("progSpeedBps"); long eta=st.optLong("progEtaSec",-1);
            if(spd>1024) addRow(c,"Speed",fmtBytes(spd)+"/s"
                +(eta>0?" \u2022 ETA "+fmtDuration(eta):"")
                +(st.optInt("progActive")>1?" \u2022 "+st.optInt("progActive")+" files at once":""));
            String cur=st.optString("progCurrent","");
            if(!cur.isEmpty()) addRow(c,"Current file",cur);
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(Math.max(1,tf));
            bar.setProgressTintList(ColorStateList.valueOf(TEAL));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.MUTED_SURFACE));
            if(Build.VERSION.SDK_INT>=24) bar.setProgress(df,true); else bar.setProgress(df);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-1,dp(Ui.S2));
            blp.setMargins(0,dp(Ui.S2),0,dp(Ui.S1)); bar.setLayoutParams(blp); c.addView(bar);
        }
        String errs=st.optString("errors","");
        if(!errs.isEmpty()){
            TextView et=text("Last sync errors",15,RED,true);
            et.setPadding(0,dp(Ui.S3),0,0); c.addView(et);
            c.addView(text(errs.trim(),12,MUTED,false));
        }
        TextView rc=text("Recent changes",20,TEXT,true);
        rc.setPadding(0,dp(Ui.S4),0,0); c.addView(rc);
        addRow(c,"\u2191 Uploaded",st.optInt("uploaded")+" files \u00b7 "+fmtBytes(st.optLong("bytesUp")));
        addRow(c,"\u2193 Downloaded",st.optInt("downloaded")+" files \u00b7 "+fmtBytes(st.optLong("bytesDown")));
        addRow(c,"Deleted on device",st.optInt("deletedLocal")+" files");
        addRow(c,"Deleted in cloud",st.optInt("deletedRemote")+" files");
        addRow(c,"\u2713 Skipped (already synced)",st.optInt("skipped")+" \u00b7 "+fmtBytes(st.optLong("skippedBytes")));
        return c;
    }

    void activityScreen(){
        header("Activity",activityFilter==0&&activityDate==null?"Sync history"
            :"Sync history · "+FILTERS[activityFilter]
                +(activityDate==null?"":" · "+dateFilterLabel(activityDate)));
        String h=store.history();
        String[] lines=h.isEmpty()?new String[0]:h.split("\n");
        int up=0,down=0,err=0,skip=0;
        for(String l:lines){
            if(l.contains("  Uploaded ")) up++;
            else if(l.contains("  Downloaded ")) down++;
            else if(l.contains("  ERROR ")) err++;
            else if(l.contains("Skipped")) skip++;
        }
        // Equal-width summary chips, one line each.
        LinearLayout chips=new LinearLayout(this); chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(12),dp(Ui.S2),dp(12),dp(Ui.S2));
        chips.addView(summaryChip("↑ "+up,"uploaded",TEAL),new LinearLayout.LayoutParams(0,-2,1f));
        chips.addView(summaryChip("↓ "+down,"downloaded",INFO),new LinearLayout.LayoutParams(0,-2,1f));
        chips.addView(summaryChip("✓ "+skip,"skipped",MUTED),new LinearLayout.LayoutParams(0,-2,1f));
        chips.addView(summaryChip("! "+err,"errors",err>0?RED:MUTED),new LinearLayout.LayoutParams(0,-2,1f));
        content.addView(chips);

        // Sticky actions: outside the scrolling list, always reachable.
        LinearLayout actions=new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setBackgroundColor(BG);
        actions.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2));
        Button clear=button("Clear history",false);
        clear.setSingleLine(true); clear.setPadding(dp(Ui.S2),0,dp(Ui.S2),0);
        clear.setOnClickListener(v->holdConfirmDialog("Clear history?","All sync history entries will be removed.","Hold to clear",
            ()->{ store.clearHistory(); expandedDays.clear(); show("Activity"); }));
        Models.Settings st=store.settings();
        Button hide=button(st.hideExclusions?"Show exclusions":"Hide exclusions",false);
        hide.setSingleLine(true); hide.setPadding(dp(Ui.S2),0,dp(Ui.S2),0);
        hide.setOnClickListener(v->{
            Models.Settings ns=store.settings(); ns.hideExclusions=!ns.hideExclusions;
            store.saveSettings(ns); show("Activity");
        });
        LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(0,-2,1f);
        alp.rightMargin=dp(Ui.S2); clear.setLayoutParams(alp);
        LinearLayout.LayoutParams alp2=new LinearLayout.LayoutParams(0,-2,1f);
        alp2.rightMargin=dp(Ui.S2); hide.setLayoutParams(alp2);
        actions.addView(clear); actions.addView(hide);
        // Filter button with active dot; opens the filter sheet (v1.1.2).
        FrameLayout filterWrap=new FrameLayout(this);
        LinearLayout filterBtn=new LinearLayout(this);
        filterBtn.setOrientation(LinearLayout.HORIZONTAL);
        filterBtn.setGravity(Gravity.CENTER);
        filterBtn.setBackground(Ui.glass(this,32));
        filterBtn.setPadding(dp(12),0,dp(12),0);
        filterBtn.setContentDescription("Filter activity, currently "+FILTERS[activityFilter]
            +(activityDate==null?"":", "+dateFilterLabel(activityDate)));
        Ui.IconView filterIcon=new Ui.IconView(this,Ui.IconView.FILTER,
            activityFilter==0&&activityDate==null?MUTED:TEAL);
        filterBtn.addView(filterIcon,new LinearLayout.LayoutParams(dp(20),dp(20)));
        Ui.pressable(filterBtn);
        filterBtn.setOnClickListener(v->filterSheet(lines));
        filterWrap.addView(filterBtn,new FrameLayout.LayoutParams(-1,-1));
        if(activityFilter!=0||activityDate!=null){
            View dot=new View(this);
            GradientDrawable dg=new GradientDrawable(); dg.setShape(GradientDrawable.OVAL);
            dg.setColor(TEAL); dot.setBackground(dg);
            FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(dp(8),dp(8));
            dlp.gravity=Gravity.TOP|Gravity.END; dlp.topMargin=dp(4); dlp.rightMargin=dp(4);
            filterWrap.addView(dot,dlp);
        }
        actions.addView(filterWrap,new LinearLayout.LayoutParams(dp(Ui.S7),dp(Ui.S7)));
        content.addView(actions);
        View actionsDiv=new View(this); actionsDiv.setBackgroundColor(Ui.DIVIDER);
        content.addView(actionsDiv,new LinearLayout.LayoutParams(-1,1));

        // Scrolling list: date-wise accordion groups (v1.1.2). Latest date
        // expanded, older dates collapsed until tapped.
        ScrollView listScroll=new ScrollView(this);
        listScroll.setFillViewport(true);
        LinearLayout rows=new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0,dp(Ui.S2),0,dp(Ui.S4));
        listScroll.addView(rows,new ViewGroup.LayoutParams(-1,-2));
        content.addView(listScroll,new LinearLayout.LayoutParams(-1,0,1f));
        rows.addView(syncStatusCard());

        // Group matching entries by day, preserving newest-first order.
        LinkedHashMap<String,List<String[]>> groups=new LinkedHashMap<>();
        int matched=0;
        for(String line:lines){
            if(line.trim().isEmpty()) continue;
            String time="",msg=line;
            if(line.length()>15&&line.charAt(2)==' '){
                time=line.substring(0,15).trim(); msg=line.substring(15).trim();
            }
            if(!matchesFilter(msg)) continue;
            String d=time.length()>=6?time.substring(0,6):"Earlier";
            if(!matchesDate(d)) continue;
            matched++;
            if(matched>1000) break;
            List<String[]> g=groups.get(d);
            if(g==null){ g=new ArrayList<>(); groups.put(d,g); }
            g.add(new String[]{time,msg});
        }
        if(groups.isEmpty()){
            LinearLayout c=card();
            c.addView(text(lines.length==0?"No sync activity yet."
                :"No entries match this filter.",15,MUTED,false));
            rows.addView(c);
        }
        boolean first=true;
        for(Map.Entry<String,List<String[]>> e:groups.entrySet()){
            final String day=e.getKey();
            final List<String[]> entries=e.getValue();
            // Latest date open by default; a date filter auto-expands matches.
            final boolean open=expandedDays.contains(day)
                ||(first&&!collapsedDays.contains(day))
                ||(activityDate!=null&&!collapsedDays.contains(day));
            LinearLayout head=new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(dp(Ui.S3),dp(12),dp(Ui.S3),dp(12));
            head.setContentDescription(day+", "+entries.size()+" entries, "
                +(open?"expanded":"collapsed"));
            TextView dh=text(day.toUpperCase(Locale.US),12,TEAL,true);
            dh.setLetterSpacing(0.12f);
            head.addView(dh,new LinearLayout.LayoutParams(0,-2,1f));
            TextView cnt=text(entries.size()+"",12,MUTED,false);
            head.addView(cnt);
            TextView chev=text(open?"▾":"▸",15,TEAL,true);
            chev.setPadding(dp(Ui.S2),0,0,0);
            head.addView(chev);
            Ui.pressable(head);
            final LinearLayout body=new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setVisibility(open?View.VISIBLE:View.GONE);
            for(String[] en:entries) body.addView(historyRow(en[0],en[1]));
            head.setOnClickListener(v->{
                boolean nowOpen=body.getVisibility()!=View.VISIBLE;
                body.setVisibility(nowOpen?View.VISIBLE:View.GONE);
                chev.setText(nowOpen?"▾":"▸");
                if(nowOpen){ expandedDays.add(day); collapsedDays.remove(day); }
                else { collapsedDays.add(day); expandedDays.remove(day); }
                head.setContentDescription(day+", "+entries.size()+" entries, "
                    +(nowOpen?"expanded":"collapsed"));
            });
            rows.addView(head);
            rows.addView(body);
            first=false;
        }
        if(matched>1000){
            TextView more=text("Showing latest 1000 entries",12,MUTED,false);
            more.setGravity(Gravity.CENTER); more.setPadding(0,dp(Ui.S2),0,0);
            rows.addView(more);
        }
    }
    boolean matchesFilter(String msg){
        switch(activityFilter){
            case 1: return msg.startsWith("Uploaded ");
            case 2: return msg.startsWith("Downloaded ");
            case 3: return msg.startsWith("Skipped")||msg.startsWith("Excluded");
            case 4: return msg.startsWith("ERROR ");
            default: return true;
        }
    }
    static String dayString(int daysAgo){
        Calendar cal=Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR,-daysAgo);
        return new SimpleDateFormat("dd MMM",Locale.US).format(cal.getTime());
    }
    boolean matchesDate(String day){
        if(activityDate==null) return true;
        if(activityDate.equals("TODAY")) return day.equals(dayString(0));
        if(activityDate.equals("YESTERDAY")) return day.equals(dayString(1));
        if(activityDate.equals("LAST7")){
            for(int i=0;i<7;i++) if(day.equals(dayString(i))) return true;
            return false;
        }
        return day.equals(activityDate);
    }
    String dateFilterLabel(String sel){
        if(sel==null) return "All dates";
        if(sel.equals("TODAY")) return "Today";
        if(sel.equals("YESTERDAY")) return "Yesterday";
        if(sel.equals("LAST7")) return "Last 7 days";
        return sel;
    }
    /** Filter sheet: type + date options, Reset / Show results (v1.1.2). */
    void filterSheet(String[] lines){
        final int[] selType={activityFilter};
        final String[] selDate={activityDate};
        // Specific dates present in history, newest first.
        List<String> dates=new ArrayList<>();
        for(String line:lines){
            if(line.length()>15&&line.charAt(2)==' '){
                String d=line.substring(0,6);
                if(!dates.contains(d)) dates.add(d);
            }
        }
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv=new ScrollView(this);
        sv.addView(body,new ViewGroup.LayoutParams(-1,-2));
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1,
            (int)(getResources().getDisplayMetrics().heightPixels*0.55)));
        final List<Runnable> refreshers=new ArrayList<>();
        body.addView(text("TYPE",12,TEAL,true));
        String[] typeLabels={"All","↑ Uploaded","↓ Downloaded","✓ Skipped","⚠ Errors"};
        for(int i=0;i<typeLabels.length;i++){
            final int idx=i;
            TextView opt=filterOption(typeLabels[i],selType[0]==idx);
            opt.setOnClickListener(v->{ selType[0]=idx;
                for(Runnable r:refreshers) r.run(); });
            refreshers.add(()->styleFilterOption(opt,selType[0]==idx));
            body.addView(opt);
        }
        TextView dateHead=text("DATE",12,TEAL,true);
        dateHead.setPadding(0,dp(Ui.S3),0,0); body.addView(dateHead);
        List<String[]> dateOpts=new ArrayList<>();
        dateOpts.add(new String[]{null,"All dates"});
        dateOpts.add(new String[]{"TODAY","Today"});
        dateOpts.add(new String[]{"YESTERDAY","Yesterday"});
        dateOpts.add(new String[]{"LAST7","Last 7 days"});
        for(String d:dates) dateOpts.add(new String[]{d,d});
        for(String[] o:dateOpts){
            final String val=o[0];
            TextView opt=filterOption(o[1],
                val==null?selDate[0]==null:val.equals(selDate[0]));
            opt.setOnClickListener(v->{ selDate[0]=val;
                for(Runnable r:refreshers) r.run(); });
            refreshers.add(()->styleFilterOption(opt,
                val==null?selDate[0]==null:val.equals(selDate[0])));
            body.addView(opt);
        }
        themedDialog("Filter activity",sv,
            new String[]{"Reset","Show results"},new boolean[]{false,true},
            new Runnable[]{
                ()->{ activityFilter=0; activityDate=null;
                    expandedDays.clear(); collapsedDays.clear(); buildPage(1); },
                ()->{ activityFilter=selType[0]; activityDate=selDate[0];
                    expandedDays.clear(); collapsedDays.clear(); buildPage(1); }
            }).show();
    }
    TextView filterOption(String label,boolean selected){
        TextView t=text((selected?"●  ":"○  ")+label,15,selected?TEAL:TEXT,selected);
        t.setPadding(dp(12),dp(12),dp(12),dp(12));
        t.setBackground(Ui.glassDeep(this,16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(Ui.S1),0,dp(Ui.S1)); t.setLayoutParams(lp);
        Ui.pressable(t);
        return t;
    }
    void styleFilterOption(TextView t,boolean selected){
        String s=t.getText().toString();
        if(s.length()>3) s=s.substring(3);
        t.setText((selected?"●  ":"○  ")+s);
        t.setTextColor(selected?TEAL:TEXT);
        t.setTypeface(selected?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
    }
    TextView dayHeader(String day){
        TextView dh=text(day.toUpperCase(Locale.US),12,TEAL,true);
        dh.setLetterSpacing(0.12f);
        dh.setPadding(dp(Ui.S3),dp(Ui.S3),dp(Ui.S3),dp(Ui.S2));
        return dh;
    }
    View summaryChip(String value,String label,int color){
        LinearLayout chip=new LinearLayout(this); chip.setOrientation(LinearLayout.VERTICAL);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(Ui.glassDeep(this,16));
        chip.setPadding(dp(Ui.S1),dp(Ui.S2),dp(Ui.S1),dp(Ui.S2));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(Ui.S8));
        lp.setMargins(dp(Ui.S1),0,dp(Ui.S1),0); chip.setLayoutParams(lp);
        TextView v=text(value,15,color,true); v.setGravity(Gravity.CENTER);
        v.setSingleLine(true); v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView l=text(label,12,MUTED,false); l.setGravity(Gravity.CENTER);
        l.setSingleLine(true); l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        chip.addView(v); chip.addView(l);
        return chip;
    }
    TextView statChip(String label,int color){
        TextView t=text(label,12,color,true); t.setGravity(Gravity.CENTER);
        t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setBackground(round(CARD2,16)); t.setPadding(dp(Ui.S1),dp(Ui.S2),dp(Ui.S1),dp(Ui.S2));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(Ui.S1),0,dp(Ui.S1),0); t.setLayoutParams(lp);
        return t;
    }
    View historyRow(String time,String msg){
        int icon=Ui.IconView.INFO; String title=msg,sub=""; int color=MUTED;
        Object[][] kinds={
            {"Uploaded ",Ui.IconView.UP,TEAL},
            {"Downloaded ",Ui.IconView.DOWN,INFO},
            {"Skipped (already in cloud): ",Ui.IconView.CHECK,MUTED},
            {"Skipped (pair is OFF): ",Ui.IconView.PAUSE,WARNING},
            {"Pair turned ON: ",Ui.IconView.CHECK,TEAL},
            {"ERROR ",Ui.IconView.WARN,RED},
            {"Deleted in device: ",Ui.IconView.TRASH,WARNING},
            {"Deleted in cloud: ",Ui.IconView.TRASH,WARNING},
            {"Excluded by name/hidden rule: ",Ui.IconView.BLOCK,MUTED},
            {"Sync started: ",Ui.IconView.SYNC,TEAL},
            {"Sync finished: ",Ui.IconView.CHECK,TEAL},
            {"Pair done: ",Ui.IconView.CHECK,TEAL},
            {"Sync stopped: ",Ui.IconView.PAUSE,WARNING},
            {"Scan: ",Ui.IconView.SCAN,TEAL},
            {"Retry ",Ui.IconView.SYNC,MUTED}};
        for(Object[] k:kinds){
            if(msg.startsWith((String)k[0])){
                icon=(Integer)k[1]; color=(Integer)k[2];
                title=msg.substring(((String)k[0]).length()).trim();
                break;
            }
        }
        // split filename / folder for file entries
        if(title.startsWith("/")&&title.contains("/")){
            int slash=title.lastIndexOf('/');
            sub=title.substring(0,slash==0?1:slash);
            title=title.substring(slash+1);
            if(title.isEmpty()) title=sub;
        }
        // Uniform row height; fixed circular icon that can never be squeezed.
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(Ui.glass(this,16));
        c.setPadding(dp(12),0,dp(12),0);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(Ui.S8));
        lp.setMargins(dp(Ui.S3),dp(Ui.S1),dp(Ui.S3),dp(Ui.S1)); c.setLayoutParams(lp);
        FrameLayout iconBox=new FrameLayout(this);
        iconBox.setBackground(Ui.glassDeep(this,20));
        Ui.IconView ic=new Ui.IconView(this,icon,color);
        FrameLayout.LayoutParams iclp=new FrameLayout.LayoutParams(dp(20),dp(20));
        iclp.gravity=Gravity.CENTER; iconBox.addView(ic,iclp);
        c.addView(iconBox,new LinearLayout.LayoutParams(dp(Ui.S6),dp(Ui.S6)));
        LinearLayout mid=new LinearLayout(this); mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams midlp=new LinearLayout.LayoutParams(0,-2,1f);
        midlp.leftMargin=dp(12); midlp.rightMargin=dp(Ui.S2);
        TextView tt=text(title,15,TEXT,true);
        tt.setSingleLine(true); tt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(tt);
        if(!sub.isEmpty()){
            TextView st2=text(sub,12,MUTED,false);
            st2.setSingleLine(true); st2.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(st2);
        }
        c.addView(mid,midlp);
        String clock=time.length()>7?time.substring(7):time;
        TextView timeView=text(clock,12,MUTED,false);
        timeView.setSingleLine(true);
        c.addView(timeView);
        if(msg.startsWith("ERROR ")){
            TextView chev=text("›",20,RED,true);
            chev.setPadding(dp(Ui.S2),0,0,0);
            c.addView(chev);
            c.setContentDescription("Sync error. Tap to see what happened and what to do.");
            Ui.pressable(c);
            final String fTime=time, fMsg=msg;
            c.setOnClickListener(v->errorDialog(fTime,fMsg));
        }
        return c;
    }

    /** Plain-language error details (v1.1.3): what happened, what to do
        next, file + time, technical detail small below. Never raw HTML. */
    void errorDialog(String time,String msg){
        String raw=msg.startsWith("ERROR ")?msg.substring(6).trim():msg;
        String path="", detail=raw;
        int colon=raw.indexOf(": ");
        if(colon>0){ path=raw.substring(0,colon).trim(); detail=raw.substring(colon+2).trim(); }
        String hay=(path+" "+detail).toLowerCase(Locale.US);
        String title, explain, next;
        boolean retry=true;
        if(hay.contains(".pending-")||hay.contains("pending")){
            title="File was still being recorded";
            explain="This was a temporary file Android creates while a screen recording "
                +"or download is still in progress. It was not finished yet, so it was "
                +"skipped safely — nothing is lost.";
            next="Finish the recording, then sync again. The finished file will upload "
                +"under its real name. Temporary .pending files are now ignored automatically.";
        } else if(hay.contains("quota")||hay.contains("storage full")
                ||hay.contains("insufficient storage")||hay.contains("507")){
            title="Cloud storage is full";
            explain="Your cloud storage has no free space left, so this file could not be uploaded.";
            next="Free up space in your cloud storage (or upgrade the plan), then tap Retry sync.";
        } else if(hay.contains("unknownhost")||hay.contains("no internet")
                ||hay.contains("network")||hay.contains("timed out")||hay.contains("timeout")
                ||hay.contains("failed to connect")||hay.contains("unreachable")
                ||hay.contains("connection reset")||hay.contains("eofexception")){
            title="No internet connection";
            explain="The connection dropped or was not available while syncing this file.";
            next="Check your Wi-Fi or mobile data, then tap Retry sync.";
        } else if(hay.contains("401")||hay.contains("unauthorized")
                ||hay.contains("invalid_grant")||hay.contains("token")&&hay.contains("expir")){
            title="Sign-in expired";
            explain="Your cloud account sign-in is no longer valid, so the app could not access it.";
            next="Go to More, tap the account and connect it again, then tap Retry sync.";
        } else if(hay.contains("403")||hay.contains("permission")||hay.contains("forbidden")
                ||hay.contains("access denied")){
            title="Permission denied";
            explain="The cloud storage refused access to this file or folder.";
            next="Check the account is connected in More and the folder still exists, then tap Retry sync.";
        } else if(hay.contains("404")||hay.contains("not found")
                ||hay.contains("no such file")||hay.contains("deleted")){
            title="File not found";
            explain="This file was moved or deleted before it could sync, so it was skipped.";
            next="If you still need it, put it back in the synced folder and tap Retry sync.";
        } else if(hay.contains("429")||hay.contains("rate limit")||hay.contains("too many")){
            title="Cloud asked us to slow down";
            explain="Too many requests were sent in a short time, so the cloud paused this file.";
            next="Wait a few minutes, then tap Retry sync. Lowering Parallel transfers in More → Settings also helps.";
        } else if(hay.contains("500")||hay.contains("502")||hay.contains("503")
                ||hay.contains("server error")||hay.contains("internal error")){
            title="Cloud server problem";
            explain="The cloud service had a temporary problem. This is not caused by your phone or files.";
            next="Wait a little while, then tap Retry sync.";
        } else if(hay.contains("locked")||hay.contains("busy")||hay.contains("in use")
                ||hay.contains("changed")&&hay.contains("size")){
            title="File was in use";
            explain="Another app was still writing to this file while it was syncing.";
            next="Close the app using it, then tap Retry sync.";
        } else {
            title="This file could not sync";
            explain="Something went wrong while syncing this file. Your other files are unaffected.";
            next="Tap Retry sync. If it keeps happening, check the account in More and your internet connection.";
        }
        String clean=detail.replaceAll("(?s)<[^>]+>"," ")
            .replaceAll("\\s+"," ").trim();
        if(clean.length()>240) clean=clean.substring(0,240)+"…";
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text(explain,15,TEXT,false));
        TextView nextView=text("What to do: "+next,15,TEAL,false);
        nextView.setPadding(0,dp(Ui.S3),0,0); body.addView(nextView);
        if(!path.isEmpty()){
            TextView pv=text("File: "+path,12,MUTED,false);
            pv.setPadding(0,dp(Ui.S3),0,0); body.addView(pv);
        }
        if(time!=null&&!time.isEmpty()){
            TextView tv=text("When: "+time,12,MUTED,false);
            tv.setPadding(0,dp(Ui.S1),0,0); body.addView(tv);
        }
        if(!clean.isEmpty()&&!clean.equals(path)){
            TextView dv=text("Technical detail: "+clean,12,MUTED,false);
            dv.setPadding(0,dp(Ui.S2),0,0); body.addView(dv);
        }
        if(retry){
            themedDialog(title,body,new String[]{"OK","Retry sync"},
                new boolean[]{false,true},
                new Runnable[]{null,()->{ lastSyncTapMs=0; startSync(); show("Overview"); }}).show();
        } else {
            themedDialog(title,body,new String[]{"OK"},new boolean[]{true},
                new Runnable[]{null}).show();
        }
    }

    void foldersScreen(){
        JSONObject fst=store.status();
        header("Folders",SyncService.isRunning()?"Syncing now"
            :"Last sync "+fmtTime(fst.optLong("lastEnd"))+" \u00b7 "
                +fst.optString("state","Ready"));
        List<Models.Pair> pairs=store.pairs();
        if(pairs.isEmpty()){
            LinearLayout c=card();
            c.addView(text("No folder pairs yet.",15,MUTED,false));
            c.addView(text("Pair a folder in this device with a folder in cloud storage.",12,MUTED,false));
            content.addView(c);
        }
        for(Models.Pair p:pairs){
            Models.Account a=store.account(p.accountId);
            LinearLayout c=card();
            LinearLayout top=new LinearLayout(this); top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            Ui.IconView folderIcon=new Ui.IconView(this,Ui.IconView.FOLDER_FILL,TEAL);
            top.addView(folderIcon,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout names=new LinearLayout(this); names.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(0,-2,1f);
            nlp.leftMargin=dp(12); nlp.rightMargin=dp(Ui.S2); names.setLayoutParams(nlp);
            TextView pairName=text(p.name.isEmpty()?"Folder pair":p.name,20,TEXT,true);
            pairName.setSingleLine(true);
            pairName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(pairName);
            TextView pairSub=text(p.method+(p.instantUpload?" · instant on":" · instant off"),
                12,MUTED,false);
            pairSub.setSingleLine(true);
            pairSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(pairSub);
            top.addView(names);
            Ui.SquashToggle sw=new Ui.SquashToggle(this); sw.setChecked(p.enabled);
            sw.setContentDescription("Pair enabled");
            sw.setOnChangedListener(on->{
                List<Models.Pair> l=store.pairs();
                for(Models.Pair x:l) if(x.id.equals(p.id)) x.enabled=on;
                store.savePairs(l);
                store.log(new SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(new Date())
                    +"  "+(on?"Pair turned ON: ":"Skipped (pair is OFF): ")+p.name);
                toast(on?"Pair on — will sync":"Pair OFF — uploads stopped");
                pageDirty[1]=true; pageDirty[0]=true;
                content.postDelayed(()->{ if(tab.equals("Folders")&&!subScreen) show("Folders"); },350);
            });
            top.addView(sw); c.addView(top);
            // Route: device folder -> cloud folder, drawn icons, one line.
            LinearLayout route=new LinearLayout(this); route.setOrientation(LinearLayout.HORIZONTAL);
            route.setGravity(Gravity.CENTER_VERTICAL);
            route.setPadding(0,dp(Ui.S2),0,0);
            Ui.IconView phone=new Ui.IconView(this,Ui.IconView.PHONE,MUTED);
            route.addView(phone,new LinearLayout.LayoutParams(dp(20),dp(20)));
            TextView local=text(p.localName.isEmpty()?p.localUri:p.localName,12,TEXT,true);
            local.setSingleLine(true);
            local.setEllipsize(android.text.TextUtils.TruncateAt.END);
            local.setPadding(dp(Ui.S1),0,0,0);
            route.addView(local,new LinearLayout.LayoutParams(0,-2,1f));
            TextView arrow=text("→",15,TEAL,true); arrow.setPadding(dp(Ui.S2),0,dp(Ui.S2),0);
            route.addView(arrow);
            Ui.IconView cloud=new Ui.IconView(this,Ui.IconView.CLOUD,MUTED);
            route.addView(cloud,new LinearLayout.LayoutParams(dp(20),dp(20)));
            TextView remote=text((a==null?"(account missing)":a.provider)+"  "+p.remotePath,
                12,MUTED,false);
            remote.setSingleLine(true);
            remote.setEllipsize(android.text.TextUtils.TruncateAt.END);
            remote.setPadding(dp(Ui.S1),0,0,0);
            route.addView(remote,new LinearLayout.LayoutParams(0,-2,1.4f));
            c.addView(route);
            TextView state=text(p.enabled?"Syncing on":"OFF — not syncing",12,
                p.enabled?TEAL:RED,false);
            state.setPadding(0,dp(Ui.S1),0,0); c.addView(state);
            LinearLayout btns=new LinearLayout(this); btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setPadding(0,dp(Ui.S3),0,0);
            Button edit=button("Edit",false); edit.setOnClickListener(v->pairForm(p));
            Button scan=button("Scan",false); scan.setOnClickListener(v->scanPairDialog(p));
            Button del=button("Delete",false); del.setTextColor(RED);
            del.setOnClickListener(v->holdConfirmDialog("Delete folder pair?",
                "Files are not deleted, only this pairing.","Hold to delete",()->{
                    List<Models.Pair> l=store.pairs(); l.removeIf(x->x.id.equals(p.id));
                    store.savePairs(l); show("Folders");
                }));
            Button[] pairBtns={edit,scan,del};
            for(int i=0;i<pairBtns.length;i++){
                LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,-2,1f);
                if(i>0) blp.leftMargin=dp(Ui.S2);
                pairBtns[i].setLayoutParams(blp);
                pairBtns[i].setSingleLine(true);
                btns.addView(pairBtns[i]);
            }
            c.addView(btns);
            content.addView(c);
        }
        LinearLayout r=new LinearLayout(this);
        r.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S4));
        Button add=button("+  Add folder pair",true);
        add.setOnClickListener(v->pairForm(null));
        r.addView(add,new LinearLayout.LayoutParams(-1,-2));
        content.addView(r);
    }

    void pairForm(Models.Pair existing){
        List<Models.Account> accounts=store.accounts();
        if(accounts.isEmpty()){
            toast("Add a cloud account first");
            providerPicker(); return;
        }
        enterSub("Folders");
        draftPair=existing==null?new Models.Pair():existing;
        header("Folder pair",existing==null?"New pair":"Edit pair");
        LinearLayout c=card();
        EditText name=input("Folder pair name",draftPair.name,false); c.addView(name);
        String[] labels=new String[accounts.size()];
        int sel=0;
        for(int i=0;i<accounts.size();i++){
            labels[i]=accounts.get(i).provider+" — "+accounts.get(i).label();
            if(accounts.get(i).id.equals(draftPair.accountId)) sel=i;
        }
        c.addView(text("Account",13,MUTED,false));
        Spinner account=spinner(labels,labels[sel]); c.addView(account);

        c.addView(text("Remote folder in cloud storage",13,MUTED,false));
        remotePathField=input("/Remote folder",draftPair.remotePath,false); c.addView(remotePathField);
        Button browse=button("Choose remote folder",false);
        browse.setOnClickListener(v->{
            Models.Account a=accounts.get(account.getSelectedItemPosition());
            remoteBrowser(a,remotePathField.getText().toString());
        });
        c.addView(browse);

        c.addView(text("Local folder in device",13,MUTED,false));
        localFolderView=text(draftPair.localName.isEmpty()?"Not selected":draftPair.localName,15,TEXT,false);
        localFolderView.setBackground(round(CARD2,14));
        localFolderView.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout.LayoutParams llp=new LinearLayout.LayoutParams(-1,-2);
        llp.setMargins(0,dp(5),0,dp(5)); localFolderView.setLayoutParams(llp);
        c.addView(localFolderView);
        Button pick=button("Choose local folder",false);
        pick.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i,REQ_TREE);
        });
        c.addView(pick);

        c.addView(text("Sync method",13,MUTED,false));
        Spinner method=spinner(Models.METHODS,draftPair.method); c.addView(method);
        Ui.CheckRow exHidden=check("Exclude hidden files",draftPair.excludeHidden); c.addView(exHidden);
        Ui.CheckRow exSub=check("Exclude subfolders",draftPair.excludeSubfolders); c.addView(exSub);
        Ui.CheckRow delEmpty=check("Delete empty subfolders",draftPair.deleteEmpty); c.addView(delEmpty);
        Ui.CheckRow instant=check("Instant upload",draftPair.instantUpload); c.addView(instant);
        Ui.CheckRow byName=check("Select files by name",draftPair.selectByName); c.addView(byName);
        EditText inc=input("Include patterns, one per line (e.g. *.jpg)",draftPair.includePatterns,false);
        inc.setMinLines(2); c.addView(inc);
        EditText exc=input("Exclude patterns, one per line (e.g. *.tmp)",draftPair.excludePatterns,false);
        exc.setMinLines(2); c.addView(exc);
        Ui.CheckRow useDef=check("Use default sync options",draftPair.useDefaults); c.addView(useDef);
        c.addView(text("Default sync options are set in More → Settings.",12,MUTED,false));
        LinearLayout en=row(text("Folder pair enabled",15,TEXT,false));
        Ui.SquashToggle enabled=new Ui.SquashToggle(this); enabled.setChecked(draftPair.enabled);
        en.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f)); en.addView(enabled);
        c.addView(en);
        content.addView(c);

        Button scanBtn=button("Scan / preview — see what's already in cloud",true);
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-1,-2);
        slp.setMargins(dp(14),dp(6),dp(14),dp(2)); scanBtn.setLayoutParams(slp);
        scanBtn.setOnClickListener(v->{
            if(draftPair.localUri.isEmpty()){ toast("Choose a local folder first"); return; }
            Models.Pair tmp=new Models.Pair();
            tmp.id=draftPair.id; tmp.localUri=draftPair.localUri; tmp.localName=draftPair.localName;
            tmp.name=name.getText().toString().trim();
            tmp.accountId=accounts.get(account.getSelectedItemPosition()).id;
            tmp.remotePath=Remote.norm(remotePathField.getText().toString().trim());
            tmp.method=Models.METHODS[method.getSelectedItemPosition()];
            tmp.excludeHidden=exHidden.isChecked(); tmp.excludeSubfolders=exSub.isChecked();
            tmp.deleteEmpty=delEmpty.isChecked(); tmp.instantUpload=instant.isChecked();
            tmp.selectByName=byName.isChecked();
            tmp.includePatterns=inc.getText().toString(); tmp.excludePatterns=exc.getText().toString();
            tmp.useDefaults=useDef.isChecked(); tmp.enabled=enabled.isChecked();
            scanPairDialog(tmp);
        });
        content.addView(scanBtn);
        LinearLayout r=new LinearLayout(this); r.setPadding(dp(14),dp(6),dp(14),dp(18));
        Button cancel=button("Cancel",false); cancel.setOnClickListener(v->show("Folders"));
        Button save=button("SAVE",true);
        save.setOnClickListener(v->{
            if(draftPair.localUri.isEmpty()){ toast("Choose a local folder"); return; }
            draftPair.name=name.getText().toString().trim();
            draftPair.accountId=accounts.get(account.getSelectedItemPosition()).id;
            draftPair.remotePath=Remote.norm(remotePathField.getText().toString().trim());
            draftPair.method=Models.METHODS[method.getSelectedItemPosition()];
            draftPair.excludeHidden=exHidden.isChecked();
            draftPair.excludeSubfolders=exSub.isChecked();
            draftPair.deleteEmpty=delEmpty.isChecked();
            draftPair.instantUpload=instant.isChecked();
            draftPair.selectByName=byName.isChecked();
            draftPair.includePatterns=inc.getText().toString();
            draftPair.excludePatterns=exc.getText().toString();
            draftPair.useDefaults=useDef.isChecked();
            draftPair.enabled=enabled.isChecked();
            store.upsertPair(draftPair);
            if(draftPair.enabled&&draftPair.instantUpload) Scheduler.instant(this);
            toast("Folder pair saved"); show("Folders");
        });
        r.addView(cancel); r.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f)); r.addView(save);
        content.addView(r);
    }

    void scanPairDialog(Models.Pair p){
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        ProgressBar bar=new ProgressBar(this); bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(TEAL));
        body.addView(bar);
        TextView m=text("Checking local folder and cloud — what's already there will be skipped.",
            14,MUTED,false);
        m.setGravity(Gravity.CENTER); m.setPadding(0,dp(12),0,0); body.addView(m);
        Dialog dlg=themedDialog("Scanning…",body,new String[]{"Cancel"},
            new boolean[]{false},new Runnable[]{null});
        dlg.show();
        new Thread(()->{
            try{
                SyncEngine.Plan plan=new SyncEngine(this,null).scanPair(p);
                runOnUiThread(()->{ dlg.dismiss(); showScanPreview(p,plan); });
            }catch(Exception e){
                runOnUiThread(()->{ dlg.dismiss(); infoDialog("Scan failed",e.getMessage()); });
            }
        }).start();
    }
    LinearLayout statCard(String label,String value,String sub,int color){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD2,16)); c.setPadding(dp(12),dp(10),dp(12),dp(10));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1f);
        lp.setMargins(dp(3),dp(3),dp(3),dp(3)); c.setLayoutParams(lp);
        c.addView(text(label,11,MUTED,true));
        c.addView(text(value,20,color,true));
        if(sub!=null&&!sub.isEmpty()) c.addView(text(sub,11,MUTED,false));
        return c;
    }
    void showScanPreview(Models.Pair p,SyncEngine.Plan plan){
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text((p.localName.isEmpty()?"Local folder":p.localName)+"  ⇄  "+p.remotePath
            +"   •   "+p.method,12,MUTED,false));
        LinearLayout r1=new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.addView(statCard("IN CLOUD",String.valueOf(plan.remoteFiles),"files",TEXT));
        r1.addView(statCard("WILL SKIP",String.valueOf(plan.skipped),fmtBytes(plan.skippedBytes),MUTED));
        body.addView(r1);
        LinearLayout r2=new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.addView(statCard("↑ TO UPLOAD",String.valueOf(plan.upload),fmtBytes(plan.uploadBytes),TEAL));
        r2.addView(statCard("↓ TO DOWNLOAD",String.valueOf(plan.download),fmtBytes(plan.downloadBytes),INFO));
        body.addView(r2);
        LinearLayout r3=new LinearLayout(this); r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.addView(statCard("TO DELETE",String.valueOf(plan.deleteLocal+plan.deleteRemote),
            "device "+plan.deleteLocal+" • cloud "+plan.deleteRemote,WARNING));
        r3.addView(statCard("LOCAL FILES",String.valueOf(plan.localFiles),fmtBytes(plan.localBytes),TEXT));
        body.addView(r3);
        if(plan.excluded>0) body.addView(text("Excluded by rules/size: "+plan.excluded+" files",12,MUTED,false));
        if(!plan.remoteFolders.isEmpty()){
            body.addView(text("Folders already in cloud",12,TEAL,true));
            LinearLayout chips=new LinearLayout(this); chips.setOrientation(LinearLayout.VERTICAL);
            int n=Math.min(plan.remoteFolders.size(),9);
            LinearLayout rowL=null;
            for(int i=0;i<n;i++){
                if(i%3==0){ rowL=new LinearLayout(this); rowL.setOrientation(LinearLayout.HORIZONTAL); chips.addView(rowL); }
                String f=plan.remoteFolders.get(i);
                if(f.length()>18) f=f.substring(0,17)+"…";
                rowL.addView(statChip(f,TEXT),new LinearLayout.LayoutParams(0,-2,1f));
            }
            if(plan.remoteFolders.size()>n)
                chips.addView(text("… +"+(plan.remoteFolders.size()-n)+" more folders",11,MUTED,false));
            body.addView(chips);
        }
        addSample(body,"↑ Will upload",plan.uploadList,TEAL);
        addSample(body,"↓ Will download",plan.downloadList,INFO);
        addSample(body,"✓ Already there (skip)",plan.skippedList,MUTED);
        addSample(body,"Will delete",plan.deleteList,WARNING);
        ScrollView sv=new ScrollView(this); sv.addView(body);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1,
            (int)(getResources().getDisplayMetrics().heightPixels*0.55)));
        themedDialog("Scan preview — "+(p.name.isEmpty()?"Folder pair":p.name),sv,
            new String[]{"Sync now (skip existing)","Re-upload all files","Cancel"},
            new boolean[]{true,false,false},
            new Runnable[]{
                ()->startPairSync(p,false),
                ()->confirmDialog("Re-upload all files?",
                    "All "+plan.localFiles+" local files ("+fmtBytes(plan.localBytes)
                    +") will be uploaded again, even files already in Drive. Existing Drive files "
                    +"are updated in place — no duplicates are created.",
                    "Re-upload all",()->startPairSync(p,true)),
                null}).show();
    }
    void addSample(LinearLayout body,String title,List<String> list,int color){
        if(list.isEmpty()) return;
        TextView t=text(title+"  ("+list.size()+")",12,color,true);
        t.setPadding(0,dp(10),0,dp(4)); body.addView(t);
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD2,14)); box.setPadding(dp(12),dp(8),dp(12),dp(8));
        int n=Math.min(list.size(),5);
        for(int i=0;i<n;i++){
            TextView f=text(list.get(i),12,MUTED,false); f.setMaxLines(1); box.addView(f);
        }
        if(list.size()>n) box.addView(text("… +"+(list.size()-n)+" more",11,TEAL,false));
        body.addView(box);
    }
    void startPairSync(Models.Pair p,boolean force){
        if(!p.enabled){
            confirmDialog("Pair is OFF",
                "\""+(p.name.isEmpty()?"Folder pair":p.name)+"\" is turned off, so it will not sync. "
                +"Turn it on and sync now?","Turn on & sync",()->{
                    p.enabled=true; store.upsertPair(p); launchPairSync(p,force);
                });
            return;
        }
        store.upsertPair(p); // persist pair (covers scan from unsaved form)
        launchPairSync(p,force);
    }
    void launchPairSync(Models.Pair p,boolean force){
        long now=System.currentTimeMillis();
        if(SyncService.isRunning()||now-lastSyncTapMs<2500){ show("Overview"); return; }
        lastSyncTapMs=now;
        if(!Scheduler.startSync(this,p.id,force)){ show("Overview"); return; }
        heroPctShown=0; heroSyncStart=0;
        toast(force?"Re-uploading all files…":"Sync started");
        show("Overview");
    }
    // ---- Folder selector (v1.2.2): bottom sheet for every provider ----
    // Approved preview: Choose folder, provider card + Connected badge,
    // clickable breadcrumb, search, folder rows with real items/date meta,
    // Create new folder, Current selection, Select this folder.
    private Dialog selectorDialog;
    private Models.Account selectorAccount;
    private String selectorCurrent="/";
    private List<Remote.Entry> selectorFolders=new ArrayList<>();
    private LinearLayout selectorList, selectorCrumb;
    private TextView selectorCount, selectorSelection, selectorCrumbLine;
    private EditText selectorSearch;
    private Button selectorSelect;
    private boolean selectorReady=false;
    private int selectorSeq=0;

    String selectorRootLabel(String provider){
        switch(provider){
            case "Google Drive": return "My Drive";
            case "LAN/SMB": return "Network share";
            case "SFTP (ssh/scp)": return "Server";
            case "FTP": return "FTP server";
            default: return provider;
        }
    }
    String selectorDisplayPath(){
        String root=selectorRootLabel(selectorAccount.provider);
        return selectorCurrent.equals("/")?root:root+" / "+selectorCurrent.substring(1).replace("/", " / ");
    }
    String selectorMeta(Remote.Entry e){
        List<String> parts=new ArrayList<>();
        if(e.childCount>=0)
            parts.add(e.childCount+(e.childCountCapped?"+":"")
                +(e.childCount==1&&!e.childCountCapped?" item":" items"));
        if(e.mtime>0)
            parts.add(new SimpleDateFormat("MMM d, yyyy, h:mm a",Locale.US)
                .format(new Date(e.mtime)));
        if(parts.isEmpty()&&e.size>0) parts.add(fmtBytes(e.size));
        return parts.isEmpty()?"Folder":String.join("  •  ",parts);
    }
    GradientDrawable selectorSurface(int color,int radius,boolean topOnly){
        GradientDrawable g=new GradientDrawable();
        g.setColor(color);
        float r=dp(radius);
        if(topOnly) g.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        else { g.setCornerRadius(r); g.setStroke(Math.max(1,dp(1)/2),Ui.BORDER); }
        return g;
    }
    LinearLayout selectorCardRow(){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(selectorSurface(CARD,16,false));
        r.setPadding(dp(Ui.S3),dp(Ui.S3),dp(Ui.S3),dp(Ui.S3));
        return r;
    }
    FrameLayout selectorIconTile(int kind,int color,int tileDp,int iconDp,int bg){
        FrameLayout tile=new FrameLayout(this);
        tile.setBackground(selectorSurface(bg,12,false));
        Ui.IconView icon=new Ui.IconView(this,kind,color);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(iconDp),dp(iconDp));
        lp.gravity=Gravity.CENTER; tile.addView(icon,lp);
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(tileDp),dp(tileDp)));
        return tile;
    }

    void remoteBrowser(Models.Account account,String start){
        selectorAccount=account;
        selectorCurrent=Remote.norm(start==null||start.isEmpty()?"/":start);
        selectorFolders=new ArrayList<>(); selectorReady=false;
        String provider=account.provider;

        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(selectorSurface(BG,24,true));
        box.setPadding(dp(Ui.S4),dp(Ui.S2),dp(Ui.S4),dp(Ui.S3));

        View handle=new View(this);
        GradientDrawable hg=new GradientDrawable(); hg.setColor(Ui.MUTED_SURFACE);
        hg.setCornerRadius(dp(4)); handle.setBackground(hg);
        LinearLayout.LayoutParams hlp=new LinearLayout.LayoutParams(dp(40),dp(4));
        hlp.gravity=Gravity.CENTER_HORIZONTAL; hlp.bottomMargin=dp(Ui.S3);
        box.addView(handle,hlp);

        // Header: title + subtitle + close
        LinearLayout head=new LinearLayout(this); head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles=new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(text("Choose folder",20,TEXT,true));
        String dest=provider.equals("LAN/SMB")?"your network share"
            :provider.equals("SFTP (ssh/scp)")?"your server"
            :provider.equals("FTP")?"your FTP server":provider;
        titles.addView(text("Select a destination in "+dest,15,MUTED,false));
        head.addView(titles,new LinearLayout.LayoutParams(0,-2,1f));
        TextView close=text("×",20,MUTED,false); close.setGravity(Gravity.CENTER);
        close.setBackground(selectorSurface(Ui.MUTED_SURFACE,20,false));
        close.setContentDescription("Close folder selector");
        Ui.pressable(close);
        close.setOnClickListener(v->{ if(selectorDialog!=null) selectorDialog.dismiss(); });
        head.addView(close,new LinearLayout.LayoutParams(dp(40),dp(40)));
        box.addView(head);

        // Provider card: initial tile, name, breadcrumb line, Connected badge
        LinearLayout prov=selectorCardRow();
        LinearLayout.LayoutParams provLp=new LinearLayout.LayoutParams(-1,-2);
        provLp.topMargin=dp(Ui.S3); prov.setLayoutParams(provLp);
        FrameLayout initial=new FrameLayout(this);
        initial.setBackground(selectorSurface(Ui.MUTED_SURFACE,12,false));
        TextView init=text(provider.substring(0,1),20,TEAL,true);
        init.setGravity(Gravity.CENTER);
        initial.addView(init,new FrameLayout.LayoutParams(-1,-1));
        prov.addView(initial,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout provText=new LinearLayout(this); provText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ptLp=new LinearLayout.LayoutParams(0,-2,1f);
        ptLp.leftMargin=dp(Ui.S3); provText.setLayoutParams(ptLp);
        TextView provName=text(provider,15,TEXT,true);
        provName.setSingleLine(true); provName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selectorCrumbLine=text("",12,MUTED,false);
        selectorCrumbLine.setSingleLine(true);
        selectorCrumbLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        provText.addView(provName); provText.addView(selectorCrumbLine);
        prov.addView(provText);
        LinearLayout badge=new LinearLayout(this); badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bgd=new GradientDrawable(); bgd.setColor(Ui.SUCCESS_BG);
        bgd.setCornerRadius(dp(16)); badge.setBackground(bgd);
        badge.setPadding(dp(Ui.S2),dp(Ui.S1),dp(Ui.S2),dp(Ui.S1));
        View dot=new View(this);
        GradientDrawable dg=new GradientDrawable(); dg.setShape(GradientDrawable.OVAL);
        dg.setColor(SUCCESS); dot.setBackground(dg);
        badge.addView(dot,new LinearLayout.LayoutParams(dp(8),dp(8)));
        TextView conn=text(" Connected",12,SUCCESS,true); conn.setSingleLine(true);
        badge.addView(conn);
        prov.addView(badge);
        box.addView(prov);

        // Clickable breadcrumb chips
        HorizontalScrollView crumbScroll=new HorizontalScrollView(this);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        selectorCrumb=new LinearLayout(this); selectorCrumb.setOrientation(LinearLayout.HORIZONTAL);
        selectorCrumb.setPadding(0,dp(Ui.S2),0,dp(Ui.S1));
        crumbScroll.addView(selectorCrumb,new ViewGroup.LayoutParams(-2,-2));
        box.addView(crumbScroll,new LinearLayout.LayoutParams(-1,-2));

        // Search
        LinearLayout searchRow=selectorCardRow();
        searchRow.setPadding(dp(Ui.S3),dp(Ui.S1),dp(Ui.S3),dp(Ui.S1));
        searchRow.addView(new Ui.IconView(this,Ui.IconView.SCAN,MUTED),
            new LinearLayout.LayoutParams(dp(20),dp(20)));
        selectorSearch=new EditText(this);
        selectorSearch.setHint("Search folders…");
        selectorSearch.setTextColor(TEXT); selectorSearch.setHintTextColor(Ui.FAINT);
        selectorSearch.setTextSize(Ui.BODY); selectorSearch.setSingleLine(true);
        selectorSearch.setBackgroundColor(Color.TRANSPARENT);
        selectorSearch.setContentDescription("Search folders");
        LinearLayout.LayoutParams sLp=new LinearLayout.LayoutParams(0,-2,1f);
        sLp.leftMargin=dp(Ui.S2); selectorSearch.setLayoutParams(sLp);
        selectorSearch.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){ renderSelectorFolders(); }
        });
        searchRow.addView(selectorSearch);
        LinearLayout.LayoutParams srLp=new LinearLayout.LayoutParams(-1,-2);
        srLp.topMargin=dp(Ui.S2); searchRow.setLayoutParams(srLp);
        box.addView(searchRow);

        // Folders header + count
        LinearLayout fHead=new LinearLayout(this); fHead.setOrientation(LinearLayout.HORIZONTAL);
        fHead.setGravity(Gravity.CENTER_VERTICAL);
        fHead.setPadding(0,dp(Ui.S3),0,dp(Ui.S2));
        fHead.addView(new Ui.IconView(this,Ui.IconView.FOLDER,TEAL),
            new LinearLayout.LayoutParams(dp(20),dp(20)));
        TextView fTitle=text("  Folders",15,TEXT,true); fHead.addView(fTitle);
        fHead.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
        selectorCount=text("",12,MUTED,false); fHead.addView(selectorCount);
        box.addView(fHead);

        // Folder list: exact height (never MATCH_PARENT in a wrap parent)
        ScrollView sv=new ScrollView(this);
        selectorList=new LinearLayout(this); selectorList.setOrientation(LinearLayout.VERTICAL);
        sv.addView(selectorList,new ViewGroup.LayoutParams(-1,-2));
        int listH=(int)(getResources().getDisplayMetrics().heightPixels*0.34);
        box.addView(sv,new LinearLayout.LayoutParams(-1,listH));

        // Create new folder
        LinearLayout create=selectorCardRow();
        LinearLayout.LayoutParams crLp=new LinearLayout.LayoutParams(-1,-2);
        crLp.topMargin=dp(Ui.S2); create.setLayoutParams(crLp);
        FrameLayout plusTile=new FrameLayout(this);
        plusTile.setBackground(selectorSurface(Ui.MUTED_SURFACE,12,false));
        TextView plus=text("+",20,TEAL,true); plus.setGravity(Gravity.CENTER);
        plusTile.addView(plus,new FrameLayout.LayoutParams(-1,-1));
        create.addView(plusTile,new LinearLayout.LayoutParams(dp(40),dp(40)));
        TextView createLabel=text("  Create new folder",15,TEAL,true);
        create.addView(createLabel);
        create.setContentDescription("Create new folder here");
        Ui.pressable(create);
        create.setOnClickListener(v->selectorCreateFolder());
        box.addView(create);

        // Current selection
        LinearLayout sel=new LinearLayout(this); sel.setOrientation(LinearLayout.VERTICAL);
        sel.setBackground(selectorSurface(Ui.MUTED_SURFACE,16,false));
        sel.setPadding(dp(Ui.S3),dp(Ui.S2),dp(Ui.S3),dp(Ui.S2));
        LinearLayout.LayoutParams selLp=new LinearLayout.LayoutParams(-1,-2);
        selLp.topMargin=dp(Ui.S2); sel.setLayoutParams(selLp);
        TextView cap=text("CURRENT SELECTION",12,MUTED,true);
        cap.setLetterSpacing(0.12f); sel.addView(cap);
        selectorSelection=text("",15,TEXT,true);
        selectorSelection.setSingleLine(true);
        selectorSelection.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sel.addView(selectorSelection);
        box.addView(sel);

        selectorSelect=button("Select this folder",true);
        selectorSelect.setMinHeight(dp(56));
        LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-1,-2);
        btnLp.topMargin=dp(Ui.S3); selectorSelect.setLayoutParams(btnLp);
        selectorSelect.setOnClickListener(v->{
            if(remotePathField!=null) remotePathField.setText(selectorCurrent);
            if(selectorDialog!=null) selectorDialog.dismiss();
        });
        box.addView(selectorSelect);

        TextView foot=text(provider+" folder selector · Secure & private",12,Ui.FAINT,false);
        foot.setGravity(Gravity.CENTER); foot.setPadding(0,dp(Ui.S2),0,0);
        box.addView(foot);

        Dialog d=new Dialog(this);
        selectorDialog=d;
        d.setContentView(box);
        if(d.getWindow()!=null){
            d.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
            d.getWindow().setGravity(Gravity.BOTTOM);
            d.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        d.setOnKeyListener((dlg,key,ev)->{
            if(key==KeyEvent.KEYCODE_BACK&&ev.getAction()==KeyEvent.ACTION_UP){
                if(!selectorCurrent.equals("/")){
                    loadSelectorFolder(Remote.parent(selectorCurrent));
                    return true;
                }
            }
            return false;
        });
        d.setOnDismissListener(dlg->{ selectorSeq++; });
        if(!Ui.reducedMotion(this)){
            box.setTranslationY(dp(48)); box.setAlpha(0f);
            box.animate().translationY(0f).alpha(1f).setDuration(260).start();
        }
        d.show();
        loadSelectorFolder(selectorCurrent);
    }

    void renderSelectorCrumb(){
        selectorCrumbLine.setText(selectorDisplayPath());
        selectorSelection.setText(selectorDisplayPath());
        selectorCrumb.removeAllViews();
        List<String[]> crumbs=new ArrayList<>(); // {label,path}
        crumbs.add(new String[]{selectorRootLabel(selectorAccount.provider),"/"});
        if(!selectorCurrent.equals("/")){
            String[] segs=selectorCurrent.substring(1).split("/");
            String path="";
            for(String seg:segs){ path+="/"+seg; crumbs.add(new String[]{seg,path}); }
        }
        for(int i=0;i<crumbs.size();i++){
            final String path=crumbs.get(i)[1];
            boolean last=i==crumbs.size()-1;
            if(i>0){
                TextView sep=text("  ›  ",12,MUTED,false);
                sep.setGravity(Gravity.CENTER_VERTICAL);
                selectorCrumb.addView(sep);
            }
            TextView chip=text(crumbs.get(i)[0],12,last?TEAL:MUTED,last);
            chip.setSingleLine(true);
            chip.setPadding(dp(Ui.S2),dp(Ui.S1),dp(Ui.S2),dp(Ui.S1));
            chip.setBackground(selectorSurface(last?Ui.MUTED_SURFACE:CARD,12,false));
            chip.setContentDescription("Go to "+crumbs.get(i)[0]);
            if(!last){
                Ui.pressable(chip);
                chip.setOnClickListener(v->loadSelectorFolder(path));
            }
            selectorCrumb.addView(chip);
        }
    }

    void selectorStateRow(String title,String msg,boolean retry){
        selectorList.removeAllViews();
        LinearLayout card=selectorCardRow();
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(Ui.S2); card.setLayoutParams(lp);
        TextView t=text(title,15,TEXT,true); t.setGravity(Gravity.CENTER);
        card.addView(t);
        if(msg!=null&&!msg.isEmpty()){
            TextView m=text(msg,12,MUTED,false); m.setGravity(Gravity.CENTER);
            m.setPadding(0,dp(Ui.S1),0,0); card.addView(m);
        }
        if(retry){
            Button r=button("Try again",true);
            LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-2,-2);
            rLp.topMargin=dp(Ui.S2); r.setLayoutParams(rLp);
            r.setOnClickListener(v->loadSelectorFolder(selectorCurrent));
            card.addView(r);
        }
        selectorList.addView(card);
    }

    void renderSelectorFolders(){
        if(selectorList==null||!selectorReady) return;
        String q=selectorSearch==null?"":selectorSearch.getText().toString().trim()
            .toLowerCase(Locale.US);
        List<Remote.Entry> shown=new ArrayList<>();
        for(Remote.Entry e:selectorFolders)
            if(q.isEmpty()||Remote.name(e.path).toLowerCase(Locale.US).contains(q))
                shown.add(e);
        selectorCount.setText(q.isEmpty()
            ?selectorFolders.size()+(selectorFolders.size()==1?" folder":" folders")
            :shown.size()+" of "+selectorFolders.size()+" folders");
        selectorList.removeAllViews();
        if(shown.isEmpty()){
            selectorStateRow(q.isEmpty()?"No folders here yet":"No folders match your search",
                q.isEmpty()?"Create a new folder below, or select this folder as it is."
                    :"Try a different name, or clear the search.",false);
            return;
        }
        int selectorRow=0;
        for(Remote.Entry e:shown){
            final String path=e.path;
            LinearLayout rowView=selectorCardRow();
            rowView.setPadding(dp(Ui.S2),dp(Ui.S2),dp(Ui.S2),dp(Ui.S2));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=dp(Ui.S2); rowView.setLayoutParams(lp);
            rowView.addView(selectorIconTile(Ui.IconView.FOLDER_FILL,TEAL,44,28,
                Ui.lerp(Ui.MUTED_SURFACE,Ui.accentAt(selectorRow++),0.35f)));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(0,-2,1f);
            cLp.leftMargin=dp(Ui.S3); col.setLayoutParams(cLp);
            TextView name=text(Remote.name(path),15,TEXT,true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView meta=text(selectorMeta(e),12,MUTED,false);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name); col.addView(meta);
            rowView.addView(col);
            rowView.addView(text("›",20,MUTED,false));
            rowView.setContentDescription("Open folder "+Remote.name(path));
            Ui.pressable(rowView);
            rowView.setOnClickListener(v->loadSelectorFolder(path));
            selectorList.addView(rowView);
        }
    }

    String selectorPlainError(Exception e){
        String m=e.getMessage()==null?"":e.getMessage();
        String low=m.toLowerCase(Locale.US);
        if(low.contains("mega")) return m;
        if(low.contains("401")||low.contains("403")||low.contains("auth")
                ||low.contains("permission")||low.contains("login"))
            return "Sign-in was refused. Reconnect this account in More, then try again.";
        if(low.contains("404")||low.contains("not found")||low.contains("no such"))
            return "That folder could not be found. It may have been moved or deleted.";
        if(low.contains("timeout")||low.contains("unable to resolve")
                ||low.contains("network")||low.contains("connect"))
            return "Could not reach the service. Check your internet connection and try again.";
        return "Something went wrong while loading folders. Try again in a moment."
            +(m.isEmpty()?"":"\n"+(m.length()>140?m.substring(0,140):m));
    }

    void loadSelectorFolder(String path){
        selectorCurrent=Remote.norm(path);
        selectorReady=false;
        if(selectorSearch!=null) selectorSearch.setText("");
        renderSelectorCrumb();
        selectorCount.setText("");
        selectorSelect.setEnabled(false); selectorSelect.setAlpha(0.5f);
        selectorList.removeAllViews();
        LinearLayout loading=new LinearLayout(this); loading.setOrientation(LinearLayout.VERTICAL);
        loading.setGravity(Gravity.CENTER_HORIZONTAL);
        loading.setPadding(0,dp(Ui.S5),0,dp(Ui.S5));
        ProgressBar bar=new ProgressBar(this); bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(TEAL));
        loading.addView(bar);
        TextView lm=text("Loading folders…",15,MUTED,false);
        lm.setPadding(0,dp(Ui.S2),0,0); loading.addView(lm);
        selectorList.addView(loading);
        final int seq=++selectorSeq;
        final Models.Account account=selectorAccount;
        final String current=selectorCurrent;
        new Thread(()->{
            Remote remote=null;
            try{
                remote=SyncEngine.remoteFor(account,store); remote.connect();
                List<Remote.Entry> entries=remote.list(current);
                List<Remote.Entry> folders=new ArrayList<>();
                for(Remote.Entry e:entries) if(e.dir) folders.add(e);
                folders.sort((a,b)->Remote.name(a.path)
                    .compareToIgnoreCase(Remote.name(b.path)));
                try{ remote.fillChildCounts(folders); }catch(Exception ignored){}
                runOnUiThread(()->{
                    if(seq!=selectorSeq||selectorDialog==null||!selectorDialog.isShowing()) return;
                    selectorFolders=folders; selectorReady=true;
                    selectorSelect.setEnabled(true); selectorSelect.setAlpha(1f);
                    renderSelectorFolders();
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(seq!=selectorSeq||selectorDialog==null||!selectorDialog.isShowing()) return;
                    selectorFolders=new ArrayList<>(); selectorReady=false;
                    selectorCount.setText("");
                    selectorStateRow("Could not load folders",selectorPlainError(e),true);
                });
            } finally { if(remote!=null) remote.close(); }
        }).start();
    }

    void selectorCreateFolder(){
        EditText e=input("Folder name","",false);
        themedDialog("Create new folder",e,
            new String[]{"Cancel","Create"},new boolean[]{false,true},
            new Runnable[]{null,()->{
                String name=e.getText().toString().trim();
                if(name.isEmpty()){ toast("Enter a folder name"); return; }
                if(name.contains("/")||name.contains("\\")){
                    toast("Folder name cannot contain /"); return;
                }
                final String path=Remote.join(selectorCurrent,name);
                final Models.Account account=selectorAccount;
                selectorReady=false;
                selectorSelect.setEnabled(false); selectorSelect.setAlpha(0.5f);
                selectorStateRow("Creating folder…","",false);
                final int seq=++selectorSeq;
                new Thread(()->{
                    Remote rm=null;
                    try{
                        rm=SyncEngine.remoteFor(account,store); rm.connect();
                        rm.mkdirs(path);
                        runOnUiThread(()->{
                            if(seq!=selectorSeq||selectorDialog==null
                                    ||!selectorDialog.isShowing()) return;
                            toast("Created "+name);
                            loadSelectorFolder(path);
                        });
                    }catch(Exception ex){
                        runOnUiThread(()->{
                            if(seq!=selectorSeq||selectorDialog==null
                                    ||!selectorDialog.isShowing()) return;
                            selectorStateRow("Could not create folder",
                                selectorPlainError(ex),true);
                        });
                    } finally { if(rm!=null) rm.close(); }
                }).start();
            }}).show();
    }

    /** More tab = approved preview target design (v1.1.2): Accounts card
     *  with connected dot, Settings rows with real wired toggles/values,
     *  About and Help cards. Not a default checkbox list. */
    void moreScreen(){
        header("More","Accounts · Settings");
        // ---- Accounts ----
        LinearLayout c=card(); c.addView(text("Accounts",20,TEXT,true));
        List<Models.Account> accounts=store.accounts();
        if(accounts.isEmpty()){
            TextView none=text("No accounts yet.",15,MUTED,false);
            none.setPadding(0,dp(Ui.S2),0,0); c.addView(none);
        }
        for(Models.Account a:accounts){
            divider(c);
            LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
            TextView prov=text(a.provider,15,TEXT,true);
            prov.setSingleLine(true); prov.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView lbl=text(a.label()+" · Connected",12,MUTED,false);
            lbl.setSingleLine(true); lbl.setEllipsize(android.text.TextUtils.TruncateAt.END);
            who.addView(prov); who.addView(lbl);
            LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0,dp(12),0,dp(12));
            r.addView(who,new LinearLayout.LayoutParams(0,-2,1f));
            View dot=new View(this);
            GradientDrawable dg=new GradientDrawable(); dg.setShape(GradientDrawable.OVAL);
            dg.setColor(SUCCESS); dot.setBackground(dg);
            LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(8),dp(8));
            dlp.rightMargin=dp(Ui.S2); r.addView(dot,dlp);
            r.addView(text("›",20,MUTED,false));
            r.setContentDescription(a.provider+", connected. Tap to edit.");
            Ui.pressable(r);
            r.setOnClickListener(v->accountForm(a.provider,a));
            r.setOnLongClickListener(v->{ testAccount(a); return true; });
            c.addView(r);
        }
        divider(c);
        LinearLayout addRow=new LinearLayout(this); addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        addRow.setPadding(0,dp(12),0,dp(12));
        LinearLayout addWho=new LinearLayout(this); addWho.setOrientation(LinearLayout.VERTICAL);
        addWho.addView(text("Add account",15,TEXT,true));
        TextView addSub=text("Drive · OneDrive · Dropbox · WebDAV…",12,MUTED,false);
        addSub.setSingleLine(true); addSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        addWho.addView(addSub);
        addRow.addView(addWho,new LinearLayout.LayoutParams(0,-2,1f));
        addRow.addView(text("›",20,MUTED,false));
        Ui.pressable(addRow);
        addRow.setOnClickListener(v->providerPicker());
        c.addView(addRow);
        content.addView(c);

        // ---- Settings (rows wired to real settings, saved immediately) ----
        final Models.Settings set=store.settings();
        LinearLayout s=card(); s.addView(text("Settings",20,TEXT,true));
        divider(s);
        String themeMode=store.get("themeMode");
        String themeLabel="dark".equals(themeMode)?"Dark"
            :"light".equals(themeMode)?"Light":"System";
        s.addView(settingValueRow("Appearance","Warm Minimal theme",themeLabel,v->{
            String[] modes={"system","light","dark"};
            String[] labels={"System","Light","Dark"};
            LinearLayout body=new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.addView(text("System follows your phone's light/dark setting.",
                15,MUTED,false));
            final Dialog[] holder=new Dialog[1];
            for(int i=0;i<modes.length;i++){
                final String mode=modes[i];
                TextView opt=filterOption(labels[i],mode.equals(
                    store.get("themeMode").isEmpty()?"system":store.get("themeMode")));
                opt.setOnClickListener(x->{
                    store.put("themeMode",mode);
                    if(holder[0]!=null) holder[0].dismiss();
                    recreate();
                });
                body.addView(opt);
            }
            holder[0]=themedDialog("Appearance",body,
                new String[]{"Cancel"},new boolean[]{false},new Runnable[]{null});
            holder[0].show();
        }));
        divider(s);
        s.addView(settingValueRow("Parallel transfers","Files at once",
            String.valueOf(set.parallelTransfers),v->{
                String[] opts={"1","2","4","6","8"};
                LinearLayout body=new LinearLayout(this);
                body.setOrientation(LinearLayout.VERTICAL);
                body.addView(text("Files uploaded/downloaded at once. 4 is a good "
                    +"default; 6–8 can be faster on fast Wi-Fi, 1–2 gentler on "
                    +"slow networks.",15,MUTED,false));
                final Dialog[] holder=new Dialog[1];
                for(String o:opts){
                    TextView opt=filterOption(o,o.equals(String.valueOf(set.parallelTransfers)));
                    opt.setOnClickListener(x->{
                        Models.Settings ns=store.settings();
                        ns.parallelTransfers=Integer.parseInt(o);
                        store.saveSettings(ns);
                        if(holder[0]!=null) holder[0].dismiss();
                        show("More");
                    });
                    body.addView(opt);
                }
                holder[0]=themedDialog("Parallel transfers",body,
                    new String[]{"Cancel"},new boolean[]{false},new Runnable[]{null});
                holder[0].show();
            }));
        divider(s);
        s.addView(settingValueRow("Autosync interval","Background sync",
            set.autosync?set.intervalMinutes+" min":"Off",v->{
                Models.Settings cur=store.settings();
                LinearLayout body=new LinearLayout(this);
                body.setOrientation(LinearLayout.VERTICAL);
                LinearLayout trow=new LinearLayout(this);
                trow.setOrientation(LinearLayout.HORIZONTAL);
                trow.setGravity(Gravity.CENTER_VERTICAL);
                trow.addView(text("Autosync",15,TEXT,true),
                    new LinearLayout.LayoutParams(0,-2,1f));
                Ui.SquashToggle sw=new Ui.SquashToggle(this); sw.setChecked(cur.autosync);
                trow.addView(sw); body.addView(trow);
                TextView il=text("Interval (minutes, min 15)",12,MUTED,false);
                il.setPadding(0,dp(Ui.S3),0,0); body.addView(il);
                EditText interval=input("60",String.valueOf(cur.intervalMinutes),false);
                interval.setInputType(InputType.TYPE_CLASS_NUMBER); body.addView(interval);
                themedDialog("Autosync interval",body,
                    new String[]{"Cancel","Save"},new boolean[]{false,true},
                    new Runnable[]{null,()->{
                        Models.Settings ns=store.settings();
                        ns.autosync=sw.isChecked();
                        try{ ns.intervalMinutes=Math.max(15,
                            Integer.parseInt(interval.getText().toString())); }
                        catch(Exception ignored){}
                        store.saveSettings(ns); Scheduler.apply(this); show("More");
                    }}).show();
            }));
        divider(s);
        s.addView(settingToggleRow("Wi-Fi only","Pause on mobile data",set.wifiOnly,
            on->{ Models.Settings ns=store.settings(); ns.wifiOnly=on;
                store.saveSettings(ns); Scheduler.apply(this); }));
        divider(s);
        s.addView(settingToggleRow("Notifications","Sync progress + result",set.notify,
            on->{ Models.Settings ns=store.settings(); ns.notify=on;
                store.saveSettings(ns); }));
        divider(s);
        s.addView(settingToggleRow("Charging only","Autosync while charging",
            set.chargingOnly,
            on->{ Models.Settings ns=store.settings(); ns.chargingOnly=on;
                store.saveSettings(ns); Scheduler.apply(this); }));
        divider(s);
        s.addView(settingValueRow("Minimum battery","For autosync",
            set.minBattery+"%",v->numberSettingDialog("Minimum battery %",
                String.valueOf(store.settings().minBattery),val->{
                    Models.Settings ns=store.settings();
                    ns.minBattery=(int)Math.max(0,Math.min(100,val));
                    store.saveSettings(ns); Scheduler.apply(this); })));
        divider(s);
        s.addView(settingValueRow("Max file size","0 = unlimited",
            set.maxFileMB==0?"Unlimited":set.maxFileMB+" MB",
            v->numberSettingDialog("Max file size MB (0 = unlimited)",
                String.valueOf(store.settings().maxFileMB),val->{
                    Models.Settings ns=store.settings();
                    ns.maxFileMB=Math.max(0,val); store.saveSettings(ns); })));
        content.addView(s);

        // ---- About + Help ----
        LinearLayout about=card(); about.addView(text("About",20,TEXT,true));
        addRow(about,"Version","1.2.0");
        addRow(about,"Website","autosync.lightsout.in");
        content.addView(about);

        LinearLayout help=card(); help.addView(text("Help",20,TEXT,true));
        divider(help);
        help.addView(settingValueRow("Open Autosync user guide",
            "autosync.lightsout.in/guide","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/guide")))));
        divider(help);
        help.addView(settingValueRow("Support","autosync.lightsout.in/support","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/support")))));
        divider(help);
        help.addView(settingValueRow("Privacy Policy","autosync.lightsout.in/privacy","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/privacy")))));
        content.addView(help);
        Space tail=new Space(this);
        content.addView(tail,new LinearLayout.LayoutParams(-1,dp(Ui.S4)));
    }
    void divider(LinearLayout parent){
        View div=new View(this); div.setBackgroundColor(Ui.DIVIDER);
        parent.addView(div,new LinearLayout.LayoutParams(-1,1));
    }
    interface ToggleAction{ void apply(boolean on); }
    interface NumberAction{ void apply(long value); }
    View settingToggleRow(String title,String subtitle,boolean value,ToggleAction action){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0,dp(12),0,dp(12));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        who.addView(text(title,15,TEXT,true));
        who.addView(text(subtitle,12,MUTED,false));
        r.addView(who,new LinearLayout.LayoutParams(0,-2,1f));
        Ui.SquashToggle sw=new Ui.SquashToggle(this); sw.setChecked(value);
        sw.setContentDescription(title);
        sw.setOnChangedListener(on->action.apply(on));
        r.addView(sw);
        return r;
    }
    View settingValueRow(String title,String subtitle,String value,
            View.OnClickListener onClick){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0,dp(12),0,dp(12));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        TextView t=text(title,15,TEXT,true);
        t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView sub=text(subtitle,12,MUTED,false);
        sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        who.addView(t); who.addView(sub);
        r.addView(who,new LinearLayout.LayoutParams(0,-2,1f));
        TextView v=text(value,15,value.equals("›")?MUTED:TEAL,true);
        v.setSingleLine(true);
        r.addView(v);
        if(!value.equals("›")){
            TextView chev=text("›",20,MUTED,false);
            chev.setPadding(dp(Ui.S2),0,0,0); r.addView(chev);
        }
        r.setContentDescription(title+", "+value);
        Ui.pressable(r);
        r.setOnClickListener(onClick);
        return r;
    }
    void numberSettingDialog(String title,String current,NumberAction action){
        EditText e=input("0",current,false);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        themedDialog(title,e,new String[]{"Cancel","Save"},
            new boolean[]{false,true},new Runnable[]{null,()->{
                try{ action.apply(Long.parseLong(e.getText().toString())); }
                catch(Exception ignored){}
                show("More");
            }}).show();
    }
    void testAccount(Models.Account a){
        toast("Testing "+a.provider+" …");
        new Thread(()->{
            Remote r=null;
            try{
                r=SyncEngine.remoteFor(a,store); r.connect();
                String info=r.accountInfo(); long[] q=null;
                try{ q=r.quota(); }catch(Exception ignored){}
                JSONObject st=store.status();
                st.put("accountInfo_"+a.id,info);
                if(q!=null) st.put("quota_"+a.id,q[0]+":"+q[1]);
                store.saveStatus(st);
                runOnUiThread(()->{ toast("Connected: "+info); pageDirty[0]=true;
                    if(tab.equals("More")) show("More"); else pageDirty[3]=true; });
            }catch(Exception e){
                runOnUiThread(()->toast("Failed: "+e.getMessage()));
            } finally { if(r!=null) r.close(); }
        }).start();
    }
    void providerPicker(){
        enterSub("More");
        header("Add account","Choose storage service");
        LinearLayout c=card();
        for(String p:Models.PROVIDERS){
            TextView t=text(p,17,TEXT,false);
            t.setPadding(dp(6),dp(14),dp(6),dp(14));
            t.setOnClickListener(v->accountForm(p,null));
            c.addView(t);
            View div=new View(this); div.setBackgroundColor(Ui.DIVIDER);
            c.addView(div,new LinearLayout.LayoutParams(-1,1));
        }
        content.addView(c);
    }

    void accountForm(String provider,Models.Account existing){
        enterSub("More");
        draftAccount=existing==null?new Models.Account():existing;
        draftAccount.provider=provider;
        if(provider.equals("Google Drive")){ driveAccountForm(existing); return; }
        header(provider+" account",existing==null?"Connect":"Edit");
        LinearLayout c=card();
        EditText name=input("Account name (optional)",draftAccount.name,false); c.addView(name);
        EditText server=null,port=null,path=null,domain=null,user=null,pass=null;
        EditText clientId=null,clientSecret=null,accessTok=null,refreshTok=null;
        Spinner authMode=null;
        Button keyBtn=null;
        if(Models.isOAuth(provider)){
            {
                c.addView(text("Use your own OAuth client ID for "+provider
                    +". Register redirect URI: lightsautosync://oauth",13,MUTED,false));
            }
            clientId=input("Client ID",draftAccount.clientId,false); c.addView(clientId);
            clientSecret=input("Client secret (if provider requires it)",draftAccount.clientSecret,true); c.addView(clientSecret);
            c.addView(text(draftAccount.accessToken.isEmpty()?"Not connected yet.":"Connected ✓",14,
                draftAccount.accessToken.isEmpty()?RED:TEAL,false));
            c.addView(text("Advanced: paste tokens instead of browser sign-in",13,MUTED,false));
            accessTok=input("Access token (optional)",draftAccount.accessToken,true); c.addView(accessTok);
            refreshTok=input("Refresh token (optional)",draftAccount.refreshToken,true); c.addView(refreshTok);
        } else if(provider.equals("MEGA")){
            c.addView(text("MEGA is listed for parity with Autosync, but v1.0 cannot sync it yet: "
                +"MEGA needs its native SDK and end-to-end crypto. Save the account now and it will "
                +"start working when the MEGA engine lands; use WebDAV/Nextcloud meanwhile.",14,RED,false));
            user=input("Email",draftAccount.username,false); c.addView(user);
            pass=input("Password",draftAccount.password,true); c.addView(pass);
        } else {
            String serverHint=provider.equals("LAN/SMB")?"Server (host or host/share)":"Server";
            if(provider.equals("Nextcloud")||provider.equals("ownCloud"))
                serverHint="Server (e.g. https://cloud.example.com)";
            if(provider.equals("WebDAV")) serverHint="Server URL (e.g. https://example.com/dav)";
            server=input(serverHint,draftAccount.server,false); c.addView(server);
            if(provider.equals("SFTP (ssh/scp)")||provider.equals("FTP")){
                port=input("Port (optional)",draftAccount.port,false);
                port.setInputType(InputType.TYPE_CLASS_NUMBER); c.addView(port);
            }
            if(provider.equals("LAN/SMB")){
                path=input("Path (optional)",draftAccount.path,false); c.addView(path);
                domain=input("Domain (optional)",draftAccount.domain,false); c.addView(domain);
            }
            if(provider.equals("SFTP (ssh/scp)")||provider.equals("FTP")){
                path=input("Path (/ root directory)",draftAccount.path,false); c.addView(path);
            }
            if(provider.equals("SFTP (ssh/scp)")){
                c.addView(text("Authentication",13,MUTED,false));
                authMode=spinner(new String[]{"Password","Private key"},draftAccount.authMode); c.addView(authMode);
                keyBtn=button(draftAccount.privateKey.isEmpty()?"Choose private key file":"Private key loaded ✓",false);
                keyBtn.setOnClickListener(v->{
                    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(i,REQ_KEY);
                });
                c.addView(keyBtn);
            }
            if(provider.equals("FTP")){
                c.addView(text("Encryption",13,MUTED,false));
                String cur=draftAccount.authMode;
                if(!cur.equals("Explicit FTPS")&&!cur.equals("Implicit FTPS")) cur="Explicit FTPS";
                authMode=spinner(new String[]{"No encryption","Explicit FTPS","Implicit FTPS"},cur); c.addView(authMode);
            }
            user=input("Username",draftAccount.username,false); c.addView(user);
            pass=input(provider.equals("SFTP (ssh/scp)")?"Password / key passphrase":"Password",
                draftAccount.password,true); c.addView(pass);
        }
        content.addView(c);

        final EditText fServer=server,fPort=port,fPath=path,fDomain=domain,fUser=user,fPass=pass;
        final EditText fClient=clientId,fSecret=clientSecret,fAccess=accessTok,fRefresh=refreshTok;
        final Spinner fAuth=authMode;
        Runnable collect=()->{
            draftAccount.name=name.getText().toString().trim();
            if(fServer!=null) draftAccount.server=fServer.getText().toString().trim();
            if(fPort!=null) draftAccount.port=fPort.getText().toString().trim();
            if(fPath!=null) draftAccount.path=Remote.norm(fPath.getText().toString().trim());
            if(fDomain!=null) draftAccount.domain=fDomain.getText().toString().trim();
            if(fUser!=null) draftAccount.username=fUser.getText().toString().trim();
            if(fPass!=null) draftAccount.password=fPass.getText().toString();
            if(fClient!=null) draftAccount.clientId=fClient.getText().toString().trim();
            if(fSecret!=null) draftAccount.clientSecret=fSecret.getText().toString().trim();
            if(fAccess!=null&&!fAccess.getText().toString().trim().isEmpty())
                draftAccount.accessToken=fAccess.getText().toString().trim();
            if(fRefresh!=null&&!fRefresh.getText().toString().trim().isEmpty())
                draftAccount.refreshToken=fRefresh.getText().toString().trim();
            if(fAuth!=null) draftAccount.authMode=(String)fAuth.getSelectedItem();
        };
        LinearLayout r=new LinearLayout(this); r.setPadding(dp(14),dp(6),dp(14),dp(18));
        Button cancel=button("Cancel",false); cancel.setOnClickListener(v->show("More"));
        r.addView(cancel); r.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
        if(existing!=null){
            Button del=button("Delete",false); del.setTextColor(RED);
            del.setOnClickListener(v->holdConfirmDialog("Delete account?",
                "Folder pairs using it will stop syncing.","Hold to delete",()->{
                    List<Models.Account> l=store.accounts(); l.removeIf(x->x.id.equals(existing.id));
                    store.saveAccounts(l); show("More");
                }));
            r.addView(del); r.addView(new Space(this),new LinearLayout.LayoutParams(dp(8),1));
        }
        if(Models.isOAuth(provider)){
            Button connect=button("Connect",true);
            connect.setOnClickListener(v->{
                collect.run();
                if(!draftAccount.googleAccount.isEmpty()){
                    store.upsertAccount(draftAccount);
                    testAccount(draftAccount);
                    return;
                }
                if(!draftAccount.treeUri.isEmpty()
                        &&draftAccount.clientId.isEmpty()&&draftAccount.accessToken.isEmpty()){
                    store.upsertAccount(draftAccount);
                    testAccount(draftAccount);
                    return;
                }
                if(draftAccount.clientId.isEmpty()&&draftAccount.accessToken.isEmpty()){
                    toast(provider.equals("Google Drive")
                        ?"Tap Connect Google Drive account first":"Enter your Client ID first");
                    return;
                }
                store.upsertAccount(draftAccount);
                if(!draftAccount.accessToken.isEmpty()&&draftAccount.clientId.isEmpty()){
                    toast("Account saved"); show("More"); return;
                }
                try{
                    String verifier=OAuth.verifier();
                    store.put("oauth_verifier",verifier);
                    store.put("oauth_account",draftAccount.id);
                    startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(OAuth.authUrl(draftAccount,verifier))));
                }catch(Exception e){ toast(e.getMessage()); }
            });
            r.addView(connect);
        } else {
            Button connect=button("Connect",true);
            connect.setOnClickListener(v->{
                collect.run(); store.upsertAccount(draftAccount);
                testAccount(draftAccount);
            });
            r.addView(connect);
        }
        content.addView(r);
    }

    /** Google Drive: one button only — connect account. No picker/Client ID/token fields. */
    void driveAccountForm(Models.Account existing){
        header("Google Drive account",existing==null?"Connect":"Edit");
        LinearLayout c=card();
        Ui.IconView icon=new Ui.IconView(this,Ui.IconView.CLOUD,TEAL);
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(dp(Ui.S8),dp(Ui.S8));
        ilp.gravity=Gravity.CENTER_HORIZONTAL; ilp.bottomMargin=dp(Ui.S2);
        icon.setLayoutParams(ilp); c.addView(icon);
        TextView info=text("Connect your Google Drive account directly. Choose the account "
            +"on this device and allow access — full Drive sync, nothing else to set up.",14,TEXT,false);
        info.setGravity(Gravity.CENTER); c.addView(info);
        boolean connected=!draftAccount.googleAccount.isEmpty();
        driveStatusView=text(connected?"Connected: "+draftAccount.googleAccount+" ✓":"Not connected yet.",
            14,connected?TEAL:RED,false);
        driveStatusView.setGravity(Gravity.CENTER);
        driveStatusView.setPadding(0,dp(12),0,dp(12)); c.addView(driveStatusView);
        Button connect=button(connected?"Change Google account":"Connect Google Drive",true);
        connect.setTextSize(Ui.BODY);
        connect.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        connect.setOnClickListener(v->connectGoogleDirect());
        c.addView(connect);
        if(connected){
            Button disconnect=button("Disconnect",false);
            LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(-1,-2);
            dlp.setMargins(0,dp(8),0,0); disconnect.setLayoutParams(dlp);
            disconnect.setOnClickListener(v->holdConfirmDialog("Disconnect Google Drive?",
                "Folder pairs using this account will stop syncing until you connect again.",
                "Hold to disconnect",()->{
                    draftAccount.googleAccount=""; draftAccount.accessToken="";
                    draftAccount.refreshToken=""; draftAccount.treeUri="";
                    store.upsertAccount(draftAccount);
                    accountForm("Google Drive",draftAccount);
                }));
            c.addView(disconnect);
        }
        content.addView(c);
        LinearLayout r=new LinearLayout(this); r.setPadding(dp(14),dp(6),dp(14),dp(18));
        Button cancel=button("Cancel",false); cancel.setOnClickListener(v->show("More"));
        r.addView(cancel); r.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
        if(existing!=null){
            Button del=button("Delete account",false); del.setTextColor(RED);
            del.setOnClickListener(v->holdConfirmDialog("Delete account?",
                "Folder pairs using it will stop syncing.","Hold to delete",()->{
                    List<Models.Account> l=store.accounts(); l.removeIf(x->x.id.equals(existing.id));
                    store.saveAccounts(l); show("More");
                }));
            r.addView(del);
        }
        content.addView(r);
    }
    void handleOAuth(Intent intent){
        if(intent==null||intent.getData()==null) return;
        Uri data=intent.getData();
        if(!"lightsautosync".equals(data.getScheme())) return;
        String code=data.getQueryParameter("code");
        String error=data.getQueryParameter("error");
        if(error!=null){ toast("Sign-in failed: "+error); return; }
        if(code==null) return;
        String accountId=store.get("oauth_account"), verifier=store.get("oauth_verifier");
        Models.Account a=store.account(accountId);
        if(a==null){ toast("OAuth account not found"); return; }
        toast("Connecting "+a.provider+" …");
        new Thread(()->{
            try{
                OAuth.exchange(a,code,verifier);
                store.upsertAccount(a);
                runOnUiThread(()->{ toast(a.provider+" connected ✓"); show("More"); testAccount(a); });
            }catch(Exception e){
                runOnUiThread(()->toast("Connect failed: "+e.getMessage()));
            }
        }).start();
    }

    void connectGoogleDirect(){
        toast("Choose your Google account …");
        GoogleAuth.chooseAndConnect(this,(email,token,error)->runOnUiThread(()->{
            if(error!=null){ toast(error); return; }
            if(draftAccount==null) return;
            draftAccount.googleAccount=email;
            draftAccount.accessToken=token;
            draftAccount.treeUri="";
            draftAccount.tokenExpiry=System.currentTimeMillis()+50*60*1000L;
            if(draftAccount.name.isEmpty()) draftAccount.name=email;
            if(driveStatusView!=null){
                driveStatusView.setText("Connected: "+email+" ✓");
                driveStatusView.setTextColor(TEAL);
            }
            store.upsertAccount(draftAccount);
            testAccount(draftAccount);
        }));
    }

    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==REQ_GOOGLE_CONSENT){
            if(result==RESULT_OK) connectGoogleDirect();
            else toast("Google Drive permission was not allowed.");
            return;
        }
        if(result!=RESULT_OK||data==null||data.getData()==null) return;
        Uri uri=data.getData();
        if(request==REQ_TREE&&draftPair!=null){
            try{
                getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }catch(Exception ignored){}
            draftPair.localUri=uri.toString();
            String id=android.provider.DocumentsContract.getTreeDocumentId(uri);
            draftPair.localName=id.contains(":")?id.substring(id.indexOf(':')+1):id;
            if(draftPair.localName.isEmpty()) draftPair.localName="Internal storage";
            if(localFolderView!=null) localFolderView.setText(draftPair.localName);
        }
        if(request==REQ_DRIVE&&draftAccount!=null){
            try{
                getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }catch(Exception ignored){}
            draftAccount.treeUri=uri.toString(); draftAccount.googleAccount="";
            String id=android.provider.DocumentsContract.getTreeDocumentId(uri);
            String folder=id.contains(":")?id.substring(id.indexOf(':')+1):id;
            if(draftAccount.name.isEmpty())
                draftAccount.name=folder.isEmpty()?"My Drive":folder;
            if(driveStatusView!=null){
                driveStatusView.setText("Drive folder selected ✓"
                    +(folder.isEmpty()?"":" ("+folder+")"));
                driveStatusView.setTextColor(TEAL);
            }
            toast("Drive selected — tap Connect");
        }
        if(request==REQ_KEY&&draftAccount!=null){
            new Thread(()->{
                try(InputStream in=getContentResolver().openInputStream(uri)){
                    draftAccount.privateKey=new String(Http.readAll(in),"UTF-8");
                    runOnUiThread(()->toast("Private key loaded ✓"));
                }catch(Exception e){ runOnUiThread(()->toast("Key read failed: "+e.getMessage())); }
            }).start();
        }
    }
}
