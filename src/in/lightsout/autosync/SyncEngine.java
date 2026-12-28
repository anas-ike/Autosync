package in.lightsout.autosync;

import android.content.Context;
import org.json.JSONObject;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Pattern;

public class SyncEngine {
    /** One sync at a time across manual, autosync and instant triggers. */
    private static final java.util.concurrent.atomic.AtomicBoolean SYNCING=
        new java.util.concurrent.atomic.AtomicBoolean(false);
    public static boolean isSyncing(){ return SYNCING.get(); }
    static String cleanMsg(Exception e){
        String m=e.getMessage()==null?e.toString():e.getMessage();
        m=m.replaceAll("(?s)<[^>]+>"," ").replaceAll("\\s+"," ").trim();
        return m.length()>200?m.substring(0,200):m;
    }
    public interface Progress {
        void onProgress(String msg);
        default void onDetail(int doneFiles,int totalFiles,long doneBytes,long totalBytes,String current){}
        default void onSpeed(long bytesPerSec,long etaSec,int activeFiles){}
    }
    public static class Action {
        public String kind, rel; public long size;
        LocalTree.Node ln; Remote.Entry re;
        Action(String k,String r,long sz,LocalTree.Node l,Remote.Entry e){kind=k;rel=r;size=sz;ln=l;re=e;}
    }
    public static class Plan {
        public int upload, download, deleteLocal, deleteRemote, skipped, excluded, remoteFiles, localFiles;
        public long uploadBytes, downloadBytes, skippedBytes, localBytes;
        public List<String> remoteFolders=new ArrayList<>(), uploadList=new ArrayList<>(),
            downloadList=new ArrayList<>(), skippedList=new ArrayList<>(), deleteList=new ArrayList<>();
        // Per-file sizes parallel to uploadList/downloadList (scan overview).
        public List<Long> uploadSizes=new ArrayList<>(), downloadSizes=new ArrayList<>();
        final List<Action> actions=new ArrayList<>();
        final JSONObject seedSnap=new JSONObject();
        public int totalFiles(){ return upload+download+deleteLocal+deleteRemote; }
        public long totalBytes(){ return uploadBytes+downloadBytes; }
        public String text(){
            StringBuilder b=new StringBuilder();
            b.append("Already in cloud: ").append(remoteFiles).append(" files");
            if(!remoteFolders.isEmpty()){
                b.append("\nFolders already there: ");
                int n=Math.min(remoteFolders.size(),12);
                for(int i=0;i<n;i++){ if(i>0)b.append(", "); b.append(remoteFolders.get(i)); }
                if(remoteFolders.size()>n) b.append(" … +").append(remoteFolders.size()-n).append(" more");
            }
            b.append("\n\n✓ Already synced — will skip: ").append(skipped)
             .append(" files / ").append(MainActivity.fmtBytes(skippedBytes));
            b.append("\n↑ To upload: ").append(upload).append(" files / ").append(MainActivity.fmtBytes(uploadBytes));
            b.append("\n↓ To download: ").append(download).append(" files / ").append(MainActivity.fmtBytes(downloadBytes));
            b.append("\nTo delete: ").append(deleteLocal+deleteRemote).append(" files")
             .append(" (device ").append(deleteLocal).append(", cloud ").append(deleteRemote).append(")");
            if(excluded>0) b.append("\nExcluded by rules/size: ").append(excluded).append(" files");
            appendList(b,"\n\nWill upload:",uploadList);
            appendList(b,"\n\nWill download:",downloadList);
            appendList(b,"\n\nAlready there (skip):",skippedList);
            appendList(b,"\n\nWill delete:",deleteList);
            return b.toString();
        }
        private static void appendList(StringBuilder b,String title,List<String> l){
            if(l.isEmpty()) return;
            b.append(title);
            int n=Math.min(l.size(),15);
            for(int i=0;i<n;i++) b.append("\n  ").append(l.get(i));
            if(l.size()>n) b.append("\n  … +").append(l.size()-n).append(" more");
        }
    }
    public static class Result {
        public int uploaded, downloaded, deletedLocal, deletedRemote, skipped, errors;
        public long bytesUp, bytesDown, skippedBytes;
        public String summary(){
            return "Upload "+uploaded+" files, Download "+downloaded+" files, "
                +"Skipped (already synced) "+skipped+" files, "
                +"Deleted in device "+deletedLocal+", Deleted in cloud "+deletedRemote
                +(errors>0?", Errors "+errors:"");
        }
    }
    public static Remote remoteFor(Models.Account a,Store store) throws Exception {
        switch(a.provider){
            case "WebDAV": case "Nextcloud": case "ownCloud": return new WebDavRemote(a);
            case "FTP": return new FtpRemote(a);
            case "SFTP (ssh/scp)": return new SftpRemote(a);
            case "LAN/SMB": return new SmbRemote(a);
            case "MEGA": throw new Exception(
                "MEGA needs its native SDK + end-to-end crypto, which is not in v1.0. "
                +"Use WebDAV/Nextcloud or another provider for now — MEGA is on the roadmap in the README.");
            default:
                if(a.googleAccount.isEmpty()&&!a.treeUri.isEmpty()) return new SafRemote(store.ctx,a);
                return new CloudRemote(a,store);
        }
    }
    private final Context ctx; private final Store store; private final Progress progress;
    private boolean quiet=false; private long lastProgWrite=0;
    public SyncEngine(Context ctx,Progress p){ this.ctx=ctx; store=new Store(ctx); progress=p; }
    private void say(String m){ if(progress!=null) progress.onProgress(m); }
    private void log(String m){
        store.log(new SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(new Date())+"  "+m);
    }

    public Result syncAll(String source) throws Exception {
        if(!SYNCING.compareAndSet(false,true)){
            log("Sync trigger: "+source+" skipped (sync already running)");
            say("Sync already running");
            return new Result();
        }
        try{ return syncAllLocked(source); }
        finally{ SYNCING.set(false); }
    }
    /** Clear stale progress so a new run never shows the last run's 6/6 100%. */
    private static void resetProgress(JSONObject status) throws Exception {
        status.put("progDoneFiles",0); status.put("progTotalFiles",0);
        status.put("progDoneBytes",0); status.put("progTotalBytes",0);
        status.put("progCurrent",""); status.put("progSkipped",0);
        status.put("progSpeedBps",0); status.put("progEtaSec",-1); status.put("progActive",0);
    }
    /** Manual sync of one pair (from Scan preview). Refuses disabled pairs. */
    public Result syncSingle(String pairId,boolean forceReupload,String source) throws Exception {
        if(!SYNCING.compareAndSet(false,true)){
            log("Sync trigger: "+source+" skipped (sync already running)"); say("Sync already running");
            return new Result();
        }
        log("Sync trigger: "+source);
        try{
            Models.Pair target=null;
            for(Models.Pair p:store.pairs()) if(p.id.equals(pairId)) target=p;
            if(target==null){ log("Sync skipped: folder pair not found"); return new Result(); }
            if(!target.enabled){ log("Skipped (pair is OFF): "+target.name); say("Pair is off — sync skipped"); return new Result(); }
            long start=System.currentTimeMillis();
            JSONObject status=store.status();
            status.put("lastStart",start); status.put("state","Syncing");
            resetProgress(status); store.saveStatus(status);
            Result r=syncPair(target,forceReupload);
            long end=System.currentTimeMillis();
            status=store.status();
            status.put("lastStart",start); status.put("lastEnd",end);
            status.put("durationSec",Math.max(0,(end-start)/1000));
            status.put("state",r.errors>0?"Finished with errors":"Ready");
            status.put("uploaded",r.uploaded); status.put("downloaded",r.downloaded);
            status.put("deletedLocal",r.deletedLocal); status.put("deletedRemote",r.deletedRemote);
            status.put("bytesUp",r.bytesUp); status.put("bytesDown",r.bytesDown);
            status.put("skipped",r.skipped); status.put("skippedBytes",r.skippedBytes);
            status.put("errors",r.errors>0?r.errors+" file(s) failed — see Activity":"");
            store.saveStatus(status);
            log("Sync finished: "+r.summary());
            return r;
        } finally { SYNCING.set(false); }
    }
    private boolean pairStillEnabled(String pairId){
        for(Models.Pair p:store.pairs()) if(p.id.equals(pairId)) return p.enabled;
        return false;
    }
    private Result syncAllLocked(String source) throws Exception {
        log("Sync trigger: "+source);
        List<Models.Pair> pairs=store.pairs();
        Result total=new Result(); int enabled=0;
        long start=System.currentTimeMillis();
        JSONObject status=store.status();
        status.put("lastStart",start); status.put("state","Syncing");
        resetProgress(status); store.saveStatus(status);
        StringBuilder errors=new StringBuilder();
        for(Models.Pair p:pairs){
            if(!p.enabled){ log("Skipped (pair is OFF): "+p.name); continue; } enabled++;
            try{
                Result r=syncPair(p);
                total.uploaded+=r.uploaded; total.downloaded+=r.downloaded;
                total.deletedLocal+=r.deletedLocal; total.deletedRemote+=r.deletedRemote;
                total.skipped+=r.skipped; total.skippedBytes+=r.skippedBytes; total.errors+=r.errors;
                total.bytesUp+=r.bytesUp; total.bytesDown+=r.bytesDown;
            }catch(Exception e){
                total.errors++;
                errors.append(p.name.isEmpty()?"Folder pair":p.name).append(": ").append(cleanMsg(e)).append("\n");
                log("ERROR "+p.name+": "+cleanMsg(e));
            }
        }
        long end=System.currentTimeMillis();
        status=store.status();
        status.put("lastStart",start); status.put("lastEnd",end);
        status.put("durationSec",Math.max(0,(end-start)/1000));
        status.put("state",enabled==0?"Nothing to sync":(total.errors>0?"Finished with errors":"Ready"));
        status.put("uploaded",total.uploaded); status.put("downloaded",total.downloaded);
        status.put("deletedLocal",total.deletedLocal); status.put("deletedRemote",total.deletedRemote);
        status.put("bytesUp",total.bytesUp); status.put("bytesDown",total.bytesDown);
        status.put("skipped",total.skipped); status.put("skippedBytes",total.skippedBytes);
        status.put("errors",errors.toString());
        store.saveStatus(status);
        log("Sync finished: "+total.summary());
        return total;
    }

    private boolean included(Models.Pair p,String rel,boolean dir,Models.Settings s,Result r){
        String name=Remote.name(rel);
        // Android temp files for recordings/downloads still in progress
        // (.pending-...): not finished yet, so never sync or error on them.
        // The finished file appears under its real name and syncs then.
        if(name.startsWith(".pending-")||name.equals(".pending")) return false;
        if(p.excludeHidden&&name.startsWith(".")){ excluded(rel,s,r); return false; }
        if(p.excludeSubfolders&&rel.indexOf('/',1)>=0){ excluded(rel,s,r); return false; }
        if(p.selectByName){
            List<String> inc=lines(p.includePatterns), exc=lines(p.excludePatterns);
            if(!inc.isEmpty()&&!matchesAny(inc,rel)){ excluded(rel,s,r); return false; }
            if(matchesAny(exc,rel)){ excluded(rel,s,r); return false; }
        }
        return true;
    }
    private void excluded(String rel,Models.Settings s,Result r){
        r.skipped++;
        if(!quiet&&!s.hideExclusions) log("Excluded by name/hidden rule: "+rel);
    }
    private static List<String> lines(String s){
        List<String> out=new ArrayList<>();
        if(s==null) return out;
        for(String l:s.split("\n")){ l=l.trim(); if(!l.isEmpty()) out.add(l); }
        return out;
    }
    static boolean matchesAny(List<String> patterns,String rel){
        for(String pat:patterns){
            String p=pat.startsWith("/")?pat:"**/"+pat;
            if(glob(p).matcher(rel).matches()) return true;
            // matching a folder matches everything inside it
            String parent=Remote.parent(rel);
            while(!parent.equals("/")){
                if(glob(p).matcher(parent).matches()) return true;
                parent=Remote.parent(parent);
            }
        }
        return false;
    }
    static Pattern glob(String pat){
        StringBuilder re=new StringBuilder();
        for(int i=0;i<pat.length();i++){
            char c=pat.charAt(i);
            if(c=='*'){
                if(i+1<pat.length()&&pat.charAt(i+1)=='*'){ re.append(".*"); i++;
                    if(i+1<pat.length()&&pat.charAt(i+1)=='/') i++; }
                else re.append("[^/]*");
            } else if(c=='?') re.append("[^/]");
            else if(c=='['){
                int j=pat.indexOf(']',i);
                if(j>i){ String inside=pat.substring(i+1,j).replace("!","^");
                    re.append('[').append(inside).append(']'); i=j; }
                else re.append("\\[");
            } else if(c=='{'){
                int j=pat.indexOf('}',i);
                if(j>i){
                    String inside=pat.substring(i+1,j);
                    if(inside.contains("..")){
                        String[] ab=inside.split("\\.\\.");
                        try{
                            int lo=Integer.parseInt(ab[0]), hi=Integer.parseInt(ab[1]);
                            StringBuilder alt=new StringBuilder("(?:");
                            for(int n=lo;n<=hi&&n<lo+500;n++){ if(n>lo)alt.append('|'); alt.append(n); }
                            re.append(alt.append(')'));
                        }catch(Exception e){ re.append(Pattern.quote(inside)); }
                    } else {
                        re.append("(?:");
                        String[] parts=inside.split(",");
                        for(int k=0;k<parts.length;k++){ if(k>0)re.append('|'); re.append(Pattern.quote(parts[k])); }
                        re.append(')');
                    }
                    i=j;
                } else re.append("\\{");
            } else if(c=='\\'&&i+1<pat.length()){ re.append(Pattern.quote(String.valueOf(pat.charAt(++i)))); }
            else re.append(Pattern.quote(String.valueOf(c)));
        }
        return Pattern.compile(re.toString(),Pattern.CASE_INSENSITIVE);
    }

    private static boolean same(long sizeA,long mtA,long sizeB,long mtB){
        if(sizeA!=sizeB) return false;
        if(mtA==0||mtB==0) return true;
        return Math.abs(mtA-mtB)<=2000;
    }
    /** Already-there detection: same path+size counts as identical (skip, never
        re-upload) unless our snapshot shows the local file changed since last sync. */
    private static boolean identical(String rel,LocalTree.Node ln,Remote.Entry re,JSONObject snap){
        if(ln==null||re==null||ln.size!=re.size) return false;
        if(same(ln.size,ln.mtime,re.size,re.mtime)) return true;
        String old=snap.optString(rel,"");
        if(old.isEmpty()) return true; // pre-existing in cloud, same size -> skip
        return old.equals(sig(ln.size,ln.mtime))||old.equals(sig(re.size,re.mtime));
    }
    private static String sig(long size,long mt){ return size+":"+mt; }

    /** Scan local + remote and compute what a sync would do. No changes made. */
    public Plan scanPair(Models.Pair p) throws Exception {
        Models.Account acc=store.account(p.accountId);
        if(acc==null) throw new Exception("Account missing for pair "+p.name);
        if(p.localUri.isEmpty()) throw new Exception("Choose a local folder first");
        quiet=true;
        Remote remote=remoteFor(acc,store);
        try{
            remote.connect();
            return buildPlan(p,remote,new Result(),false);
        } finally { quiet=false; remote.close(); }
    }

    private Plan buildPlan(Models.Pair p,Remote remote,Result r,boolean forceReupload) throws Exception {
        Models.Settings s=store.settings();
        LocalTree local=new LocalTree(ctx,p.localUri);
        Map<String,LocalTree.Node> localAll=local.scan(!p.excludeSubfolders);
        Map<String,LocalTree.Node> L=new TreeMap<>();
        for(LocalTree.Node n:localAll.values()){
            if(n.rel.equals("/")||n.dir) continue;
            if(included(p,n.rel,false,s,r)) L.put(n.rel,n);
        }
        Map<String,Remote.Entry> R=new TreeMap<>();
        List<String> remoteDirs=new ArrayList<>();
        String root=Remote.norm(p.remotePath);
        List<Remote.Entry> listing;
        try{ listing=remote.listRecursive(root); }
        catch(Exception e){ listing=new ArrayList<>(); } // remote folder may not exist yet
        for(Remote.Entry e:listing){
            String rel=root.equals("/")?e.path:e.path.substring(Math.min(root.length(),e.path.length()));
            if(rel.isEmpty()) continue;
            if(e.dir){ remoteDirs.add(rel); continue; }
            if(included(p,rel,false,s,r)) R.put(rel,e);
        }
        JSONObject snap=store.snapshot(p.id);
        Plan plan=new Plan();
        plan.localFiles=L.size(); plan.remoteFiles=R.size();
        for(LocalTree.Node n:L.values()) plan.localBytes+=n.size;
        Collections.sort(remoteDirs); plan.remoteFolders=remoteDirs;
        plan.excluded=r.skipped;
        Set<String> all=new TreeSet<>(); all.addAll(L.keySet()); all.addAll(R.keySet());
        for(String rel:all){
            LocalTree.Node ln=L.get(rel); Remote.Entry re=R.get(rel);
            if(s.maxFileMB>0){
                long sz=ln!=null?ln.size:(re!=null?re.size:0);
                if(sz>s.maxFileMB*1024*1024){ plan.excluded++; continue; }
            }
            boolean ident=identical(rel,ln,re,snap);
            if(forceReupload){
                // Re-upload every local file even if identical in cloud.
                if(ln!=null){
                    addUp(plan,rel,ln,re);
                    if(p.method.equals("Upload then delete")) addDelLocal(plan,rel,ln,re);
                } else if(re!=null&&p.method.equals("Upload mirror")) addDelRemote(plan,rel,ln,re);
                continue;
            }
            switch(p.method){
                case "Upload only": {
                    if(ln==null) break;
                    String old=snap.optString(rel,"");
                    if(old.equals(sig(ln.size,ln.mtime))||ident) skip(plan,rel,ln.size,ln,re,sig(ln.size,ln.mtime));
                    else addUp(plan,rel,ln,re);
                    break; }
                case "Upload then delete": {
                    if(ln==null) break;
                    if(ident) skip(plan,rel,ln.size,ln,re,null);
                    else addUp(plan,rel,ln,re);
                    addDelLocal(plan,rel,ln,re);
                    break; }
                case "Upload mirror": {
                    if(ln!=null){ if(ident) skip(plan,rel,ln.size,ln,re,null); else addUp(plan,rel,ln,re); }
                    if(ln==null&&re!=null) addDelRemote(plan,rel,ln,re);
                    break; }
                case "Download only": {
                    if(re==null) break;
                    String old=snap.optString(rel,"");
                    if(old.equals(sig(re.size,re.mtime))||ident) skip(plan,rel,re.size,ln,re,sig(re.size,re.mtime));
                    else addDown(plan,rel,ln,re);
                    break; }
                case "Download then delete": {
                    if(re==null) break;
                    if(ident) skip(plan,rel,re.size,ln,re,null);
                    else addDown(plan,rel,ln,re);
                    addDelRemote(plan,rel,ln,re);
                    break; }
                case "Download mirror": {
                    if(re!=null){ if(ident) skip(plan,rel,re.size,ln,re,null); else addDown(plan,rel,ln,re); }
                    if(re==null&&ln!=null) addDelLocal(plan,rel,ln,re);
                    break; }
                default: { // Two-way
                    boolean inSnap=snap.has(rel);
                    if(ln!=null&&re!=null){
                        if(ident) skip(plan,rel,ln.size,ln,re,sig(ln.size,Math.max(ln.mtime,re.mtime)));
                        else if(ln.mtime>=re.mtime) addUp(plan,rel,ln,re);
                        else addDown(plan,rel,ln,re);
                    } else if(ln!=null){
                        if(inSnap) addDelLocal(plan,rel,ln,re); else addUp(plan,rel,ln,re);
                    } else if(re!=null){
                        if(inSnap) addDelRemote(plan,rel,ln,re); else addDown(plan,rel,ln,re);
                    }
                }
            }
        }
        return plan;
    }
    private void skip(Plan plan,String rel,long size,LocalTree.Node ln,Remote.Entry re,String seed) throws Exception {
        plan.skipped++; plan.skippedBytes+=size; plan.skippedList.add(rel);
        if(seed!=null) plan.seedSnap.put(rel,seed);
    }
    private void addUp(Plan plan,String rel,LocalTree.Node ln,Remote.Entry re){
        plan.upload++; plan.uploadBytes+=ln.size; plan.uploadList.add(rel);
        plan.uploadSizes.add(ln.size);
        plan.actions.add(new Action("upload",rel,ln.size,ln,re));
    }
    private void addDown(Plan plan,String rel,LocalTree.Node ln,Remote.Entry re){
        plan.download++; plan.downloadBytes+=re.size; plan.downloadList.add(rel);
        plan.downloadSizes.add(re.size);
        plan.actions.add(new Action("download",rel,re.size,ln,re));
    }
    private void addDelLocal(Plan plan,String rel,LocalTree.Node ln,Remote.Entry re){
        plan.deleteLocal++; plan.deleteList.add(rel+" (device)");
        plan.actions.add(new Action("deleteLocal",rel,0,ln,re));
    }
    private void addDelRemote(Plan plan,String rel,LocalTree.Node ln,Remote.Entry re){
        plan.deleteRemote++; plan.deleteList.add(rel+" (cloud)");
        plan.actions.add(new Action("deleteRemote",rel,0,ln,re));
    }

    // ---- parallel transfer state (one pair at a time, workers inside it) ----
    private final java.util.concurrent.atomic.AtomicInteger doneFilesA=new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicLong doneBytesA=new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicInteger activeA=new java.util.concurrent.atomic.AtomicInteger();
    private volatile long transferStartMs=0, lastSpeedBytes=0, lastSpeedMs=0;
    private volatile double speedBps=0;
    private volatile boolean pairStopped=false;
    private volatile long lastToggleCheckMs=0;
    private String currentPairId="";

    private boolean stopped(){
        if(pairStopped) return true;
        long now=System.currentTimeMillis();
        if(now-lastToggleCheckMs>1000){
            lastToggleCheckMs=now;
            if(!pairStillEnabled(currentPairId)) pairStopped=true;
        }
        return pairStopped;
    }
    /** Counting stream: byte progress + abort when pair turned OFF. */
    private class Counting extends java.io.FilterInputStream {
        long count=0;
        Counting(InputStream in){ super(in); }
        public int read(byte[] b,int off,int len) throws java.io.IOException {
            int n=super.read(b,off,len);
            if(n>0){ count+=n; doneBytesA.addAndGet(n);
                if(stopped()) throw new java.io.IOException("Sync stopped: pair turned OFF"); }
            return n;
        }
        public int read() throws java.io.IOException {
            int n=super.read(); if(n>=0){ count++; doneBytesA.incrementAndGet(); } return n;
        }
    }
    private void reportProgress(Plan plan,String current){
        int done=doneFilesA.get(); long doneB=Math.min(doneBytesA.get(),plan.totalBytes());
        int total=plan.totalFiles(); long totalB=plan.totalBytes();
        long now=System.currentTimeMillis();
        if(transferStartMs>0&&now-lastSpeedMs>=500){
            double inst=(doneBytesA.get()-lastSpeedBytes)*1000.0/Math.max(1,now-lastSpeedMs);
            speedBps=speedBps==0?inst:speedBps*0.6+inst*0.4; // smoothed
            lastSpeedBytes=doneBytesA.get(); lastSpeedMs=now;
        }
        long eta=(speedBps>1024&&totalB>doneB)?(long)((totalB-doneB)/speedBps):-1;
        say("Syncing "+done+"/"+total+" files • "+MainActivity.fmtBytes(doneB)
            +" / "+MainActivity.fmtBytes(totalB)+" • "+MainActivity.fmtBytes(Math.max(0,totalB-doneB))+" left"
            +(speedBps>1024?" • "+MainActivity.fmtBytes((long)speedBps)+"/s":"")
            +(eta>0?" • ETA "+eta+"s":"")
            +(current.isEmpty()?"":" • "+current));
        if(progress!=null){
            progress.onDetail(done,total,doneB,totalB,current);
            progress.onSpeed((long)speedBps,eta,activeA.get());
        }
        if(now-lastProgWrite>500||done>=total){
            lastProgWrite=now;
            try{
                JSONObject st=store.status();
                st.put("progDoneFiles",done); st.put("progTotalFiles",total);
                st.put("progDoneBytes",doneB); st.put("progTotalBytes",totalB);
                st.put("progCurrent",current); st.put("progSkipped",plan.skipped);
                st.put("progSpeedBps",(long)speedBps); st.put("progEtaSec",eta);
                st.put("progActive",activeA.get());
                store.saveStatus(st);
            }catch(Exception ignored){}
        }
    }

    public Result syncPair(Models.Pair p) throws Exception { return syncPair(p,false); }
    public Result syncPair(Models.Pair p,boolean forceReupload) throws Exception {
        Models.Account acc=store.account(p.accountId);
        if(acc==null) throw new Exception("Account missing for pair "+p.name);
        if(p.localUri.isEmpty()) throw new Exception("Local folder not set for pair "+p.name);
        Result r=new Result();
        say("Scanning "+(p.name.isEmpty()?p.remotePath:p.name)+" …");
        log("Sync started: "+p.name+" ("+p.method+(forceReupload?", re-upload all":"")+") "+p.localName+" ⇄ "+acc.provider+" "+p.remotePath);
        Remote remote=remoteFor(acc,store);
        try{
            remote.connect();
            remote.mkdirs(p.remotePath);
            Plan plan=buildPlan(p,remote,r,forceReupload);
            r.skipped+=plan.skipped; r.skippedBytes+=plan.skippedBytes;
            log("Scan: upload "+plan.upload+" ("+MainActivity.fmtBytes(plan.uploadBytes)+"), download "
                +plan.download+" ("+MainActivity.fmtBytes(plan.downloadBytes)+"), skip already synced "
                +plan.skipped+", delete "+(plan.deleteLocal+plan.deleteRemote));
            say("Scan done: "+plan.upload+" to upload, "+plan.download+" to download, "
                +plan.skipped+" already synced (skip)");
            LocalTree local=new LocalTree(ctx,p.localUri);
            local.scan(!p.excludeSubfolders);
            JSONObject snap=store.snapshot(p.id);
            JSONObject newSnap=new JSONObject(plan.seedSnap.toString());
            String root=Remote.norm(p.remotePath);

            // Parallel workers for cloud (stateless HTTP). Stateful single-
            // connection providers (FTP/SFTP/SMB/WebDAV/SAF) stay sequential.
            int workers=(remote instanceof CloudRemote)?store.settings().parallelTransfers:1;
            workers=Math.max(1,Math.min(8,workers));
            List<Action> transfers=new ArrayList<>(), deletes=new ArrayList<>();
            for(Action a:plan.actions)
                (a.kind.equals("upload")||a.kind.equals("download")?transfers:deletes).add(a);

            // Create the remote folder tree once upfront (parallel), so workers
            // never race to create the same folder or re-resolve paths per file.
            if(workers>1){
                Set<String> parents=new TreeSet<>();
                for(Action a:transfers) if(a.kind.equals("upload"))
                    parents.add(Remote.parent(Remote.join(root,a.rel.substring(1))));
                java.util.concurrent.ExecutorService mp=
                    java.util.concurrent.Executors.newFixedThreadPool(workers);
                List<java.util.concurrent.Future<?>> mf=new ArrayList<>();
                for(String par:parents){ final String pp=par;
                    mf.add(mp.submit(()->{ remote.mkdirs(pp); return null; })); }
                for(java.util.concurrent.Future<?> f:mf)
                    try{ f.get(); }catch(Exception ignored){ /* per-file retry surfaces it */ }
                mp.shutdownNow();
            }
            log("Transferring with "+workers+" parallel connection"+(workers==1?"":"s"));

            doneFilesA.set(0); doneBytesA.set(0); activeA.set(0);
            pairStopped=false; currentPairId=p.id; lastToggleCheckMs=System.currentTimeMillis();
            transferStartMs=System.currentTimeMillis(); lastSpeedMs=transferStartMs;
            lastSpeedBytes=0; speedBps=0;
            reportProgress(plan,"");
            Set<String> failedRels=java.util.Collections.synchronizedSet(new HashSet<>());
            Object snapLock=new Object(), resultLock=new Object();
            long[] lastSnapSave={0};
            // Adaptive limit: rate-limiting permanently shrinks concurrency.
            java.util.concurrent.atomic.AtomicInteger limit=
                new java.util.concurrent.atomic.AtomicInteger(workers);
            java.util.concurrent.ExecutorService pool=
                java.util.concurrent.Executors.newFixedThreadPool(workers);
            List<java.util.concurrent.Future<?>> futs=new ArrayList<>();
            for(Action a:transfers){
                futs.add(pool.submit(()->{
                    if(stopped()){ doneFilesA.incrementAndGet(); return null; }
                    boolean acquired=false;
                    try{
                        // Wait for a slot under the (possibly shrunk) limit.
                        while(!stopped()){
                            int cur=activeA.get();
                            if(cur<limit.get()&&activeA.compareAndSet(cur,cur+1)){ acquired=true; break; }
                            Thread.sleep(100);
                        }
                        if(acquired) runTransfer(a,p,local,remote,root,r,forceReupload,snap,newSnap,
                            snapLock,resultLock,lastSnapSave,failedRels,limit,plan);
                    }catch(InterruptedException ie){ Thread.currentThread().interrupt(); }
                    finally{
                        if(acquired) activeA.decrementAndGet();
                        doneFilesA.incrementAndGet();
                        reportProgress(plan,a.rel);
                    }
                    return null;
                }));
            }
            for(java.util.concurrent.Future<?> f:futs)
                try{ f.get(); }catch(Exception ignored){}
            pool.shutdownNow();
            if(pairStopped){
                log("Sync stopped: pair turned OFF — "+p.name);
                say("Pair turned off — sync stopped");
            } else {
                // Deletes after transfers, and never delete the source of a
                // transfer that failed (upload-then-delete / download-then-delete).
                for(Action a:deletes){
                    if(stopped()) break;
                    String remotePath=Remote.join(root,a.rel.substring(1));
                    try{
                        if(failedRels.contains(a.rel)){
                            log("Delete skipped (transfer failed): "+a.rel);
                        } else if(a.kind.equals("deleteLocal")){
                            if(a.ln!=null) local.delete(a.ln);
                            synchronized(resultLock){ r.deletedLocal++; }
                            log("Deleted in device: "+a.rel);
                        } else {
                            remote.delete(remotePath,false);
                            synchronized(resultLock){ r.deletedRemote++; }
                            log("Deleted in cloud: "+a.rel);
                        }
                    }catch(Exception e){
                        synchronized(resultLock){ r.errors++; }
                        log("ERROR "+a.rel+": "+cleanMsg(e));
                    }
                    doneFilesA.incrementAndGet();
                    reportProgress(plan,a.rel);
                }
            }
            if(p.deleteEmpty&&!pairStopped) local.deleteEmptyDirs();
            synchronized(snapLock){ store.saveSnapshot(p.id,newSnap); }
            try{
                long[] q=remote.quota();
                if(q!=null){
                    JSONObject st=store.status();
                    st.put("quota_"+acc.id,q[0]+":"+q[1]);
                    st.put("accountInfo_"+acc.id,remote.accountInfo());
                    store.saveStatus(st);
                }
            }catch(Exception ignored){}
            log("Pair done: "+p.name+" — "+r.summary());
            return r;
        } finally { remote.close(); }
    }
    private void runTransfer(Action a,Models.Pair p,LocalTree local,Remote remote,String root,
            Result r,boolean force,JSONObject snap,JSONObject newSnap,Object snapLock,
            Object resultLock,long[] lastSnapSave,Set<String> failedRels,
            java.util.concurrent.atomic.AtomicInteger limit,Plan plan){
        String remotePath=Remote.join(root,a.rel.substring(1));
        Exception lastErr=null; boolean ok=false;
        for(int attempt=1;attempt<=3&&!ok&&!stopped();attempt++){
            Counting counting=null;
            try{
                if(a.kind.equals("upload")){
                    boolean did;
                    try(InputStream in=(counting=new Counting(local.open(a.ln)))){
                        did=force?remote.uploadForce(remotePath,in,a.ln.size)
                                 :remote.upload(remotePath,in,a.ln.size);
                    }
                    synchronized(resultLock){
                        if(did){ r.uploaded++; r.bytesUp+=a.ln.size; }
                        else { r.skipped++; r.skippedBytes+=a.ln.size; }
                    }
                    if(!did) doneBytesA.addAndGet(a.ln.size); // skipped: counts as done
                    log(did?"Uploaded "+a.rel:"Skipped (already in cloud): "+a.rel);
                    synchronized(snapLock){ newSnap.put(a.rel,sig(a.ln.size,a.ln.mtime)); }
                } else {
                    try(InputStream in=(counting=new Counting(remote.download(remotePath)))){
                        local.write(a.rel,in);
                    }
                    synchronized(resultLock){ r.downloaded++; r.bytesDown+=a.size; }
                    log("Downloaded "+a.rel);
                    synchronized(snapLock){ newSnap.put(a.rel,sig(a.re.size,a.re.mtime)); }
                }
                ok=true;
            }catch(Exception e){
                lastErr=e;
                // Roll back this file's partial progress so retries don't inflate totals.
                if(counting!=null) doneBytesA.addAndGet(-counting.count);
                if(stopped()) break;
                boolean rateLimited=e instanceof CloudRemote.HttpError
                    &&(((CloudRemote.HttpError)e).code==429||((CloudRemote.HttpError)e).code==503);
                if(rateLimited) limit.updateAndGet(v->Math.max(1,v-1)); // shrink for rest of sync
                boolean retryable=!(e instanceof CloudRemote.HttpError)
                    ||rateLimited||((CloudRemote.HttpError)e).code>=500
                    ||((CloudRemote.HttpError)e).code==404;
                if(attempt<3&&retryable){
                    long waitMs=attempt==1?1000:3000;
                    if(e instanceof CloudRemote.HttpError)
                        waitMs=Math.max(waitMs,Math.min(60,((CloudRemote.HttpError)e).retryAfterSec)*1000L);
                    log("Retry "+attempt+"/2 "+a.rel+": "+cleanMsg(e));
                    try{ Thread.sleep(waitMs+(long)(Math.random()*500)); }
                    catch(InterruptedException ie){ Thread.currentThread().interrupt(); break; }
                } else break;
            }
        }
        if(ok){
            // Persist snapshot as files succeed (throttled): an interrupted
            // sync must not re-upload files that already succeeded.
            synchronized(snapLock){
                long nowMs=System.currentTimeMillis();
                if(nowMs-lastSnapSave[0]>2000){ lastSnapSave[0]=nowMs; store.saveSnapshot(p.id,newSnap); }
            }
        } else if(!pairStopped){
            synchronized(resultLock){ r.errors++; }
            failedRels.add(a.rel);
            log("ERROR "+a.rel+": "+cleanMsg(lastErr));
            synchronized(snapLock){
                try{ if(snap.has(a.rel)) newSnap.put(a.rel,snap.optString(a.rel)); }
                catch(Exception ignored){}
            }
        }
    }
}
