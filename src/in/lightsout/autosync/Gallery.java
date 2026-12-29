package in.lightsout.autosync;

import android.app.Dialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Gallery tab: multi-account cloud browse, unified view, fast preview,
    downloads, and same-provider backup pools with cloud manifest. */
public class Gallery {
    static final int REQ_POOL_TREE=21, REQ_RESTORE_TREE=22;
    final MainActivity act; final Store store;
    LinearLayout content;
    final ExecutorService exec=Executors.newFixedThreadPool(8);
    final ExecutorService streamExec=Executors.newFixedThreadPool(4);
    final Map<String,List<Item>> listingCache=new ConcurrentHashMap<>();
    final Map<String,Float> aspects=new ConcurrentHashMap<>();
    final Handler uiHandler=new Handler(Looper.getMainLooper());
    boolean aspectRenderPending=false;
    final android.util.LruCache<String,Bitmap> memCache=
        new android.util.LruCache<String,Bitmap>(24*1024*1024){
            protected int sizeOf(String k,Bitmap b){ return b.getByteCount(); } };
    // view state
    String mode="accounts"; // accounts|browse|unified|backup
    Models.Account browseAccount; String browsePath="/";
    List<Item> items=new ArrayList<>(); String search="";
    boolean grid=true; boolean loading=false; String loadError=null;
    Models.Pool activePool; JSONObject activeManifest; boolean poolDeleted=false;
    String backupPath="/";
    // pool setup draft
    String draftPoolUri="", draftPoolName="", draftPoolLocal="";
    Models.Pool restorePool; JSONObject restoreManifest;
    final java.util.Set<String> poolBusy=java.util.Collections.synchronizedSet(new HashSet<>());
    boolean poolSetupActive=false, backupFromFolders=false;

    static class Item {
        Models.Account account; Remote.Entry entry; String rel; // backup rel path
        Item(Models.Account a,Remote.Entry e){account=a;entry=e;}
        String name(){ return rel!=null?Remote.name(rel):entry.name(); }
    }

    Gallery(MainActivity a){ act=a; store=new Store(a); grid=!store.get("galleryList").equals("1");
        try{ JSONObject o=new JSONObject(store.get("galleryAspects"));
            Iterator<String> k=o.keys(); while(k.hasNext()){ String key=k.next();
                aspects.put(key,(float)o.optDouble(key,1)); } }catch(Exception ignored){} }
    void saveAspect(String key,float ar){
        if(ar<=0||Float.isNaN(ar)) return;
        Float old=aspects.put(key,ar);
        if(old!=null&&Math.abs(old-ar)<0.03f) return;
        try{ JSONObject o=new JSONObject();
            int n=0; for(Map.Entry<String,Float> e:aspects.entrySet()){
                if(++n>800) break; o.put(e.getKey(),e.getValue().doubleValue()); }
            store.put("galleryAspects",o.toString()); }catch(Exception ignored){}
        if(grid&&!aspectRenderPending){ aspectRenderPending=true;
            uiHandler.postDelayed(()->{ aspectRenderPending=false;
                if(itemsBox!=null&&!loading) renderItems(); },450); }
    }
    float aspectOf(Item it){
        if(it.entry.width>0&&it.entry.height>0)
            return (float)it.entry.width/it.entry.height;
        Float a=aspects.get(itemKey(it)); if(a!=null&&a>0) return a;
        return isVideo(it.name().toLowerCase(Locale.US))?0.75f:1f;
    }

    int dp(int v){ return act.dp(v); }
    TextView text(String s,int sz,int c,boolean b){ return act.text(s,sz,c,b); }

    // ---------------- entry ----------------
    void screen(LinearLayout c){
        content=c; act.content=c;
        act.appHead("Gallery · Connected clouds",act.profileName(),store.accounts().size()+" accounts");
        if(mode.equals("browse")&&browseAccount!=null){ browseScreen(); return; }
        if(mode.equals("unified")){ unifiedScreen(); return; }
        if(mode.equals("backup")&&activeManifest!=null){ backupScreen(); return; }
        accountsScreen();
    }
    void rebuild(){ act.buildPage(1); }
    /** Device back inside Gallery. Returns false at accounts root so
        MainActivity falls back to Home. Folder levels render from the
        listing cache instantly (loadBrowse), no spinner on return. */
    boolean handleBack(){
        if(mode.equals("browse")&&browseAccount!=null){
            if(browsePath.equals("/")){ mode="accounts"; rebuild(); }
            else { browsePath=Remote.parent(browsePath); loadBrowse(); }
            return true;
        }
        if(mode.equals("unified")){ mode="accounts"; rebuild(); return true; }
        if(mode.equals("backup")&&activeManifest!=null){
            if(backupPath.equals("/")){ mode="accounts";
                if(backupFromFolders){ backupFromFolders=false; act.show("Folders"); }
                else rebuild(); }
            else { backupPath=Remote.parent(backupPath); rebuild(); }
            return true;
        }
        return false;
    }

    Set<String> selectedIds(){
        Set<String> s=new HashSet<>();
        String v=store.get("galleryAccounts");
        if(!v.isEmpty()) s.addAll(Arrays.asList(v.split(",")));
        if(s.isEmpty()) for(Models.Account a:store.accounts()) s.add(a.id);
        return s;
    }
    void saveSelected(Set<String> s){ store.put("galleryAccounts",String.join(",",s)); }

    void accountsScreen(){
        List<Models.Account> accounts=store.accounts();
        Set<String> sel=selectedIds();
        act.sectionRow("Connected clouds",accounts.size()+" accounts",null);
        if(accounts.isEmpty()){
            LinearLayout card=act.card();
            card.addView(text("No cloud connected yet.",15,MainActivity.TEXT,true));
            card.addView(text("Add an account in More — multiple accounts of the same provider are supported.",14,MainActivity.MUTED,false));
            Button add=act.terraButton("Add account");
            add.setOnClickListener(v->act.providerPicker());
            card.addView(add); content.addView(card);
        }
        JSONObject st=store.status();
        int i=0;
        for(Models.Account a:accounts){
            final Models.Account acc=a; final int idx=i++;
            LinearLayout card=act.card();
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.topMargin=idx==0?0:dp(10); card.setLayoutParams(lp);
            LinearLayout row=new LinearLayout(act); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(act.iconTile(Ui.IconView.CLOUD,Ui.accentTextAt(idx),Ui.tintAt(idx),48,24,16));
            LinearLayout who=new LinearLayout(act); who.setOrientation(LinearLayout.VERTICAL);
            who.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
            ((LinearLayout.LayoutParams)who.getLayoutParams()).leftMargin=dp(12);
            who.addView(text(acc.provider,16,MainActivity.TEXT,true));
            who.addView(text(MainActivity.maskEmail(acc.label()),13,MainActivity.MUTED,false));
            long[] q=act.quotaOf(st,acc);
            if(q[0]>=0) who.addView(text(MainActivity.fmtBytes(q[0])
                +(q[1]>0?" of "+MainActivity.fmtBytes(q[1]):" used"),12,Ui.TERRA_TEXT,true));
            row.addView(who);
            CheckBox cb=new CheckBox(act); cb.setChecked(sel.contains(acc.id));
            cb.setContentDescription("Include "+acc.provider+" in unified gallery");
            cb.setOnCheckedChangeListener((v,on)->{
                Set<String> s=selectedIds(); if(on)s.add(acc.id); else s.remove(acc.id);
                saveSelected(s);
            });
            row.addView(cb);
            card.addView(row);
            TextView hint=text("Tap to browse folders and files",12,Ui.TERRA_TEXT,true);
            hint.setPadding(0,dp(8),0,0); card.addView(hint);
            card.setOnClickListener(v->{
                if(acc.provider.equals("MEGA")){ act.infoDialog("MEGA",
                    "MEGA needs its native SDK and end-to-end crypto, not in this build yet."); return; }
                browseAccount=acc; browsePath="/"; mode="browse"; search=""; loadBrowse();
            });
            content.addView(card);
        }
        if(!accounts.isEmpty()){
            Button uni=act.terraButton("Open unified gallery ("+sel.size()+" selected)");
            LinearLayout.LayoutParams ulp=new LinearLayout.LayoutParams(-1,-2);
            ulp.topMargin=dp(14); uni.setLayoutParams(ulp);
            uni.setOnClickListener(v->{ mode="unified"; search=""; loadUnified(); });
            content.addView(uni);
        }
        // Backups: Gallery is preview/restore only. Pool setup and
        // management live in the Folders tab.
        poolsSection(false);
    }

    void refreshPools(){
        if(act.isFoldersTab()) act.buildPage(3); else rebuild();
    }
    /** Backup pools list. manage=true (Folders tab): create/back up/
        delete/reconnect. manage=false (Gallery): preview + restore only. */
    void poolsSection(boolean manage){
        act.sectionRow(manage?"Backup pools":"Backups",
            manage?"Pool":"Preview",manage?()->poolSetup():null);
        List<Models.Pool> pools=store.pools();
        if(pools.isEmpty())
            content.addView(text(manage
                ?"No backup pool yet. Pool = one device folder backed up across multiple accounts of the same provider — fill one, overflow to the next."
                :"No backup pool yet. Create one in the Folders tab — preview and restore live here.",
                14,MainActivity.MUTED,false));
        for(Models.Pool p:pools) content.addView(poolCard(p,false,manage));
        if(manage){
            Button create=act.button("+ Create backup pool",false);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2);
            clp.topMargin=dp(12); create.setLayoutParams(clp);
            create.setOnClickListener(v->poolSetup());
            content.addView(create);
        }
        Button discover=act.button("Find cloud backups (deleted sets too)",false);
        LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(-1,-2);
        dlp.topMargin=dp(8); discover.setLayoutParams(dlp);
        discover.setOnClickListener(v->discoverBackups(true));
        content.addView(discover);
        for(JSONObject m:discoveredManifests()){
            String pid=m.optString("poolId");
            boolean local=false; for(Models.Pool p:pools) if(p.id.equals(pid)) local=true;
            if(!local) content.addView(poolCard(poolFromManifest(m),true,manage));
        }
    }
    LinearLayout poolCard(Models.Pool p,boolean deleted,boolean manage){
        LinearLayout card=act.card();
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(10); card.setLayoutParams(lp);
        card.addView(text(p.name.isEmpty()?"Backup pool":p.name,16,MainActivity.TEXT,true));
        card.addView(text(p.provider+" · "+p.accountIds.size()+" accounts · "
            +(p.localName.isEmpty()?"device folder not set":p.localName)
            +(deleted?"\nBackup set deleted — cloud copy kept":""),13,MainActivity.MUTED,false));
        // per-account fill bars from cached quota
        JSONObject st=store.status();
        for(String aid:p.accountIds){
            Models.Account a=store.account(aid); if(a==null) continue;
            long[] q=act.quotaOf(st,a);
            card.addView(text(MainActivity.maskEmail(a.label())+"  "
                +(q[0]>=0?MainActivity.fmtBytes(q[0])+(q[1]>0?" / "+MainActivity.fmtBytes(q[1]):""):"quota unknown"),
                12,MainActivity.MUTED,false));
            if(q[0]>=0&&q[1]>0) card.addView(bar((float)q[0]/q[1],Ui.TERRA));
        }
        LinearLayout actions=new LinearLayout(act); actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0,dp(10),0,0);
        Button open=act.terraButton("Preview backup");
        open.setOnClickListener(v->{ backupFromFolders=manage;
            if(manage) act.show("Gallery");
            openBackup(p,null,deleted); });
        actions.addView(open,new LinearLayout.LayoutParams(0,-2,1f));
        if(manage){
            boolean busy=poolBusy.contains(p.id);
            Button sync=act.button(busy?"Backing up\u2026":"Back up now",false);
            sync.setEnabled(!busy); sync.setAlpha(busy?0.55f:1f);
            sync.setOnClickListener(v->syncPool(p));
            LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,-2,1f);
            slp.leftMargin=dp(8); actions.addView(sync,slp);
        }
        card.addView(actions);
        boolean dlBusy=poolBusy.contains(p.id+":restore");
        Button dl=act.button(dlBusy?"Downloading\u2026":"Download all backup",false);
        dl.setEnabled(!dlBusy); dl.setAlpha(dlBusy?0.55f:1f);
        LinearLayout.LayoutParams dlp2=new LinearLayout.LayoutParams(-1,-2);
        dlp2.topMargin=dp(8); dl.setLayoutParams(dlp2);
        dl.setOnClickListener(v->restoreAll(p,null));
        card.addView(dl);
        card.setOnLongClickListener(v->{ poolSheet(p,deleted,manage); return true; });
        return card;
    }
    View bar(float frac,int color){
        FrameLayout track=new FrameLayout(act);
        track.setBackground(Ui.solid(act,Ui.SAND_TINT,999));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(7));
        lp.topMargin=dp(4); lp.bottomMargin=dp(6); track.setLayoutParams(lp);
        View fill=new View(act); fill.setBackground(Ui.solid(act,color,999));
        track.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->{
            int w=r-l; if(w<=0)return;
            int fw=Math.max(dp(7),Math.round(w*Math.min(1,frac)));
            if(fill.getLayoutParams()==null||fill.getLayoutParams().width!=fw)
                fill.setLayoutParams(new FrameLayout.LayoutParams(fw,dp(7)));
        });
        track.addView(fill,new FrameLayout.LayoutParams(0,dp(7)));
        return track;
    }
    Models.Pool poolFromManifest(JSONObject m){
        Models.Pool p=new Models.Pool();
        p.id=m.optString("poolId",p.id); p.name=m.optString("name","Backup");
        p.provider=m.optString("provider"); p.localName=m.optString("localName");
        JSONArray accs=m.optJSONArray("accounts");
        if(accs!=null) for(int i=0;i<accs.length();i++){
            JSONObject ao=accs.optJSONObject(i); if(ao==null)continue;
            Models.Account match=findAccount(ao.optString("accountId"),ao.optString("identity"),p.provider);
            if(match!=null&&!p.accountIds.contains(match.id)) p.accountIds.add(match.id);
        }
        return p;
    }
    Models.Account findAccount(String id,String identity,String provider){
        Models.Account a=store.account(id); if(a!=null) return a;
        for(Models.Account x:store.accounts())
            if(x.provider.equals(provider)&&(x.label().equals(identity)
                ||x.googleAccount.equals(identity)||x.username.equals(identity))) return x;
        return null;
    }

    // ---------------- browse / unified ----------------
    void topBar(String title,String sub,Runnable back){
        LinearLayout h=new LinearLayout(act); h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL); h.setPadding(0,dp(8),0,dp(10));
        Button b=act.button("‹",false); b.setMinWidth(dp(48));
        b.setOnClickListener(v->back.run()); h.addView(b);
        LinearLayout who=new LinearLayout(act); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(10); who.setLayoutParams(wlp);
        TextView t=text(title,20,MainActivity.TEXT,true); t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END); who.addView(t);
        TextView s=text(sub,13,MainActivity.MUTED,false); s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END); who.addView(s);
        h.addView(who);
        Button toggle=act.button(grid?"List":"Grid",false);
        toggle.setOnClickListener(v->{ grid=!grid; store.put("galleryList",grid?"0":"1"); rebuild(); });
        h.addView(toggle);
        content.addView(h);
        EditText q=act.input("Search files and folders",search,false);
        q.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){
                search=s.toString(); renderItemsOnly();
            }});
        content.addView(q);
    }
    LinearLayout itemsBox;
    void browseScreen(){
        topBar(Remote.name(browsePath).isEmpty()?browseAccount.provider:Remote.name(browsePath),
            browseAccount.provider+" · "+MainActivity.maskEmail(browseAccount.label())+" · "+browsePath,
            ()->{ if(browsePath.equals("/")){mode="accounts";rebuild();}
                  else {browsePath=Remote.parent(browsePath);loadBrowse();} });
        itemsBox=new LinearLayout(act); itemsBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(itemsBox); renderItems();
    }
    void unifiedScreen(){
        topBar("Unified gallery",selectedIds().size()+" accounts merged",()->{mode="accounts";rebuild();});
        itemsBox=new LinearLayout(act); itemsBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(itemsBox); renderItems();
    }

    // ---- listing cache: memory + disk, instant back/forward ----
    File listingFile(String key){
        File dir=new File(act.getCacheDir(),"listings"); dir.mkdirs();
        return new File(dir,cacheFile(key).getName()+".json");
    }
    String browseKey(Models.Account a,String p){ return "browse|"+a.id+"|"+p; }
    String unifiedKey(){ List<String> ids=new ArrayList<>(selectedIds());
        Collections.sort(ids); return "unified|"+String.join(",",ids); }
    List<Item> cachedListing(String key){
        List<Item> mem=listingCache.get(key); if(mem!=null) return mem;
        try{
            File f=listingFile(key); if(!f.exists()) return null;
            JSONObject o=new JSONObject(new String(
                java.nio.file.Files.readAllBytes(f.toPath()),"UTF-8"));
            JSONArray arr=o.optJSONArray("items"); if(arr==null) return null;
            List<Item> out=new ArrayList<>();
            for(int i=0;i<arr.length();i++){
                JSONObject x=arr.getJSONObject(i);
                Models.Account a=store.account(x.optString("acc")); if(a==null) continue;
                Remote.Entry e=new Remote.Entry(x.optString("path"),x.optBoolean("dir"),
                    x.optLong("size"),x.optLong("mtime"));
                e.id=x.optString("id"); e.mime=x.optString("mime");
                e.thumbUrl=x.optString("thumb"); e.downloadUrl=x.optString("dl");
                e.owner=x.optString("owner"); e.hash=x.optString("hash");
                e.created=x.optLong("created"); e.starred=x.optBoolean("star");
                e.shared=x.optBoolean("shared"); e.childCount=x.optInt("cc",-1);
                e.width=x.optInt("w"); e.height=x.optInt("h"); e.durationMs=x.optLong("dur");
                Item it=new Item(a,e);
                if(x.has("rel")) it.rel=x.optString("rel");
                out.add(it);
            }
            listingCache.put(key,out); return out;
        }catch(Exception e){ return null; }
    }
    void putListing(String key,List<Item> list){
        listingCache.put(key,new ArrayList<>(list));
        exec.execute(()->{ try{
            JSONArray arr=new JSONArray();
            for(Item it:list){ Remote.Entry e=it.entry; JSONObject x=new JSONObject();
                x.put("acc",it.account.id); x.put("path",e.path); x.put("dir",e.dir);
                x.put("size",e.size); x.put("mtime",e.mtime); x.put("id",e.id);
                x.put("mime",e.mime); x.put("thumb",e.thumbUrl); x.put("dl",e.downloadUrl);
                x.put("owner",e.owner); x.put("hash",e.hash); x.put("created",e.created);
                x.put("star",e.starred); x.put("shared",e.shared); x.put("cc",e.childCount);
                x.put("w",e.width); x.put("h",e.height); x.put("dur",e.durationMs);
                if(it.rel!=null) x.put("rel",it.rel);
                arr.put(x); }
            JSONObject o=new JSONObject(); o.put("t",System.currentTimeMillis());
            o.put("items",arr);
            try(FileOutputStream fo=new FileOutputStream(listingFile(key))){
                fo.write(o.toString().getBytes("UTF-8")); }
        }catch(Exception ignored){} });
    }
    String signature(List<Item> list){
        StringBuilder b=new StringBuilder();
        for(Item it:list) b.append(it.account.id).append('|').append(it.entry.path)
            .append('|').append(it.entry.size).append('|').append(it.entry.mtime)
            .append('|').append(it.entry.dir).append(';');
        return b.toString();
    }
    void invalidateListings(String accountId){
        for(String k:new ArrayList<>(listingCache.keySet()))
            if(k.contains(accountId)||k.startsWith("unified|")){
                listingCache.remove(k); listingFile(k).delete(); }
    }
    void prefetchFolders(Models.Account acc,List<Item> list){
        int n=0;
        for(Item it:list){
            if(n>=12) break;
            if(it.entry.dir&&cachedListing(browseKey(acc,it.entry.path))==null){
                n++; final String p=it.entry.path;
                exec.execute(()->{ Remote r=null;
                    try{ r=SyncEngine.remoteFor(acc,store); r.connect();
                        List<Remote.Entry> sub=r.list(p);
                        sub.sort((x,y)->x.dir!=y.dir?(x.dir?-1:1)
                            :x.name().compareToIgnoreCase(y.name()));
                        List<Item> out=new ArrayList<>();
                        for(Remote.Entry e:sub) out.add(new Item(acc,e));
                        putListing(browseKey(acc,p),out);
                    }catch(Exception ignored){} finally { if(r!=null)r.close(); } });
            }
        }
        int m=0;
        for(Item it:list){ if(m>=24)break;
            if(!it.entry.dir&&isMedia(it.name().toLowerCase(Locale.US))){
                m++; loadThumb(it,new ImageView(act),480); } }
    }
    void loadBrowse(){
        final Models.Account acc=browseAccount; final String path=browsePath;
        List<Item> cached=cachedListing(browseKey(acc,path));
        if(cached!=null){ // instant render, refresh silently behind
            items=new ArrayList<>(cached); loading=false; loadError=null; rebuild();
        } else { loading=true; loadError=null; items=new ArrayList<>(); rebuild(); }
        final boolean hadCache=cached!=null;
        exec.execute(()->{
            Remote r=null;
            try{
                r=SyncEngine.remoteFor(acc,store); r.connect();
                List<Remote.Entry> list=r.list(path);
                list.sort((x,y)->x.dir!=y.dir?(x.dir?-1:1):x.name().compareToIgnoreCase(y.name()));
                List<Item> out=new ArrayList<>();
                for(Remote.Entry e:list) out.add(new Item(acc,e));
                List<Item> prev=cachedListing(browseKey(acc,path));
                boolean changed=prev==null||!signature(prev).equals(signature(out));
                putListing(browseKey(acc,path),out);
                act.runOnUiThread(()->{ if(mode.equals("browse")&&path.equals(browsePath)
                        &&acc==browseAccount){
                    if(changed||loading){ items=out; loading=false; loadError=null; renderItems(); }
                }});
                List<Remote.Entry> folders=new ArrayList<>();
                for(Remote.Entry e:list) if(e.dir&&e.childCount<0){e.metaPending=true;folders.add(e);}
                if(!folders.isEmpty()){
                    try{ r.fillChildCounts(folders); }catch(Exception ignored){}
                    for(Remote.Entry e:folders)e.metaPending=false;
                    putListing(browseKey(acc,path),out);
                    act.runOnUiThread(()->{ if(mode.equals("browse")&&path.equals(browsePath)) renderItems(); });
                }
                prefetchFolders(acc,out);
            }catch(Exception e){
                if(!hadCache) act.runOnUiThread(()->{ loading=false; loadError=plain(e); renderItems(); });
            } finally { if(r!=null)r.close(); }
        });
    }
    void loadUnified(){
        final String key=unifiedKey();
        List<Item> cached=cachedListing(key);
        if(cached!=null){ items=new ArrayList<>(cached); loading=false; loadError=null; rebuild(); }
        else { loading=true; loadError=null; items=new ArrayList<>(); rebuild(); }
        final boolean hadCache=cached!=null;
        Set<String> sel=selectedIds();
        exec.execute(()->{
            List<Item> out=Collections.synchronizedList(new ArrayList<>());
            List<Future<?>> futs=new ArrayList<>();
            for(Models.Account acc:store.accounts()){
                if(!sel.contains(acc.id)||acc.provider.equals("MEGA")) continue;
                futs.add(exec.submit(()->{
                    Remote r=null;
                    try{ r=SyncEngine.remoteFor(acc,store); r.connect();
                        int n=0;
                        for(Remote.Entry e:r.listRecursive("/")){
                            if(!e.dir) out.add(new Item(acc,e));
                            if(++n>=3000) break;
                        }
                    }catch(Exception ignored){} finally { if(r!=null)r.close(); }
                    return null;
                }));
            }
            for(Future<?> f:futs) try{f.get();}catch(Exception ignored){}
            out.sort((x,y)->Long.compare(y.entry.mtime,x.entry.mtime));
            List<Item> prev=cachedListing(key);
            boolean changed=prev==null||!signature(prev).equals(signature(out));
            putListing(key,out);
            act.runOnUiThread(()->{ if(mode.equals("unified")){
                if(changed||loading){ items=new ArrayList<>(out); loading=false; renderItems(); }
                else loading=false;
            }});
            int m=0;
            for(Item it:out){ if(m>=24)break;
                if(isMedia(it.name().toLowerCase(Locale.US))){
                    m++; loadThumb(it,new ImageView(act),480); } }
        });
    }
    String plain(Exception e){
        String m=e.getMessage()==null?e.toString():e.getMessage();
        m=m.replaceAll("(?s)<[^>]+>"," ").replaceAll("\\s+"," ").trim();
        return m.length()>180?m.substring(0,180):m;
    }
    List<Item> filtered(){
        List<Item> out=new ArrayList<>();
        String q=search.trim().toLowerCase(Locale.US);
        for(Item it:items)
            if(q.isEmpty()||it.name().toLowerCase(Locale.US).contains(q)
                ||it.entry.path.toLowerCase(Locale.US).contains(q)) out.add(it);
        return out;
    }
    void renderItemsOnly(){ if(itemsBox!=null) renderItems(); }
    void renderItems(){
        if(itemsBox==null) return;
        itemsBox.removeAllViews();
        if(loading){
            for(int i=0;i<6;i++){
                View sk=new View(act); sk.setBackground(Ui.solid(act,Ui.SAND_TINT,18));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(64));
                lp.topMargin=dp(8); sk.setLayoutParams(lp); itemsBox.addView(sk);
            }
            itemsBox.addView(text("Loading… names first, thumbnails fill in",13,MainActivity.MUTED,false));
            return;
        }
        if(loadError!=null){
            LinearLayout card=act.card();
            card.addView(text("Could not load",16,MainActivity.TEXT,true));
            card.addView(text(loadError,14,MainActivity.MUTED,false));
            Button retry=act.terraButton("Try again");
            retry.setOnClickListener(v->{ if(mode.equals("browse"))loadBrowse(); else loadUnified(); });
            card.addView(retry); itemsBox.addView(card); return;
        }
        List<Item> list=filtered();
        itemsBox.addView(text(list.size()+" items",13,Ui.TERRA_TEXT,true));
        if(list.isEmpty()){
            itemsBox.addView(text(search.isEmpty()?"Nothing here yet.":"No matches for “"+search+"”.",
                14,MainActivity.MUTED,false)); return;
        }
        if(grid){
            List<Item> folders=new ArrayList<>(), media=new ArrayList<>(), other=new ArrayList<>();
            for(Item it:list){
                if(it.entry.dir) folders.add(it);
                else if(isImage(it.name().toLowerCase(Locale.US))
                        ||isVideo(it.name().toLowerCase(Locale.US))) media.add(it);
                else other.add(it);
            }
            if(!folders.isEmpty()){
                itemsBox.addView(text("Folders",15,MainActivity.TEXT,true));
                // Vertical 2-column grid — no horizontal slider, so a
                // sideways drag can never fight the tab pager.
                for(int i=0;i<folders.size();i+=2){
                    LinearLayout fr=new LinearLayout(act);
                    fr.setOrientation(LinearLayout.HORIZONTAL);
                    fr.setPadding(0,i==0?dp(8):0,0,dp(8));
                    View c1=folderCard(folders.get(i));
                    fr.addView(c1,new LinearLayout.LayoutParams(0,-2,1f));
                    if(i+1<folders.size()){
                        View c2=folderCard(folders.get(i+1));
                        LinearLayout.LayoutParams lp2=new LinearLayout.LayoutParams(0,-2,1f);
                        lp2.leftMargin=dp(8); fr.addView(c2,lp2);
                    } else {
                        fr.addView(new Space(act),new LinearLayout.LayoutParams(0,1,1f));
                    }
                    itemsBox.addView(fr);
                }
            }
            if(!media.isEmpty()){
                if(!folders.isEmpty()) itemsBox.addView(text("Photos & videos",15,MainActivity.TEXT,true));
                // staggered 2-column masonry, portrait/landscape by aspect
                LinearLayout cols=new LinearLayout(act); cols.setOrientation(LinearLayout.HORIZONTAL);
                cols.setPadding(0,dp(8),0,0);
                LinearLayout colA=new LinearLayout(act); colA.setOrientation(LinearLayout.VERTICAL);
                LinearLayout colB=new LinearLayout(act); colB.setOrientation(LinearLayout.VERTICAL);
                cols.addView(colA,new LinearLayout.LayoutParams(0,-2,1f));
                Space gap=new Space(act); cols.addView(gap,new LinearLayout.LayoutParams(dp(8),1));
                cols.addView(colB,new LinearLayout.LayoutParams(0,-2,1f));
                int screenDp=(int)(act.getResources().getDisplayMetrics().widthPixels
                    /act.getResources().getDisplayMetrics().density);
                int colW=Math.max(120,(screenDp-52)/2);
                int hA=0,hB=0;
                for(Item it:media){
                    float ar=Math.max(0.45f,Math.min(2.2f,aspectOf(it)));
                    int h=(int)Math.max(colW*0.55f,Math.min(colW*1.9f,colW/ar));
                    View tile=mediaTile(it,h);
                    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(h));
                    lp.bottomMargin=dp(8); tile.setLayoutParams(lp);
                    if(hA<=hB){ colA.addView(tile); hA+=h+8; }
                    else { colB.addView(tile); hB+=h+8; }
                }
                itemsBox.addView(cols);
            }
            if(!other.isEmpty()){
                itemsBox.addView(text("Files",15,MainActivity.TEXT,true));
                for(Item it:other) itemsBox.addView(listRow(it));
            }
        } else {
            for(Item it:list) itemsBox.addView(listRow(it));
        }
    }
    int iconKind(Remote.Entry e){
        if(e.dir) return Ui.IconView.FOLDER;
        String n=e.name().toLowerCase(Locale.US);
        if(isImage(n)) return Ui.IconView.PHOTO;
        if(isVideo(n)) return Ui.IconView.VIDEO;
        if(isAudio(n)) return Ui.IconView.AUDIO;
        return Ui.IconView.DOC;
    }
    static boolean isImage(String n){ return n.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp|heic|heif)$"); }
    static boolean isVideo(String n){ return n.matches(".*\\.(mp4|mov|mkv|avi|webm|3gp|m4v)$"); }
    static boolean isAudio(String n){ return n.matches(".*\\.(mp3|m4a|wav|ogg|flac|aac)$"); }
    static boolean isMedia(String n){ return isImage(n)||isVideo(n)||isAudio(n); }
    String meta(Item it){
        Remote.Entry e=it.entry;
        if(e.dir) return e.metaPending?"Counting…"
            :e.childCount>=0?(e.childCount+(e.childCountCapped?"+":"")+" items"):"Folder";
        String m=MainActivity.fmtBytes(e.size);
        if(e.mtime>0) m+=" · "+new SimpleDateFormat("dd MMM yyyy",Locale.US).format(new Date(e.mtime));
        return m;
    }
    View thumbView(Item it,int sizeDp){
        FrameLayout box=new FrameLayout(act);
        box.setBackground(Ui.solid(act,Ui.tintAt(Math.abs(it.name().hashCode())),16));
        Ui.IconView icon=new Ui.IconView(act,iconKind(it.entry),Ui.accentTextAt(Math.abs(it.name().hashCode())));
        FrameLayout.LayoutParams ilp=new FrameLayout.LayoutParams(dp(28),dp(28));
        ilp.gravity=Gravity.CENTER; box.addView(icon,ilp);
        if(!it.entry.dir&&isMedia(it.name().toLowerCase(Locale.US))){
            ImageView iv=new ImageView(act); iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(iv,new FrameLayout.LayoutParams(-1,-1));
            loadThumb(it,iv,320);
        }
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp)));
        return box;
    }
    View folderCard(Item it){
        LinearLayout card=act.card(); card.setPadding(dp(14),dp(14),dp(10),dp(12));
        LinearLayout row=new LinearLayout(act); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(act.iconTile(Ui.IconView.FOLDER,Ui.accentTextAt(Math.abs(it.name().hashCode())),
            Ui.tintAt(Math.abs(it.name().hashCode())),42,22,13));
        TextView dots=text(" ⋮ ",18,MainActivity.TEXT,true);
        dots.setPadding(dp(6),dp(4),dp(2),dp(4));
        dots.setOnClickListener(v->itemSheet(it));
        row.addView(new Space(act),new LinearLayout.LayoutParams(0,1,1f));
        row.addView(dots); card.addView(row);
        TextView name=text(it.name(),14,MainActivity.TEXT,true);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0,dp(10),0,0); card.addView(name);
        card.addView(text(meta(it),12,MainActivity.MUTED,false));
        card.setOnClickListener(v->openItem(it));
        return card;
    }
    String durationLabel(Item it){
        if(it.entry.durationMs<=0) return MainActivity.fmtBytes(it.entry.size);
        long sec=it.entry.durationMs/1000;
        return String.format(Locale.US,"%d:%02d",sec/60,sec%60);
    }
    View mediaTile(Item it,int heightDp){
        FrameLayout tile=new FrameLayout(act);
        tile.setBackground(Ui.solid(act,Ui.tintAt(Math.abs(it.name().hashCode())),18));
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new android.view.ViewOutlineProvider(){
            public void getOutline(View v,android.graphics.Outline o){
                o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(18)); }});
        Ui.IconView icon=new Ui.IconView(act,iconKind(it.entry),
            Ui.accentTextAt(Math.abs(it.name().hashCode())));
        FrameLayout.LayoutParams ilp=new FrameLayout.LayoutParams(dp(34),dp(34));
        ilp.gravity=Gravity.CENTER; tile.addView(icon,ilp);
        ImageView iv=new ImageView(act); iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(iv,new FrameLayout.LayoutParams(-1,-1));
        loadThumb(it,iv,480);
        boolean video=isVideo(it.name().toLowerCase(Locale.US));
        if(video){
            TextView badge=text("▶ "+durationLabel(it),11,0xFFFFFFFF,true);
            badge.setBackground(Ui.solid(act,0xAA2E3A2F,999));
            badge.setPadding(dp(8),dp(3),dp(8),dp(3));
            FrameLayout.LayoutParams blp=new FrameLayout.LayoutParams(-2,-2);
            blp.gravity=Gravity.BOTTOM|Gravity.START;
            blp.leftMargin=dp(8); blp.bottomMargin=dp(34);
            tile.addView(badge,blp);
        }
        // bottom overlay: name + meta over scrim
        LinearLayout ov=new LinearLayout(act); ov.setOrientation(LinearLayout.VERTICAL);
        ov.setBackgroundColor(0x55000000); ov.setPadding(dp(10),dp(5),dp(10),dp(7));
        TextView name=text(it.name(),12,0xFFFFFFFF,true);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ov.addView(name);
        String m=MainActivity.fmtBytes(it.entry.size)
            +(it.entry.width>0?" · "+it.entry.width+"×"+it.entry.height:"")
            +(mode.equals("unified")||mode.equals("backup")?" · "+it.account.provider:"");
        TextView mv=text(m,10,0xFFD9C9B2,false); mv.setSingleLine(true);
        mv.setEllipsize(android.text.TextUtils.TruncateAt.END); ov.addView(mv);
        FrameLayout.LayoutParams olp=new FrameLayout.LayoutParams(-1,-2);
        olp.gravity=Gravity.BOTTOM; tile.addView(ov,olp);
        TextView dots=text(" ⋮ ",17,0xFFFFFFFF,true);
        dots.setBackground(Ui.solid(act,0xAA2E3A2F,999)); dots.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(dp(34),dp(34));
        dlp.gravity=Gravity.TOP|Gravity.END; dlp.topMargin=dp(7); dlp.rightMargin=dp(7);
        tile.addView(dots,dlp);
        dots.setOnClickListener(v->itemSheet(it));
        tile.setOnClickListener(v->openItem(it));
        tile.setContentDescription(it.name()+", "+meta(it));
        return tile;
    }
    View listRow(Item it){
        LinearLayout card=act.card();
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(8); card.setLayoutParams(lp);
        card.setPadding(dp(12),dp(12),dp(12),dp(12));
        LinearLayout row=new LinearLayout(act); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(thumbView(it,52));
        LinearLayout who=new LinearLayout(act); who.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
        wlp.leftMargin=dp(12); who.setLayoutParams(wlp);
        TextView name=text(it.name(),15,MainActivity.TEXT,true);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        who.addView(name);
        who.addView(text(meta(it)+(mode.equals("unified")||mode.equals("backup")
            ?" · "+it.account.provider+" "+MainActivity.maskEmail(it.account.label()):""),
            12,MainActivity.MUTED,false));
        row.addView(who);
        TextView dots=text(" ⋮ ",20,MainActivity.TEXT,true);
        dots.setPadding(dp(10),dp(8),dp(4),dp(8));
        dots.setOnClickListener(v->itemSheet(it));
        row.addView(dots);
        card.addView(row);
        card.setOnClickListener(v->openItem(it));
        return card;
    }
    void openItem(Item it){
        if(it.entry.dir){
            if(mode.equals("backup")){ backupPath=it.rel; rebuild(); }
            else { browseAccount=it.account; browsePath=it.entry.path; mode="browse"; loadBrowse(); }
            return;
        }
        List<Item> media=new ArrayList<>();
        for(Item x:filtered()) if(!x.entry.dir) media.add(x);
        new Viewer(media,Math.max(0,media.indexOf(it))).show();
    }

    // ---------------- thumbnails / cache ----------------
    File cacheFile(String key){
        File dir=new File(act.getCacheDir(),"gallery"); dir.mkdirs();
        try{
            byte[] h=MessageDigest.getInstance("SHA-256").digest(key.getBytes("UTF-8"));
            StringBuilder sb=new StringBuilder();
            for(byte b:h) sb.append(String.format("%02x",b));
            return new File(dir,sb.toString());
        }catch(Exception e){ return new File(dir,String.valueOf(key.hashCode())); }
    }
    String itemKey(Item it){
        return it.account.id+"|"+it.entry.path+"|"+it.entry.size+"|"+it.entry.mtime;
    }
    void loadThumb(Item it,ImageView iv,int px){
        String key=itemKey(it)+"|thumb"+px;
        Bitmap hit=memCache.get(key);
        if(hit!=null){ iv.setImageBitmap(hit); return; }
        iv.setTag(key);
        exec.execute(()->{
            Bitmap bmp=null;
            File f=cacheFile(key);
            try{
                if(f.exists()&&f.length()>0) bmp=BitmapFactory.decodeFile(f.getPath());
                if(bmp==null){
                    Remote r=null;
                    try{
                        r=SyncEngine.remoteFor(it.account,store); r.connect();
                        byte[] bytes=null;
                        try{ bytes=r.thumbnail(it.entry,px); }catch(Exception ignored){}
                        if(bytes!=null&&bytes.length>0){
                            bmp=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                            try(FileOutputStream o=new FileOutputStream(f)){ o.write(bytes); }
                            catch(Exception ignored){}
                        } else if(isImage(it.name().toLowerCase(Locale.US))
                                &&it.entry.size>0&&it.entry.size<12*1024*1024){
                            try(InputStream in=r.download(it.entry.path)){
                                byte[] all=Http.readAll(in);
                                bmp=decodeSampled(all,px);
                            }
                        }
                    } finally { if(r!=null)r.close(); }
                }
            }catch(Exception ignored){}
            if(bmp!=null){
                memCache.put(key,bmp);
                String prov=it.account.provider;
                if(it.entry.width<=0&&bmp.getHeight()>0
                        &&!prov.equals("Dropbox")&&!prov.equals("Box"))
                    saveAspect(itemKey(it),(float)bmp.getWidth()/bmp.getHeight());
                final Bitmap fb=bmp;
                act.runOnUiThread(()->{ if(key.equals(iv.getTag())) iv.setImageBitmap(fb); });
            }
        });
    }
    Bitmap decodeSampled(byte[] all,int px){
        BitmapFactory.Options o=new BitmapFactory.Options(); o.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(all,0,all.length,o);
        int sample=1;
        while(Math.max(o.outWidth,o.outHeight)/sample>px*2) sample*=2;
        o.inJustDecodeBounds=false; o.inSampleSize=sample;
        return BitmapFactory.decodeByteArray(all,0,all.length,o);
    }

    // ---------------- item actions ----------------
    void itemSheet(Item it){
        LinearLayout body=new LinearLayout(act); body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text(meta(it)+" · "+it.account.provider,13,MainActivity.MUTED,false));
        final Dialog[] holder=new Dialog[1];
        String[][] opts=it.entry.dir
            ?new String[][]{{"Open","open"},{"Download folder","download"},
                {"Rename","rename"},{"Details","details"},{"Delete","delete"}}
            :new String[][]{{"Preview","open"},{"Download","download"},
                {"Rename","rename"},{"Details","details"},{"Delete","delete"}};
        for(String[] o:opts){
            Button b=act.button(o[0],false);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.topMargin=dp(8); b.setLayoutParams(lp);
            final String act2=o[1];
            b.setOnClickListener(v->{
                if(holder[0]!=null)holder[0].dismiss();
                switch(act2){
                    case "open": openItem(it); break;
                    case "download": downloadItem(it); break;
                    case "rename": renameDialog(it); break;
                    case "details": detailsDialog(it); break;
                    case "delete":
                        act.holdConfirmDialog("Delete "+it.name()+"?",
                            "This deletes it from "+it.account.provider+". This cannot be undone here.",
                            "Hold to delete",()->deleteItem(it));
                        break;
                }
            });
            body.addView(b);
        }
        holder[0]=act.themedDialog(it.name(),body,new String[]{"Close"},
            new boolean[]{false},new Runnable[]{null});
        holder[0].show();
    }
    void refreshCurrent(){
        if(mode.equals("browse")) loadBrowse();
        else if(mode.equals("unified")) loadUnified();
        else rebuild();
    }
    void renameDialog(Item it){
        EditText in=act.input("New name",it.name(),false);
        act.themedDialog("Rename",in,new String[]{"Cancel","Rename"},
            new boolean[]{false,true},new Runnable[]{null,()->{
                String nn=in.getText().toString().trim();
                if(nn.isEmpty()||nn.contains("/")){ act.toast("Enter a valid name"); return; }
                exec.execute(()->{
                    Remote r=null;
                    try{ r=SyncEngine.remoteFor(it.account,store); r.connect();
                        r.rename(it.entry.path,nn); invalidateListings(it.account.id);
                        act.runOnUiThread(()->{ act.toast("Renamed"); refreshCurrent(); });
                    }catch(Exception e){
                        act.runOnUiThread(()->act.infoDialog("Rename failed",plain(e)));
                    } finally { if(r!=null)r.close(); }
                });
            }}).show();
    }
    void deleteItem(Item it){
        exec.execute(()->{
            Remote r=null;
            try{ r=SyncEngine.remoteFor(it.account,store); r.connect();
                r.delete(it.entry.path,it.entry.dir); invalidateListings(it.account.id);
                if(mode.equals("backup")) removeFromManifest(it);
                act.runOnUiThread(()->{ act.toast("Deleted"); refreshCurrent(); });
            }catch(Exception e){
                act.runOnUiThread(()->act.infoDialog("Delete failed",plain(e)));
            } finally { if(r!=null)r.close(); }
        });
    }
    void detailsDialog(Item it){
        LinearLayout body=new LinearLayout(act); body.setOrientation(LinearLayout.VERTICAL);
        Remote.Entry e=it.entry;
        // instant: everything already known, size first-class
        act.addRow(body,"Name",it.name());
        if(!e.dir) act.addRow(body,"Size",MainActivity.fmtBytes(e.size)+" ("+e.size+" bytes)");
        if(e.dir) act.addRow(body,"Items",e.childCount>=0?String.valueOf(e.childCount):"Counting…");
        if(e.width>0&&e.height>0) act.addRow(body,"Dimensions",e.width+" × "+e.height
            +" · "+(e.width>e.height?"Landscape":e.width<e.height?"Portrait":"Square"));
        if(e.durationMs>0) act.addRow(body,"Duration",durationLabel(it));
        act.addRow(body,"Type",e.dir?"Folder":(e.mime.isEmpty()?mimeOf(it.name()):e.mime));
        act.addRow(body,"Provider",it.account.provider);
        act.addRow(body,"Account",MainActivity.maskEmail(it.account.label()));
        act.addRow(body,"Path",e.path);
        if(it.rel!=null) act.addRow(body,"Backup path",it.rel);
        if(e.mtime>0) act.addRow(body,"Modified",
            new SimpleDateFormat("dd MMM yyyy, hh:mm a",Locale.US).format(new Date(e.mtime)));
        if(e.created>0) act.addRow(body,"Created",
            new SimpleDateFormat("dd MMM yyyy, hh:mm a",Locale.US).format(new Date(e.created)));
        if(!e.owner.isEmpty()) act.addRow(body,"Owner",e.owner);
        if(!e.id.isEmpty()) act.addRow(body,"File ID",e.id);
        if(!e.hash.isEmpty()) act.addRow(body,"Hash",e.hash);
        if(e.starred) act.addRow(body,"Starred","Yes");
        if(e.shared) act.addRow(body,"Shared","Yes");
        TextView loadingMore=text("Loading storage & more…",13,Ui.TERRA_TEXT,true);
        loadingMore.setPadding(0,dp(12),0,0); body.addView(loadingMore);
        ScrollView sv=new ScrollView(act); sv.addView(body);
        act.themedDialog("Details",sv,new String[]{"Close"},
            new boolean[]{false},new Runnable[]{null}).show();
        // async: provider details + storage quota + folder totals append
        exec.execute(()->{
            Remote r=null;
            try{
                r=SyncEngine.remoteFor(it.account,store); r.connect();
                Map<String,String> extra=new LinkedHashMap<>();
                try{ Map<String,String> d=r.details(e);
                    if(d!=null) for(Map.Entry<String,String> en:d.entrySet())
                        if(!en.getKey().equals("File ID")&&!en.getKey().equals("Type")
                            &&!en.getKey().equals("Owner")&&!en.getKey().equals("Hash")
                            &&!en.getKey().equals("Created")&&!en.getKey().equals("Starred")
                            &&!en.getKey().equals("Shared")) extra.put(en.getKey(),en.getValue());
                }catch(Exception ignored){}
                if(e.dir){
                    try{ long bytes=0; int count=0;
                        for(Remote.Entry x:r.listRecursive(e.path)){
                            count++; if(!x.dir) bytes+=Math.max(0,x.size); }
                        extra.put("Folder size",MainActivity.fmtBytes(bytes));
                        extra.put("Total items inside",String.valueOf(count));
                    }catch(Exception ignored){}
                }
                try{ long[] q=r.quota();
                    if(q!=null&&q[0]>=0){
                        extra.put("Account storage used",MainActivity.fmtBytes(q[0])
                            +(q[1]>0?" of "+MainActivity.fmtBytes(q[1]):""));
                        if(q[1]>0) extra.put("Account storage free",
                            MainActivity.fmtBytes(Math.max(0,q[1]-q[0])));
                    }
                }catch(Exception ignored){}
                act.runOnUiThread(()->{
                    body.removeView(loadingMore);
                    if(extra.isEmpty()) act.addRow(body,"Storage","Provider does not report it");
                    for(Map.Entry<String,String> en:extra.entrySet())
                        act.addRow(body,en.getKey(),en.getValue());
                });
            }catch(Exception ex){
                act.runOnUiThread(()->{ body.removeView(loadingMore);
                    act.addRow(body,"Storage","Could not load: "+plain(ex)); });
            } finally { if(r!=null)r.close(); }
        });
    }
    static String mimeOf(String name){
        String ext=name.contains(".")?name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.US):"";
        String m=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m==null?"application/octet-stream":m;
    }
    // Download to Downloads/LightsAutosync via MediaStore, with progress.
    void downloadItem(Item it){
        ProgressDialog pd=new ProgressDialog("Downloading "+it.name());
        pd.show();
        exec.execute(()->{
            Remote r=null; long done=0,total=0; int files=0;
            try{
                r=SyncEngine.remoteFor(it.account,store); r.connect();
                List<Remote.Entry> list=new ArrayList<>();
                if(it.entry.dir){
                    for(Remote.Entry e:r.listRecursive(it.entry.path)) if(!e.dir) list.add(e);
                } else list.add(it.entry);
                for(Remote.Entry e:list) total+=Math.max(0,e.size);
                for(Remote.Entry e:list){
                    String rel=it.entry.dir
                        ?it.name()+e.path.substring(it.entry.path.length()):e.name();
                    try(InputStream in=r.download(e.path)){
                        done+=saveToDownloads(rel,in,e.size,done,total,pd);
                    }
                    files++;
                }
                final int ff=files;
                act.runOnUiThread(()->{ pd.dismiss();
                    act.toast("Downloaded "+ff+" file(s) to Downloads/LightsAutosync"); });
            }catch(Exception e){
                act.runOnUiThread(()->{ pd.dismiss();
                    act.infoDialog("Download failed",plain(e)); });
            } finally { if(r!=null)r.close(); }
        });
    }
    long saveToDownloads(String rel,InputStream in,long size,long base,long total,
            ProgressDialog pd) throws Exception {
        String name=Remote.name(rel);
        String dir=Remote.parent("/"+rel);
        ContentValues cv=new ContentValues();
        cv.put(MediaStore.Downloads.DISPLAY_NAME,name);
        cv.put(MediaStore.Downloads.MIME_TYPE,mimeOf(name));
        cv.put(MediaStore.Downloads.RELATIVE_PATH,
            Environment.DIRECTORY_DOWNLOADS+"/LightsAutosync"+(dir.equals("/")?"":dir));
        if(Build.VERSION.SDK_INT>=29) cv.put(MediaStore.Downloads.IS_PENDING,1);
        Uri uri=act.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,cv);
        if(uri==null) throw new Exception("Could not create download file");
        long done=0; byte[] buf=new byte[262144]; int n;
        try(OutputStream o=act.getContentResolver().openOutputStream(uri)){
            if(o==null) throw new Exception("Could not open download file");
            while((n=in.read(buf))>0){
                o.write(buf,0,n); done+=n;
                if(pd!=null) pd.update(base+done,total,name);
            }
        }
        if(Build.VERSION.SDK_INT>=29){
            ContentValues done2=new ContentValues();
            done2.put(MediaStore.Downloads.IS_PENDING,0);
            act.getContentResolver().update(uri,done2,null,null);
        }
        return done;
    }
    class ProgressDialog {
        final Dialog d; final ProgressBar bar; final TextView label;
        ProgressDialog(String title){
            LinearLayout body=new LinearLayout(act); body.setOrientation(LinearLayout.VERTICAL);
            label=text("Starting…",14,MainActivity.MUTED,false); body.addView(label);
            bar=new ProgressBar(act,null,android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000); body.addView(bar);
            d=act.themedDialog(title,body,new String[]{"Hide"},
                new boolean[]{false},new Runnable[]{null});
            d.setCancelable(false);
        }
        void show(){ d.show(); }
        void dismiss(){ try{d.dismiss();}catch(Exception ignored){} }
        void update(long done,long total,String current){
            act.runOnUiThread(()->{
                if(total>0) bar.setProgress((int)(done*1000/total));
                label.setText(current+"\n"+MainActivity.fmtBytes(done)
                    +(total>0?" of "+MainActivity.fmtBytes(total):""));
            });
        }
    }

    // ---------------- viewer ----------------
    class Viewer {
        final List<Item> list; int index;
        Dialog d; FrameLayout root; ImageView image; TextureView texture;
        LinearLayout chrome; TextView title,count,playLabel;
        SeekBar seek; MediaPlayer player; Remote playerRemote;
        boolean fullscreen=false, playing=false;
        final Handler handler=new Handler(Looper.getMainLooper());
        final Runnable hideChrome=()->{ if(chrome!=null)chrome.setVisibility(View.GONE); };
        Viewer(List<Item> l,int i){ list=l; index=i; }
        void show(){
            d=new Dialog(act,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            root=new FrameLayout(act); root.setBackgroundColor(Color.BLACK);
            image=new ImageView(act); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            root.addView(image,new FrameLayout.LayoutParams(-1,-1));
            texture=new TextureView(act);
            root.addView(texture,new FrameLayout.LayoutParams(-1,-1));
            chrome=new LinearLayout(act); chrome.setOrientation(LinearLayout.VERTICAL);
            // top bar
            LinearLayout top=new LinearLayout(act); top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(dp(12),dp(12),dp(12),dp(8));
            top.setBackgroundColor(0x66000000);
            Button close=act.button("✕",false); close.setOnClickListener(v->close());
            top.addView(close);
            LinearLayout who=new LinearLayout(act); who.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams wlp=new LinearLayout.LayoutParams(0,-2,1f);
            wlp.leftMargin=dp(10); who.setLayoutParams(wlp);
            title=text("",15,0xFFFFFFFF,true); title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END); who.addView(title);
            count=text("",12,0xFFD9C9B2,false); who.addView(count);
            top.addView(who);
            Button dl=act.button("Download",false);
            dl.setOnClickListener(v->downloadItem(list.get(index)));
            top.addView(dl);
            chrome.addView(top);
            chrome.addView(new Space(act),new LinearLayout.LayoutParams(-1,0,1f));
            // prev / next + seek
            LinearLayout mid=new LinearLayout(act); mid.setOrientation(LinearLayout.HORIZONTAL);
            mid.setGravity(Gravity.CENTER); mid.setPadding(dp(16),0,dp(16),dp(8));
            Button prev=act.button("‹ Prev",false); prev.setOnClickListener(v->move(-1));
            Button next=act.button("Next ›",false); next.setOnClickListener(v->move(1));
            playLabel=text("",14,0xFFFFFFFF,true); playLabel.setGravity(Gravity.CENTER);
            playLabel.setPadding(dp(12),dp(10),dp(12),dp(10));
            playLabel.setOnClickListener(v->togglePlay());
            mid.addView(prev); mid.addView(playLabel,new LinearLayout.LayoutParams(0,-2,1f));
            mid.addView(next);
            chrome.addView(mid);
            seek=new SeekBar(act);
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int p,boolean fromUser){
                    if(fromUser&&player!=null){ try{player.seekTo(p);}catch(Exception ignored){} }
                }
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){}
            });
            LinearLayout seekWrap=new LinearLayout(act); seekWrap.setOrientation(LinearLayout.VERTICAL);
            seekWrap.setPadding(dp(16),0,dp(16),dp(18)); seekWrap.setBackgroundColor(0x66000000);
            seekWrap.addView(seek); chrome.addView(seekWrap);
            root.addView(chrome,new FrameLayout.LayoutParams(-1,-1));
            // gestures: swipe = next/prev, tap = fullscreen toggle
            final float[] down=new float[2]; final long[] downT=new long[1];
            root.setOnTouchListener((v,ev)->{
                if(ev.getAction()==MotionEvent.ACTION_DOWN){
                    down[0]=ev.getX(); down[1]=ev.getY(); downT[0]=System.currentTimeMillis();
                    return true;
                }
                if(ev.getAction()==MotionEvent.ACTION_UP){
                    float dx=ev.getX()-down[0], dy=ev.getY()-down[1];
                    if(Math.abs(dx)>dp(60)&&Math.abs(dx)>Math.abs(dy)*1.4f){
                        move(dx<0?1:-1);
                    } else if(System.currentTimeMillis()-downT[0]<350
                            &&Math.abs(dx)<dp(16)&&Math.abs(dy)<dp(16)){
                        toggleFullscreen();
                    }
                    return true;
                }
                return true;
            });
            d.setContentView(root);
            d.setOnDismissListener(x->releasePlayer());
            d.show();
            load();
        }
        void pokeChrome(){
            if(fullscreen) return;
            chrome.setVisibility(View.VISIBLE);
            handler.removeCallbacks(hideChrome);
            handler.postDelayed(hideChrome,2500);
        }
        void toggleFullscreen(){
            fullscreen=!fullscreen;
            if(fullscreen){ handler.removeCallbacks(hideChrome);
                chrome.setVisibility(View.GONE); }
            else pokeChrome();
        }
        void move(int dir){
            int ni=index+dir;
            if(ni<0||ni>=list.size()){ act.toast(dir>0?"Last file":"First file"); return; }
            index=ni; load();
        }
        void close(){ releasePlayer(); if(d!=null)d.dismiss(); }
        void releasePlayer(){
            handler.removeCallbacks(hideChrome);
            if(player!=null){ try{player.release();}catch(Exception ignored){} player=null; }
            if(playerRemote!=null){ try{playerRemote.close();}catch(Exception ignored){}
                playerRemote=null; }
            playing=false;
        }
        void togglePlay(){
            if(player==null) return;
            try{
                if(player.isPlaying()){ player.pause(); playing=false; playLabel.setText("▶ Play"); }
                else { player.start(); playing=true; playLabel.setText("❚❚ Pause"); tick(); }
            }catch(Exception ignored){}
            pokeChrome();
        }
        void tick(){
            if(player==null||!playing) return;
            try{ seek.setMax(Math.max(1,player.getDuration()));
                seek.setProgress(player.getCurrentPosition()); }catch(Exception ignored){}
            handler.postDelayed(this::tick,500);
        }
        void load(){
            releasePlayer();
            Item it=list.get(index);
            title.setText(it.name());
            count.setText((index+1)+" / "+list.size()+" · "+it.account.provider
                +" · "+MainActivity.fmtBytes(it.entry.size));
            pokeChrome();
            String n=it.name().toLowerCase(Locale.US);
            image.setVisibility(View.VISIBLE); texture.setVisibility(View.GONE);
            seek.setVisibility(View.GONE); playLabel.setText("");
            if(isImage(n)){
                image.setImageBitmap(null);
                loadThumb(it,image,512);
                // full sampled
                exec.execute(()->{
                    try{
                        File f=cacheFile(itemKey(it)+"|full");
                        byte[] all=null;
                        if(f.exists()) all=java.nio.file.Files.readAllBytes(f.toPath());
                        else {
                            Remote r=null;
                            try{ r=SyncEngine.remoteFor(it.account,store); r.connect();
                                try(InputStream in=r.download(it.entry.path)){ all=Http.readAll(in); }
                            } finally { if(r!=null)r.close(); }
                            if(all!=null&&all.length<40*1024*1024)
                                try(FileOutputStream o=new FileOutputStream(f)){o.write(all);}
                                catch(Exception ignored){}
                        }
                        if(all!=null){
                            Bitmap bmp=decodeSampled(all,2048);
                            act.runOnUiThread(()->{ if(list.get(index)==it) image.setImageBitmap(bmp); });
                        }
                    }catch(Exception e){
                        act.runOnUiThread(()->act.toast("Preview failed: "+plain(e)));
                    }
                });
            } else if(isVideo(n)||isAudio(n)){
                if(isVideo(n)){ image.setVisibility(View.GONE); texture.setVisibility(View.VISIBLE); }
                else image.setImageDrawable(null);
                seek.setVisibility(View.VISIBLE); playLabel.setText("Loading…");
                startStream(it,isVideo(n));
            } else if(n.endsWith(".txt")||n.endsWith(".md")||n.endsWith(".log")
                    ||n.endsWith(".json")||n.endsWith(".csv")){
                exec.execute(()->{
                    try{
                        Remote r=null; String txt;
                        try{ r=SyncEngine.remoteFor(it.account,store); r.connect();
                            try(InputStream in=r.downloadRange(it.entry.path,0,65536)){
                                txt=new String(Http.readAll(in),"UTF-8"); }
                        } finally { if(r!=null)r.close(); }
                        act.runOnUiThread(()->{
                            TextView tv=text(txt,14,0xFFFFFFFF,false);
                            tv.setPadding(dp(18),dp(90),dp(18),dp(90));
                            ScrollView sv=new ScrollView(act); sv.addView(tv);
                            root.addView(sv,1,new FrameLayout.LayoutParams(-1,-1));
                        });
                    }catch(Exception e){ act.runOnUiThread(()->act.toast(plain(e))); }
                });
            } else {
                act.toast("No preview for this type — use Download");
            }
            // prefetch neighbours' thumbnails
            for(int d2:new int[]{-1,1}){
                int ni=index+d2;
                if(ni>=0&&ni<list.size()&&isMedia(list.get(ni).name().toLowerCase(Locale.US))){
                    ImageView dummy=new ImageView(act);
                    loadThumb(list.get(ni),dummy,320);
                }
            }
        }
        void startStream(Item it,boolean video){
            exec.execute(()->{
                try{
                    Remote r=SyncEngine.remoteFor(it.account,store);
                    if(r instanceof CloudRemote) ((CloudRemote)r).connectForStreaming();
                    else r.connect();
                    act.runOnUiThread(()->{
                        if(list.get(index)!=it){ r.close(); return; }
                        playerRemote=r;
                        player=new MediaPlayer();
                        try{
                            player.setDataSource(new RangeDataSource(it,r));
                            if(video&&texture.isAvailable())
                                player.setSurface(new Surface(texture.getSurfaceTexture()));
                            else if(video) texture.setSurfaceTextureListener(
                                new TextureView.SurfaceTextureListener(){
                                    public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){
                                        if(player!=null) player.setSurface(new Surface(s)); }
                                    public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){}
                                    public boolean onSurfaceTextureDestroyed(SurfaceTexture s){return true;}
                                    public void onSurfaceTextureUpdated(SurfaceTexture s){}
                                });
                            player.setOnPreparedListener(mp->{
                                seek.setMax(Math.max(1,mp.getDuration()));
                                mp.start(); playing=true; playLabel.setText("❚❚ Pause"); tick();
                            });
                            player.setOnErrorListener((mp,what,extra)->{
                                playLabel.setText("Format not supported — Download instead");
                                return true;
                            });
                            player.prepareAsync();
                        }catch(Exception e){
                            playLabel.setText("Stream failed — Download instead");
                        }
                    });
                }catch(Exception e){
                    act.runOnUiThread(()->playLabel.setText("Stream failed: "+plain(e)));
                }
            });
        }
    }
    /** MediaPlayer random access: parallel 512 KiB range chunks, priority
        playhead chunk, forward prefetch window, stale-chunk cancellation,
        disk+memory cache reuse, file head fetched first.
        Prefetch depth adapts to measured throughput. */
    class RangeDataSource extends MediaDataSource {
        final Item it; final Remote remote; final long size;
        static final int CHUNK=512*1024;
        final Map<Long,Future<byte[]>> inFlight=new ConcurrentHashMap<>();
        final Map<Long,byte[]> mem=new ConcurrentHashMap<>();
        volatile double bytesPerSec=0;
        volatile long playheadChunk=-1;
        final boolean parallelSafe;
        RangeDataSource(Item it,Remote r){
            this.it=it; remote=r; size=Math.max(0,it.entry.size);
            String p=it.account.provider;
            parallelSafe=!(p.startsWith("FTP")||p.startsWith("SFTP")||p.contains("SMB"));
            // Prioritize the beginning of the media file; no speculative
            // tail download (moov-at-end is fetched on demand by readAt).
            schedule(0);
            if(size>CHUNK) schedule(1);
        }
        public long getSize(){ return size; }
        int depth(){
            double mbps=bytesPerSec/1048576.0;
            if(mbps<=0) return 16;         // 8 MiB forward buffer (512 KiB chunks)
            if(mbps>6) return 32;          // fast link: 16 MiB ahead
            if(mbps>2) return 24;
            return 16;                     // slow: 8 MiB, no waste
        }
        synchronized void schedule(long idx){
            if(idx<0||idx*CHUNK>=size||mem.containsKey(idx)||inFlight.containsKey(idx)) return;
            Future<byte[]> f=streamExec.submit(()->fetch(idx));
            inFlight.put(idx,f);
        }
        void prefetchWindow(long from){
            playheadChunk=from;
            int d=depth();
            for(long i=from;i<=from+d;i++) schedule(i);
            // cancel stale chunks far from playhead (seeked away)
            for(Map.Entry<Long,Future<byte[]>> e:new ArrayList<>(inFlight.entrySet())){
                long idx=e.getKey();
                boolean tail=size>0&&idx==(size-1)/CHUNK;
                if(!tail&&(idx<from-1||idx>from+d+2)){
                    e.getValue().cancel(true); inFlight.remove(idx);
                }
            }
            // bound memory cache: drop chunks well behind playhead
            for(Long idx:new ArrayList<>(mem.keySet()))
                if(idx<from-8) mem.remove(idx);
        }
        public int readAt(long pos,byte[] buf,int off,int len) throws IOException {
            if(pos>=size) return -1;
            long idx=pos/CHUNK;
            prefetchWindow(idx);
            try{
                byte[] chunk=chunk(idx);
                int within=(int)(pos%CHUNK);
                int n=Math.min(len,chunk.length-within);
                if(n<=0) return -1;
                System.arraycopy(chunk,within,buf,off,n);
                return n;
            }catch(Exception e){ throw new IOException(e); }
        }
        byte[] chunk(long idx) throws Exception {
            byte[] hit=mem.get(idx); if(hit!=null) return hit;
            schedule(idx);
            Future<byte[]> f=inFlight.get(idx);
            byte[] data=f!=null?f.get():fetch(idx);
            inFlight.remove(idx);
            if(data!=null&&data.length>0) mem.put(idx,data);
            return data==null?new byte[0]:data;
        }
        InputStream range(long start,long length) throws Exception {
            if(remote instanceof CloudRemote)
                return ((CloudRemote)remote).downloadRange(it.entry,start,length);
            return remote.downloadRange(it.entry.path,start,length);
        }
        byte[] fetch(long idx) throws Exception {
            File f=cacheFile(itemKey(it)+"|chunk512k"+idx);
            if(f.exists()&&f.length()>0){
                byte[] data=java.nio.file.Files.readAllBytes(f.toPath());
                mem.put(idx,data); return data;
            }
            long start=idx*CHUNK;
            long want=Math.min(CHUNK,size-start);
            long t0=System.nanoTime();
            byte[] data;
            if(parallelSafe){
                try(InputStream in=range(start,want)){
                    data=Http.readAll(in);
                }
            } else {
                synchronized(remote){
                    try(InputStream in=range(start,want)){
                        data=Http.readAll(in);
                    }
                }
            }
            double secs=Math.max(0.001,(System.nanoTime()-t0)/1e9);
            double bps=data.length/secs;
            bytesPerSec=bytesPerSec<=0?bps:bytesPerSec*0.6+bps*0.4;
            if(data.length>0){
                mem.put(idx,data);
                try(FileOutputStream o=new FileOutputStream(f)){o.write(data);}
                catch(Exception ignored){}
            }
            return data;
        }
        public void close(){
            for(Future<byte[]> f:inFlight.values()) f.cancel(true);
            inFlight.clear(); mem.clear();
        }
    }

    // ---------------- backup pools ----------------
    static String manifestPath(String poolId){ return "/LightsAutosync/.backup/"+poolId+"/manifest.json"; }
    static String backupRoot(String poolId){ return "/LightsAutosync/Backups/"+poolId; }
    List<JSONObject> discoveredManifests(){
        List<JSONObject> out=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(store.get("discoveredPools"));
            for(int i=0;i<a.length();i++) out.add(a.getJSONObject(i));
        }catch(Exception ignored){}
        return out;
    }
    void poolSetup(){
        if(poolSetupActive) act.enterSubAgain("Folders");
        else { poolSetupActive=true;
            act.enterSub("Folders",()->{ poolSetupActive=false; act.show("Folders"); }); }
        LinearLayout c=act.content; content=c;
        act.header("Create backup pool","One folder → many accounts");
        EditText name=act.input("Backup name (e.g. Camera backup)",draftPoolName,false);
        c.addView(name);
        // providers that have accounts
        LinkedHashSet<String> provs=new LinkedHashSet<>();
        for(Models.Account a:store.accounts()) if(!a.provider.equals("MEGA")) provs.add(a.provider);
        if(provs.isEmpty()){
            c.addView(text("Add a cloud account first (More).",14,MainActivity.MUTED,false));
            Button back=act.button("Cancel",false);
            back.setOnClickListener(v->{ poolSetupActive=false; act.show("Folders"); });
            c.addView(back);
            return;
        }
        String[] provArr=provs.toArray(new String[0]);
        Spinner prov=act.spinner(provArr,provArr[0]); c.addView(prov);
        LinearLayout accBox=new LinearLayout(act); accBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(accBox);
        final List<CheckBox> checks=new ArrayList<>();
        final List<Models.Account> shown=new ArrayList<>();
        Runnable renderAccs=()->{
            accBox.removeAllViews(); checks.clear(); shown.clear();
            String p=provArr[prov.getSelectedItemPosition()];
            accBox.addView(text("Accounts in fill order (same provider)",13,Ui.TERRA_TEXT,true));
            for(Models.Account a:store.accounts()){
                if(!a.provider.equals(p)) continue;
                CheckBox cb=new CheckBox(act);
                cb.setText(MainActivity.maskEmail(a.label()));
                cb.setTextColor(MainActivity.TEXT); cb.setChecked(true);
                accBox.addView(cb); checks.add(cb); shown.add(a);
            }
            accBox.addView(text("Files fill the first account, then overflow whole to the next. Never split.",
                12,MainActivity.MUTED,false));
        };
        prov.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int i,long id){ renderAccs.run(); }
            public void onNothingSelected(AdapterView<?> p){}
        });
        renderAccs.run();
        Button pick=act.button(draftPoolUri.isEmpty()?"Choose device folder"
            :"Device folder: "+draftPoolLocal,false);
        pick.setOnClickListener(v->{
            draftPoolName=name.getText().toString();
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                |Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            act.startActivityForResult(i,REQ_POOL_TREE);
        });
        c.addView(pick);
        Button create=act.terraButton("Create pool + back up now");
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(14); create.setLayoutParams(lp);
        create.setOnClickListener(v->{
            if(draftPoolUri.isEmpty()){ act.toast("Choose a device folder first"); return; }
            Models.Pool p=new Models.Pool();
            p.name=name.getText().toString().trim();
            if(p.name.isEmpty()) p.name="Backup";
            p.provider=provArr[prov.getSelectedItemPosition()];
            p.localUri=draftPoolUri; p.localName=draftPoolLocal;
            for(int i=0;i<shown.size();i++) if(checks.get(i).isChecked())
                p.accountIds.add(shown.get(i).id);
            if(p.accountIds.isEmpty()){ act.toast("Select at least one account"); return; }
            create.setEnabled(false); create.setText("Creating pool\u2026");
            store.upsertPool(p);
            draftPoolUri=""; draftPoolName=""; draftPoolLocal="";
            poolSetupActive=false; mode="accounts"; act.show("Folders");
            syncPool(p);
        });
        c.addView(create);
        Button cancel=act.button("Cancel",false);
        cancel.setOnClickListener(v->{ poolSetupActive=false; mode="accounts"; act.show("Folders"); });
        c.addView(cancel);
    }
    void poolSheet(Models.Pool p,boolean deleted,boolean manage){
        LinearLayout body=new LinearLayout(act); body.setOrientation(LinearLayout.VERTICAL);
        final Dialog[] holder=new Dialog[1];
        // Gallery (manage=false): preview + restore only. Folders
        // (manage=true): full pool management.
        String[][] opts=manage?new String[][]{
            {"Preview backup","preview"},{"Back up now","sync"},
            {"Download all backup","restore"},
            deleted?new String[]{"Reconnect as backup","reconnect"}
                   :new String[]{"Delete backup set (cloud copy kept)","delset"},
            {"Delete cloud backup","delcloud"}}
            :new String[][]{
            {"Preview backup","preview"},
            {"Download all backup","restore"}};
        for(String[] o:opts){
            Button b=act.button(o[0],false);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.topMargin=dp(8); b.setLayoutParams(lp);
            final String k=o[1];
            b.setOnClickListener(v->{
                if(holder[0]!=null)holder[0].dismiss();
                switch(k){
                    case "preview": backupFromFolders=manage; if(manage) act.show("Gallery"); openBackup(p,null,deleted); break;
                    case "sync": syncPool(p); break;
                    case "restore": restoreAll(p,null); break;
                    case "reconnect": {
                        Models.Pool np=poolFromManifest(findManifest(p.id));
                        store.upsertPool(np); act.toast("Reconnected — choose device folder in pool to back up again");
                        refreshPools(); break; }
                    case "delset":
                        act.holdConfirmDialog("Delete backup set?",
                            "The sync set is removed from this app. Cloud files and the backup manifest stay, so Preview and Download all keep working.",
                            "Hold to delete set",()->{
                                List<Models.Pool> l=store.pools();
                                l.removeIf(x->x.id.equals(p.id)); store.savePools(l);
                                discoverBackups(false); refreshPools();
                            }); break;
                    case "delcloud":
                        act.holdConfirmDialog("Delete cloud backup?",
                            "Deletes backup files and manifest from every pool account. This cannot be undone.",
                            "Hold to delete cloud backup",()->deleteCloudBackup(p)); break;
                }
            });
            body.addView(b);
        }
        holder[0]=act.themedDialog(p.name,body,new String[]{"Close"},
            new boolean[]{false},new Runnable[]{null});
        holder[0].show();
    }
    JSONObject findManifest(String poolId){
        for(JSONObject m:discoveredManifests())
            if(m.optString("poolId").equals(poolId)) return m;
        return new JSONObject();
    }
    JSONObject readManifest(Remote r,String poolId){
        try(InputStream in=r.download(manifestPath(poolId))){
            return new JSONObject(new String(Http.readAll(in),"UTF-8"));
        }catch(Exception e){ return null; }
    }
    void writeManifest(Models.Pool p,JSONObject manifest) throws Exception {
        manifest.put("version",1); manifest.put("poolId",p.id);
        manifest.put("name",p.name); manifest.put("provider",p.provider);
        manifest.put("localName",p.localName);
        manifest.put("updated",System.currentTimeMillis());
        JSONArray accs=new JSONArray();
        for(String aid:p.accountIds){
            Models.Account a=store.account(aid); if(a==null)continue;
            JSONObject ao=new JSONObject(); ao.put("accountId",a.id);
            ao.put("identity",!a.googleAccount.isEmpty()?a.googleAccount
                :!a.username.isEmpty()?a.username:a.label());
            accs.put(ao);
        }
        manifest.put("accounts",accs);
        byte[] bytes=manifest.toString().getBytes("UTF-8");
        // replicate to every pool account
        for(String aid:p.accountIds){
            Models.Account a=store.account(aid); if(a==null)continue;
            Remote r=null;
            try{ r=SyncEngine.remoteFor(a,store); r.connect();
                r.mkdirs(Remote.parent(manifestPath(p.id)));
                r.uploadForce(manifestPath(p.id),new ByteArrayInputStream(bytes),bytes.length);
            }catch(Exception ignored){} finally { if(r!=null)r.close(); }
        }
        // cache locally for deleted-set discovery
        List<JSONObject> disc=discoveredManifests();
        disc.removeIf(m->m.optString("poolId").equals(p.id)); disc.add(manifest);
        JSONArray arr=new JSONArray(); for(JSONObject m:disc)arr.put(m);
        store.put("discoveredPools",arr.toString());
    }
    JSONObject mergeManifests(Models.Pool p){
        JSONObject best=null; long bestT=-1;
        for(String aid:p.accountIds){
            Models.Account a=store.account(aid); if(a==null)continue;
            Remote r=null;
            try{ r=SyncEngine.remoteFor(a,store); r.connect();
                JSONObject m=readManifest(r,p.id);
                if(m!=null&&m.optLong("updated")>bestT){best=m;bestT=m.optLong("updated");}
            }catch(Exception ignored){} finally { if(r!=null)r.close(); }
        }
        if(best==null){ best=findManifest(p.id); }
        if(best==null||best.length()==0){
            best=new JSONObject();
            try{ best.put("files",new JSONArray()); }catch(Exception ignored){}
        }
        return best;
    }
    void syncPool(Models.Pool p){
        if(p.localUri==null||p.localUri.isEmpty()){
            act.infoDialog("Choose device folder",
                "This backup was reconnected from cloud. Create a pool with a device folder to back up again — Preview and Download all already work.");
            return;
        }
        if(!poolBusy.add(p.id)){ act.toast("Backup already running"); return; }
        refreshPools();
        ProgressDialog pd=new ProgressDialog("Backing up "+p.name); pd.show();
        exec.execute(()->{
            try{
                JSONObject manifest=mergeManifests(p);
                JSONArray filesArr=manifest.optJSONArray("files");
                if(filesArr==null){ filesArr=new JSONArray(); manifest.put("files",filesArr); }
                Map<String,JSONObject> byRel=new HashMap<>();
                for(int i=0;i<filesArr.length();i++){
                    JSONObject f=filesArr.getJSONObject(i); byRel.put(f.optString("rel"),f);
                }
                // account quotas / free space in fill order
                List<Models.Account> accs=new ArrayList<>();
                Map<String,Long> free=new HashMap<>();
                JSONObject st=store.status();
                for(String aid:p.accountIds){
                    Models.Account a=store.account(aid); if(a==null)continue;
                    accs.add(a);
                    long f=Long.MAX_VALUE/4;
                    Remote r=null;
                    try{ r=SyncEngine.remoteFor(a,store); r.connect();
                        long[] q=r.quota();
                        if(q!=null){ st.put("quota_"+a.id,q[0]+":"+q[1]);
                            if(q[1]>0) f=Math.max(0,q[1]-q[0]-8L*1024*1024); }
                    }catch(Exception ignored){} finally { if(r!=null)r.close(); }
                    free.put(a.id,f);
                }
                store.saveStatus(st);
                LocalTree tree=new LocalTree(act,p.localUri);
                Map<String,LocalTree.Node> nodes=tree.scan(true);
                List<LocalTree.Node> todo=new ArrayList<>();
                long total=0;
                for(LocalTree.Node n:nodes.values()){
                    if(n.dir) continue;
                    JSONObject old=byRel.get(n.rel);
                    if(old!=null&&old.optLong("size")==n.size&&old.optLong("mtime")==n.mtime)
                        continue; // already backed up
                    todo.add(n); total+=n.size;
                }
                todo.sort((x,y)->x.rel.compareTo(y.rel));
                long done=0; int uploaded=0,skipped=0; List<String> errors=new ArrayList<>();
                Map<String,Remote> remotes=new HashMap<>();
                try{
                    for(LocalTree.Node n:todo){
                        // fill -> overflow: first account with room for whole file
                        Models.Account target=null;
                        JSONObject old=byRel.get(n.rel);
                        if(old!=null){
                            Models.Account oa=store.account(old.optString("accountId"));
                            if(oa!=null&&free.getOrDefault(oa.id,0L)>=0) target=oa; // update in place
                        }
                        if(target==null) for(Models.Account a:accs)
                            if(free.getOrDefault(a.id,0L)>=n.size){ target=a; break; }
                        if(target==null){
                            errors.add(n.rel+" — no pool account has "+MainActivity.fmtBytes(n.size)+" free");
                            skipped++; continue;
                        }
                        Remote r=remotes.get(target.id);
                        if(r==null){ r=SyncEngine.remoteFor(target,store); r.connect();
                            remotes.put(target.id,r); }
                        String remotePath=backupRoot(p.id)+n.rel;
                        MessageDigest md=MessageDigest.getInstance("SHA-256");
                        try(InputStream in=tree.open(n)){
                            InputStream tee=new FilterInputStream(in){
                                public int read() throws IOException { int b=super.read();
                                    if(b>=0)md.update((byte)b); return b; }
                                public int read(byte[] b,int o,int l) throws IOException {
                                    int k=super.read(b,o,l); if(k>0)md.update(b,o,k); return k; }
                            };
                            r.uploadForce(remotePath,tee,n.size);
                        }
                        StringBuilder hash=new StringBuilder();
                        for(byte b:md.digest()) hash.append(String.format("%02x",b));
                        JSONObject f=new JSONObject();
                        f.put("rel",n.rel); f.put("size",n.size); f.put("mtime",n.mtime);
                        f.put("hash",hash.toString()); f.put("accountId",target.id);
                        f.put("remotePath",remotePath);
                        byRel.put(n.rel,f);
                        free.put(target.id,free.get(target.id)-n.size);
                        done+=n.size; uploaded++;
                        pd.update(done,total,n.rel);
                    }
                } finally { for(Remote r:remotes.values()) r.close(); }
                JSONArray newFiles=new JSONArray();
                for(JSONObject f:byRel.values()) newFiles.put(f);
                manifest.put("files",newFiles);
                writeManifest(p,manifest);
                p.lastBackup=System.currentTimeMillis(); store.upsertPool(p);
                final int up=uploaded,sk=skipped; final List<String> errs=errors;
                act.runOnUiThread(()->{ pd.dismiss(); poolBusy.remove(p.id);
                    act.infoDialog("Backup complete",
                        up+" file(s) uploaded, "+sk+" skipped."
                        +(errs.isEmpty()?"":"\n\n"+String.join("\n",errs.subList(0,Math.min(5,errs.size())))));
                    refreshPools();
                });
            }catch(Exception e){
                act.runOnUiThread(()->{ pd.dismiss(); poolBusy.remove(p.id); refreshPools();
                    act.infoDialog("Backup failed",plain(e)); });
            }
        });
    }
    void discoverBackups(boolean announce){
        if(announce) act.toast("Scanning accounts for cloud backups…");
        exec.execute(()->{
            Map<String,JSONObject> found=new LinkedHashMap<>();
            for(JSONObject m:discoveredManifests()) found.put(m.optString("poolId"),m);
            for(Models.Account a:store.accounts()){
                if(a.provider.equals("MEGA")) continue;
                Remote r=null;
                try{
                    r=SyncEngine.remoteFor(a,store); r.connect();
                    for(Remote.Entry e:r.list("/LightsAutosync/.backup")){
                        if(!e.dir) continue;
                        String pid=Remote.name(e.path);
                        JSONObject m=readManifest(r,pid);
                        if(m!=null){
                            JSONObject old=found.get(pid);
                            if(old==null||m.optLong("updated")>old.optLong("updated"))
                                found.put(pid,m);
                        }
                    }
                }catch(Exception ignored){} finally { if(r!=null)r.close(); }
            }
            JSONArray arr=new JSONArray(); for(JSONObject m:found.values())arr.put(m);
            store.put("discoveredPools",arr.toString());
            if(announce) act.runOnUiThread(()->{
                act.toast(found.size()+" cloud backup(s) found"); refreshPools(); });
        });
    }
    void openBackup(Models.Pool p,JSONObject manifest,boolean deleted){
        activePool=p; poolDeleted=deleted; backupPath="/"; search="";
        if(manifest!=null){ activeManifest=manifest; mode="backup"; rebuild(); return; }
        act.toast("Loading backup…");
        exec.execute(()->{
            JSONObject m=mergeManifests(p);
            act.runOnUiThread(()->{ activeManifest=m; mode="backup"; rebuild(); });
        });
    }
    void backupScreen(){
        topBar(activePool.name+" backup",
            (poolDeleted?"Set deleted — cloud copy kept · ":"")
            +activePool.provider+" pool · "+backupPath,
            ()->{ if(backupPath.equals("/")){mode="accounts";rebuild();}
                  else {backupPath=Remote.parent(backupPath);rebuild();} });
        // build virtual items for backupPath from manifest
        items=new ArrayList<>(); loading=false; loadError=null;
        JSONArray files=activeManifest.optJSONArray("files");
        Map<String,Integer> folderCounts=new TreeMap<>();
        Map<String,Long> folderSizes=new HashMap<>();
        if(files!=null) for(int i=0;i<files.length();i++){
            JSONObject f=files.optJSONObject(i); if(f==null)continue;
            String rel=f.optString("rel");
            String parent=Remote.parent(rel);
            if(parent.equals(backupPath)){
                Models.Account a=findAccount(f.optString("accountId"),"",activePool.provider);
                if(a==null){ a=new Models.Account(); a.provider=activePool.provider;
                    a.name="Account not connected"; }
                Remote.Entry e=new Remote.Entry(f.optString("remotePath"),false,
                    f.optLong("size"),f.optLong("mtime"));
                e.hash=f.optString("hash");
                Item it=new Item(a,e); it.rel=rel; items.add(it);
            } else if(rel.startsWith(backupPath.equals("/")?"/":backupPath+"/")){
                String rest=rel.substring(backupPath.equals("/")?1:backupPath.length()+1);
                String first=rest.split("/")[0];
                if(rest.contains("/")){
                    folderCounts.put(first,folderCounts.getOrDefault(first,0)+1);
                    folderSizes.put(first,folderSizes.getOrDefault(first,0L)+f.optLong("size"));
                }
            }
        }
        List<Item> folderItems=new ArrayList<>();
        for(Map.Entry<String,Integer> en:folderCounts.entrySet()){
            Models.Account a=new Models.Account(); a.provider=activePool.provider; a.name="Pool";
            String rel=Remote.join(backupPath,en.getKey());
            Remote.Entry e=new Remote.Entry(rel,true,folderSizes.getOrDefault(en.getKey(),0L),0);
            e.childCount=en.getValue();
            Item it=new Item(a,e); it.rel=rel; folderItems.add(it);
        }
        folderItems.addAll(items); items=folderItems;
        boolean dlBusy=poolBusy.contains(activePool.id+":restore");
        Button dl=act.terraButton(dlBusy?"Downloading backup\u2026":"Download all backup");
        dl.setEnabled(!dlBusy); dl.setAlpha(dlBusy?0.55f:1f);
        dl.setOnClickListener(v->restoreAll(activePool,activeManifest));
        content.addView(dl);
        if(poolDeleted){
            TextView note=text("Backup set deleted — cloud copy kept. Reconnect or manage this pool in the Folders tab.",
                13,MainActivity.MUTED,false);
            note.setPadding(0,dp(8),0,0); content.addView(note);
        }
        itemsBox=new LinearLayout(act); itemsBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(itemsBox); renderItems();
    }
    void removeFromManifest(Item it){
        if(activeManifest==null||it.rel==null) return;
        try{
            JSONArray files=activeManifest.optJSONArray("files");
            JSONArray keep=new JSONArray();
            if(files!=null) for(int i=0;i<files.length();i++){
                JSONObject f=files.getJSONObject(i);
                if(!f.optString("rel").equals(it.rel)) keep.put(f);
            }
            activeManifest.put("files",keep);
            writeManifest(activePool,activeManifest);
        }catch(Exception ignored){}
    }
    void deleteCloudBackup(Models.Pool p){
        ProgressDialog pd=new ProgressDialog("Deleting cloud backup"); pd.show();
        exec.execute(()->{
            try{
                JSONObject m=mergeManifests(p);
                JSONArray files=m.optJSONArray("files");
                Map<String,Remote> remotes=new HashMap<>();
                try{
                    if(files!=null) for(int i=0;i<files.length();i++){
                        JSONObject f=files.getJSONObject(i);
                        Models.Account a=store.account(f.optString("accountId"));
                        if(a==null) continue;
                        Remote r=remotes.get(a.id);
                        if(r==null){ r=SyncEngine.remoteFor(a,store); r.connect();
                            remotes.put(a.id,r); }
                        try{ r.delete(f.optString("remotePath"),false); }catch(Exception ignored){}
                        pd.update(i+1,files.length(),f.optString("rel"));
                    }
                    for(String aid:p.accountIds){
                        Models.Account a=store.account(aid); if(a==null)continue;
                        Remote r=remotes.get(a.id);
                        if(r==null){ r=SyncEngine.remoteFor(a,store); r.connect();
                            remotes.put(a.id,r); }
                        try{ r.delete(manifestPath(p.id),false); }catch(Exception ignored){}
                        try{ r.delete(backupRoot(p.id),true); }catch(Exception ignored){}
                    }
                } finally { for(Remote r:remotes.values()) r.close(); }
                List<JSONObject> disc=discoveredManifests();
                disc.removeIf(x->x.optString("poolId").equals(p.id));
                JSONArray arr=new JSONArray(); for(JSONObject x:disc)arr.put(x);
                store.put("discoveredPools",arr.toString());
                List<Models.Pool> l=store.pools(); l.removeIf(x->x.id.equals(p.id));
                store.savePools(l);
                act.runOnUiThread(()->{ pd.dismiss(); mode="accounts";
                    act.toast("Cloud backup deleted"); refreshPools(); });
            }catch(Exception e){
                act.runOnUiThread(()->{ pd.dismiss();
                    act.infoDialog("Delete failed",plain(e)); });
            }
        });
    }
    void restoreAll(Models.Pool p,JSONObject manifest){
        if(poolBusy.contains(p.id+":restore")){ act.toast("Download already running"); return; }
        restorePool=p; restoreManifest=manifest;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            |Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        act.toast("Choose where to download the backup");
        act.startActivityForResult(i,REQ_RESTORE_TREE);
    }
    void doRestore(Uri treeUri){
        final Models.Pool p=restorePool;
        poolBusy.add(p.id+":restore"); refreshPools();
        ProgressDialog pd=new ProgressDialog("Downloading backup"); pd.show();
        exec.execute(()->{
            try{
                JSONObject m=restoreManifest!=null?restoreManifest:mergeManifests(p);
                JSONArray files=m.optJSONArray("files");
                if(files==null||files.length()==0) throw new Exception("Backup is empty");
                LocalTree tree=new LocalTree(act,treeUri.toString());
                Map<String,LocalTree.Node> existing=tree.scan(true);
                long total=0; for(int i=0;i<files.length();i++)
                    total+=files.getJSONObject(i).optLong("size");
                long done=0; int downloaded=0,skipped=0;
                Map<String,Remote> remotes=new HashMap<>();
                try{
                    for(int i=0;i<files.length();i++){
                        JSONObject f=files.getJSONObject(i);
                        String rel=f.optString("rel");
                        LocalTree.Node ex=existing.get(rel);
                        if(ex!=null&&!ex.dir&&ex.size==f.optLong("size")){
                            skipped++; done+=f.optLong("size");
                            pd.update(done,total,rel+" (already there)"); continue;
                        }
                        Models.Account a=findAccount(f.optString("accountId"),"",p.provider);
                        if(a==null||a.id.isEmpty()){ skipped++; continue; }
                        Remote r=remotes.get(a.id);
                        if(r==null){ r=SyncEngine.remoteFor(a,store); r.connect();
                            remotes.put(a.id,r); }
                        try(InputStream in=r.download(f.optString("remotePath"))){
                            tree.write(rel,in);
                        }
                        downloaded++; done+=f.optLong("size");
                        pd.update(done,total,rel);
                    }
                } finally { for(Remote r:remotes.values()) r.close(); }
                final int dl=downloaded,sk=skipped;
                act.runOnUiThread(()->{ pd.dismiss(); poolBusy.remove(p.id+":restore"); refreshPools();
                    act.infoDialog("Restore complete",
                        dl+" file(s) downloaded, "+sk+" skipped (already there / account missing)."); });
            }catch(Exception e){
                act.runOnUiThread(()->{ pd.dismiss(); poolBusy.remove(p.id+":restore"); refreshPools();
                    act.infoDialog("Restore failed",plain(e)); });
            }
        });
    }
    boolean handleActivityResult(int request,Uri uri){
        if(request==REQ_POOL_TREE){
            try{ act.getContentResolver().takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }catch(Exception ignored){}
            draftPoolUri=uri.toString();
            String id=android.provider.DocumentsContract.getTreeDocumentId(uri);
            draftPoolLocal=id.contains(":")?id.substring(id.indexOf(':')+1):id;
            if(draftPoolLocal.isEmpty()) draftPoolLocal="Internal storage";
            poolSetup(); return true;
        }
        if(request==REQ_RESTORE_TREE){
            try{ act.getContentResolver().takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }catch(Exception ignored){}
            doRestore(uri); return true;
        }
        return false;
    }
}
