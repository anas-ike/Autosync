package in.lightsout.autosync;

import android.app.Activity;
import android.app.Dialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
    Store store; private LinearLayout root; LinearLayout content; Gallery gallery;
    // Swipe pager: one page per tab, manual drag-follow/snap (Ui.Pager).
    static final String[] TABS={"Home","Gallery","Activity","Folders","More"};
    private Ui.Pager pager;
    private final LinearLayout[] pageContent=new LinearLayout[5];
    private final View[] pageRoot=new View[5];
    private final boolean[] pageDirty={true,true,true,true,true};
    private int tabIndex=0; private boolean subScreen=false;
    // Device-back stack: each sub-screen pushes how to return to the
    // previous screen. Tab roots clear it; Gallery folder levels are
    // handled by Gallery.handleBack() before the tab fallback.
    private final java.util.Deque<Runnable> backStack=new java.util.ArrayDeque<>();
    private float navProgress=0f;
    private View navIndicator; private FrameLayout navPill;
    private final Ui.IconView[] navIcons=new Ui.IconView[5];
    private final TextView[] navLabels=new TextView[5];
    private final View[] navDots=new View[5];
    private int activityFilter=0;
    static final String[] FILTERS={"All","Uploaded","Downloaded","Skipped","Errors"};
    private String activityDate=null; // null=all, TODAY/YESTERDAY/LAST7 or "dd MMM"
    private final java.util.Set<String> expandedDays=new java.util.HashSet<>();
    private final java.util.Set<String> collapsedDays=new java.util.HashSet<>();
    private String tab="Home";
    private Models.Pair draftPair; private Models.Account draftAccount;
    private EditText remotePathField; private TextView localFolderView, driveStatusView;
    private BroadcastReceiver syncDone;
    // v1.1.3 sync-loop guards: one tap = one run, single refresh chain,
    // monotonic hero %, count-up only when the finished total changes.
    private long lastSyncTapMs=0, heroSyncStart=0, lastCountedEnd=-1;
    private int heroPctShown=-1;
    private boolean suppressEnter=false, refreshScheduled=false;
    private final Runnable homeRefresh=()->{
        refreshScheduled=false;
        if(tab.equals("Home")&&!subScreen&&SyncService.isRunning()) buildPage(0,true);
    };
    void scheduleHomeRefresh(){
        if(refreshScheduled||root==null) return;
        refreshScheduled=true;
        root.postDelayed(homeRefresh,1000);
    }
    void cancelHomeRefresh(){
        refreshScheduled=false;
        if(root!=null) root.removeCallbacks(homeRefresh);
    }
    private static final int REQ_TREE=10, REQ_KEY=11, REQ_NOTIF=12, REQ_DRIVE=13, REQ_PROFILE=15;
    static final int REQ_GOOGLE_CONSENT=14;

    protected void onCreate(Bundle b){
        super.onCreate(b);
        store=new Store(this); gallery=new Gallery(this);
        applyTheme();
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.ambientBg());
        // Bottom inset goes to the nav wrap so the pill floats above the
        // gesture bar and every tab (incl. More) stays fully on screen.
        final LinearLayout navWrap=new LinearLayout(this);
        navWrap.setOrientation(LinearLayout.VERTICAL);
        navWrap.setPadding(dp(16),dp(8),dp(16),dp(14));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(0,insets.getSystemWindowInsetTop(),0,0);
            navWrap.setPadding(dp(16),dp(8),dp(16),
                insets.getSystemWindowInsetBottom()+dp(14));
            return insets;
        });
        pager=new Ui.Pager(this);
        pager.setListener(new Ui.Pager.Listener(){
            public boolean canSwipe(){ return !subScreen; } // Gallery too: folder grid is vertical, viewer is its own window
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
            page.setPadding(dp(18),dp(6),dp(18),dp(24)); // preview screen padding
            pageContent[i]=page;
            if(i==2){ // Activity: fixed header/actions, own scrolling list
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
        if(Build.VERSION.SDK_INT>=33){
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                this::handleBack);
        }
        pager.setCurrent(0);
        for(int i=0;i<TABS.length;i++) buildPage(i);
        content=pageContent[0]; tab="Home"; tabIndex=0; updateNav(0);
        handleOAuth(getIntent());
        syncDone=new BroadcastReceiver(){
            public void onReceive(Context c,Intent i){
                cancelHomeRefresh();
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
        cancelHomeRefresh();
        try{ unregisterReceiver(syncDone); }catch(Exception ignored){}
        super.onDestroy();
    }
    protected void onNewIntent(Intent i){ super.onNewIntent(i); setIntent(i); handleOAuth(i); }

    int dp(int v){ return Ui.dp(this,v); } // every size snaps to the 8pt grid
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(Ui.type(size)); t.setTextColor(color);
        t.setLineSpacing(0,1.15f);
        t.setFontFeatureSettings("tnum"); // tabular numbers: values never jitter
        if(bold) t.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        return t;
    }
    TextView textF(String s,float size,int color,boolean bold){
        TextView t=text(s,Math.round(size),color,bold); t.setTextSize(size); return t;
    }
    GradientDrawable round(int color,int radius){
        if(color==CARD) return Ui.glass(this,radius);
        if(color==CARD2) return Ui.glassDeep(this,radius);
        if(color==TEAL) return Ui.primary(this,radius);
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    /** Preview card: surface, 1px line, radius 26, padding 18. */
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.glass(this,26)); c.setPadding(dp(18),dp(18),dp(18),dp(18));
        c.setElevation(0);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,0,0,0); c.setLayoutParams(lp);
        if(!suppressEnter) Ui.enter(c,enterIndex++);
        return c;
    }
    // ---- Profile (v1.3.1): custom name/photo, else connected cloud ----
    private Bitmap profileBmpCache; private long profileBmpStamp=-1;
    java.io.File profilePhotoFile(){ return new java.io.File(getFilesDir(),"profile.jpg"); }
    String profileName(){
        // Device profile only (editable in More) — never the cloud account.
        String n=store.get("profileName").trim();
        return n.isEmpty()?"Lights":n;
    }
    Bitmap profileBitmap(){
        java.io.File f=profilePhotoFile();
        if(!f.exists()){ profileBmpCache=null; profileBmpStamp=-1; return null; }
        if(profileBmpCache!=null&&profileBmpStamp==f.lastModified()) return profileBmpCache;
        try{ profileBmpCache=BitmapFactory.decodeFile(f.getAbsolutePath());
            profileBmpStamp=f.lastModified(); }catch(Exception e){ profileBmpCache=null; }
        return profileBmpCache;
    }
    /** Round avatar: profile photo if set, else initial on sand. */
    View avatarView(int sizeDp){
        Bitmap bmp=profileBitmap();
        if(bmp!=null){
            ImageView iv=new ImageView(this);
            iv.setImageBitmap(bmp); iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setClipToOutline(true);
            iv.setOutlineProvider(new android.view.ViewOutlineProvider(){
                public void getOutline(View v,android.graphics.Outline o){
                    o.setOval(0,0,v.getWidth(),v.getHeight()); }});
            iv.setContentDescription("Profile photo");
            iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp)));
            return iv;
        }
        String n=profileName();
        TextView av=text(n.isEmpty()?"L":n.substring(0,1).toUpperCase(Locale.US),
            sizeDp>48?22:18,Ui.DEEP_GREEN,true);
        av.setGravity(Gravity.CENTER);
        GradientDrawable ag=new GradientDrawable(); ag.setShape(GradientDrawable.OVAL);
        ag.setColor(Ui.SAND); av.setBackground(ag);
        av.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp)));
        return av;
    }
    void profileEditor(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(selectorSurface(BG,34,true));
        box.setPadding(dp(20),dp(14),dp(20),dp(24));
        box.addView(text("Profile",24,TEXT,true));
        box.addView(textF("Device profile shown on Home, Gallery and More. Name and photo are stored only on this device — separate from cloud accounts.",13.5f,MUTED,true));
        LinearLayout rowP=new LinearLayout(this); rowP.setOrientation(LinearLayout.HORIZONTAL);
        rowP.setGravity(Gravity.CENTER_VERTICAL); rowP.setPadding(0,dp(16),0,dp(6));
        rowP.addView(avatarView(64));
        Button change=button(profileBitmap()==null?"Add photo":"Change photo",false);
        LinearLayout.LayoutParams chLp=new LinearLayout.LayoutParams(-2,-2);
        chLp.leftMargin=dp(14); rowP.addView(change,chLp);
        if(profileBitmap()!=null){
            Button remove=button("Remove",false); remove.setTextColor(Ui.TERRA_TEXT);
            LinearLayout.LayoutParams rmLp=new LinearLayout.LayoutParams(-2,-2);
            rmLp.leftMargin=dp(8); rowP.addView(remove,rmLp);
            remove.setOnClickListener(v->{ profilePhotoFile().delete();
                profileBmpCache=null; toast("Profile photo removed");
                pageDirty[0]=true; show("More"); });
        }
        box.addView(rowP);
        EditText nameIn=input("Your name",store.get("profileName"),false);
        nameIn.setHint("Your name");
        box.addView(nameIn);
        Button save=terraButton("Save profile");
        save.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(56)));
        box.addView(save);
        Dialog d=new Dialog(this); d.setContentView(box);
        if(d.getWindow()!=null){
            d.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
            d.getWindow().setGravity(Gravity.BOTTOM);
        }
        change.setOnClickListener(v->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("image/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
            try{ startActivityForResult(i,REQ_PROFILE); }catch(Exception e){
                toast("No photo picker found"); }
        });
        save.setOnClickListener(v->{
            store.put("profileName",nameIn.getText().toString().trim());
            d.dismiss(); markProfileDirty(); show("More"); toast("Profile saved");
        });
        d.show();
    }
    /** Preview app head: profile avatar, hi/name, sage sync pill. */
    void appHead(String hi,String name,String pill){
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL); h.setPadding(dp(2),dp(8),dp(2),dp(16));
        View av=avatarView(44);
        av.setContentDescription("Device profile photo. Tap to edit name and photo.");
        av.setOnClickListener(v->profileEditor());
        h.addView(av);
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(12); who.setLayoutParams(wlp);
        who.addView(text(hi,13,MUTED,true));
        TextView nm=text(name,19,TEXT,true); nm.setLetterSpacing(-0.01f);
        nm.setSingleLine(true); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        who.addView(nm); h.addView(who);
        if(pill!=null){
            LinearLayout sp=new LinearLayout(this); sp.setOrientation(LinearLayout.HORIZONTAL);
            sp.setGravity(Gravity.CENTER_VERTICAL);
            sp.setBackground(Ui.solid(this,Ui.SAGE_TINT,999));
            sp.setPadding(dp(12),dp(8),dp(12),dp(8));
            View dot=new View(this); GradientDrawable dg=new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL); dg.setColor(Ui.SAGE); dot.setBackground(dg);
            sp.addView(dot,new LinearLayout.LayoutParams(dp(8),dp(8)));
            TextView pt=text("  "+pill,12,Ui.SAGE_TEXT,true); pt.setSingleLine(true);
            sp.addView(pt); h.addView(sp);
        }
        content.addView(h);
    }
    /** Preview section row: 18 bold title, terracotta hint/action right. */
    LinearLayout sectionRow(String title,String hint,Runnable onHint){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.BOTTOM); r.setPadding(dp(2),dp(26),dp(2),dp(12));
        TextView t=text(title,18,TEXT,true); t.setLetterSpacing(-0.01f);
        r.addView(t,new LinearLayout.LayoutParams(0,-2,1f));
        if(hint!=null){
            TextView h=text(hint,13,Ui.TERRA_TEXT,true); h.setGravity(Gravity.END);
            h.setPadding(dp(8),dp(6),0,dp(2));
            if(onHint!=null){ Ui.pressable(h); h.setOnClickListener(v->onHint.run()); }
            r.addView(h);
        }
        content.addView(r); return r;
    }
    FrameLayout iconTile(int kind,int iconColor,int bg,int tileDp,int iconDp,int radius){
        FrameLayout tile=new FrameLayout(this);
        tile.setBackground(Ui.solid(this,bg,radius));
        Ui.IconView icon=new Ui.IconView(this,kind,iconColor);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(iconDp),dp(iconDp));
        lp.gravity=Gravity.CENTER; tile.addView(icon,lp);
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(tileDp),dp(tileDp)));
        return tile;
    }
    TextView pillView(String label,int bg,int fg){
        TextView t=text(label,11,fg,true); t.setGravity(Gravity.CENTER);
        t.setSingleLine(true); t.setBackground(Ui.solid(this,bg,999));
        t.setPadding(dp(10),dp(5),dp(10),dp(5)); return t;
    }
    static String maskEmail(String v){
        if(v==null) return "";
        int at=v.indexOf('@');
        if(at<=0) return v;
        return v.charAt(0)+"••••••@•••••"+(v.lastIndexOf('.')>at?v.substring(v.lastIndexOf('.')):"");
    }
    /** Preview pill button: deep green primary / sand-tint secondary. */
    Button button(String label,boolean primary){
        Button b=new Button(this); b.setText(label); b.setAllCaps(false);
        b.setTextSize(14.5f);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        b.setTextColor(primary?Ui.ON_PRIMARY:TEXT);
        b.setBackground(primary?Ui.primary(this,999):Ui.solid(this,Ui.SAND_TINT,999));
        b.setMinHeight(dp(48)); b.setPadding(dp(20),dp(12),dp(20),dp(12));
        Ui.pressable(b);
        return b;
    }
    Button terraButton(String label){
        Button b=button(label,true);
        b.setBackground(Ui.terra(this,999)); b.setTextColor(0xFFFFF7EF);
        return b;
    }
    EditText input(String hint,String value,boolean password){
        EditText e=new EditText(this); e.setHint(hint); e.setText(value==null?"":value);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setTextSize(Ui.BODY);
        e.setBackground(Ui.glass(this,18)); e.setPadding(dp(16),dp(13),dp(16),dp(13));
        if(password) e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(6),0,dp(10)); e.setLayoutParams(lp);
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
        s.setAdapter(ad); s.setBackground(Ui.glass(this,18)); s.setPadding(dp(12),dp(10),dp(12),dp(10));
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
        box.setBackground(Ui.glass(this,28)); box.setElevation(dp(8));
        box.setPadding(dp(20),dp(20),dp(20),dp(20));
        if(title!=null&&!title.isEmpty()){
            TextView t=text(title,20,TEXT,true); t.setLetterSpacing(-0.02f);
            t.setPadding(0,0,0,dp(10)); box.addView(t);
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
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(2),dp(8),dp(2),dp(16));
        if(subScreen&&!backStack.isEmpty()){
            Button back=button("\u2039",false); back.setMinWidth(dp(48));
            back.setContentDescription("Back");
            back.setOnClickListener(v->handleBack());
            h.addView(back);
        }
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        if(subScreen&&!backStack.isEmpty()) wlp.leftMargin=dp(10);
        who.setLayoutParams(wlp);
        if(subtitle!=null) who.addView(text(subtitle,13,MUTED,true));
        TextView ht=text(title,24,TEXT,true); ht.setLetterSpacing(-0.02f); who.addView(ht);
        h.addView(who);
        content.addView(h);
    }
    /** Preview tab bar: floating deep-green bar radius 28, cream selected
        pill, terracotta dot under the selected label, muted-cream rest. */
    void buildNav(LinearLayout navWrap){
        navPill=new FrameLayout(this);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(Ui.NAV_BG); bg.setCornerRadius(dp(28));
        if(Ui.dark) bg.setStroke(Math.max(1,dp(1)/2),0xFF43503F);
        navPill.setBackground(bg);
        navPill.setElevation(dp(10));
        navPill.setContentDescription("Bottom navigation");
        int pad=dp(8);
        navPill.setPadding(pad,pad,pad,pad);
        navIndicator=new View(this);
        navIndicator.setBackground(Ui.navIndicator(this));
        // Fixed height only: MATCH_PARENT height in a wrap-content parent
        // measures as full available height (v1.1.1 nav bug class).
        FrameLayout.LayoutParams indLp=new FrameLayout.LayoutParams(0,dp(64));
        indLp.gravity=Gravity.CENTER_VERTICAL;
        navPill.addView(navIndicator,indLp);
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        int[] kinds={Ui.IconView.OVERVIEW,Ui.IconView.PHOTO,Ui.IconView.ACTIVITY,
            Ui.IconView.FOLDER,Ui.IconView.MORE};
        for(int i=0;i<TABS.length;i++){
            final int idx=i;
            LinearLayout cell=new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4),dp(9),dp(4),dp(7));
            cell.setContentDescription(TABS[i]+" tab");
            Ui.IconView icon=new Ui.IconView(this,kinds[i],Ui.NAV_MUTED);
            navIcons[i]=icon;
            cell.addView(icon,new LinearLayout.LayoutParams(dp(21),dp(21)));
            TextView label=textF(TABS[i],11.5f,Ui.NAV_MUTED,true);
            label.setGravity(Gravity.CENTER); label.setSingleLine(true);
            navLabels[i]=label;
            LinearLayout.LayoutParams llp=new LinearLayout.LayoutParams(-1,-2);
            llp.topMargin=dp(3); label.setLayoutParams(llp);
            cell.addView(label);
            View dot=new View(this);
            GradientDrawable dg=new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL); dg.setColor(Color.TRANSPARENT);
            dot.setBackground(dg); navDots[i]=dot;
            LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(5),dp(5));
            dlp.topMargin=dp(3); dlp.gravity=Gravity.CENTER_HORIZONTAL;
            cell.addView(dot,dlp);
            Ui.pressable(cell);
            cell.setOnClickListener(v->show(TABS[idx]));
            row.addView(cell,new LinearLayout.LayoutParams(0,dp(64),1f));
        }
        navPill.addView(row,new FrameLayout.LayoutParams(-1,dp(64)));
        navPill.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->{
            int inner=(r-l)-navPill.getPaddingLeft()-navPill.getPaddingRight();
            if(inner<=0) return;
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)navIndicator.getLayoutParams();
            lp.width=inner/TABS.length;
            navIndicator.setLayoutParams(lp);
            updateNav(navProgress);
        });
        navWrap.addView(navPill,new LinearLayout.LayoutParams(-1,dp(80)));
    }
    /** Cream pill + colours + terracotta dot follow swipe progress (0..3). */
    void updateNav(float progress){
        navProgress=progress;
        if(navPill==null) return;
        int inner=navPill.getWidth()-navPill.getPaddingLeft()-navPill.getPaddingRight();
        if(inner>0&&navIndicator!=null)
            navIndicator.setTranslationX(progress*(inner/(float)TABS.length));
        for(int i=0;i<TABS.length;i++){
            float f=Math.max(0f,1f-Math.abs(progress-i));
            if(navIcons[i]!=null)
                navIcons[i].setColor(lerpColor(Ui.NAV_MUTED,Ui.DEEP_GREEN,f));
            if(navLabels[i]!=null)
                navLabels[i].setTextColor(lerpColor(Ui.NAV_MUTED,Ui.DEEP_GREEN,f));
            if(navDots[i]!=null){
                GradientDrawable dg=new GradientDrawable();
                dg.setShape(GradientDrawable.OVAL);
                dg.setColor(Color.argb(Math.round(255*f),
                    Color.red(Ui.TERRA),Color.green(Ui.TERRA),Color.blue(Ui.TERRA)));
                navDots[i].setBackground(dg);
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
            case 1: gallery.screen(content); break;
            case 2: activityScreen(); break;
            case 3: foldersScreen(); break;
            case 4: moreScreen(); break;
            default: homeScreen();
        }
        suppressEnter=prevSuppress;
        pageDirty[index]=false;
        content=pageContent[tabIndex];
        if(saved!=null&&subScreen) content=saved;
    }
    boolean isFoldersTab(){ return tabIndex==3&&!subScreen; }
    void markProfileDirty(){ pageDirty[0]=true; pageDirty[1]=true; pageDirty[4]=true; }
    void markOthersDirty(int index){
        for(int j=0;j<TABS.length;j++) if(j!=index) pageDirty[j]=true;
    }
    /** Go to a tab: same tab rebuilds in place, another tab slides to it. */
    void show(String t){
        backStack.clear();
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
    /** Sub-screens (forms) live inside their tab page; swipe is paused.
        Device back returns to the previous screen: by default the tab
        root, or the explicit back action (e.g. account form -> picker). */
    void enterSub(String t){ enterSub(t,null); }
    void enterSub(String t,Runnable backAction){
        backStack.push(backAction!=null?backAction:()->show(t));
        enterSubAgain(t);
    }
    /** Rebuild the same sub-screen (e.g. after a system folder picker)
        without pushing another back entry. */
    void enterSubAgain(String t){
        int index=tabIndexOf(t);
        tab=t; tabIndex=index; subScreen=true;
        pager.setCurrent(index);
        content=pageContent[index];
        content.removeAllViews();
        if(pageRoot[index] instanceof ScrollView)
            ((ScrollView)pageRoot[index]).scrollTo(0,0);
        updateNav(index);
    }
    /** Device back, every screen: sub-screen -> previous screen;
        Gallery folder -> parent -> accounts; other tab -> Home;
        Home -> exit. Dialogs/sheets/viewer dismiss themselves first
        (separate windows), releasing the player on dismiss. */
    void handleBack(){
        if(!backStack.isEmpty()){ backStack.pop().run(); return; }
        if(tabIndex==1&&gallery!=null&&gallery.handleBack()) return;
        if(tabIndex!=0){ show("Home"); return; }
        finish();
    }
    public void onBackPressed(){ handleBack(); }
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

    /** Preview pair row inside ONE grouped card: tinted folder tile, bold
        name, path, coloured bar, method left + size right, large liquid
        toggle coloured per row. Tap row -> actions sheet; toggle tap is
        consumed by the toggle and never triggers the row. */
    View pairRow(Models.Pair p,int index,float barFrac){
        int accent=Ui.accentAt(index);
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        if(index>0) row.setPadding(0,dp(14),0,0);
        row.addView(iconTile(Ui.IconView.FOLDER,Ui.accentTextAt(index),
            Ui.tintAt(index),48,23,16));
        LinearLayout grow=new LinearLayout(this); grow.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp=new LinearLayout.LayoutParams(0,-2,1f);
        glp.leftMargin=dp(14); glp.rightMargin=dp(10); grow.setLayoutParams(glp);
        TextView name=textF(p.name.isEmpty()?"Folder pair":p.name,15.5f,TEXT,true);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        grow.addView(name);
        Models.Account a=store.account(p.accountId);
        String local=p.localName.isEmpty()?"Device folder":p.localName;
        String remote=(a==null?"Account missing":a.provider)
            +(p.remotePath==null||p.remotePath.equals("/")?"":" / "
                +p.remotePath.replaceAll("^/","").replace("/"," / "));
        TextView path=textF(local+" → "+remote,12.5f,MUTED,true);
        path.setSingleLine(true); path.setEllipsize(android.text.TextUtils.TruncateAt.END);
        path.setPadding(0,dp(2),0,0); grow.addView(path);
        FrameLayout track=new FrameLayout(this);
        track.setBackground(Ui.solid(this,Ui.ELEVATED,999));
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-1,dp(7));
        tlp.topMargin=dp(11); track.setLayoutParams(tlp);
        if(barFrac>0.01f){
            View fill=new View(this);
            fill.setBackground(Ui.solid(this,accent,999));
            track.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->{
                int w=r-l; if(w<=0) return;
                int fw=Math.max(dp(7),Math.round(w*Math.min(1f,barFrac)));
                if(fill.getLayoutParams()==null||fill.getLayoutParams().width!=fw)
                    fill.setLayoutParams(new FrameLayout.LayoutParams(fw,dp(7)));
            });
            track.addView(fill,new FrameLayout.LayoutParams(0,dp(7)));
        }
        grow.addView(track);
        LinearLayout meta=new LinearLayout(this); meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setPadding(0,dp(7),0,0);
        long[] sz=pairSnapshotSize(p.id);
        TextView left=text(p.enabled?p.method:"Paused",12,MUTED,true);
        meta.addView(left,new LinearLayout.LayoutParams(0,-2,1f));
        TextView right=text(sz[0]>0?fmtBytes(sz[0]):"—",12,MUTED,true);
        right.setGravity(Gravity.END); meta.addView(right);
        grow.addView(meta);
        row.addView(grow);
        Ui.SquashToggle sw=new Ui.SquashToggle(this);
        sw.setOnColor(accent); sw.setChecked(p.enabled);
        sw.setContentDescription((p.name.isEmpty()?"Folder pair":p.name)+" auto sync");
        sw.setOnChangedListener(on->{
            List<Models.Pair> l=store.pairs();
            for(Models.Pair x:l) if(x.id.equals(p.id)) x.enabled=on;
            store.savePairs(l);
            store.log(new SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(new Date())
                +"  "+(on?"Pair turned ON: ":"Skipped (pair is OFF): ")+p.name);
            toast(on?"Pair on — will sync":"Pair OFF — uploads stopped");
            markOthersDirty(tabIndex);
            content.postDelayed(()->{ if(!subScreen) buildPage(tabIndex,true); },450);
        });
        row.addView(sw);
        row.setContentDescription((p.name.isEmpty()?"Folder pair":p.name)
            +". Tap for edit, scan and delete.");
        Ui.pressable(row);
        row.setOnClickListener(v->pairSheet(p,index));
        return row;
    }
    /** Hidden actions behind a pair tap: change cloud folder, Edit, Scan,
        hold-to-delete. Nothing destructive is visible on the list itself. */
    void pairSheet(Models.Pair p,int index){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg=new GradientDrawable(); bg.setColor(BG);
        float r=dp(34); bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        box.setBackground(bg); box.setPadding(dp(20),dp(12),dp(20),dp(22));
        box.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(dp(20),dp(12),dp(20),
                dp(22)+insets.getSystemWindowInsetBottom());
            return insets;
        });
        View grab=new View(this);
        GradientDrawable gg=new GradientDrawable(); gg.setColor(Ui.SAND);
        gg.setCornerRadius(dp(99)); grab.setBackground(gg);
        LinearLayout.LayoutParams glp=new LinearLayout.LayoutParams(dp(44),dp(5));
        glp.gravity=Gravity.CENTER_HORIZONTAL; glp.bottomMargin=dp(16);
        box.addView(grab,glp);
        LinearLayout head=new LinearLayout(this); head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconTile(Ui.IconView.FOLDER,Ui.accentTextAt(index),
            Ui.tintAt(index),48,23,16));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(14); who.setLayoutParams(wlp);
        who.addView(text(p.name.isEmpty()?"Folder pair":p.name,20,TEXT,true));
        Models.Account a=store.account(p.accountId);
        who.addView(textF((p.localName.isEmpty()?"Device folder":p.localName)
            +" → "+(a==null?"Account missing":a.provider)+" "+p.remotePath,
            12.5f,MUTED,true));
        head.addView(who); box.addView(head);
        Dialog d=new Dialog(this);
        Button cloud=terraButton("Choose cloud folder");
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);
        clp.topMargin=dp(18); cloud.setLayoutParams(clp);
        cloud.setOnClickListener(v->{
            d.dismiss();
            if(a==null){ toast("Account missing — edit the pair first"); pairForm(p); return; }
            selectorOnPick=path->{
                List<Models.Pair> l=store.pairs();
                for(Models.Pair x:l) if(x.id.equals(p.id)) x.remotePath=path;
                store.savePairs(l); toast("Destination set to "+path);
                if(!subScreen) buildPage(tabIndex,true);
            };
            remoteBrowser(a,p.remotePath);
        });
        box.addView(cloud);
        LinearLayout two=new LinearLayout(this); two.setOrientation(LinearLayout.HORIZONTAL);
        two.setPadding(0,dp(10),0,0);
        Button edit=button("Edit pair",true);
        edit.setOnClickListener(v->{ d.dismiss(); pairForm(p); });
        Button scan=button("Scan / preview",false);
        scan.setOnClickListener(v->{ d.dismiss(); scanPairDialog(p); });
        two.addView(edit,new LinearLayout.LayoutParams(0,-2,1f));
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,-2,1f);
        slp.leftMargin=dp(10); two.addView(scan,slp);
        box.addView(two);
        Ui.HoldButton hold=new Ui.HoldButton(this,"Hold to delete pair");
        LinearLayout.LayoutParams hlp=new LinearLayout.LayoutParams(-1,-2);
        hlp.topMargin=dp(14); hold.setLayoutParams(hlp);
        hold.setHoldAction(()->{
            d.dismiss();
            List<Models.Pair> l=store.pairs(); l.removeIf(x->x.id.equals(p.id));
            store.savePairs(l); toast("Pair deleted — cloud files kept");
            markOthersDirty(tabIndex); buildPage(tabIndex);
        });
        box.addView(hold);
        TextView note=text("Files already in the cloud stay there. Only the pairing is removed.",
            12,MUTED,true);
        note.setGravity(Gravity.CENTER); note.setPadding(0,dp(9),0,0); box.addView(note);
        d.setContentView(box);
        if(d.getWindow()!=null){
            d.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
            d.getWindow().setGravity(Gravity.BOTTOM);
        }
        if(!Ui.reducedMotion(this)){
            box.setTranslationY(dp(48)); box.setAlpha(0f);
            box.animate().translationY(0f).alpha(1f).setDuration(280).start();
        }
        d.show();
    }
    interface PathPick{ void pick(String path); }
    private PathPick selectorOnPick=null;

    /** Combined scrollable Home, 1:1 preview: app head, deep-green storage
        hero (ring + segmented bar + legend + terracotta Sync now), category
        tiles, grouped folder pairs, this week, backup health, suggestion. */
    void homeScreen(){
        JSONObject st=store.status();
        Models.Settings s=store.settings();
        List<Models.Pair> pairs=store.pairs();
        List<Models.Account> accounts=store.accounts();
        long enabled=pairs.stream().filter(p->p.enabled).count();
        boolean running=SyncService.isRunning();
        int hour=Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String greeting=hour<12?"Good morning":hour<17?"Good afternoon":"Good evening";
        appHead(greeting,profileName(),
            running?"Syncing":accounts.isEmpty()?"Not connected":"Synced");

        long usedSum=0,totalSum=0; boolean anyUsed=false,anyTotal=false;
        for(Models.Account a:accounts){
            long[] q=quotaOf(st,a);
            if(q[0]>=0){ usedSum+=q[0]; anyUsed=true; }
            if(q[1]>0){ totalSum+=q[1]; anyTotal=true; }
        }
        // Pair sizes (real snapshot bytes) drive segbar/legend/bars.
        List<Object[]> sizes=new ArrayList<>(); long maxPair=0,pairBytes=0;
        for(Models.Pair p:pairs){
            long[] sz=pairSnapshotSize(p.id);
            sizes.add(new Object[]{p,sz[0],sz[1]});
            pairBytes+=sz[0]; if(sz[0]>maxPair) maxPair=sz[0];
        }
        // ---- Hero ----
        LinearLayout hero=new LinearLayout(this); hero.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable hg=new GradientDrawable(); hg.setColor(Ui.DEEP_GREEN);
        hg.setCornerRadius(dp(30));
        if(Ui.dark) hg.setStroke(Math.max(1,dp(1)/2),0xFF43503F);
        hero.setBackground(hg); hero.setPadding(dp(22),dp(22),dp(22),dp(22));
        hero.setElevation(dp(6));
        TextView lbl=text("CLOUD STORAGE",12,Ui.SAND,true); lbl.setLetterSpacing(0.14f);
        hero.addView(lbl);
        LinearLayout heroRow=new LinearLayout(this); heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroRow.setGravity(Gravity.CENTER_VERTICAL); heroRow.setPadding(0,dp(14),0,0);
        float frac=(anyUsed&&anyTotal&&totalSum>0)?(float)usedSum/totalSum:0f;
        FrameLayout ringBox=new FrameLayout(this);
        Ui.RingView ring=new Ui.RingView(this);
        ring.setContentDescription(anyTotal
            ?"Cloud storage used "+Math.round(frac*100)+"%":"Cloud storage, quota not read yet");
        ringBox.addView(ring,new FrameLayout.LayoutParams(dp(128),dp(128)));
        LinearLayout centre=new LinearLayout(this);
        centre.setOrientation(LinearLayout.VERTICAL); centre.setGravity(Gravity.CENTER);
        TextView pct=text(anyTotal?Math.round(frac*100)+"%":"—",30,Ui.CREAM,true);
        pct.setGravity(Gravity.CENTER); pct.setLetterSpacing(-0.02f); centre.addView(pct);
        TextView usedLbl=text("used",11,Ui.SAND,true); usedLbl.setGravity(Gravity.CENTER);
        centre.addView(usedLbl);
        ringBox.addView(centre,new FrameLayout.LayoutParams(dp(128),dp(128)));
        heroRow.addView(ringBox,new LinearLayout.LayoutParams(dp(128),dp(128)));
        ring.setFraction(frac);
        LinearLayout heroText=new LinearLayout(this); heroText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htlp=new LinearLayout.LayoutParams(0,-2,1f);
        htlp.leftMargin=dp(20); heroText.setLayoutParams(htlp);
        String usedText=accounts.isEmpty()?"No account"
            :anyUsed?fmtBytes(usedSum):fmtBytes(pairBytes);
        TextView used=text(usedText,26,Ui.CREAM,true); used.setLetterSpacing(-0.02f);
        used.setSingleLine(true); used.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heroText.addView(used);
        String ofText=accounts.isEmpty()?"Connect cloud storage to start syncing"
            :anyTotal?"of "+fmtBytes(totalSum)+"\n"
                +fmtBytes(Math.max(0,totalSum-usedSum))+" still free"
            :anyUsed?"used in cloud\nSync once to read total quota"
            :"synced from this device\nSync once to read quota";
        TextView of=textF(ofText,13.5f,0xFFCFC6B2,false);
        of.setPadding(0,dp(4),0,0); heroText.addView(of);
        heroRow.addView(heroText);
        hero.addView(heroRow);
        // Segmented bar: top pairs sage/sand/terracotta + free translucent.
        List<Object[]> sorted=new ArrayList<>(sizes);
        sorted.sort((x,y)->Long.compare((Long)y[1],(Long)x[1]));
        LinearLayout seg=new LinearLayout(this); seg.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams segLp=new LinearLayout.LayoutParams(-1,dp(9));
        segLp.topMargin=dp(18); seg.setLayoutParams(segLp);
        int[] segColors={Ui.SAGE,Ui.SAND,Ui.TERRA};
        float segTotal=anyTotal&&totalSum>0?totalSum:Math.max(1,pairBytes);
        float segUsed=0f; int segN=0;
        for(Object[] e:sorted){
            long bytes=(Long)e[1]; if(bytes<=0||segN>=3) continue;
            float w=Math.max(0.03f,bytes/segTotal); segUsed+=w;
            View v=new View(this); v.setBackground(Ui.solid(this,segColors[segN],999));
            LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(0,dp(9),w);
            if(segN>0) vlp.leftMargin=dp(4);
            seg.addView(v,vlp); segN++;
        }
        View free=new View(this);
        free.setBackground(Ui.solid(this,0x29F8F6EE,999));
        LinearLayout.LayoutParams flp=new LinearLayout.LayoutParams(0,dp(9),
            Math.max(0.05f,1f-segUsed));
        if(segN>0) flp.leftMargin=dp(4);
        seg.addView(free,flp);
        hero.addView(seg);
        // Legend
        LinearLayout legend=new LinearLayout(this); legend.setOrientation(LinearLayout.HORIZONTAL);
        legend.setPadding(0,dp(10),0,0);
        int legN=0;
        for(Object[] e:sorted){
            long bytes=(Long)e[1]; if(bytes<=0||legN>=3) continue;
            Models.Pair p=(Models.Pair)e[0];
            LinearLayout item=new LinearLayout(this); item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            View sw=new View(this); sw.setBackground(Ui.solid(this,segColors[legN],3));
            item.addView(sw,new LinearLayout.LayoutParams(dp(9),dp(9)));
            TextView lt=text("  "+(p.name.isEmpty()?"Pair":p.name)+" "+fmtBytes(bytes),
                12,0xFFE7DFCE,false);
            lt.setSingleLine(true); item.addView(lt);
            LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(-2,-2);
            if(legN>0) ilp.leftMargin=dp(16);
            legend.addView(item,ilp); legN++;
        }
        if(legN==0){
            TextView lt=text(pairs.isEmpty()?"No folder pairs yet":"Sync once to see sizes",
                12,0xFFE7DFCE,false);
            legend.addView(lt);
        }
        HorizontalScrollView legScroll=new HorizontalScrollView(this);
        legScroll.setHorizontalScrollBarEnabled(false);
        legScroll.addView(legend,new ViewGroup.LayoutParams(-2,-2));
        hero.addView(legScroll);
        if(running){
            long ls=st.optLong("lastStart");
            if(ls!=heroSyncStart){ heroSyncStart=ls; heroPctShown=0; }
            int tf=Math.max(1,st.optInt("progTotalFiles"));
            int pctNow=st.optInt("progTotalFiles")<=0?0
                :Math.min(100,st.optInt("progDoneFiles")*100/tf);
            heroPctShown=Math.max(heroPctShown,pctNow);
            scheduleHomeRefresh();
            FrameLayout track=new FrameLayout(this);
            track.setBackground(Ui.solid(this,0x2EF8F6EE,999));
            LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-1,dp(6));
            tlp.topMargin=dp(14); track.setLayoutParams(tlp);
            View fill=new View(this); fill.setBackground(Ui.solid(this,Ui.TERRA,999));
            final float f=heroPctShown/100f;
            track.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->{
                int w=r-l; if(w<=0) return;
                int fw=Math.max(dp(6),Math.round(w*f));
                if(fill.getLayoutParams()==null||fill.getLayoutParams().width!=fw)
                    fill.setLayoutParams(new FrameLayout.LayoutParams(fw,dp(6)));
            });
            track.addView(fill,new FrameLayout.LayoutParams(0,dp(6)));
            hero.addView(track);
            long spd=st.optLong("progSpeedBps"); long eta=st.optLong("progEtaSec",-1);
            TextView prog=text(st.optInt("progDoneFiles")+" / "+st.optInt("progTotalFiles")
                +" files"+(spd>1024?"  •  "+fmtBytes(spd)+"/s":"")
                +(eta>0?"  •  ETA "+fmtDuration(eta):""),12,Ui.SAND,true);
            prog.setPadding(0,dp(8),0,0); hero.addView(prog);
        }
        LinearLayout heroActions=new LinearLayout(this);
        heroActions.setOrientation(LinearLayout.HORIZONTAL);
        heroActions.setPadding(0,dp(18),0,0);
        Button sync=terraButton(running?"Syncing "+heroPctShown+"%"
            :accounts.isEmpty()?"Add account":"Sync now");
        sync.setSingleLine(true); sync.setEnabled(!running);
        sync.setOnClickListener(v->{
            if(accounts.isEmpty()){ providerPicker(); return; }
            v.setEnabled(false); startSync();
        });
        heroActions.addView(sync,new LinearLayout.LayoutParams(0,-2,1f));
        Button manage=button("Manage",false);
        manage.setTextColor(Ui.CREAM);
        GradientDrawable mg=new GradientDrawable();
        mg.setColor(0x1FF8F6EE); mg.setCornerRadius(dp(999));
        mg.setStroke(Math.max(1,dp(1)/2),0x66D9C9B2);
        manage.setBackground(mg); manage.setSingleLine(true);
        manage.setOnClickListener(v->show("Folders"));
        LinearLayout.LayoutParams mlp=new LinearLayout.LayoutParams(-2,-2);
        mlp.leftMargin=dp(10); heroActions.addView(manage,mlp);
        hero.addView(heroActions);
        content.addView(hero);
        // Multi-account adaptive storage (same UI): per-account rows.
        if(accounts.size()>1){
            sectionRow("Accounts storage",accounts.size()+" accounts",null);
            LinearLayout accCard=card();
            int ai2=0;
            for(Models.Account a:accounts){
                final Models.Account acc=a;
                long[] q=quotaOf(st,a);
                LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
                r.setGravity(Gravity.CENTER_VERTICAL);
                if(ai2>0) r.setPadding(0,dp(12),0,0);
                r.addView(iconTile(Ui.IconView.CLOUD,Ui.accentTextAt(ai2),Ui.tintAt(ai2),42,22,14));
                LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
                wlp.leftMargin=dp(12); who.setLayoutParams(wlp);
                who.addView(text(a.provider,15,TEXT,true));
                who.addView(text(maskEmail(a.label())+" · "
                    +(q[0]>=0?fmtBytes(q[0])+(q[1]>0?" of "+fmtBytes(q[1]):" used"):"quota unknown"),
                    12,MUTED,false));
                if(q[0]>=0&&q[1]>0) who.addView(gallery.bar((float)q[0]/q[1],Ui.TERRA));
                r.addView(who);
                r.setOnClickListener(v->{ gallery.browseAccount=acc; gallery.browsePath="/";
                    gallery.mode="browse"; show("Gallery"); gallery.loadBrowse(); });
                accCard.addView(r); ai2++;
            }
            content.addView(accCard);
        }

        // ---- Categories (real counts from snapshots) ----
        sectionRow("Categories","4 kinds",null);
        String[][] cats={{"Photos","jpg jpeg png gif webp heic heif bmp"},
            {"Videos","mp4 mov mkv avi webm 3gp"},
            {"Documents","pdf doc docx xls xlsx ppt pptx txt md csv"},
            {"Audio","mp3 m4a wav ogg flac aac"}};
        int[] catIcons={Ui.IconView.PHOTO,Ui.IconView.VIDEO,Ui.IconView.DOC,Ui.IconView.AUDIO};
        int[] catTileBg={Ui.SAGE_TINT,Ui.TERRA_TINT,Ui.SAND_TINT,Ui.GREEN_TINT};
        int[] catIconBg={Ui.SAGE,Ui.TERRA,Ui.SAND_DARK,Ui.dark?Ui.SAGE:Ui.DEEP_GREEN};
        long[] catFiles=new long[4],catBytes=new long[4];
        for(Models.Pair p:pairs){
            JSONObject snap=store.snapshot(p.id);
            Iterator<String> keys=snap.keys();
            while(keys.hasNext()){
                String path=keys.next();
                String ext=path.contains(".")
                    ?path.substring(path.lastIndexOf('.')+1).toLowerCase(Locale.US):"";
                String sig=snap.optString(path,""); long bytes=0;
                int colon=sig.indexOf(':');
                if(colon>0) try{ bytes=Long.parseLong(sig.substring(0,colon)); }
                    catch(Exception ignored){}
                for(int ci=0;ci<4;ci++)
                    if((" "+cats[ci][1]+" ").contains(" "+ext+" ")){
                        catFiles[ci]++; catBytes[ci]+=bytes; break;
                    }
            }
        }
        for(int rI=0;rI<2;rI++){
            LinearLayout tileRow=new LinearLayout(this);
            tileRow.setOrientation(LinearLayout.HORIZONTAL);
            if(rI>0) tileRow.setPadding(0,dp(12),0,0);
            for(int cI=0;cI<2;cI++){
                final int ci=rI*2+cI;
                LinearLayout tile=new LinearLayout(this); tile.setOrientation(LinearLayout.VERTICAL);
                tile.setBackground(Ui.solid(this,catTileBg[ci],24));
                tile.setPadding(dp(16),dp(16),dp(16),dp(16));
                tile.addView(iconTile(catIcons[ci],0xFFFFFDF6,catIconBg[ci],42,21,14));
                TextView tb=textF(cats[ci][0],15.5f,TEXT,true);
                tb.setPadding(0,dp(12),0,0); tile.addView(tb);
                tile.addView(textF(String.format(Locale.US,"%,d",catFiles[ci])
                    +" files · "+fmtBytes(catBytes[ci]),12.5f,MUTED,true));
                tile.setContentDescription(cats[ci][0]+", "+catFiles[ci]+" files backed up");
                Ui.pressable(tile);
                tile.setOnClickListener(v->toast(cats[ci][0]+" — "
                    +String.format(Locale.US,"%,d",catFiles[ci])+" files backed up"));
                LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(0,-2,1f);
                if(cI>0) tlp.leftMargin=dp(12);
                tileRow.addView(tile,tlp);
            }
            content.addView(tileRow);
        }

        // ---- Folder pairs (grouped card) ----
        sectionRow("Folder pairs","See all",()->show("Folders"));
        LinearLayout pairCard=card();
        if(pairs.isEmpty()){
            pairCard.addView(text("No folder pairs yet.",15,MUTED,false));
            Button add=terraButton("+  Add folder pair");
            add.setOnClickListener(v->pairForm(null));
            LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(-1,-2);
            alp.setMargins(0,dp(14),0,0); add.setLayoutParams(alp); pairCard.addView(add);
        }
        for(int i=0;i<pairs.size();i++){
            long bytes=(Long)sizes.get(i)[1];
            pairCard.addView(pairRow(pairs.get(i),i,
                maxPair>0?(float)bytes/maxPair:(pairs.get(i).enabled?0.08f:0f)));
        }
        content.addView(pairCard);

        // ---- This week (real uploads per day from history) ----
        String[] hist=store.history().isEmpty()?new String[0]:store.history().split("\n");
        int[] weekCount=new int[7]; String[] weekLbl=new String[7];
        SimpleDateFormat dayFmt=new SimpleDateFormat("dd MMM",Locale.US);
        SimpleDateFormat dowFmt=new SimpleDateFormat("EEE",Locale.US);
        for(int dI=0;dI<7;dI++){
            Calendar cal=Calendar.getInstance(); cal.add(Calendar.DAY_OF_YEAR,-(6-dI));
            weekLbl[dI]=dowFmt.format(cal.getTime());
            String key=dayFmt.format(cal.getTime());
            for(String line:hist)
                if(line.startsWith(key)&&line.contains("  Uploaded ")) weekCount[dI]++;
        }
        int weekTotal=0,weekMax=0;
        for(int c:weekCount){ weekTotal+=c; if(c>weekMax) weekMax=c; }
        sectionRow("This week",weekTotal+" uploads",null);
        LinearLayout weekCard=card();
        LinearLayout week=new LinearLayout(this); week.setOrientation(LinearLayout.HORIZONTAL);
        week.setGravity(Gravity.BOTTOM); week.setPadding(dp(4),dp(6),dp(4),0);
        int[] weekColors={Ui.SAGE,Ui.SAND,Ui.TERRA,Ui.dark?Ui.SAND:Ui.DEEP_GREEN,
            Ui.SAGE,Ui.TERRA,Ui.SAND};
        for(int dI=0;dI<7;dI++){
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
            float f=weekMax>0?(float)weekCount[dI]/weekMax:0f;
            View bar=new View(this);
            GradientDrawable bgd=new GradientDrawable(); bgd.setColor(weekColors[dI]);
            bgd.setCornerRadii(new float[]{dp(10),dp(10),dp(10),dp(10),
                dp(5),dp(5),dp(5),dp(5)});
            bar.setBackground(bgd);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(dp(30),
                Math.max(dp(8),Math.round(dp(84)*f)));
            blp.gravity=Gravity.CENTER_HORIZONTAL; col.addView(bar,blp);
            TextView dl=textF(weekLbl[dI],11.5f,MUTED,true);
            dl.setGravity(Gravity.CENTER); dl.setPadding(0,dp(8),0,0); col.addView(dl);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,-2,1f);
            if(dI>0) clp.leftMargin=dp(10);
            week.addView(col,clp);
        }
        weekCard.addView(week);
        content.addView(weekCard);

        // ---- Backup health ----
        sectionRow("Backup health",null,null);
        int errCount=0;
        for(String line:hist) if(line.contains("  ERROR ")) errCount++;
        int score=pairs.isEmpty()?0
            :Math.max(0,(int)Math.round(100f*enabled/pairs.size())-(errCount>0?8:0));
        LinearLayout health=card(); health.setOrientation(LinearLayout.HORIZONTAL);
        health.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout scoreBox=new LinearLayout(this); scoreBox.setOrientation(LinearLayout.VERTICAL);
        scoreBox.addView(text(String.valueOf(score),34,TEXT,true));
        TextView grade=text(score>=90?"EXCELLENT":score>=60?"GOOD":"NEEDS ATTENTION",
            12,score>=60?Ui.SAGE_TEXT:Ui.TERRA_TEXT,true);
        scoreBox.addView(grade);
        health.addView(scoreBox);
        String healthText=pairs.isEmpty()
            ?"Add a folder pair to start backing up."
            :enabled==pairs.size()&&errCount==0
            ?"Every pair is on and syncing. Nothing needs you right now."
            :enabled<pairs.size()
            ?(pairs.size()-enabled)+" pair(s) paused — turn them back on to reach 100."
            :"Some files need attention — open Activity to see what happened.";
        TextView hp=text(healthText,13,MUTED,false);
        LinearLayout.LayoutParams hplp=new LinearLayout.LayoutParams(0,-2,1f);
        hplp.leftMargin=dp(14); health.addView(hp,hplp);
        content.addView(health);

        // ---- Smart suggestion ----
        Models.Pair paused=null;
        for(Models.Pair p:pairs) if(!p.enabled){ paused=p; break; }
        if(paused!=null||pairs.isEmpty()||accounts.isEmpty()){
            sectionRow("Smart suggestion",null,null);
            LinearLayout sug=card(); sug.setOrientation(LinearLayout.HORIZONTAL);
            sug.setGravity(Gravity.CENTER_VERTICAL);
            sug.addView(iconTile(Ui.IconView.STAR,Ui.TERRA_TEXT,Ui.TERRA_TINT,48,23,16));
            LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
            wlp.leftMargin=dp(14); wlp.rightMargin=dp(10); who.setLayoutParams(wlp);
            final Models.Pair fp=paused;
            who.addView(textF(accounts.isEmpty()?"Connect your cloud"
                :fp!=null?"Turn "+(fp.name.isEmpty()?"this pair":fp.name)+" back on?"
                :"Add your first folder pair",15.5f,TEXT,true));
            who.addView(text(accounts.isEmpty()
                ?"Drive and other providers are ready in More."
                :fp!=null?"Paused pairs don't back up new files."
                :"Pair a device folder with a cloud folder.",13,MUTED,false));
            sug.addView(who);
            Button add=button(accounts.isEmpty()?"Connect":fp!=null?"Turn on":"Add",false);
            add.setOnClickListener(v->{
                if(accounts.isEmpty()){ providerPicker(); return; }
                if(fp!=null){
                    List<Models.Pair> l=store.pairs();
                    for(Models.Pair x:l) if(x.id.equals(fp.id)) x.enabled=true;
                    store.savePairs(l); toast("Pair on — will sync"); buildPage(0);
                } else pairForm(null);
            });
            sug.addView(add);
            content.addView(sug);
        }
    }
    void startSync(){
        long now=System.currentTimeMillis();
        if(SyncService.isRunning()||now-lastSyncTapMs<2500) return; // one tap = one run
        lastSyncTapMs=now;
        if(!Scheduler.startSync(this)) return; // already running/debounced: no toast, no queue
        heroPctShown=0; heroSyncStart=0;
        toast("Sync started");
        root.postDelayed(()->{ if(tab.equals("Home")&&!subScreen) buildPage(0,true);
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
        addRow(c,"Status",SyncService.isRunning()?"Syncing\u2026":st.optString("state","Ready"),Ui.TERRA_TEXT);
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
            bar.setProgressTintList(ColorStateList.valueOf(Ui.TERRA));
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
        String h=store.history();
        String[] lines=h.isEmpty()?new String[0]:h.split("\n");
        JSONObject st=store.status(); Models.Settings set=store.settings();
        boolean running=SyncService.isRunning();
        appHead("Recent changes live here","Activity",running?"Syncing":"Up to date");
        // Preview status card (sage tint). Tap = full sync status details.
        LinearLayout status=new LinearLayout(this); status.setOrientation(LinearLayout.HORIZONTAL);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setBackground(Ui.solid(this,Ui.SAGE_TINT,26));
        status.setPadding(dp(18),dp(18),dp(18),dp(18));
        status.addView(iconTile(Ui.IconView.CLOUD_CHECK,0xFFFFFDF6,Ui.SAGE,48,23,16));
        LinearLayout swho=new LinearLayout(this); swho.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams swlp=new LinearLayout.LayoutParams(0,-2,1f);
        swlp.leftMargin=dp(14); swho.setLayoutParams(swlp);
        swho.addView(text(running?"Syncing now":"All caught up",16,TEXT,true));
        long lastEnd=st.optLong("lastEnd");
        String rel=lastEnd<=0?"never synced yet"
            :System.currentTimeMillis()-lastEnd<60000?"just now"
            :System.currentTimeMillis()-lastEnd<3600000
            ?((System.currentTimeMillis()-lastEnd)/60000)+" min ago"
            :fmtTime(lastEnd);
        swho.addView(text("Last sync "+rel+" · next check "+nextSyncLabel(st,set),
            13,MUTED,false));
        status.addView(swho);
        status.setContentDescription("Sync status. Tap for details.");
        Ui.pressable(status);
        status.setOnClickListener(v->{
            LinearLayout body=syncStatusCard();
            body.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
            ScrollView sv=new ScrollView(this); sv.addView(body);
            sv.setLayoutParams(new LinearLayout.LayoutParams(-1,
                (int)(getResources().getDisplayMetrics().heightPixels*0.6)));
            themedDialog("Sync status",sv,new String[]{"OK"},
                new boolean[]{true},new Runnable[]{null}).show();
        });
        content.addView(status);
        // Preview filter chips + terracotta filter button (type + date sheet).
        LinearLayout chips=new LinearLayout(this); chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setPadding(0,dp(18),0,dp(6));
        String[] chipLabels={"All","Uploads","Downloads","Needs attention"};
        int[] chipFilters={0,1,2,4};
        for(int i=0;i<chipLabels.length;i++){
            final int f=chipFilters[i];
            boolean sel=activityFilter==f;
            TextView chip=textF(chipLabels[i],13.5f,
                sel?(Ui.dark?Ui.DEEP_GREEN:Ui.CREAM):MUTED,true);
            chip.setGravity(Gravity.CENTER); chip.setSingleLine(true);
            chip.setPadding(dp(14),dp(9),dp(14),dp(9));
            chip.setBackground(sel?Ui.solid(this,Ui.dark?Ui.SAND:Ui.DEEP_GREEN,999)
                :Ui.glass(this,999));
            chip.setContentDescription("Filter: "+chipLabels[i]);
            Ui.pressable(chip);
            chip.setOnClickListener(v->{ activityFilter=f;
                expandedDays.clear(); collapsedDays.clear(); buildPage(2); });
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-2,-2);
            if(i>0) clp.leftMargin=dp(8);
            chips.addView(chip,clp);
        }
        chips.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
        FrameLayout filterBtn=iconTile(Ui.IconView.FILTER,
            activityFilter==0&&activityDate==null?Ui.TERRA_TEXT:0xFFFFF7EF,
            activityFilter==0&&activityDate==null?Ui.TERRA_TINT:Ui.TERRA,42,20,999);
        filterBtn.setContentDescription("Filter activity by type and date");
        Ui.pressable(filterBtn);
        filterBtn.setOnClickListener(v->filterSheet(lines));
        chips.addView(filterBtn);
        HorizontalScrollView chipScroll=new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips,new ViewGroup.LayoutParams(-2,-2));
        content.addView(chipScroll,new LinearLayout.LayoutParams(-1,-2));

        // Scrolling list: date-wise accordion groups (v1.1.2). Latest date
        // expanded, older dates collapsed until tapped.
        ScrollView listScroll=new ScrollView(this);
        listScroll.setFillViewport(true);
        LinearLayout rows=new LinearLayout(this); rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0,0,0,dp(8));
        listScroll.addView(rows,new ViewGroup.LayoutParams(-1,-2));
        content.addView(listScroll,new LinearLayout.LayoutParams(-1,0,1f));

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
            TextView empty=text(lines.length==0?"No sync activity yet."
                :"Nothing here right now.",14,MUTED,false);
            empty.setGravity(Gravity.CENTER); empty.setPadding(dp(10),dp(28),dp(10),dp(28));
            rows.addView(empty);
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
            head.setPadding(dp(2),dp(20),dp(2),dp(10));
            head.setContentDescription(day+", "+entries.size()+" entries, "
                +(open?"expanded":"collapsed"));
            TextView dh=text(day.toUpperCase(Locale.US),12,MUTED,true);
            dh.setLetterSpacing(0.12f);
            head.addView(dh,new LinearLayout.LayoutParams(0,-2,1f));
            TextView cnt=text(entries.size()+"",12,MUTED,false);
            head.addView(cnt);
            TextView chev=text(open?"▾":"▸",15,Ui.TERRA_TEXT,true);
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
        body.addView(text("TYPE",12,Ui.TERRA_TEXT,true));
        String[] typeLabels={"All","↑ Uploaded","↓ Downloaded","✓ Skipped","⚠ Errors"};
        for(int i=0;i<typeLabels.length;i++){
            final int idx=i;
            TextView opt=filterOption(typeLabels[i],selType[0]==idx);
            opt.setOnClickListener(v->{ selType[0]=idx;
                for(Runnable r:refreshers) r.run(); });
            refreshers.add(()->styleFilterOption(opt,selType[0]==idx));
            body.addView(opt);
        }
        TextView dateHead=text("DATE",12,Ui.TERRA_TEXT,true);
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
        TextView moreHead=text("MORE",12,Ui.TERRA_TEXT,true);
        moreHead.setPadding(0,dp(18),0,0); body.addView(moreHead);
        Models.Settings curSet=store.settings();
        TextView hideOpt=filterOption(curSet.hideExclusions
            ?"Show exclusions":"Hide exclusions",curSet.hideExclusions);
        hideOpt.setOnClickListener(v->{
            Models.Settings ns=store.settings(); ns.hideExclusions=!ns.hideExclusions;
            store.saveSettings(ns); buildPage(2);
        });
        body.addView(hideOpt);
        TextView clearOpt=filterOption("Clear history",false);
        clearOpt.setTextColor(Ui.TERRA_TEXT);
        clearOpt.setOnClickListener(v->holdConfirmDialog("Clear history?",
            "All sync history entries will be removed.","Hold to clear",
            ()->{ store.clearHistory(); expandedDays.clear(); show("Activity"); }));
        body.addView(clearOpt);
        themedDialog("Filter activity",sv,
            new String[]{"Reset","Show results"},new boolean[]{false,true},
            new Runnable[]{
                ()->{ activityFilter=0; activityDate=null;
                    expandedDays.clear(); collapsedDays.clear(); buildPage(2); },
                ()->{ activityFilter=selType[0]; activityDate=selDate[0];
                    expandedDays.clear(); collapsedDays.clear(); buildPage(2); }
            }).show();
    }
    TextView filterOption(String label,boolean selected){
        TextView t=text((selected?"●  ":"○  ")+label,15,
            selected?Ui.TERRA_TEXT:TEXT,selected);
        t.setPadding(dp(14),dp(13),dp(14),dp(13));
        t.setBackground(selected?Ui.solid(this,Ui.TERRA_TINT,18):Ui.glass(this,18));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(Ui.S1),0,dp(Ui.S1)); t.setLayoutParams(lp);
        Ui.pressable(t);
        return t;
    }
    void styleFilterOption(TextView t,boolean selected){
        String s=t.getText().toString();
        if(s.length()>3) s=s.substring(3);
        t.setText((selected?"●  ":"○  ")+s);
        t.setTextColor(selected?Ui.TERRA_TEXT:TEXT);
        t.setBackground(selected?Ui.solid(this,Ui.TERRA_TINT,18):Ui.glass(this,18));
        t.setTypeface(selected?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
    }
    TextView statChip(String label,int color){
        TextView t=text(label,12,color,true); t.setGravity(Gravity.CENTER);
        t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setBackground(Ui.solid(this,Ui.TERRA_TINT,999)); t.setPadding(dp(10),dp(7),dp(10),dp(7));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(Ui.S1),0,dp(Ui.S1),0); t.setLayoutParams(lp);
        return t;
    }
    View historyRow(String time,String msg){
        int icon=Ui.IconView.INFO; String title=msg,sub="";
        int tileBg=Ui.SAND_TINT,iconColor=Ui.dark?Ui.SAND:0xFF8A6F47;
        String pill="Done"; int pillBg=Ui.SAGE_TINT,pillFg=Ui.SAGE_TEXT;
        Object[][] kinds={
            {"Uploaded ",Ui.IconView.UP,Ui.SAGE_TINT,Ui.SAGE_TEXT,"Done",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"Downloaded ",Ui.IconView.DOWN,Ui.SAND_TINT,0xFF8A6F47,"Done",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"Skipped (already in cloud): ",Ui.IconView.CHECK,Ui.SAND_TINT,0xFF8A6F47,"Skipped",Ui.SAND_TINT,MUTED},
            {"Skipped (pair is OFF): ",Ui.IconView.PAUSE,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Paused",Ui.SAND_TINT,MUTED},
            {"Pair turned ON: ",Ui.IconView.CHECK,Ui.SAGE_TINT,Ui.SAGE_TEXT,"On",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"ERROR ",Ui.IconView.WARN,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Needs attention",Ui.TERRA_TINT,Ui.TERRA_TEXT},
            {"Deleted in device: ",Ui.IconView.TRASH,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Deleted",Ui.TERRA_TINT,Ui.TERRA_TEXT},
            {"Deleted in cloud: ",Ui.IconView.TRASH,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Deleted",Ui.TERRA_TINT,Ui.TERRA_TEXT},
            {"Excluded by name/hidden rule: ",Ui.IconView.BLOCK,Ui.SAND_TINT,0xFF8A6F47,"Excluded",Ui.SAND_TINT,MUTED},
            {"Sync started: ",Ui.IconView.SYNC,Ui.SAGE_TINT,Ui.SAGE_TEXT,"Syncing",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"Sync finished: ",Ui.IconView.CHECK,Ui.SAGE_TINT,Ui.SAGE_TEXT,"Done",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"Pair done: ",Ui.IconView.CHECK,Ui.SAGE_TINT,Ui.SAGE_TEXT,"Done",Ui.SAGE_TINT,Ui.SAGE_TEXT},
            {"Sync stopped: ",Ui.IconView.PAUSE,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Stopped",Ui.TERRA_TINT,Ui.TERRA_TEXT},
            {"Scan: ",Ui.IconView.SCAN,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Scan",Ui.TERRA_TINT,Ui.TERRA_TEXT},
            {"Retry ",Ui.IconView.SYNC,Ui.TERRA_TINT,Ui.TERRA_TEXT,"Retry",Ui.TERRA_TINT,Ui.TERRA_TEXT}};
        for(Object[] k:kinds){
            if(msg.startsWith((String)k[0])){
                icon=(Integer)k[1]; tileBg=(Integer)k[2]; iconColor=(Integer)k[3];
                pill=(String)k[4]; pillBg=(Integer)k[5]; pillFg=(Integer)k[6];
                title=msg.substring(((String)k[0]).length()).trim();
                break;
            }
        }
        if(Ui.dark&&iconColor==0xFF8A6F47) iconColor=Ui.SAND;
        if(title.startsWith("/")&&title.contains("/")){
            int slash=title.lastIndexOf('/');
            sub=title.substring(0,slash==0?1:slash);
            title=title.substring(slash+1);
            if(title.isEmpty()) title=sub;
        }
        String clock=time.length()>7?time.substring(7):time;
        if(!clock.isEmpty()) sub=sub.isEmpty()?clock:sub+" · "+clock;
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(Ui.glass(this,20));
        c.setPadding(dp(15),dp(13),dp(15),dp(13));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.bottomMargin=dp(10); c.setLayoutParams(lp);
        c.addView(iconTile(icon,iconColor,tileBg,42,20,14));
        LinearLayout mid=new LinearLayout(this); mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams midlp=new LinearLayout.LayoutParams(0,-2,1f);
        midlp.leftMargin=dp(13); midlp.rightMargin=dp(8);
        TextView tt=textF(title,14.5f,TEXT,true);
        tt.setSingleLine(true); tt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(tt);
        if(!sub.isEmpty()){
            TextView st2=textF(sub,12.5f,MUTED,true);
            st2.setSingleLine(true); st2.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(st2);
        }
        c.addView(mid,midlp);
        c.addView(pillView(pill,pillBg,pillFg));
        if(msg.startsWith("ERROR ")){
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
        TextView nextView=text("What to do: "+next,15,Ui.TERRA_TEXT,true);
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
                new Runnable[]{null,()->{ lastSyncTapMs=0; startSync(); show("Home"); }}).show();
        } else {
            themedDialog(title,body,new String[]{"OK"},new boolean[]{true},
                new Runnable[]{null}).show();
        }
    }

    /** Folders, 1:1 preview: dashed add pill at top, "Your pairs" + terracotta
        hint, ONE grouped card of pair rows. Edit/Scan/Delete live behind a
        tap on the pair (pairSheet) — never visible on the list. */
    void foldersScreen(){
        List<Models.Pair> pairs=store.pairs();
        long enabled=pairs.stream().filter(p->p.enabled).count();
        appHead(pairs.size()+(pairs.size()==1?" pair":" pairs")+" · "+enabled+" active",
            "Folders",null);
        LinearLayout add=new LinearLayout(this); add.setOrientation(LinearLayout.HORIZONTAL);
        add.setGravity(Gravity.CENTER);
        add.setBackground(Ui.dashed(this,Ui.SAGE,24));
        add.setPadding(dp(18),dp(18),dp(18),dp(18));
        add.addView(new Ui.IconView(this,Ui.IconView.PLUS,Ui.SAGE_TEXT),
            new LinearLayout.LayoutParams(dp(19),dp(19)));
        TextView addLbl=text("  Add a folder pair",15,Ui.SAGE_TEXT,true);
        add.addView(addLbl);
        add.setContentDescription("Add a folder pair");
        Ui.pressable(add);
        add.setOnClickListener(v->pairForm(null));
        content.addView(add);
        sectionRow("Your pairs","Tap a pair to change its cloud folder",null);
        LinearLayout card=card();
        if(pairs.isEmpty()){
            card.addView(text("No folder pairs yet.",15,MUTED,false));
            card.addView(text("Pair a folder on this device with a folder in cloud storage.",
                13,MUTED,false));
        }
        long maxPair=0;
        for(Models.Pair p:pairs) maxPair=Math.max(maxPair,pairSnapshotSize(p.id)[0]);
        for(int i=0;i<pairs.size();i++){
            long bytes=pairSnapshotSize(pairs.get(i).id)[0];
            card.addView(pairRow(pairs.get(i),i,
                maxPair>0?(float)bytes/maxPair:(pairs.get(i).enabled?0.08f:0f)));
        }
        content.addView(card);
        // Backup pools are set up and managed here; Gallery only
        // previews and restores them.
        gallery.content=content;
        gallery.poolsSection(true);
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
        c.addView(text("Account",13,Ui.TERRA_TEXT,true));
        Spinner account=spinner(labels,labels[sel]); c.addView(account);

        c.addView(text("Remote folder in cloud storage",13,Ui.TERRA_TEXT,true));
        remotePathField=input("/Remote folder",draftPair.remotePath,false); c.addView(remotePathField);
        Button browse=terraButton("Choose remote folder");
        browse.setOnClickListener(v->{
            Models.Account a=accounts.get(account.getSelectedItemPosition());
            remoteBrowser(a,remotePathField.getText().toString());
        });
        c.addView(browse);

        c.addView(text("Local folder in device",13,Ui.TERRA_TEXT,true));
        localFolderView=text(draftPair.localName.isEmpty()?"Not selected":draftPair.localName,15,TEXT,false);
        localFolderView.setBackground(Ui.glass(this,18));
        localFolderView.setPadding(dp(16),dp(13),dp(16),dp(13));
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

        c.addView(text("Sync method",13,Ui.TERRA_TEXT,true));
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
        slp.setMargins(0,dp(12),0,dp(2)); scanBtn.setLayoutParams(slp);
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
        LinearLayout r=new LinearLayout(this); r.setPadding(0,dp(12),0,dp(18));
        Button cancel=button("Cancel",false); cancel.setOnClickListener(v->show("Folders"));
        Button save=terraButton("Save pair");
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
        bar.setIndeterminateTintList(ColorStateList.valueOf(Ui.TERRA));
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
    // ---- Sync overview: 1:1 with approved scan-preview.html ----
    // Sheet: back + Sync overview + Folder pair · name + Ready/Review pill,
    // YOUR NEXT SYNC hero with cloud-upload ring, Sync activity segmented
    // bars (New/Matched/Deletions from the real scan), What's happening
    // expandable cards, accurate safety card, pinned actions. The middle
    // scrolls; actions stay fully visible above the system insets.
    private int scCard, scCard2, scText, scMuted, scFaint, scTerraText;
    static String fmtCount(int n){ return String.format(Locale.US,"%,d",n); }
    static String fileWord(int n){ return n==1?"file":"files"; }

    LinearLayout scanPanelBody(){
        LinearLayout b=new LinearLayout(this); b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(16),dp(2),dp(16),dp(16));
        return b;
    }
    void scanFileRows(LinearLayout body,List<String> list,List<Long> sizes,
            int total,String moreNoun,String emptyNote){
        if(list.isEmpty()){
            TextView e=textF(emptyNote,14,scMuted,false);
            e.setPadding(0,dp(4),0,dp(2)); body.addView(e);
            return;
        }
        int n=Math.min(list.size(),5);
        for(int i=0;i<n;i++){
            LinearLayout r=new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0,dp(5),0,dp(5));
            TextView path=textF(list.get(i),11.5f,scMuted,false);
            path.setTypeface(Typeface.MONOSPACE);
            path.setSingleLine(true);
            path.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(path,new LinearLayout.LayoutParams(0,-2,1f));
            if(sizes!=null&&i<sizes.size()){
                TextView sz=textF(fmtBytes(sizes.get(i)),13.5f,scFaint,false);
                LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);
                slp.leftMargin=dp(10); r.addView(sz,slp);
            }
            body.addView(r);
        }
        if(total>n){
            TextView more=textF("+"+fmtCount(total-n)+" more "+moreNoun,
                13.5f,scTerraText,true);
            more.setPadding(0,dp(7),0,0); body.addView(more);
        }
    }
    /** Expandable What's-happening card: tile + title/sub + chevron head,
        sample panel toggled below. Panel starts collapsed (preview). */
    LinearLayout scanExpandCard(int icon,int tileBg,int iconColor,
            String title,String sub,View panel){
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.solid(this,scCard,22));
        LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);
        clp.bottomMargin=dp(12); card.setLayoutParams(clp);
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16),dp(11),dp(16),dp(11));
        head.setMinimumHeight(dp(76));
        head.addView(iconTile(icon,iconColor,tileBg,54,26,15));
        LinearLayout texts=new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(0,-2,1f);
        tlp.leftMargin=dp(14); texts.setLayoutParams(tlp);
        TextView t=textF(title,19,scText,true); t.setLineSpacing(0,1.2f);
        texts.addView(t);
        TextView s=textF(sub,14.5f,scMuted,false); s.setLineSpacing(0,1.35f);
        s.setPadding(0,dp(3),0,0); texts.addView(s);
        head.addView(texts);
        FrameLayout chevBox=new FrameLayout(this);
        Ui.IconView chev=new Ui.IconView(this,Ui.IconView.CHEV,scMuted);
        chev.setRotation(90f); // right chevron rotated to point down
        FrameLayout.LayoutParams chlp=new FrameLayout.LayoutParams(dp(20),dp(20));
        chlp.gravity=Gravity.CENTER; chevBox.addView(chev,chlp);
        head.addView(chevBox,new LinearLayout.LayoutParams(dp(36),dp(36)));
        card.addView(head);
        panel.setVisibility(View.GONE);
        card.addView(panel);
        head.setContentDescription(title+". "+sub);
        Ui.pressable(head);
        head.setOnClickListener(v->{
            boolean open=panel.getVisibility()!=View.VISIBLE;
            panel.setVisibility(open?View.VISIBLE:View.GONE);
            chev.animate().rotation(open?270f:90f).setDuration(200).start();
        });
        return card;
    }

    void showScanPreview(Models.Pair p,SyncEngine.Plan plan){
        final boolean dark=Ui.dark;
        final int newFiles=plan.upload+plan.download;
        final int deletions=plan.deleteLocal+plan.deleteRemote;
        final int matched=plan.skipped;
        final boolean nothing=newFiles==0&&deletions==0;
        final String pairName=!p.name.isEmpty()?p.name
            :(!p.localName.isEmpty()?p.localName:"Folder pair");
        // Preview tokens (scan-preview.html light/dark), Earthy Minimal.
        final int sheet=dark?0xFF1C241E:0xFFF8F6EE;
        scCard=dark?0xFF263028:0xFFFFFFFF;
        scCard2=dark?0xFF2A332A:0xFFF1EBDC;
        scText=dark?0xFFF4F1E7:0xFF2E3A2F;
        scMuted=dark?0xFFB9BBA9:0xFF5C6B5E;
        scFaint=dark?0xFF8E9282:0xFF8A927F;
        scTerraText=dark?0xFFE8A184:0xFFB85A38;
        final int line=dark?0x29D9C9B2:0x1F2E3A2F;
        final int backBg=dark?0xFF2A332A:0xFFEFE9DA;
        final int pillBg=deletions>0?(dark?0x47C96F4F:0x33C96F4F)
            :(dark?0x596B7F5B:0x336B7F5B);
        final int pillFg=deletions>0?(dark?0xFFF0B294:0xFFA34E2E)
            :(dark?0xFFA9C48E:0xFF48603C);
        final int terraTile=dark?0x38C96F4F:0x29C96F4F;
        final int sageTile=dark?0x476B7F5B:0x296B7F5B;
        final int sandTile=dark?0x29D9C9B2:0x73D9C9B2;
        final int sageFg=dark?0xFFA9C48E:0xFF48603C;
        final int sandFg=dark?0xFFD9C9B2:0xFF8A6F4D;
        final int safeBg=dark?0xFF263326:0xFFE4EBDB;
        final int warnBg=dark?0x29C96F4F:0x24C96F4F;
        final int ctaBg=dark?0xFFF5F1E6:0xFFEFE3CC;
        final int ctaFg=dark?0xFF1C241D:0xFF2E3A2F;
        final int outline=dark?0x73D9C9B2:0x662E3A2F;
        final int bar1=dark?0xFFD9C9B2:0xFFC96F4F;
        final int bar2=dark?0xFF7E8F6E:0xFF6B7F5B;
        final int bar3=dark?0xFF4A554A:0xFFD9C9B2;
        final int chipBg=dark?0xFF33302A:0xFFF1EBDC;
        final int ringTrack=dark?0xFF5C6B52:0xFFB9C4A8;
        final boolean small=getResources().getDisplayMetrics().widthPixels
            /getResources().getDisplayMetrics().density<400;

        Dialog d=new Dialog(this);
        FrameLayout rootF=new FrameLayout(this);
        rootF.setPadding(dp(12),dp(12),dp(12),dp(12));
        // System insets pad the sheet frame so nothing bleeds under the
        // status/gesture bars and the pinned actions stay fully visible.
        rootF.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(dp(12),insets.getSystemWindowInsetTop()+dp(12),
                dp(12),insets.getSystemWindowInsetBottom()+dp(12));
            return insets;
        });
        rootF.setOnClickListener(v->d.dismiss());
        LinearLayout box=new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.solid(this,sheet,30));
        box.setElevation(dp(12));
        box.setPadding(dp(20),dp(20),dp(20),dp(14));
        box.setClickable(true); // taps inside never dismiss

        // Header: back, Sync overview, Folder pair · name, status pill.
        LinearLayout head=new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back=new FrameLayout(this);
        back.setBackground(Ui.solid(this,backBg,999));
        Ui.IconView backIcon=new Ui.IconView(this,Ui.IconView.BACK,scText);
        FrameLayout.LayoutParams bilp=new FrameLayout.LayoutParams(dp(20),dp(20));
        bilp.gravity=Gravity.CENTER; back.addView(backIcon,bilp);
        back.setContentDescription("Back");
        Ui.pressable(back);
        back.setOnClickListener(v->d.dismiss());
        head.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout headText=new LinearLayout(this);
        headText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htlp=new LinearLayout.LayoutParams(0,-2,1f);
        htlp.leftMargin=dp(14); headText.setLayoutParams(htlp);
        TextView title=textF("Sync overview",23,scText,true);
        title.setLetterSpacing(-0.01f); title.setLineSpacing(0,1.15f);
        headText.addView(title);
        TextView sub=textF("Folder pair · "+pairName,15,scMuted,false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sub.setPadding(0,dp(2),0,0);
        headText.addView(sub);
        head.addView(headText);
        TextView pill=textF(deletions>0?"Review":(nothing?"Up to date":"Ready"),
            13.5f,pillFg,true);
        pill.setGravity(Gravity.CENTER); pill.setSingleLine(true);
        pill.setBackground(Ui.solid(this,pillBg,999));
        pill.setPadding(dp(14),dp(6),dp(14),dp(6));
        LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(-2,-2);
        plp.leftMargin=dp(10); head.addView(pill,plp);
        box.addView(head);
        View rule=new View(this); rule.setBackgroundColor(line);
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(-1,
            Math.max(1,dp(1)/2));
        rlp.topMargin=dp(18); rlp.bottomMargin=dp(22);
        box.addView(rule,rlp);

        // Scrollable middle (fixed-height sheet parent: weight is safe).
        ScrollView scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0,0,0,dp(4));
        scroll.addView(body,new ViewGroup.LayoutParams(-1,-2));
        box.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));

        TextView kicker=textF("YOUR NEXT SYNC",13,scMuted,true);
        kicker.setLetterSpacing(0.09f);
        body.addView(kicker);
        LinearLayout hero=new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams heroLp=new LinearLayout.LayoutParams(-1,-2);
        heroLp.topMargin=dp(10); hero.setLayoutParams(heroLp);
        LinearLayout heroText=new LinearLayout(this);
        heroText.setOrientation(LinearLayout.VERTICAL);
        heroText.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        TextView heroFiles=textF(fmtCount(newFiles)+" "+fileWord(newFiles),
            small?38:44,scText,true);
        heroFiles.setLetterSpacing(-0.02f); heroFiles.setLineSpacing(0,1.05f);
        heroText.addView(heroFiles);
        TextView heroSize=textF(fmtBytes(plan.totalBytes()),
            small?29:34,scTerraText,true);
        heroSize.setLetterSpacing(-0.01f); heroSize.setLineSpacing(0,1.15f);
        heroText.addView(heroSize);
        String heroSubText;
        if(newFiles==0)
            heroSubText=deletions>0?"Deletions waiting for review"
                :(p.method.startsWith("Download")?"Nothing new to download"
                    :"Nothing new to upload");
        else if(plan.download==0) heroSubText="New content ready to upload";
        else if(plan.upload==0) heroSubText="New content ready to download";
        else heroSubText=fmtCount(plan.upload)+" to upload · "
            +fmtCount(plan.download)+" to download";
        TextView heroSub=textF(heroSubText,15.5f,scMuted,false);
        heroSub.setPadding(0,dp(6),0,0);
        heroText.addView(heroSub);
        hero.addView(heroText);
        int ringDp=small?100:118;
        FrameLayout ringBox=new FrameLayout(this);
        Ui.RingView ring=new Ui.RingView(this);
        ring.setRingStyle(ringTrack,9f);
        ring.setFraction(newFiles>0?0.74f:0f);
        ringBox.addView(ring,new FrameLayout.LayoutParams(-1,-1));
        Ui.IconView ringIcon=new Ui.IconView(this,Ui.IconView.CLOUD_UP,
            dark?sandFg:Ui.TERRA);
        FrameLayout.LayoutParams rilp=new FrameLayout.LayoutParams(dp(40),dp(40));
        rilp.gravity=Gravity.CENTER; ringBox.addView(ringIcon,rilp);
        LinearLayout.LayoutParams ringLp=new LinearLayout.LayoutParams(
            dp(ringDp),dp(ringDp));
        ringLp.leftMargin=dp(12); hero.addView(ringBox,ringLp);
        body.addView(hero);

        // Sync activity: segmented bars + New / Matched / Deletions.
        LinearLayout activity=new LinearLayout(this);
        activity.setOrientation(LinearLayout.VERTICAL);
        activity.setBackground(Ui.solid(this,scCard2,22));
        activity.setPadding(dp(18),dp(18),dp(18),dp(18));
        LinearLayout.LayoutParams actLp=new LinearLayout.LayoutParams(-1,-2);
        actLp.topMargin=dp(22); activity.setLayoutParams(actLp);
        LinearLayout actTop=new LinearLayout(this);
        actTop.setOrientation(LinearLayout.HORIZONTAL);
        actTop.setGravity(Gravity.CENTER_VERTICAL);
        actTop.addView(textF("Sync activity",20,scText,true),
            new LinearLayout.LayoutParams(0,-2,1f));
        actTop.addView(textF("Scan completed",14.5f,scMuted,false));
        activity.addView(actTop);
        LinearLayout bars=new LinearLayout(this);
        bars.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams barsLp=new LinearLayout.LayoutParams(-1,-2);
        barsLp.topMargin=dp(16); barsLp.bottomMargin=dp(12);
        bars.setLayoutParams(barsLp);
        int[] barColors={newFiles==0?bar3:bar1,bar2,
            deletions>0?Ui.TERRA:bar3};
        for(int i=0;i<3;i++){
            View bar=new View(this);
            bar.setBackground(Ui.solid(this,barColors[i],99));
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,dp(7),1f);
            if(i>0) blp.leftMargin=dp(8);
            bars.addView(bar,blp);
        }
        activity.addView(bars);
        LinearLayout stats=new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        String[] statVals={fmtCount(newFiles),fmtCount(matched),
            fmtCount(deletions)};
        String[] statLabels={"New","Matched","Deletions"};
        for(int i=0;i<3;i++){
            LinearLayout stat=new LinearLayout(this);
            stat.setOrientation(LinearLayout.VERTICAL);
            TextView v=textF(statVals[i],small?25:30,
                i==2&&deletions>0?scTerraText:scText,true);
            v.setLetterSpacing(-0.01f); v.setSingleLine(true);
            stat.addView(v);
            TextView l=textF(statLabels[i],14.5f,scMuted,false);
            l.setPadding(0,dp(1),0,0); stat.addView(l);
            LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,-2,1f);
            if(i>0) slp.leftMargin=dp(8);
            stats.addView(stat,slp);
        }
        activity.addView(stats);
        if(plan.excluded>0){
            TextView ex=textF("Excluded by rules/size: "
                +fmtCount(plan.excluded)+" "+fileWord(plan.excluded),
                12.5f,scMuted,false);
            ex.setPadding(0,dp(10),0,0); activity.addView(ex);
        }
        body.addView(activity);

        // What's happening / Scan results.
        LinearLayout sectionTop=new LinearLayout(this);
        sectionTop.setOrientation(LinearLayout.HORIZONTAL);
        sectionTop.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams stLp=new LinearLayout.LayoutParams(-1,-2);
        stLp.topMargin=dp(24); stLp.bottomMargin=dp(12);
        sectionTop.setLayoutParams(stLp);
        TextView stTitle=textF("What’s happening",22,scText,true);
        stTitle.setLetterSpacing(-0.01f);
        sectionTop.addView(stTitle,new LinearLayout.LayoutParams(0,-2,1f));
        sectionTop.addView(textF("Scan results",14.5f,scMuted,false));
        body.addView(sectionTop);

        LinearLayout newPanel=scanPanelBody();
        if(newFiles==0){
            scanFileRows(newPanel,new ArrayList<>(),null,0,"files",
                p.method.startsWith("Download")
                    ?"No new files found in your cloud. Everything there is already on this device."
                    :"No new files found in "+pairName+". Everything here is already in your cloud.");
        } else {
            List<String> newList=new ArrayList<>(plan.uploadList);
            newList.addAll(plan.downloadList);
            List<Long> newSizes=new ArrayList<>(plan.uploadSizes);
            newSizes.addAll(plan.downloadSizes);
            scanFileRows(newPanel,newList,newSizes,newFiles,"files","");
        }
        String newSub=newFiles==0
            ?"0 files · Nothing to "+(p.method.startsWith("Download")
                ?"download":"upload")
            :fmtCount(newFiles)+" "+fileWord(newFiles)+" · "
                +fmtBytes(plan.totalBytes());
        body.addView(scanExpandCard(Ui.IconView.UP_TRAY,terraTile,scTerraText,
            "New files",newSub,newPanel));

        LinearLayout cloudPanel=scanPanelBody();
        scanFileRows(cloudPanel,plan.skippedList,null,matched,"files",
            "Nothing matched yet — no files will be skipped.");
        body.addView(scanExpandCard(Ui.IconView.CLOUD_CHECK,sageTile,sageFg,
            "Already in your cloud",
            fmtCount(matched)+" "+fileWord(matched)+" · Will be skipped",
            cloudPanel));

        LinearLayout folderPanel=scanPanelBody();
        if(plan.remoteFolders.isEmpty()){
            scanFileRows(folderPanel,new ArrayList<>(),null,0,"folders",
                "No folders in your cloud yet — they will be created during sync.");
        } else {
            Ui.FlowLayout chips=new Ui.FlowLayout(this,7);
            int n=Math.min(plan.remoteFolders.size(),7);
            for(int i=0;i<n;i++){
                TextView chip=textF(plan.remoteFolders.get(i),13,scText,true);
                chip.setSingleLine(true);
                chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
                chip.setMaxWidth(dp(230));
                chip.setBackground(Ui.solid(this,chipBg,999));
                chip.setPadding(dp(12),dp(7),dp(12),dp(7));
                chips.addView(chip);
            }
            folderPanel.addView(chips);
            if(plan.remoteFolders.size()>n){
                TextView more=textF("+"+fmtCount(plan.remoteFolders.size()-n)
                    +" more folders",13.5f,scTerraText,true);
                more.setPadding(0,dp(7),0,0); folderPanel.addView(more);
            }
        }
        int folderCount=plan.remoteFolders.size();
        body.addView(scanExpandCard(Ui.IconView.FOLDER,sandTile,sandFg,
            "Cloud folders",
            folderCount==0?"No folders yet"
                :fmtCount(folderCount)+(folderCount==1?" folder":" folders")
                    +" already present",
            folderPanel));

        // Safety card: safe wording only when there are no deletions.
        LinearLayout safety=new LinearLayout(this);
        safety.setOrientation(LinearLayout.VERTICAL);
        safety.setBackground(Ui.solid(this,deletions>0?warnBg:safeBg,22));
        safety.setPadding(dp(18),dp(18),dp(18),dp(18));
        LinearLayout.LayoutParams safLp=new LinearLayout.LayoutParams(-1,-2);
        safLp.topMargin=dp(2); safety.setLayoutParams(safLp);
        LinearLayout safHead=new LinearLayout(this);
        safHead.setOrientation(LinearLayout.HORIZONTAL);
        safHead.setGravity(Gravity.CENTER_VERTICAL);
        safHead.setMinimumHeight(dp(36));
        safHead.addView(new Ui.IconView(this,
            deletions>0?Ui.IconView.WARN_TRI:Ui.IconView.SHIELD,
            deletions>0?scTerraText:sageFg),
            new LinearLayout.LayoutParams(dp(25),dp(25)));
        TextView safTitle=textF(deletions>0
            ?fmtCount(deletions)+(deletions==1?" deletion needs review"
                :" deletions need review")
            :"Everything looks safe",20,scText,true);
        safTitle.setLetterSpacing(-0.01f);
        LinearLayout.LayoutParams safTlp=new LinearLayout.LayoutParams(0,-2,1f);
        safTlp.leftMargin=dp(10); safHead.addView(safTitle,safTlp);
        Ui.IconView safChev=null;
        if(deletions>0){
            FrameLayout chevBox=new FrameLayout(this);
            safChev=new Ui.IconView(this,Ui.IconView.CHEV,scMuted);
            safChev.setRotation(90f);
            FrameLayout.LayoutParams chlp=new FrameLayout.LayoutParams(
                dp(20),dp(20));
            chlp.gravity=Gravity.CENTER; chevBox.addView(safChev,chlp);
            safHead.addView(chevBox,new LinearLayout.LayoutParams(dp(36),dp(36)));
        }
        safety.addView(safHead);
        TextView safText=textF(deletions>0
            ?fmtCount(deletions)+" "+fileWord(deletions)+" would be deleted ("
                +fmtCount(plan.deleteLocal)+" on this device · "
                +fmtCount(plan.deleteRemote)+" in your cloud). Nothing is "
                +"deleted until you start sync. Tap to see them."
            :(nothing
                ?"You are fully synced. No files will be deleted or re-uploaded."
                :"No files will be deleted. Existing files will be skipped."),
            15,scMuted,false);
        safText.setLineSpacing(0,1.45f);
        safText.setPadding(0,dp(8),0,0);
        safety.addView(safText);
        if(deletions>0){
            LinearLayout delPanel=new LinearLayout(this);
            delPanel.setOrientation(LinearLayout.VERTICAL);
            delPanel.setPadding(0,dp(10),0,dp(2));
            scanFileRows(delPanel,plan.deleteList,null,deletions,"files","");
            delPanel.setVisibility(View.GONE);
            safety.addView(delPanel);
            final Ui.IconView chevRef=safChev;
            safHead.setContentDescription(safTitle.getText().toString());
            Ui.pressable(safHead);
            safHead.setOnClickListener(v->{
                boolean open=delPanel.getVisibility()!=View.VISIBLE;
                delPanel.setVisibility(open?View.VISIBLE:View.GONE);
                if(chevRef!=null) chevRef.animate()
                    .rotation(open?270f:90f).setDuration(200).start();
            });
        }
        body.addView(safety);

        // Pinned actions: Start sync / Upload all files again / Cancel.
        LinearLayout actions=new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams actBoxLp=new LinearLayout.LayoutParams(-1,-2);
        actBoxLp.topMargin=dp(18); actions.setLayoutParams(actBoxLp);
        LinearLayout cta=new LinearLayout(this);
        cta.setOrientation(LinearLayout.HORIZONTAL);
        cta.setGravity(Gravity.CENTER);
        GradientDrawable ctaBgD=Ui.solid(this,ctaBg,999);
        if(!dark) ctaBgD.setStroke(Math.max(1,(int)(1.5f
            *getResources().getDisplayMetrics().density)),0x592E3A2F);
        cta.setBackground(ctaBgD);
        cta.addView(new Ui.IconView(this,Ui.IconView.CLOUD_UP,ctaFg),
            new LinearLayout.LayoutParams(dp(24),dp(24)));
        String startLabel=nothing?"Nothing to sync"
            :(newFiles>0?"Start sync · "+fmtCount(newFiles)+" "
                +fileWord(newFiles)
                :"Start sync · "+fmtCount(deletions)+" deletions");
        TextView ctaLabel=textF(startLabel,18,ctaFg,true);
        LinearLayout.LayoutParams ctaLlp=new LinearLayout.LayoutParams(-2,-2);
        ctaLlp.leftMargin=dp(11); cta.addView(ctaLabel,ctaLlp);
        cta.setContentDescription(startLabel);
        if(nothing){
            cta.setAlpha(0.45f);
            cta.setClickable(false);
        } else {
            Ui.pressable(cta);
            cta.setOnClickListener(v->{ d.dismiss(); startPairSync(p,false); });
        }
        actions.addView(cta,new LinearLayout.LayoutParams(-1,dp(60)));
        Button ghost=new Button(this);
        ghost.setText("Upload all files again"); ghost.setAllCaps(false);
        ghost.setTextSize(17); ghost.setTextColor(scMuted);
        ghost.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        GradientDrawable ghostBg=new GradientDrawable();
        ghostBg.setColor(Color.TRANSPARENT); ghostBg.setCornerRadius(dp(999));
        ghostBg.setStroke(Math.max(1,(int)(1.5f
            *getResources().getDisplayMetrics().density)),outline);
        ghost.setBackground(ghostBg);
        ghost.setMinHeight(dp(58)); ghost.setPadding(dp(18),0,dp(18),0);
        Ui.pressable(ghost);
        ghost.setOnClickListener(v->{
            d.dismiss();
            confirmDialog("Re-upload all files?",
                "All "+plan.localFiles+" local files ("+fmtBytes(plan.localBytes)
                +") will be uploaded again, even files already in Drive. Existing Drive files "
                +"are updated in place — no duplicates are created.",
                "Re-upload all",()->startPairSync(p,true));
        });
        LinearLayout.LayoutParams ghostLp=new LinearLayout.LayoutParams(-1,dp(58));
        ghostLp.topMargin=dp(12); actions.addView(ghost,ghostLp);
        Button cancel=new Button(this);
        cancel.setText("Cancel"); cancel.setAllCaps(false);
        cancel.setTextSize(16.5f); cancel.setTextColor(scMuted);
        cancel.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));
        cancel.setBackgroundColor(Color.TRANSPARENT);
        cancel.setMinHeight(dp(48)); cancel.setPadding(dp(18),0,dp(18),0);
        Ui.pressable(cancel);
        cancel.setOnClickListener(v->d.dismiss());
        LinearLayout.LayoutParams cancelLp=new LinearLayout.LayoutParams(-1,dp(48));
        cancelLp.topMargin=dp(12); actions.addView(cancel,cancelLp);
        box.addView(actions);

        rootF.addView(box,new FrameLayout.LayoutParams(-1,-1));
        d.setContentView(rootF);
        if(d.getWindow()!=null){
            d.getWindow().setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
            d.getWindow().setDimAmount(0.45f);
        }
        if(!Ui.reducedMotion(this)){
            box.setAlpha(0f); box.setTranslationY(dp(24));
            box.animate().alpha(1f).translationY(0f).setDuration(220).start();
        }
        d.show();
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
        if(SyncService.isRunning()||now-lastSyncTapMs<2500){ show("Home"); return; }
        lastSyncTapMs=now;
        if(!Scheduler.startSync(this,p.id,force)){ show("Home"); return; }
        heroPctShown=0; heroSyncStart=0;
        toast(force?"Re-uploading all files…":"Sync started");
        show("Home");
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
    private String selectorSelected=null; // child tapped to select (preview)
    private int selectorSeq=0;
    // Listing cache: reopening a folder shows names instantly.
    private static final java.util.Map<String,List<Remote.Entry>> selectorCache=
        new java.util.HashMap<>();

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
        r.setBackground(selectorSurface(CARD,20,false));
        r.setPadding(dp(15),dp(13),dp(15),dp(13));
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
        box.setBackground(selectorSurface(BG,34,true));
        box.setPadding(dp(20),dp(12),dp(20),dp(22));

        View handle=new View(this);
        GradientDrawable hg=new GradientDrawable(); hg.setColor(Ui.SAND);
        hg.setCornerRadius(dp(99)); handle.setBackground(hg);
        LinearLayout.LayoutParams hlp=new LinearLayout.LayoutParams(dp(44),dp(5));
        hlp.gravity=Gravity.CENTER_HORIZONTAL; hlp.bottomMargin=dp(16);
        box.addView(handle,hlp);

        // Header: title + subtitle + close
        LinearLayout head=new LinearLayout(this); head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles=new LinearLayout(this); titles.setOrientation(LinearLayout.VERTICAL);
        TextView sheetTitle=text("Choose folder",24,TEXT,true);
        sheetTitle.setLetterSpacing(-0.02f); titles.addView(sheetTitle);
        String dest=provider.equals("LAN/SMB")?"your network share"
            :provider.equals("SFTP (ssh/scp)")?"your server"
            :provider.equals("FTP")?"your FTP server":provider;
        titles.addView(textF("Select a destination in "+dest,13.5f,MUTED,true));
        head.addView(titles,new LinearLayout.LayoutParams(0,-2,1f));
        FrameLayout close=iconTile(Ui.IconView.X,TEXT,Ui.SAND_TINT,38,17,999);
        close.setContentDescription("Close folder selector");
        Ui.pressable(close);
        close.setOnClickListener(v->{ if(selectorDialog!=null) selectorDialog.dismiss(); });
        head.addView(close);
        box.addView(head);

        // Provider card: initial tile, name, breadcrumb line, Connected badge
        LinearLayout prov=selectorCardRow();
        LinearLayout.LayoutParams provLp=new LinearLayout.LayoutParams(-1,-2);
        provLp.topMargin=dp(16); prov.setLayoutParams(provLp);
        prov.addView(iconTile(Ui.IconView.CLOUD,Ui.SAGE_TEXT,Ui.SAGE_TINT,48,23,16));
        LinearLayout provText=new LinearLayout(this); provText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ptLp=new LinearLayout.LayoutParams(0,-2,1f);
        ptLp.leftMargin=dp(13); provText.setLayoutParams(ptLp);
        TextView provName=text(provider,15,TEXT,true);
        provName.setSingleLine(true); provName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        selectorCrumbLine=text("",12,MUTED,false);
        selectorCrumbLine.setSingleLine(true);
        selectorCrumbLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        provText.addView(provName); provText.addView(selectorCrumbLine);
        prov.addView(provText);
        LinearLayout badge=new LinearLayout(this); badge.setOrientation(LinearLayout.HORIZONTAL);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bgd=new GradientDrawable(); bgd.setColor(Ui.SAGE_TINT);
        bgd.setCornerRadius(dp(999)); badge.setBackground(bgd);
        badge.setPadding(dp(10),dp(5),dp(10),dp(5));
        View dot=new View(this);
        GradientDrawable dg=new GradientDrawable(); dg.setShape(GradientDrawable.OVAL);
        dg.setColor(Ui.SAGE); dot.setBackground(dg);
        badge.addView(dot,new LinearLayout.LayoutParams(dp(8),dp(8)));
        TextView conn=text(" Connected",11,Ui.SAGE_TEXT,true); conn.setSingleLine(true);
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
        searchRow.setBackground(selectorSurface(CARD,999,false));
        searchRow.setPadding(dp(16),dp(2),dp(16),dp(2));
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
        srLp.topMargin=dp(12); searchRow.setLayoutParams(srLp);
        box.addView(searchRow);

        // Folders header + count
        LinearLayout fHead=new LinearLayout(this); fHead.setOrientation(LinearLayout.HORIZONTAL);
        fHead.setGravity(Gravity.CENTER_VERTICAL);
        fHead.setPadding(dp(2),dp(16),dp(2),dp(10));
        fHead.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
        selectorCount=text("",12,MUTED,false); fHead.addView(selectorCount);
        box.addView(fHead);

        // Folder list: exact height (never MATCH_PARENT in a wrap parent)
        ScrollView sv=new ScrollView(this);
        selectorList=new LinearLayout(this); selectorList.setOrientation(LinearLayout.VERTICAL);
        sv.addView(selectorList,new ViewGroup.LayoutParams(-1,-2));
        int screenH=getResources().getDisplayMetrics().heightPixels;
        int listH=Math.max(dp(120),Math.min((int)(screenH*0.34),screenH-dp(590)));
        box.addView(sv,new LinearLayout.LayoutParams(-1,listH));

        // Create new folder: dashed sand border, terracotta label (preview),
        // expanding inline name row.
        LinearLayout create=new LinearLayout(this); create.setOrientation(LinearLayout.HORIZONTAL);
        create.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable cd=new GradientDrawable(); cd.setColor(Color.TRANSPARENT);
        cd.setCornerRadius(dp(20));
        cd.setStroke(dp(2),Ui.SAND,Ui.dpf(this,7),Ui.dpf(this,5));
        create.setBackground(cd);
        create.setPadding(dp(14),dp(13),dp(14),dp(13));
        LinearLayout.LayoutParams crLp=new LinearLayout.LayoutParams(-1,-2);
        crLp.topMargin=dp(4); create.setLayoutParams(crLp);
        create.addView(iconTile(Ui.IconView.PLUS,Ui.TERRA_TEXT,Ui.TERRA_TINT,38,19,12));
        TextView createLabel=textF("  Create new folder",14.5f,Ui.TERRA_TEXT,true);
        create.addView(createLabel);
        create.setContentDescription("Create new folder here");
        Ui.pressable(create);
        box.addView(create);
        LinearLayout newRow=new LinearLayout(this); newRow.setOrientation(LinearLayout.HORIZONTAL);
        newRow.setGravity(Gravity.CENTER_VERTICAL);
        newRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams nrLp=new LinearLayout.LayoutParams(-1,-2);
        nrLp.topMargin=dp(10); newRow.setLayoutParams(nrLp);
        EditText newName=new EditText(this);
        newName.setHint("Folder name"); newName.setSingleLine(true);
        newName.setTextColor(TEXT); newName.setHintTextColor(MUTED);
        newName.setTextSize(14.5f);
        GradientDrawable ng=new GradientDrawable(); ng.setColor(CARD);
        ng.setCornerRadius(dp(999)); ng.setStroke(dp(2),Ui.SAGE);
        newName.setBackground(ng); newName.setPadding(dp(16),dp(11),dp(16),dp(11));
        newRow.addView(newName,new LinearLayout.LayoutParams(0,-2,1f));
        Button newAdd=terraButton("Create");
        LinearLayout.LayoutParams naLp=new LinearLayout.LayoutParams(-2,-2);
        naLp.leftMargin=dp(9); newRow.addView(newAdd,naLp);
        newAdd.setOnClickListener(v->selectorCreateFolder(newName.getText().toString()));
        box.addView(newRow);
        create.setOnClickListener(v->{
            boolean open=newRow.getVisibility()!=View.VISIBLE;
            newRow.setVisibility(open?View.VISIBLE:View.GONE);
            if(open) newName.requestFocus();
        });

        // Current selection
        LinearLayout sel=new LinearLayout(this); sel.setOrientation(LinearLayout.VERTICAL);
        sel.setBackground(Ui.solid(this,Ui.SAND_TINT,18));
        sel.setPadding(dp(15),dp(12),dp(15),dp(12));
        LinearLayout.LayoutParams selLp=new LinearLayout.LayoutParams(-1,-2);
        selLp.topMargin=dp(14); sel.setLayoutParams(selLp);
        TextView cap=text("CURRENT SELECTION",11,MUTED,true);
        cap.setLetterSpacing(0.12f); sel.addView(cap);
        selectorSelection=text("",15,TEXT,true);
        selectorSelection.setSingleLine(true);
        selectorSelection.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sel.addView(selectorSelection);
        box.addView(sel);

        selectorSelect=button("Select this folder",true);
        selectorSelect.setMinHeight(dp(56)); selectorSelect.setSingleLine(true);
        LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-1,dp(56));
        btnLp.topMargin=dp(12); selectorSelect.setLayoutParams(btnLp);
        selectorSelect.setOnClickListener(v->{
            String chosen=selectorSelected!=null?selectorSelected:selectorCurrent;
            if(selectorOnPick!=null){ PathPick cb=selectorOnPick; selectorOnPick=null;
                cb.pick(chosen); }
            else if(remotePathField!=null) remotePathField.setText(chosen);
            if(selectorDialog!=null) selectorDialog.dismiss();
        });
        box.addView(selectorSelect);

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
        d.setOnDismissListener(dlg->{ selectorSeq++; selectorOnPick=null; });
        if(!Ui.reducedMotion(this)){
            box.setTranslationY(dp(48)); box.setAlpha(0f);
            box.animate().translationY(0f).alpha(1f).setDuration(260).start();
        }
        d.show();
        loadSelectorFolder(selectorCurrent);
    }

    void renderSelectorCrumb(){
        selectorCrumbLine.setText(selectorDisplayPath());
        String root=selectorRootLabel(selectorAccount.provider);
        String shown=selectorSelected==null?selectorDisplayPath()
            :selectorSelected.equals("/")?root
            :root+" / "+selectorSelected.substring(1).replace("/"," / ");
        selectorSelection.setText(shown);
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
            TextView chip=text(crumbs.get(i)[0],13,last?TEXT:Ui.SAGE_TEXT,true);
            chip.setSingleLine(true);
            chip.setPadding(dp(2),dp(4),dp(2),dp(4));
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
            final int tone=selectorRow++;
            boolean sel=path.equals(selectorSelected);
            LinearLayout rowView=new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rg=new GradientDrawable();
            rg.setColor(sel?Ui.SAGE_TINT:CARD); rg.setCornerRadius(dp(20));
            rg.setStroke(dp(sel?2:1),sel?Ui.SAGE:Ui.BORDER);
            rowView.setBackground(rg);
            rowView.setPadding(dp(14),dp(12),dp(14),dp(12));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=dp(9); rowView.setLayoutParams(lp);
            rowView.addView(iconTile(Ui.IconView.FOLDER,Ui.accentTextAt(tone),
                Ui.tintAt(tone),44,22,14));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(0,-2,1f);
            cLp.leftMargin=dp(13); col.setLayoutParams(cLp);
            TextView name=text(Remote.name(path),15,TEXT,true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            if(e.metaPending){
                // Names first: skeleton shimmer for quantity, date beside it.
                LinearLayout metaRow=new LinearLayout(this);
                metaRow.setOrientation(LinearLayout.HORIZONTAL);
                metaRow.setGravity(Gravity.CENTER_VERTICAL);
                metaRow.setPadding(0,dp(5),0,0);
                View sk=new View(this);
                sk.setBackground(Ui.solid(this,Ui.SAND_TINT,999));
                metaRow.addView(sk,new LinearLayout.LayoutParams(dp(58),dp(10)));
                if(!Ui.reducedMotion(this)){
                    android.animation.ObjectAnimator sh=
                        android.animation.ObjectAnimator.ofFloat(sk,"alpha",0.35f,1f);
                    sh.setDuration(650);
                    sh.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                    sh.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                    sh.start();
                    sk.addOnAttachStateChangeListener(
                        new View.OnAttachStateChangeListener(){
                            public void onViewAttachedToWindow(View v){}
                            public void onViewDetachedFromWindow(View v){ sh.cancel(); }
                        });
                }
                if(e.mtime>0){
                    TextView dt=textF("  •  "+new SimpleDateFormat(
                        "MMM d, yyyy, h:mm a",Locale.US).format(new Date(e.mtime)),
                        12.5f,MUTED,true);
                    dt.setSingleLine(true); metaRow.addView(dt);
                }
                col.addView(metaRow);
            } else {
                TextView meta=textF(selectorMeta(e),12.5f,MUTED,true);
                meta.setSingleLine(true);
                meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(meta);
            }
            rowView.addView(col);
            if(sel){
                FrameLayout check=new FrameLayout(this);
                GradientDrawable cg=new GradientDrawable();
                cg.setShape(GradientDrawable.OVAL); cg.setColor(Ui.SAGE);
                check.setBackground(cg);
                Ui.IconView ck=new Ui.IconView(this,Ui.IconView.CHECK,0xFFFFFDF6);
                FrameLayout.LayoutParams cklp=new FrameLayout.LayoutParams(dp(14),dp(14));
                cklp.gravity=Gravity.CENTER; check.addView(ck,cklp);
                LinearLayout.LayoutParams chlp=new LinearLayout.LayoutParams(dp(26),dp(26));
                chlp.rightMargin=dp(6); rowView.addView(check,chlp);
            }
            FrameLayout chev=new FrameLayout(this);
            Ui.IconView ch=new Ui.IconView(this,Ui.IconView.CHEV,MUTED);
            FrameLayout.LayoutParams chlp2=new FrameLayout.LayoutParams(dp(18),dp(18));
            chlp2.gravity=Gravity.CENTER; chev.addView(ch,chlp2);
            chev.setContentDescription("Open "+Remote.name(path));
            Ui.pressable(chev);
            chev.setOnClickListener(v->loadSelectorFolder(path));
            rowView.addView(chev,new LinearLayout.LayoutParams(dp(36),dp(36)));
            rowView.setContentDescription("Select folder "+Remote.name(path));
            Ui.pressable(rowView);
            rowView.setOnClickListener(v->{
                selectorSelected=path.equals(selectorSelected)?null:path;
                renderSelectorCrumb(); renderSelectorFolders();
            });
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

    void selectorSkeletonRows(){
        selectorList.removeAllViews();
        for(int i=0;i<6;i++){
            LinearLayout rowView=new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rg=new GradientDrawable();
            rg.setColor(CARD); rg.setCornerRadius(dp(20));
            rg.setStroke(dp(1),Ui.BORDER); rowView.setBackground(rg);
            rowView.setPadding(dp(14),dp(12),dp(14),dp(12));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=dp(9); rowView.addView(new Space(this));
            rowView.setLayoutParams(lp);
            View tile=new View(this);
            tile.setBackground(Ui.solid(this,Ui.tintAt(i),14));
            rowView.addView(tile,new LinearLayout.LayoutParams(dp(44),dp(44)));
            LinearLayout col=new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(0,-2,1f);
            cLp.leftMargin=dp(13); col.setLayoutParams(cLp);
            View nameBar=new View(this);
            nameBar.setBackground(Ui.solid(this,Ui.SAND_TINT,999));
            col.addView(nameBar,new LinearLayout.LayoutParams(dp(120+((i*37)%70)),dp(13)));
            View metaBar=new View(this);
            metaBar.setBackground(Ui.solid(this,Ui.SAND_TINT,999));
            LinearLayout.LayoutParams mbLp=new LinearLayout.LayoutParams(dp(170),dp(10));
            mbLp.topMargin=dp(8); col.addView(metaBar,mbLp);
            rowView.addView(col);
            if(!Ui.reducedMotion(this)){
                android.animation.ObjectAnimator sh=
                    android.animation.ObjectAnimator.ofFloat(rowView,"alpha",0.45f,1f);
                sh.setDuration(650); sh.setStartDelay(i*70L);
                sh.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                sh.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                sh.start();
                rowView.addOnAttachStateChangeListener(
                    new View.OnAttachStateChangeListener(){
                        public void onViewAttachedToWindow(View v){}
                        public void onViewDetachedFromWindow(View v){ sh.cancel(); }
                    });
            }
            selectorList.addView(rowView);
        }
    }

    void loadSelectorFolder(String path){
        selectorCurrent=Remote.norm(path);
        selectorSelected=null;
        selectorReady=false;
        if(selectorSearch!=null) selectorSearch.setText("");
        renderSelectorCrumb();
        selectorCount.setText("");
        final int seq=++selectorSeq;
        final Models.Account account=selectorAccount;
        final String current=selectorCurrent;
        final String cacheKey=account.id+"|"+current;
        List<Remote.Entry> cached=selectorCache.get(cacheKey);
        if(cached!=null){
            selectorFolders=cached; selectorReady=true;
            selectorSelect.setEnabled(true); selectorSelect.setAlpha(1f);
            renderSelectorFolders();
        } else {
            selectorSelect.setEnabled(false); selectorSelect.setAlpha(0.5f);
            selectorSkeletonRows();
        }
        new Thread(()->{
            Remote remote=null;
            try{
                remote=SyncEngine.remoteFor(account,store); remote.connect();
                List<Remote.Entry> entries=remote.list(current);
                List<Remote.Entry> folders=new ArrayList<>();
                for(Remote.Entry e:entries) if(e.dir){ e.metaPending=true; folders.add(e); }
                folders.sort((a,b)->Remote.name(a.path)
                    .compareToIgnoreCase(Remote.name(b.path)));
                selectorCache.put(cacheKey,folders);
                // Names first — never block the list on count queries.
                runOnUiThread(()->{
                    if(seq!=selectorSeq||selectorDialog==null||!selectorDialog.isShowing()) return;
                    selectorFolders=folders; selectorReady=true;
                    selectorSelect.setEnabled(true); selectorSelect.setAlpha(1f);
                    renderSelectorFolders();
                });
                try{ remote.fillChildCounts(folders); }catch(Exception ignored){}
                for(Remote.Entry e:folders) e.metaPending=false;
                runOnUiThread(()->{
                    if(seq!=selectorSeq||selectorDialog==null||!selectorDialog.isShowing()) return;
                    if(selectorFolders==folders) renderSelectorFolders();
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(seq!=selectorSeq||selectorDialog==null||!selectorDialog.isShowing()) return;
                    if(cached!=null) return; // keep showing cached names
                    selectorFolders=new ArrayList<>(); selectorReady=false;
                    selectorCount.setText("");
                    selectorStateRow("Could not load folders",selectorPlainError(e),true);
                });
            } finally { if(remote!=null) remote.close(); }
        }).start();
    }

    void selectorCreateFolder(String rawName){
        String name=rawName==null?"":rawName.trim();
        if(name.isEmpty()){ toast("Give the folder a name first"); return; }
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
    }

    /** More, 1:1 preview: profile card, Accounts, Sync setrows with icon
        tiles + liquid toggles + stepper, Appearance miniseg + palette strip,
        About rows. Every control wired to real settings/accounts. */
    void moreScreen(){
        List<Models.Account> accounts=store.accounts();
        appHead("More · Settings & account",profileName(),null);
        // Profile
        LinearLayout profile=card(); profile.setOrientation(LinearLayout.HORIZONTAL);
        profile.setGravity(Gravity.CENTER_VERTICAL);
        profile.addView(avatarView(54));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(14); who.setLayoutParams(wlp);
        who.addView(text(profileName(),17,TEXT,true));
        String sub="Device profile · tap to edit name & photo";
        TextView subV=text(sub,13,MUTED,true);
        subV.setSingleLine(true); subV.setEllipsize(android.text.TextUtils.TruncateAt.END);
        who.addView(subV); profile.addView(who);
        profile.addView(accounts.isEmpty()
            ?pillView("No cloud",Ui.TERRA_TINT,Ui.TERRA_TEXT)
            :pillView(accounts.size()+" cloud"+(accounts.size()==1?"":"s"),Ui.SAGE_TINT,Ui.SAGE_TEXT));
        profile.setContentDescription("Profile. Tap to edit name and photo.");
        Ui.pressable(profile);
        profile.setOnClickListener(v->profileEditor());
        content.addView(profile);

        // Accounts
        sectionRow("Accounts",accounts.size()+" connected",null);
        LinearLayout c=card(); c.setPadding(dp(18),dp(6),dp(18),dp(6));
        if(accounts.isEmpty()){
            TextView none=text("No accounts yet.",15,MUTED,false);
            none.setPadding(0,dp(12),0,dp(12)); c.addView(none);
        }
        int ai=0;
        for(Models.Account a:accounts){
            if(ai>0) divider(c);
            LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0,dp(12),0,dp(12));
            FrameLayout tile=new FrameLayout(this);
            tile.setBackground(Ui.solid(this,Ui.tintAt(ai),14));
            TextView init=text(a.provider.substring(0,1),17,Ui.accentTextAt(ai),true);
            init.setGravity(Gravity.CENTER);
            tile.addView(init,new FrameLayout.LayoutParams(dp(42),dp(42)));
            r.addView(tile,new LinearLayout.LayoutParams(dp(42),dp(42)));
            LinearLayout awho=new LinearLayout(this); awho.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams awlp=new LinearLayout.LayoutParams(0,-2,1f);
            awlp.leftMargin=dp(14); awho.setLayoutParams(awlp);
            TextView prov=text(a.provider,15,TEXT,true);
            prov.setSingleLine(true); prov.setEllipsize(android.text.TextUtils.TruncateAt.END);
            awho.addView(prov);
            TextView lbl=text(maskEmail(a.label()),12,MUTED,true);
            lbl.setSingleLine(true); lbl.setEllipsize(android.text.TextUtils.TruncateAt.END);
            awho.addView(lbl); r.addView(awho);
            r.addView(pillView("Connected",Ui.SAGE_TINT,Ui.SAGE_TEXT));
            Ui.IconView chev=new Ui.IconView(this,Ui.IconView.CHEV,MUTED);
            LinearLayout.LayoutParams chlp=new LinearLayout.LayoutParams(dp(18),dp(18));
            chlp.leftMargin=dp(6); r.addView(chev,chlp);
            r.setContentDescription(a.provider+", connected. Tap to edit, long press to test.");
            Ui.pressable(r);
            r.setOnClickListener(v->accountForm(a.provider,a));
            r.setOnLongClickListener(v->{ testAccount(a); return true; });
            c.addView(r); ai++;
        }
        divider(c);
        LinearLayout addRow=new LinearLayout(this); addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL); addRow.setPadding(0,dp(12),0,dp(12));
        addRow.addView(iconTile(Ui.IconView.PLUS,Ui.TERRA_TEXT,Ui.TERRA_TINT,42,20,14));
        LinearLayout addWho=new LinearLayout(this); addWho.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams adlp=new LinearLayout.LayoutParams(0,-2,1f);
        adlp.leftMargin=dp(14); addWho.setLayoutParams(adlp);
        addWho.addView(text("Add account",15,Ui.TERRA_TEXT,true));
        TextView addSub=text("Drive · OneDrive · Dropbox · WebDAV…",12,MUTED,true);
        addSub.setSingleLine(true); addSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        addWho.addView(addSub); addRow.addView(addWho);
        addRow.addView(new Ui.IconView(this,Ui.IconView.CHEV,MUTED),
            new LinearLayout.LayoutParams(dp(18),dp(18)));
        Ui.pressable(addRow);
        addRow.setOnClickListener(v->providerPicker());
        c.addView(addRow);
        content.addView(c);

        // Sync settings
        final Models.Settings set=store.settings();
        sectionRow("Sync",null,null);
        LinearLayout s=card(); s.setPadding(dp(18),dp(6),dp(18),dp(6));
        s.addView(settingToggleRow(Ui.IconView.SYNC,0,"Auto sync",
            "Sync pairs whenever files change",set.autosync,Ui.SAGE,
            on->{ Models.Settings ns=store.settings(); ns.autosync=on;
                store.saveSettings(ns); Scheduler.apply(this); }));
        divider(s);
        s.addView(settingToggleRow(Ui.IconView.WIFI,2,"Wi-Fi only",
            "Never use mobile data for big files",set.wifiOnly,Ui.SAGE,
            on->{ Models.Settings ns=store.settings(); ns.wifiOnly=on;
                store.saveSettings(ns); Scheduler.apply(this); }));
        divider(s);
        s.addView(settingToggleRow(Ui.IconView.BELL,1,"Notifications",
            "Only when something needs you",set.notify,Ui.TERRA,
            on->{ Models.Settings ns=store.settings(); ns.notify=on;
                store.saveSettings(ns); }));
        divider(s);
        // Parallel transfers stepper (preview)
        LinearLayout prow=new LinearLayout(this); prow.setOrientation(LinearLayout.HORIZONTAL);
        prow.setGravity(Gravity.CENTER_VERTICAL); prow.setPadding(dp(2),dp(15),dp(2),dp(15));
        prow.addView(iconTile(Ui.IconView.SLIDERS,Ui.SAGE_TEXT,Ui.GREEN_TINT,42,20,14));
        LinearLayout pwho=new LinearLayout(this); pwho.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pwlp=new LinearLayout.LayoutParams(0,-2,1f);
        pwlp.leftMargin=dp(14); pwho.setLayoutParams(pwlp);
        pwho.addView(text("Parallel transfers",15,TEXT,true));
        pwho.addView(text("Files moving at the same time",12,MUTED,true));
        prow.addView(pwho);
        LinearLayout stepper=new LinearLayout(this); stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        stepper.setBackground(Ui.solid(this,Ui.ELEVATED,999));
        stepper.setPadding(dp(4),dp(4),dp(4),dp(4));
        int[] steps={1,2,4,6,8};
        TextView minus=text("−",17,TEXT,true); minus.setGravity(Gravity.CENTER);
        minus.setBackground(Ui.glass(this,999));
        minus.setContentDescription("Fewer parallel transfers");
        TextView val=text(String.valueOf(set.parallelTransfers),15,TEXT,true);
        val.setGravity(Gravity.CENTER); val.setMinWidth(dp(26));
        TextView plus=text("+",17,Ui.TERRA_TEXT,true); plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.glass(this,999));
        plus.setContentDescription("More parallel transfers");
        minus.setOnClickListener(v->{
            int cur=store.settings().parallelTransfers,idx=0;
            for(int i=0;i<steps.length;i++) if(steps[i]==cur) idx=i;
            if(idx>0){ Models.Settings ns=store.settings();
                ns.parallelTransfers=steps[idx-1]; store.saveSettings(ns);
                val.setText(String.valueOf(steps[idx-1])); }
        });
        plus.setOnClickListener(v->{
            int cur=store.settings().parallelTransfers,idx=steps.length-1;
            for(int i=0;i<steps.length;i++) if(steps[i]==cur) idx=i;
            if(idx<steps.length-1){ Models.Settings ns=store.settings();
                ns.parallelTransfers=steps[idx+1]; store.saveSettings(ns);
                val.setText(String.valueOf(steps[idx+1])); }
            else toast("8 is the max — more would slow the phone down");
        });
        stepper.addView(minus,new LinearLayout.LayoutParams(dp(36),dp(36)));
        stepper.addView(val);
        stepper.addView(plus,new LinearLayout.LayoutParams(dp(36),dp(36)));
        prow.addView(stepper);
        s.addView(prow);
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
                TextView il=text("Interval (minutes, min 15)",12,MUTED,true);
                il.setPadding(0,dp(14),0,0); body.addView(il);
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
        s.addView(settingToggleRow(Ui.IconView.STAR,3,"Charging only",
            "Autosync while charging",set.chargingOnly,Ui.SAGE,
            on->{ Models.Settings ns=store.settings(); ns.chargingOnly=on;
                store.saveSettings(ns); Scheduler.apply(this); }));
        divider(s);
        s.addView(settingValueRow("Minimum battery","For autosync",
            set.minBattery+"%",v->numberSettingDialog("Minimum battery %",
                String.valueOf(store.settings().minBattery),val2->{
                    Models.Settings ns=store.settings();
                    ns.minBattery=(int)Math.max(0,Math.min(100,val2));
                    store.saveSettings(ns); Scheduler.apply(this); })));
        divider(s);
        s.addView(settingValueRow("Max file size","0 = unlimited",
            set.maxFileMB==0?"Unlimited":set.maxFileMB+" MB",
            v->numberSettingDialog("Max file size MB (0 = unlimited)",
                String.valueOf(store.settings().maxFileMB),val2->{
                    Models.Settings ns=store.settings();
                    ns.maxFileMB=Math.max(0,val2); store.saveSettings(ns); })));
        content.addView(s);

        // Appearance
        sectionRow("Appearance",null,null);
        LinearLayout app=card();
        LinearLayout appRow=new LinearLayout(this); appRow.setOrientation(LinearLayout.HORIZONTAL);
        appRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout awho2=new LinearLayout(this); awho2.setOrientation(LinearLayout.VERTICAL);
        awho2.addView(textF("Earthy Minimal",15.5f,TEXT,true));
        awho2.addView(text("Cream by day, green-charcoal by night.",13,MUTED,false));
        appRow.addView(awho2,new LinearLayout.LayoutParams(0,-2,1f));
        LinearLayout seg=new LinearLayout(this); seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(Ui.solid(this,Ui.ELEVATED,999));
        seg.setPadding(dp(4),dp(4),dp(4),dp(4));
        String mode=store.get("themeMode").isEmpty()?"system":store.get("themeMode");
        String[][] modes={{"system","System"},{"light","Light"},{"dark","Dark"}};
        for(String[] m:modes){
            boolean sel=mode.equals(m[0]);
            TextView b=text(m[1],12,sel?(Ui.dark?Ui.DEEP_GREEN:Ui.CREAM):MUTED,true);
            b.setGravity(Gravity.CENTER); b.setSingleLine(true);
            b.setPadding(dp(11),dp(8),dp(11),dp(8));
            if(sel) b.setBackground(Ui.solid(this,Ui.dark?Ui.SAND:Ui.DEEP_GREEN,999));
            b.setContentDescription("Appearance "+m[1]);
            Ui.pressable(b);
            b.setOnClickListener(v->{ store.put("themeMode",m[0]); recreate(); });
            seg.addView(b);
        }
        appRow.addView(seg);
        app.addView(appRow);
        LinearLayout strip=new LinearLayout(this); strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setPadding(0,dp(16),0,0);
        int[] palette={Ui.DEEP_GREEN,Ui.SAGE,Ui.SAND,Ui.TERRA,Ui.CREAM};
        for(int i=0;i<palette.length;i++){
            View v=new View(this);
            GradientDrawable g=new GradientDrawable(); g.setColor(palette[i]);
            g.setCornerRadius(dp(10));
            if(i==palette.length-1) g.setStroke(Math.max(1,dp(1)/2),Ui.BORDER);
            v.setBackground(g);
            LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(0,dp(34),1f);
            if(i>0) vlp.leftMargin=dp(6);
            strip.addView(v,vlp);
        }
        app.addView(strip);
        content.addView(app);

        // About
        sectionRow("About",null,null);
        LinearLayout about=card(); about.setPadding(dp(18),dp(6),dp(18),dp(6));
        about.addView(settingValueRow("User guide","How pairs, methods and conflicts work","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/guide")))));
        divider(about);
        about.addView(settingValueRow("Support","autosync.lightsout.in/support","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/support")))));
        divider(about);
        about.addView(settingValueRow("Privacy Policy","autosync.lightsout.in/privacy","›",
            v->startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://autosync.lightsout.in/privacy")))));
        divider(about);
        LinearLayout vrow=new LinearLayout(this); vrow.setOrientation(LinearLayout.HORIZONTAL);
        vrow.setGravity(Gravity.CENTER_VERTICAL); vrow.setPadding(dp(2),dp(15),dp(2),dp(15));
        LinearLayout vwho=new LinearLayout(this); vwho.setOrientation(LinearLayout.VERTICAL);
        vwho.addView(text("Version",15,TEXT,true));
        vwho.addView(text("Earthy Minimal",12,MUTED,true));
        vrow.addView(vwho,new LinearLayout.LayoutParams(0,-2,1f));
        vrow.addView(pillView("1.1.0-preview",Ui.TERRA_TINT,Ui.TERRA_TEXT));
        about.addView(vrow);
        content.addView(about);
    }
    void divider(LinearLayout parent){
        View div=new View(this); div.setBackgroundColor(Ui.DIVIDER);
        parent.addView(div,new LinearLayout.LayoutParams(-1,1));
    }
    interface ToggleAction{ void apply(boolean on); }
    interface NumberAction{ void apply(long value); }
    View settingToggleRow(int icon,int tone,String title,String subtitle,
            boolean value,int onColor,ToggleAction action){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(2),dp(15),dp(2),dp(15));
        r.addView(iconTile(icon,Ui.accentTextAt(tone),Ui.tintAt(tone),42,20,14));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(14); who.setLayoutParams(wlp);
        who.addView(text(title,15,TEXT,true));
        who.addView(text(subtitle,12,MUTED,true));
        r.addView(who);
        Ui.SquashToggle sw=new Ui.SquashToggle(this);
        sw.setOnColor(onColor); sw.setChecked(value);
        sw.setContentDescription(title);
        sw.setOnChangedListener(on->action.apply(on));
        r.addView(sw);
        return r;
    }
    View settingValueRow(String title,String subtitle,String value,
            View.OnClickListener onClick){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(2),dp(15),dp(2),dp(15));
        LinearLayout who=new LinearLayout(this); who.setOrientation(LinearLayout.VERTICAL);
        TextView t=text(title,15,TEXT,true);
        t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView sub=text(subtitle,12,MUTED,true);
        sub.setSingleLine(true); sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        who.addView(t); who.addView(sub);
        r.addView(who,new LinearLayout.LayoutParams(0,-2,1f));
        if(!value.equals("›")){
            TextView v=text(value,15,Ui.TERRA_TEXT,true);
            v.setSingleLine(true); r.addView(v);
        }
        Ui.IconView chev=new Ui.IconView(this,Ui.IconView.CHEV,MUTED);
        LinearLayout.LayoutParams chlp=new LinearLayout.LayoutParams(dp(18),dp(18));
        chlp.leftMargin=dp(6); r.addView(chev,chlp);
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
                    if(tab.equals("More")) show("More"); else pageDirty[4]=true; });
            }catch(Exception e){
                runOnUiThread(()->toast("Failed: "+e.getMessage()));
            } finally { if(r!=null) r.close(); }
        }).start();
    }
    void providerPicker(){ providerPicker(TABS[tabIndex]); }
    void providerPicker(String origin){
        enterSub("More",()->show(origin));
        header("Add account","Choose storage service");
        LinearLayout c=card(); c.setPadding(dp(18),dp(6),dp(18),dp(6));
        int i=0;
        for(String p:Models.PROVIDERS){
            if(i>0) divider(c);
            LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(dp(2),dp(12),dp(2),dp(12));
            FrameLayout tile=new FrameLayout(this);
            tile.setBackground(Ui.solid(this,Ui.tintAt(i),14));
            TextView init=text(p.substring(0,1),17,Ui.accentTextAt(i),true);
            init.setGravity(Gravity.CENTER);
            tile.addView(init,new FrameLayout.LayoutParams(dp(42),dp(42)));
            r.addView(tile,new LinearLayout.LayoutParams(dp(42),dp(42)));
            TextView t=text(p,15,TEXT,true);
            LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(0,-2,1f);
            tlp.leftMargin=dp(14); r.addView(t,tlp);
            r.addView(new Ui.IconView(this,Ui.IconView.CHEV,MUTED),
                new LinearLayout.LayoutParams(dp(18),dp(18)));
            r.setContentDescription("Add "+p+" account");
            Ui.pressable(r);
            r.setOnClickListener(v->accountForm(p,null,origin));
            c.addView(r); i++;
        }
        content.addView(c);
    }

    void accountForm(String provider,Models.Account existing){
        accountForm(provider,existing,null);
    }
    void accountForm(String provider,Models.Account existing,String pickerOrigin){
        if(pickerOrigin!=null) enterSub("More",()->providerPicker(pickerOrigin));
        else enterSub("More");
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
                draftAccount.accessToken.isEmpty()?RED:Ui.SAGE_TEXT,false));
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
                c.addView(text("Authentication",13,Ui.TERRA_TEXT,true));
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
                c.addView(text("Encryption",13,Ui.TERRA_TEXT,true));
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
        LinearLayout r=new LinearLayout(this); r.setPadding(0,dp(12),0,dp(18));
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
            Button connect=terraButton("Connect");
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
            Button connect=terraButton("Connect");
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
        Ui.IconView icon=new Ui.IconView(this,Ui.IconView.CLOUD,Ui.SAGE_TEXT);
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(dp(Ui.S8),dp(Ui.S8));
        ilp.gravity=Gravity.CENTER_HORIZONTAL; ilp.bottomMargin=dp(Ui.S2);
        icon.setLayoutParams(ilp); c.addView(icon);
        TextView info=text("Connect your Google Drive account directly. Choose the account "
            +"on this device and allow access — full Drive sync, nothing else to set up.",14,TEXT,false);
        info.setGravity(Gravity.CENTER); c.addView(info);
        boolean connected=!draftAccount.googleAccount.isEmpty();
        driveStatusView=text(connected?"Connected: "+draftAccount.googleAccount+" ✓":"Not connected yet.",
            14,connected?Ui.SAGE_TEXT:RED,true);
        driveStatusView.setGravity(Gravity.CENTER);
        driveStatusView.setPadding(0,dp(12),0,dp(12)); c.addView(driveStatusView);
        Button connect=terraButton(connected?"Change Google account":"Connect Google Drive");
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
        LinearLayout r=new LinearLayout(this); r.setPadding(0,dp(12),0,dp(18));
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
                driveStatusView.setTextColor(Ui.SAGE_TEXT);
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
        if(gallery!=null&&gallery.handleActivityResult(request,uri)) return;
        if(request==REQ_PROFILE){
            new Thread(()->{
                try{
                    BitmapFactory.Options bounds=new BitmapFactory.Options();
                    bounds.inJustDecodeBounds=true;
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        BitmapFactory.decodeStream(in,null,bounds); }
                    if(bounds.outWidth<=0) throw new Exception("not an image");
                    int sample=1;
                    while(bounds.outWidth/(sample*2)>=512
                            &&bounds.outHeight/(sample*2)>=512) sample*=2;
                    BitmapFactory.Options opts=new BitmapFactory.Options();
                    opts.inSampleSize=sample;
                    Bitmap bmp;
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        bmp=BitmapFactory.decodeStream(in,null,opts); }
                    if(bmp==null) throw new Exception("not an image");
                    // Honour EXIF orientation so portrait photos stay upright.
                    try(InputStream in=getContentResolver().openInputStream(uri)){
                        int ori=new android.media.ExifInterface(in).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION,
                            android.media.ExifInterface.ORIENTATION_NORMAL);
                        int deg=ori==android.media.ExifInterface.ORIENTATION_ROTATE_90?90
                            :ori==android.media.ExifInterface.ORIENTATION_ROTATE_180?180
                            :ori==android.media.ExifInterface.ORIENTATION_ROTATE_270?270:0;
                        if(deg!=0){
                            android.graphics.Matrix m=new android.graphics.Matrix();
                            m.postRotate(deg);
                            bmp=Bitmap.createBitmap(bmp,0,0,bmp.getWidth(),bmp.getHeight(),m,true);
                        }
                    }catch(Exception ignored){}
                    int side=Math.min(bmp.getWidth(),bmp.getHeight());
                    Bitmap sq=Bitmap.createBitmap(bmp,(bmp.getWidth()-side)/2,
                        (bmp.getHeight()-side)/2,side,side);
                    Bitmap small=Bitmap.createScaledBitmap(sq,512,512,true);
                    try(java.io.FileOutputStream out=
                            new java.io.FileOutputStream(profilePhotoFile())){
                        small.compress(Bitmap.CompressFormat.JPEG,88,out);
                    }
                    runOnUiThread(()->{ profileBmpCache=null; markProfileDirty();
                        show("More"); toast("Profile photo updated"); });
                }catch(Exception e){
                    runOnUiThread(()->toast("Could not use that photo"));
                }
            }).start();
            return;
        }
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
                driveStatusView.setTextColor(Ui.SAGE_TEXT);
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
