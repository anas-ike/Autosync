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
            b.append("\n⬆ To upload: ").append(upload).append(" files / ").append(MainActivity.fmtBytes(uploadBytes));
            b.append("\n⬇ To download: ").append(download).append(" files / ").append(MainActivity.fmtBytes(downloadBytes));
            b.append("\n🗑 To delete: ").append(deleteLocal+deleteRemote).append(" files")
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

    public Result syncAll(boolean manual) throws Exception {
        if(!SYNCING.compareAndSet(false,true)){
            log("Sync already running — duplicate trigger skipped");
            say("Sync already running");
            return new Result();
        }
        try{ return syncAllLocked(manual); }
        finally{ SYNCING.set(false); }
    }
    /** Manual sync of one pair (from Scan preview). Refuses disabled pairs. */
    public Result syncSingle(String pairId,boolean forceReupload) throws Exception {
        if(!SYNCING.compareAndSet(false,true)){
            log("Sync already running — duplicate trigger skipped"); say("Sync already running");
            return new Result();
        }
        try{
            Models.Pair target=null;
            for(Models.Pair p:store.pairs()) if(p.id.equals(pairId)) target=p;
            if(target==null){ log("Sync skipped: folder pair not found"); return new Result(); }
            if(!target.enabled){ log("Skipped (pair is OFF): "+target.name); say("Pair is off — sync skipped"); return new Result(); }
            long start=System.currentTimeMillis();
            JSONObject status=store.status();
            status.put("lastStart",start); status.put("state","Syncing"); store.saveStatus(status);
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
    private Result syncAllLocked(boolean manual) throws Exception {
        List<Models.Pair> pairs=store.pairs();
        Result total=new Result(); int enabled=0;
        long start=System.currentTimeMillis();
        JSONObject status=store.status();
        status.put("lastStart",start); status.put("state","Syncing"); store.saveStatus(status);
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
        plan.actions.add(new Action("upload",rel,ln.size,ln,re));
    }
    private void addDown(Plan plan,String rel,LocalTree.Node ln,Remote.Entry re){
        plan.download++; plan.downloadBytes+=re.size; plan.downloadList.add(rel);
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

    private void reportProgress(Plan plan,int doneFiles,long doneBytes,String current){
        int total=plan.totalFiles(); long totalB=plan.totalBytes();
        long leftB=Math.max(0,totalB-doneBytes);
        say("Syncing "+doneFiles+"/"+total+" files • "+MainActivity.fmtBytes(doneBytes)
            +" / "+MainActivity.fmtBytes(totalB)+" • "+MainActivity.fmtBytes(leftB)+" left"
            +(current.isEmpty()?"":" • "+current));
        if(progress!=null) progress.onDetail(doneFiles,total,doneBytes,totalB,current);
        long now=System.currentTimeMillis();
        if(now-lastProgWrite>400||doneFiles>=total){
            lastProgWrite=now;
            try{
                JSONObject st=store.status();
                st.put("progDoneFiles",doneFiles); st.put("progTotalFiles",total);
                st.put("progDoneBytes",doneBytes); st.put("progTotalBytes",totalB);
                st.put("progCurrent",current); st.put("progSkipped",plan.skipped);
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
            int doneFiles=0; long doneBytes=0;
            reportProgress(plan,0,0,"");
            long lastSnapSave=0;
            for(Action a:plan.actions){
                if(!pairStillEnabled(p.id)){
                    log("Sync stopped: pair turned OFF — "+p.name);
                    say("Pair turned off — sync stopped");
                    break;
                }
                String remotePath=Remote.join(root,a.rel.substring(1));
                reportProgress(plan,doneFiles,doneBytes,a.rel);
                Exception lastErr=null; boolean ok=false;
                int maxAttempts=(a.kind.equals("upload")||a.kind.equals("download"))?3:1;
                for(int attempt=1;attempt<=maxAttempts&&!ok;attempt++){
                    try{
                        switch(a.kind){
                            case "upload":
                                upload(local,a.ln,remote,remotePath,r,forceReupload);
                                newSnap.put(a.rel,sig(a.ln.size,a.ln.mtime)); break;
                            case "download":
                                download(local,a.rel,remote,remotePath,a.size,r);
                                newSnap.put(a.rel,sig(a.re.size,a.re.mtime)); break;
                            case "deleteLocal":
                                if(a.ln!=null) local.delete(a.ln);
                                r.deletedLocal++; log("Deleted in device: "+a.rel); break;
                            case "deleteRemote":
                                remote.delete(remotePath,false);
                                r.deletedRemote++; log("Deleted in cloud: "+a.rel); break;
                        }
                        ok=true;
                    }catch(Exception e){
                        lastErr=e;
                        if(attempt<maxAttempts){
                            log("Retry "+attempt+"/"+(maxAttempts-1)+" "+a.rel+": "+cleanMsg(e));
                            try{ Thread.sleep(attempt==1?2000:6000); }catch(InterruptedException ie){ Thread.currentThread().interrupt(); break; }
                        }
                    }
                }
                if(ok){
                    doneBytes+=a.size;
                    // Persist snapshot as we go: an interrupted sync must not
                    // re-upload files that already succeeded.
                    long nowMs=System.currentTimeMillis();
                    if(nowMs-lastSnapSave>2000){ lastSnapSave=nowMs; store.saveSnapshot(p.id,newSnap); }
                }else{
                    r.errors++; log("ERROR "+a.rel+": "+cleanMsg(lastErr));
                    if(snap.has(a.rel)) newSnap.put(a.rel,snap.optString(a.rel));
                }
                doneFiles++;
                reportProgress(plan,doneFiles,doneBytes,a.rel);
            }
            if(p.deleteEmpty) local.deleteEmptyDirs();
            store.saveSnapshot(p.id,newSnap);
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
    private void upload(LocalTree local,LocalTree.Node ln,Remote remote,String remotePath,Result r,boolean force) throws Exception {
        boolean did;
        try(InputStream in=local.open(ln)){
            did=force?remote.uploadForce(remotePath,in,ln.size):remote.upload(remotePath,in,ln.size);
        }
        if(did){ r.uploaded++; r.bytesUp+=ln.size; log("Uploaded "+ln.rel); }
        else { r.skipped++; r.skippedBytes+=ln.size; log("Skipped (already in cloud): "+ln.rel); }
    }
    private void download(LocalTree local,String rel,Remote remote,String remotePath,long size,Result r) throws Exception {
        try(InputStream in=remote.download(remotePath)){ local.write(rel,in); }
        r.downloaded++; r.bytesDown+=size; log("Downloaded "+rel);
    }
}
