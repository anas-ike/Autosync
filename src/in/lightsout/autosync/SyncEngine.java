package in.lightsout.autosync;

import android.content.Context;
import org.json.JSONObject;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Pattern;

public class SyncEngine {
    public interface Progress { void onProgress(String msg); }
    public static class Result {
        public int uploaded, downloaded, deletedLocal, deletedRemote, skipped, errors;
        public long bytesUp, bytesDown;
        public String summary(){
            return "Upload "+uploaded+" files, Download "+downloaded+" files, "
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
    public SyncEngine(Context ctx,Progress p){ this.ctx=ctx; store=new Store(ctx); progress=p; }
    private void say(String m){ if(progress!=null) progress.onProgress(m); }
    private void log(String m){
        store.log(new SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(new Date())+"  "+m);
    }

    public Result syncAll(boolean manual) throws Exception {
        List<Models.Pair> pairs=store.pairs();
        Result total=new Result(); int enabled=0;
        long start=System.currentTimeMillis();
        JSONObject status=store.status();
        status.put("lastStart",start); status.put("state","Syncing"); store.saveStatus(status);
        StringBuilder errors=new StringBuilder();
        for(Models.Pair p:pairs){
            if(!p.enabled) continue; enabled++;
            try{
                Result r=syncPair(p);
                total.uploaded+=r.uploaded; total.downloaded+=r.downloaded;
                total.deletedLocal+=r.deletedLocal; total.deletedRemote+=r.deletedRemote;
                total.skipped+=r.skipped; total.errors+=r.errors;
                total.bytesUp+=r.bytesUp; total.bytesDown+=r.bytesDown;
            }catch(Exception e){
                total.errors++;
                errors.append(p.name.isEmpty()?"Folder pair":p.name).append(": ").append(e.getMessage()).append("\n");
                log("ERROR "+p.name+": "+e.getMessage());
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
        if(!s.hideExclusions) log("Excluded by name/hidden rule: "+rel);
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
    private static String sig(long size,long mt){ return size+":"+mt; }

    public Result syncPair(Models.Pair p) throws Exception {
        Models.Account acc=store.account(p.accountId);
        if(acc==null) throw new Exception("Account missing for pair "+p.name);
        if(p.localUri.isEmpty()) throw new Exception("Local folder not set for pair "+p.name);
        Models.Settings s=store.settings();
        Result r=new Result();
        say("Syncing "+(p.name.isEmpty()?p.remotePath:p.name)+" …");
        log("Sync started: "+p.name+" ("+p.method+") "+p.localName+" ⇄ "+acc.provider+" "+p.remotePath);
        Remote remote=remoteFor(acc,store);
        try{
            remote.connect();
            remote.mkdirs(p.remotePath);
            LocalTree local=new LocalTree(ctx,p.localUri);
            Map<String,LocalTree.Node> localAll=local.scan(!p.excludeSubfolders);
            Map<String,LocalTree.Node> L=new TreeMap<>();
            for(LocalTree.Node n:localAll.values()){
                if(n.rel.equals("/")||n.dir) continue;
                if(included(p,n.rel,false,s,r)) L.put(n.rel,n);
            }
            Map<String,Remote.Entry> R=new TreeMap<>();
            String root=Remote.norm(p.remotePath);
            for(Remote.Entry e:remote.listRecursive(root)){
                String rel=root.equals("/")?e.path:e.path.substring(root.length());
                if(rel.isEmpty()) continue;
                if(e.dir) continue;
                if(included(p,rel,false,s,r)) R.put(rel,e);
            }
            JSONObject snap=store.snapshot(p.id);
            JSONObject newSnap=new JSONObject();
            Set<String> all=new TreeSet<>(); all.addAll(L.keySet()); all.addAll(R.keySet());
            // paths only in snapshot = deleted on both sides, nothing to do
            for(String rel:all){
                LocalTree.Node ln=L.get(rel); Remote.Entry re=R.get(rel);
                String remotePath=Remote.join(root,rel.substring(1));
                if(s.maxFileMB>0){
                    long sz=ln!=null?ln.size:(re!=null?re.size:0);
                    if(sz>s.maxFileMB*1024*1024){ r.skipped++; log("Skipped (over size limit): "+rel); continue; }
                }
                try{
                    switch(p.method){
                        case "Upload only": {
                            if(ln==null) break;
                            String old=snap.optString(rel,"");
                            if(old.equals(sig(ln.size,ln.mtime))){ newSnap.put(rel,old); break; }
                            if(re!=null&&same(ln.size,ln.mtime,re.size,re.mtime)){ newSnap.put(rel,sig(ln.size,ln.mtime)); break; }
                            upload(local,ln,remote,remotePath,r); newSnap.put(rel,sig(ln.size,ln.mtime)); break; }
                        case "Upload then delete": {
                            if(ln==null) break;
                            if(re==null||!same(ln.size,ln.mtime,re.size,re.mtime)) upload(local,ln,remote,remotePath,r);
                            local.delete(ln); r.deletedLocal++; log("Moved to cloud: "+rel); break; }
                        case "Upload mirror": {
                            if(ln!=null&&(re==null||!same(ln.size,ln.mtime,re.size,re.mtime)))
                                upload(local,ln,remote,remotePath,r);
                            if(ln==null&&re!=null){ remote.delete(remotePath,false); r.deletedRemote++; log("Deleted in cloud: "+rel); }
                            break; }
                        case "Download only": {
                            if(re==null) break;
                            String old=snap.optString(rel,"");
                            if(old.equals(sig(re.size,re.mtime))){ newSnap.put(rel,old); break; }
                            if(ln!=null&&same(ln.size,ln.mtime,re.size,re.mtime)){ newSnap.put(rel,sig(re.size,re.mtime)); break; }
                            download(local,rel,remote,remotePath,r); newSnap.put(rel,sig(re.size,re.mtime)); break; }
                        case "Download then delete": {
                            if(re==null) break;
                            if(ln==null||!same(ln.size,ln.mtime,re.size,re.mtime)) download(local,rel,remote,remotePath,r);
                            remote.delete(remotePath,false); r.deletedRemote++; log("Moved to device: "+rel); break; }
                        case "Download mirror": {
                            if(re!=null&&(ln==null||!same(ln.size,ln.mtime,re.size,re.mtime)))
                                download(local,rel,remote,remotePath,r);
                            if(re==null&&ln!=null){ local.delete(ln); r.deletedLocal++; log("Deleted in device: "+rel); }
                            break; }
                        default: { // Two-way
                            boolean inSnap=snap.has(rel);
                            if(ln!=null&&re!=null){
                                if(same(ln.size,ln.mtime,re.size,re.mtime)){
                                    newSnap.put(rel,sig(ln.size,Math.max(ln.mtime,re.mtime)));
                                } else if(ln.mtime>=re.mtime){
                                    upload(local,ln,remote,remotePath,r);
                                    newSnap.put(rel,sig(ln.size,ln.mtime));
                                } else {
                                    download(local,rel,remote,remotePath,r);
                                    newSnap.put(rel,sig(re.size,re.mtime));
                                }
                            } else if(ln!=null){
                                if(inSnap){ // deleted in cloud -> delete in device
                                    local.delete(ln); r.deletedLocal++; log("Deleted in device (deleted in cloud): "+rel);
                                } else {
                                    upload(local,ln,remote,remotePath,r);
                                    newSnap.put(rel,sig(ln.size,ln.mtime));
                                }
                            } else if(re!=null){
                                if(inSnap){
                                    remote.delete(remotePath,false); r.deletedRemote++;
                                    log("Deleted in cloud (deleted in device): "+rel);
                                } else {
                                    download(local,rel,remote,remotePath,r);
                                    newSnap.put(rel,sig(re.size,re.mtime));
                                }
                            }
                        }
                    }
                }catch(Exception e){
                    r.errors++; log("ERROR "+rel+": "+e.getMessage());
                    // keep old snapshot entry so the file is retried next sync
                    if(snap.has(rel)) newSnap.put(rel,snap.optString(rel));
                }
            }
            if(p.deleteEmpty) local.deleteEmptyDirs();
            store.saveSnapshot(p.id,newSnap);
            // refresh quota cache for Overview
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
    private void upload(LocalTree local,LocalTree.Node ln,Remote remote,String remotePath,Result r) throws Exception {
        say("Uploading "+ln.rel);
        try(InputStream in=local.open(ln)){ remote.upload(remotePath,in,ln.size); }
        r.uploaded++; r.bytesUp+=ln.size; log("Uploaded "+ln.rel);
    }
    private void download(LocalTree local,String rel,Remote remote,String remotePath,Result r) throws Exception {
        say("Downloading "+rel);
        try(InputStream in=remote.download(remotePath)){ local.write(rel,in); }
        r.downloaded++; log("Downloaded "+rel);
    }
}
