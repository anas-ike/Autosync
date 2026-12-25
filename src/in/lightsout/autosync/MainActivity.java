package in.lightsout.autosync;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
    static final int BG=0xFF0B100F, CARD=0xFF161D1B, CARD2=0xFF1E2825,
        TEAL=0xFF5EEAD4, TEALD=0xFF0F766E, TEXT=0xFFF2F5F4, MUTED=0xFF9DB3AD, RED=0xFFFCA5A5;
    private Store store; private LinearLayout root, content, nav;
    private String tab="Overview";
    private Models.Pair draftPair; private Models.Account draftAccount;
    private EditText remotePathField; private TextView localFolderView, driveStatusView;
    private BroadcastReceiver syncDone;
    private static final int REQ_TREE=10, REQ_KEY=11, REQ_NOTIF=12, REQ_DRIVE=13;
    static final int REQ_GOOGLE_CONSENT=14;

    protected void onCreate(Bundle b){
        super.onCreate(b);
        store=new Store(this);
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());
            return insets;
        });
        content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(this); scroll.addView(content);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        nav=new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF101614); nav.setPadding(dp(8),dp(6),dp(8),dp(8));
        root.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        setContentView(root);
        buildNav(); show("Overview");
        handleOAuth(getIntent());
        syncDone=new BroadcastReceiver(){
            public void onReceive(Context c,Intent i){ show(tab); }
        };
        IntentFilter f=new IntentFilter("in.lightsout.autosync.SYNC_DONE");
        if(Build.VERSION.SDK_INT>=33) registerReceiver(syncDone,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(syncDone,f);
        Scheduler.apply(this);
    }
    protected void onDestroy(){ try{ unregisterReceiver(syncDone); }catch(Exception ignored){} super.onDestroy(); }
    protected void onNewIntent(Intent i){ super.onNewIntent(i); setIntent(i); handleOAuth(i); }

    int dp(int v){ return (int)(v*getResources().getDisplayMetrics().density); }
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if(bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    GradientDrawable round(int color,int radius){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    LinearLayout card(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD,20)); c.setPadding(dp(18),dp(16),dp(18),dp(16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(14),dp(7),dp(14),dp(7)); c.setLayoutParams(lp);
        return c;
    }
    Button button(String label,boolean primary){
        Button b=new Button(this); b.setText(label); b.setAllCaps(false); b.setTextSize(15);
        b.setTextColor(primary?0xFF06231E:TEAL);
        b.setBackground(round(primary?TEAL:CARD2,28));
        b.setPadding(dp(20),dp(10),dp(20),dp(10));
        return b;
    }
    EditText input(String hint,String value,boolean password){
        EditText e=new EditText(this); e.setHint(hint); e.setText(value==null?"":value);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setTextSize(15);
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
                TextView t=(TextView)super.getView(pos,v,parent); t.setTextColor(TEXT); t.setTextSize(15); return t;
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
    CheckBox check(String label,boolean value){
        CheckBox c=new CheckBox(this); c.setText(label); c.setChecked(value);
        c.setTextColor(TEXT); c.setTextSize(15); c.setPadding(dp(4),dp(7),0,dp(7));
        return c;
    }
    LinearLayout row(View... views){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        for(View v:views) r.addView(v);
        return r;
    }
    void addRow(LinearLayout parent,String label,String value){
        LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0,dp(3),0,dp(3));
        TextView l=text(label,14,MUTED,false);
        TextView v=text(value,14,TEXT,false); v.setGravity(Gravity.END);
        r.addView(l,new LinearLayout.LayoutParams(0,-2,1f));
        r.addView(v,new LinearLayout.LayoutParams(0,-2,1.4f));
        parent.addView(r);
    }
    void toast(String m){ Toast.makeText(this,m,Toast.LENGTH_LONG).show(); }
    void header(String title,String subtitle){
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(18),dp(16),dp(18),dp(4));
        h.addView(text(title,30,TEAL,true));
        if(subtitle!=null) h.addView(text(subtitle,13,MUTED,false));
        content.addView(h);
    }
    void buildNav(){
        nav.removeAllViews();
        String[][] items={{"▦","Overview"},{"⇄","Activity"},{"🗂","Folders"},{"•••","More"}};
        for(String[] it:items){
            LinearLayout cell=new LinearLayout(this); cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER); cell.setPadding(0,dp(6),0,dp(6));
            boolean active=tab.equals(it[1]);
            if(active) cell.setBackground(round(0xFF24423C,24));
            TextView icon=text(it[0],17,active?TEAL:MUTED,true); icon.setGravity(Gravity.CENTER);
            TextView label=text(it[1],12,active?TEXT:MUTED,active); label.setGravity(Gravity.CENTER);
            cell.addView(icon); cell.addView(label);
            cell.setOnClickListener(v->show(it[1]));
            nav.addView(cell,new LinearLayout.LayoutParams(0,-2,1f));
        }
    }
    void show(String t){
        tab=t; buildNav(); content.removeAllViews();
        switch(t){
            case "Activity": activityScreen(); break;
            case "Folders": foldersScreen(); break;
            case "More": moreScreen(); break;
            default: overviewScreen();
        }
    }
    static String fmtBytes(long b){
        if(b<0) return "—";
        String[] u={"B","KB","MB","GB","TB"}; double v=b; int i=0;
        while(v>=1024&&i<u.length-1){ v/=1024; i++; }
        return String.format(Locale.US,i==0?"%.0f %s":"%.2f %s",v,u[i]);
    }
    static String fmtTime(long ms){
        if(ms<=0) return "—";
        return new SimpleDateFormat("EEE hh:mm a",Locale.US).format(new Date(ms));
    }

    void overviewScreen(){
        header("Autosync","File sync & backup");
        JSONObject st=store.status();
        Models.Settings s=store.settings();
        List<Models.Pair> pairs=store.pairs();
        long enabled=pairs.stream().filter(p->p.enabled).count();

        LinearLayout c=card(); c.addView(text("Sync status",20,TEXT,true));
        addRow(c,"Last sync",fmtTime(st.optLong("lastStart")));
        addRow(c,"ended at",fmtTime(st.optLong("lastEnd")));
        addRow(c,"Duration",st.optLong("durationSec")+" seconds");
        addRow(c,"Status",SyncService.isRunning()?"Syncing…":st.optString("state","Ready"));
        addRow(c,"Sync scheduled",s.autosync?("every "+s.intervalMinutes+" min"):"(autosync disabled)");
        content.addView(c);
        if(SyncService.isRunning()){
            int df=st.optInt("progDoneFiles"), tf=st.optInt("progTotalFiles");
            long db=st.optLong("progDoneBytes"), tb=st.optLong("progTotalBytes");
            LinearLayout pc=card(); pc.addView(text("Sync progress",20,TEXT,true));
            addRow(pc,"Files",df+" / "+tf+" done • "+Math.max(0,tf-df)+" left");
            addRow(pc,"Data",fmtBytes(db)+" / "+fmtBytes(tb));
            addRow(pc,"Remaining",fmtBytes(Math.max(0,tb-db))+" left");
            addRow(pc,"Already synced (skip)",st.optInt("progSkipped")+" files");
            String cur=st.optString("progCurrent","");
            if(!cur.isEmpty()) addRow(pc,"Current file",cur);
            ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(Math.max(1,tf)); bar.setProgress(df);
            LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-1,dp(10));
            blp.setMargins(0,dp(8),0,dp(4)); bar.setLayoutParams(blp); pc.addView(bar);
            content.addView(pc);
            content.postDelayed(()->{ if(tab.equals("Overview")&&SyncService.isRunning()) show("Overview"); },1000);
        }

        if(enabled==0){
            LinearLayout w=card();
            TextView t=text("No folder pair configured and enabled. Nothing to sync.",15,RED,false);
            t.setGravity(Gravity.CENTER); w.addView(t);
            Button add=button("＋  Add folder pair",true);
            add.setOnClickListener(v->pairForm(null));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.setMargins(0,dp(10),0,0); add.setLayoutParams(lp); w.addView(add);
            content.addView(w);
        }
        String errs=st.optString("errors","");
        if(!errs.isEmpty()){
            LinearLayout w=card();
            w.addView(text("Last sync errors",16,RED,true));
            w.addView(text(errs.trim(),13,MUTED,false));
            content.addView(w);
        }
        LinearLayout rc=card(); rc.addView(text("Recent changes",20,TEXT,true));
        addRow(rc,"Upload",st.optInt("uploaded")+" files / "+fmtBytes(st.optLong("bytesUp")));
        addRow(rc,"Download",st.optInt("downloaded")+" files / "+fmtBytes(st.optLong("bytesDown")));
        addRow(rc,"Deleted in device",st.optInt("deletedLocal")+" files");
        addRow(rc,"Deleted in cloud storage",st.optInt("deletedRemote")+" files");
        addRow(rc,"Skipped (already synced)",st.optInt("skipped")+" files / "+fmtBytes(st.optLong("skippedBytes")));
        content.addView(rc);

        List<Models.Account> accounts=store.accounts();
        if(accounts.isEmpty()){
            LinearLayout w=card();
            w.addView(text("Cloud storage",20,TEXT,true));
            w.addView(text("No account connected yet.",14,MUTED,false));
            Button add=button("＋  Add account",true);
            add.setOnClickListener(v->providerPicker());
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.setMargins(0,dp(10),0,0); add.setLayoutParams(lp); w.addView(add);
            content.addView(w);
        }
        for(Models.Account a:accounts){
            LinearLayout w=card();
            w.addView(text("Cloud storage",20,TEXT,true));
            TextView p=text(a.provider,16,TEXT,true); p.setGravity(Gravity.CENTER); w.addView(p);
            String info=st.optString("accountInfo_"+a.id,"");
            TextView who=text(info.isEmpty()?a.label():info,14,MUTED,false);
            who.setGravity(Gravity.CENTER); w.addView(who);
            String q=st.optString("quota_"+a.id,"");
            if(q.contains(":")){
                String[] parts=q.split(":");
                long used=Long.parseLong(parts[0]), total=Long.parseLong(parts[1]);
                if(used>=0) addRow(w,"Storage used",fmtBytes(used)
                    +(total>0?" ("+Math.round(used*100.0/total)+"%)":""));
                if(total>0){
                    addRow(w,"Storage available",fmtBytes(Math.max(0,total-used))
                        +" ("+Math.round(Math.max(0,total-used)*100.0/total)+"%)");
                    addRow(w,"Storage quota",fmtBytes(total));
                }
            } else {
                addRow(w,"Storage","sync once to read quota");
            }
            content.addView(w);
        }
        LinearLayout btnRow=new LinearLayout(this);
        btnRow.setGravity(Gravity.END); btnRow.setPadding(dp(14),dp(8),dp(14),dp(18));
        Button sync=button("⟳   Sync",true); sync.setTextSize(17);
        sync.setOnClickListener(v->startSync());
        btnRow.addView(sync); content.addView(btnRow);
    }
    void startSync(){
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},REQ_NOTIF);
        }
        Scheduler.startSync(this);
        toast("Sync started");
        content.postDelayed(()->show("Overview"),600);
    }

    void activityScreen(){
        header("Activity","Sync history");
        LinearLayout c=card();
        String h=store.history();
        TextView t=text(h.isEmpty()?"No sync activity yet.":h,13,TEXT,false);
        t.setTypeface(Typeface.MONOSPACE); c.addView(t);
        content.addView(c);
        LinearLayout r=new LinearLayout(this); r.setPadding(dp(14),dp(4),dp(14),dp(18));
        Button clear=button("Clear history",false);
        clear.setOnClickListener(v->{ store.clearHistory(); show("Activity"); });
        Models.Settings s=store.settings();
        Button hide=button(s.hideExclusions?"Show file exclusions":"Hide file exclusions",false);
        hide.setOnClickListener(v->{
            Models.Settings ns=store.settings(); ns.hideExclusions=!ns.hideExclusions;
            store.saveSettings(ns); show("Activity");
        });
        r.addView(clear); Space sp=new Space(this); r.addView(sp,new LinearLayout.LayoutParams(dp(10),1));
        r.addView(hide); content.addView(r);
    }

    void foldersScreen(){
        header("Folders","Folder pairs");
        List<Models.Pair> pairs=store.pairs();
        if(pairs.isEmpty()){
            LinearLayout c=card();
            c.addView(text("No folder pairs yet.",15,MUTED,false));
            c.addView(text("Pair a folder in this device with a folder in cloud storage.",13,MUTED,false));
            content.addView(c);
        }
        for(Models.Pair p:pairs){
            Models.Account a=store.account(p.accountId);
            LinearLayout c=card();
            LinearLayout top=row(text(p.name.isEmpty()?"Folder pair":p.name,17,TEXT,true));
            Switch sw=new Switch(this); sw.setChecked(p.enabled);
            sw.setOnCheckedChangeListener((v,on)->{
                List<Models.Pair> l=store.pairs();
                for(Models.Pair x:l) if(x.id.equals(p.id)) x.enabled=on;
                store.savePairs(l);
            });
            top.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
            top.addView(sw); c.addView(top);
            c.addView(text("📱 "+(p.localName.isEmpty()?p.localUri:p.localName),13,MUTED,false));
            c.addView(text("☁ "+(a==null?"(account missing)":a.provider)+"  "+p.remotePath,13,MUTED,false));
            c.addView(text("Method: "+p.method+(p.instantUpload?"  •  instant upload":""),13,TEAL,false));
            LinearLayout btns=new LinearLayout(this); btns.setPadding(0,dp(8),0,0);
            Button edit=button("Edit",false); edit.setOnClickListener(v->pairForm(p));
            Button del=button("Delete",false);
            del.setOnClickListener(v->new AlertDialog.Builder(this)
                .setTitle("Delete folder pair?").setMessage("Files are not deleted, only this pairing.")
                .setPositiveButton("Delete",(d,w)->{
                    List<Models.Pair> l=store.pairs(); l.removeIf(x->x.id.equals(p.id));
                    store.savePairs(l); show("Folders");
                }).setNegativeButton("Cancel",null).show());
            Button scan=button("🔍 Scan",false); scan.setOnClickListener(v->scanPairDialog(p));
            btns.addView(edit); btns.addView(new Space(this),new LinearLayout.LayoutParams(dp(10),1));
            btns.addView(scan); btns.addView(new Space(this),new LinearLayout.LayoutParams(dp(10),1));
            btns.addView(del); c.addView(btns);
            content.addView(c);
        }
        LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.END);
        r.setPadding(dp(14),dp(8),dp(14),dp(18));
        Button add=button("＋  Add folder pair",true);
        add.setOnClickListener(v->pairForm(null));
        r.addView(add); content.addView(r);
    }

    void pairForm(Models.Pair existing){
        List<Models.Account> accounts=store.accounts();
        if(accounts.isEmpty()){
            toast("Add a cloud account first");
            providerPicker(); return;
        }
        tab="Folders"; buildNav(); content.removeAllViews();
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
        Button browse=button("Browse remote folders",false);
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
        CheckBox exHidden=check("Exclude hidden files",draftPair.excludeHidden); c.addView(exHidden);
        CheckBox exSub=check("Exclude subfolders",draftPair.excludeSubfolders); c.addView(exSub);
        CheckBox delEmpty=check("Delete empty subfolders",draftPair.deleteEmpty); c.addView(delEmpty);
        CheckBox instant=check("Instant upload",draftPair.instantUpload); c.addView(instant);
        CheckBox byName=check("Select files by name",draftPair.selectByName); c.addView(byName);
        EditText inc=input("Include patterns, one per line (e.g. *.jpg)",draftPair.includePatterns,false);
        inc.setMinLines(2); c.addView(inc);
        EditText exc=input("Exclude patterns, one per line (e.g. *.tmp)",draftPair.excludePatterns,false);
        exc.setMinLines(2); c.addView(exc);
        CheckBox useDef=check("Use default sync options",draftPair.useDefaults); c.addView(useDef);
        c.addView(text("Default sync options are set in More → Settings.",12,MUTED,false));
        LinearLayout en=row(text("Folder pair enabled",15,TEXT,false));
        Switch enabled=new Switch(this); enabled.setChecked(draftPair.enabled);
        en.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f)); en.addView(enabled);
        c.addView(en);
        content.addView(c);

        Button scanBtn=button("🔍  Scan / preview — see what's already in cloud",true);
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
            if(draftPair.instantUpload) Scheduler.instant(this);
            toast("Folder pair saved"); show("Folders");
        });
        r.addView(cancel); r.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f)); r.addView(save);
        content.addView(r);
    }

    void scanPairDialog(Models.Pair p){
        AlertDialog dlg=new AlertDialog.Builder(this)
            .setTitle("Scanning…").setMessage("Checking local folder and cloud — what's already there will be skipped.")
            .setNegativeButton("Cancel",null).create();
        dlg.show();
        new Thread(()->{
            try{
                SyncEngine.Plan plan=new SyncEngine(this,null).scanPair(p);
                runOnUiThread(()->{
                    dlg.dismiss();
                    ScrollView sv=new ScrollView(this);
                    TextView t=text(plan.text(),14,TEXT,false); t.setPadding(dp(20),dp(12),dp(20),dp(12));
                    sv.addView(t);
                    new AlertDialog.Builder(this)
                        .setTitle("Scan preview — "+(p.name.isEmpty()?"Folder pair":p.name))
                        .setView(sv).setPositiveButton("OK",null).show();
                });
            }catch(Exception e){
                runOnUiThread(()->{ dlg.dismiss(); toast("Scan failed: "+e.getMessage()); });
            }
        }).start();
    }
    void remoteBrowser(Models.Account account,String start){
        String current=Remote.norm(start==null||start.isEmpty()?"/":start);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle("Loading "+current+" …")
            .setNegativeButton("Cancel",null).create();
        dlg.show();
        new Thread(()->{
            Remote remote=null;
            try{
                remote=SyncEngine.remoteFor(account,store); remote.connect();
                List<Remote.Entry> entries=remote.list(current);
                List<String> folders=new ArrayList<>();
                for(Remote.Entry e:entries) if(e.dir) folders.add(e.path);
                Collections.sort(folders);
                runOnUiThread(()->{
                    dlg.dismiss();
                    List<String> items=new ArrayList<>();
                    items.add("✓  Use this folder: "+current);
                    items.add("＋  Create new folder here");
                    if(!current.equals("/")) items.add("⬆  .. (parent)");
                    items.addAll(folders);
                    new AlertDialog.Builder(this).setTitle(current)
                        .setItems(items.toArray(new String[0]),(d,which)->{
                            if(which==0){
                                if(remotePathField!=null) remotePathField.setText(current);
                            } else if(which==1){
                                EditText e=input("Folder name","",false);
                                new AlertDialog.Builder(this).setTitle("New remote folder")
                                    .setView(e)
                                    .setPositiveButton("Create",(dd,w)->{
                                        String path=Remote.join(current,e.getText().toString().trim());
                                        new Thread(()->{
                                            Remote rm=null;
                                            try{ rm=SyncEngine.remoteFor(account,store); rm.connect(); rm.mkdirs(path);
                                                runOnUiThread(()->{ if(remotePathField!=null) remotePathField.setText(path);
                                                    toast("Created "+path); });
                                            }catch(Exception ex){ runOnUiThread(()->toast(ex.getMessage())); }
                                            finally{ if(rm!=null) rm.close(); }
                                        }).start();
                                    }).setNegativeButton("Cancel",null).show();
                            } else if(which==2&&!current.equals("/")){
                                remoteBrowser(account,Remote.parent(current));
                            } else {
                                int idx=which-(current.equals("/")?2:3);
                                remoteBrowser(account,folders.get(idx));
                            }
                        }).setNegativeButton("Cancel",null).show();
                });
            }catch(Exception e){
                runOnUiThread(()->{ dlg.dismiss(); toast("Browse failed: "+e.getMessage()); });
            } finally { if(remote!=null) remote.close(); }
        }).start();
    }

    void moreScreen(){
        header("More","Accounts & settings");
        LinearLayout c=card(); c.addView(text("Accounts",20,TEXT,true));
        List<Models.Account> accounts=store.accounts();
        if(accounts.isEmpty()) c.addView(text("No accounts yet.",14,MUTED,false));
        for(Models.Account a:accounts){
            LinearLayout r=row(text(a.provider+"\n"+a.label(),15,TEXT,false));
            Button test=button("Test",false);
            test.setOnClickListener(v->testAccount(a));
            Button edit=button("Edit",false);
            edit.setOnClickListener(v->accountForm(a.provider,a));
            r.addView(new Space(this),new LinearLayout.LayoutParams(0,1,1f));
            r.addView(test); r.addView(edit);
            c.addView(r);
        }
        Button add=button("＋  Add account",true);
        add.setOnClickListener(v->providerPicker());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,dp(10),0,0); add.setLayoutParams(lp); c.addView(add);
        content.addView(c);

        LinearLayout s=card(); s.addView(text("Settings",20,TEXT,true));
        Models.Settings set=store.settings();
        CheckBox autosync=check("Autosync (automatic background sync)",set.autosync); s.addView(autosync);
        s.addView(text("Autosync interval (minutes, min 15)",13,MUTED,false));
        EditText interval=input("60",String.valueOf(set.intervalMinutes),false);
        interval.setInputType(InputType.TYPE_CLASS_NUMBER); s.addView(interval);
        CheckBox wifi=check("Sync only on Wi-Fi (unmetered)",set.wifiOnly); s.addView(wifi);
        CheckBox charging=check("Sync only while charging",set.chargingOnly); s.addView(charging);
        s.addView(text("Minimum battery % for autosync",13,MUTED,false));
        EditText battery=input("15",String.valueOf(set.minBattery),false);
        battery.setInputType(InputType.TYPE_CLASS_NUMBER); s.addView(battery);
        s.addView(text("Max file size MB (0 = unlimited)",13,MUTED,false));
        EditText maxFile=input("0",String.valueOf(set.maxFileMB),false);
        maxFile.setInputType(InputType.TYPE_CLASS_NUMBER); s.addView(maxFile);
        CheckBox notify=check("Notify when sync finishes",set.notify); s.addView(notify);
        Button save=button("Save settings",true);
        save.setOnClickListener(v->{
            Models.Settings ns=new Models.Settings();
            ns.autosync=autosync.isChecked(); ns.wifiOnly=wifi.isChecked();
            ns.chargingOnly=charging.isChecked(); ns.notify=notify.isChecked();
            ns.hideExclusions=store.settings().hideExclusions;
            try{ ns.intervalMinutes=Math.max(15,Integer.parseInt(interval.getText().toString())); }catch(Exception ignored){}
            try{ ns.minBattery=Integer.parseInt(battery.getText().toString()); }catch(Exception ignored){}
            try{ ns.maxFileMB=Long.parseLong(maxFile.getText().toString()); }catch(Exception ignored){}
            store.saveSettings(ns); Scheduler.apply(this);
            toast("Settings saved");
        });
        s.addView(save);
        content.addView(s);

        LinearLayout about=card(); about.addView(text("About",20,TEXT,true));
        about.addView(text("Lights Autosync 1.0.4 — original lightweight clone of the Autosync concept.\n"
            +"• No broad storage permission: local folders use Android's folder picker (SAF).\n"
            +"• Passwords & tokens are encrypted with Android Keystore.\n"
            +"• Google Drive: choose your Google account on the device and allow access — direct connection, no Client ID. Other cloud providers use your own OAuth client ID.\n"
            +"• Manual sync ignores Wi-Fi/battery limits; autosync respects them.",13,MUTED,false));
        Button guide=button("Open Autosync user guide",false);
        guide.setOnClickListener(v->startActivity(new Intent(Intent.ACTION_VIEW,
            Uri.parse("https://metactrl.com/autosync/userguide/"))));
        about.addView(guide);
        content.addView(about);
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
                runOnUiThread(()->{ toast("Connected: "+info); show("More"); });
            }catch(Exception e){
                runOnUiThread(()->toast("Failed: "+e.getMessage()));
            } finally { if(r!=null) r.close(); }
        }).start();
    }
    void providerPicker(){
        tab="More"; buildNav(); content.removeAllViews();
        header("Add account","Choose storage service");
        LinearLayout c=card();
        for(String p:Models.PROVIDERS){
            TextView t=text(p,17,TEXT,false);
            t.setPadding(dp(6),dp(14),dp(6),dp(14));
            t.setOnClickListener(v->accountForm(p,null));
            c.addView(t);
            View div=new View(this); div.setBackgroundColor(0xFF2A3532);
            c.addView(div,new LinearLayout.LayoutParams(-1,1));
        }
        content.addView(c);
    }

    void accountForm(String provider,Models.Account existing){
        tab="More"; buildNav(); content.removeAllViews();
        draftAccount=existing==null?new Models.Account():existing;
        draftAccount.provider=provider;
        header(provider+" account",existing==null?"Connect":"Edit");
        LinearLayout c=card();
        EditText name=input("Account name (optional)",draftAccount.name,false); c.addView(name);
        EditText server=null,port=null,path=null,domain=null,user=null,pass=null;
        EditText clientId=null,clientSecret=null,accessTok=null,refreshTok=null;
        Spinner authMode=null;
        Button keyBtn=null;
        if(Models.isOAuth(provider)){
            if(provider.equals("Google Drive")){
                c.addView(text("Connect your Google Drive account directly — choose the account "
                    +"on this device and allow access. Full Drive sync, no Client ID needed.",14,TEXT,false));
                boolean direct=!draftAccount.googleAccount.isEmpty();
                driveStatusView=text(direct?"Connected: "+draftAccount.googleAccount+" ✓"
                    :(!draftAccount.treeUri.isEmpty()?"Drive folder selected ✓":"Not connected yet."),14,
                    (direct||!draftAccount.treeUri.isEmpty())?TEAL:RED,false);
                c.addView(driveStatusView);
                Button directBtn=button("Connect Google Drive account",true);
                directBtn.setOnClickListener(v->connectGoogleDirect());
                c.addView(directBtn);
                c.addView(text("Alternative: sync only one Drive folder through Android's folder picker.",13,MUTED,false));
                Button pick=button("Choose Drive folder (picker)",false);
                pick.setOnClickListener(v->{
                    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        |Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(i,REQ_DRIVE);
                });
                c.addView(pick);
                c.addView(text("Advanced (optional): direct Drive API with your own OAuth client ID. "
                    +"Register redirect URI: lightsautosync://oauth",13,MUTED,false));
            } else {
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
            Button del=button("Delete",false);
            del.setOnClickListener(v->new AlertDialog.Builder(this)
                .setTitle("Delete account?").setMessage("Folder pairs using it will stop syncing.")
                .setPositiveButton("Delete",(d,w)->{
                    List<Models.Account> l=store.accounts(); l.removeIf(x->x.id.equals(existing.id));
                    store.saveAccounts(l); show("More");
                }).setNegativeButton("Cancel",null).show());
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
