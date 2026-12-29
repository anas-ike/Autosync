package in.lightsout.autosync;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Google Drive, OneDrive, Dropbox, Box, pCloud, Yandex.Disk REST APIs. */
public class CloudRemote implements Remote {
    private final Models.Account a; private final Store store;
    // Thread-safe caches shared by parallel transfer workers.
    private final Map<String,String> idCache=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,List<Entry>> listCache=new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<String> knownDirs=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Object mkdirLock=new Object(), tokenLock=new Object();
    private volatile ByteProgress byteProgress;
    public void setByteProgress(ByteProgress bp){ byteProgress=bp; }
    private boolean progress(long delta){ ByteProgress bp=byteProgress; return bp==null||bp.onBytes(delta); }
    /** HTTP error with status + Retry-After, for engine backoff/adaptive concurrency. */
    public static class HttpError extends Exception {
        public final int code; public final long retryAfterSec;
        HttpError(int c,String msg,long ra){ super(msg); code=c; retryAfterSec=ra; }
    }
    private static long retryAfter(Map<String,List<String>> h){
        if(h==null) return 0;
        for(Map.Entry<String,List<String>> e:h.entrySet())
            if(e.getKey()!=null&&e.getKey().equalsIgnoreCase("Retry-After")&&!e.getValue().isEmpty())
                try{ return Long.parseLong(e.getValue().get(0).trim()); }catch(Exception ignored){}
        return 0;
    }
    public CloudRemote(Models.Account a,Store store){ this.a=a; this.store=store; }
    public void connect() throws Exception {
        connectForStreaming();
        accountInfo();
    }
    /** Authenticate without the account-info API request; media streaming
        does not need account labels, so this cuts playback startup latency. */
    public void connectForStreaming() throws Exception {
        if(!a.googleAccount.isEmpty()){
            a.accessToken=GoogleAuth.fetchToken(store.ctx,a.googleAccount);
            a.tokenExpiry=System.currentTimeMillis()+50*60*1000L;
        } else OAuth.ensureFresh(a,store);
    }
    private String tok(){ return a.accessToken; }
    private JSONObject call(String method,String url,JSONObject body) throws Exception {
        // Token fetched once at connect; refreshed only on 401, once even with
        // parallel workers (double-checked under tokenLock). 429/503 back off
        // honoring Retry-After instead of hammering the API.
        for(int attempt=0;;attempt++){
            String usedTok=tok();
            Http.Resp r=Http.json(method,url,usedTok,body);
            if(r.code==401&&attempt==0){
                synchronized(tokenLock){
                    if(tok().equals(usedTok)){ // another worker may have refreshed already
                        if(!a.googleAccount.isEmpty()){
                            GoogleAuth.invalidate(store.ctx,usedTok);
                            a.accessToken=GoogleAuth.fetchToken(store.ctx,a.googleAccount);
                        } else { OAuth.refresh(a); if(store!=null)store.upsertAccount(a); }
                    }
                }
                continue;
            }
            if((r.code==429||r.code==503)&&attempt<3){
                long wait=Math.min(60,Math.max(retryAfter(r.headers),1L<<attempt));
                Thread.sleep(wait*1000L); continue;
            }
            if(r.code>=400){
                if(a.provider.equals("Google Drive")&&(r.body.contains("SERVICE_DISABLED")
                        ||r.body.contains("accessNotConfigured")||r.body.contains("has not been used")))
                    throw new Exception(GoogleAuth.friendly(new Exception("SERVICE_DISABLED")));
                if(r.code==404){ idCache.clear(); listCache.clear(); knownDirs.clear(); }
                throw new HttpError(r.code,a.provider+" API "+r.code+": "+cleanError(r.body),retryAfter(r.headers));
            }
            return r.body.isEmpty()?new JSONObject():new JSONObject(r.body);
        }
    }
    private static String trim(String s){ return s.length()>300?s.substring(0,300):s; }
    /** Short human error: extract JSON error message, never dump HTML. */
    static String cleanError(String body){
        if(body==null||body.isEmpty()) return "no details";
        try{
            JSONObject o=new JSONObject(body);
            JSONObject e=o.optJSONObject("error");
            if(e!=null){
                String m=e.optString("message","");
                if(!m.isEmpty()) return trim(m.replaceAll("\\s+"," "));
            }
            String m=o.optString("error_description",o.optString("message",""));
            if(!m.isEmpty()) return trim(m.replaceAll("\\s+"," "));
        }catch(Exception ignored){}
        String s=body.replaceAll("(?s)<[^>]+>"," ").replaceAll("\\s+"," ").trim();
        if(s.isEmpty()) return "server returned an error page";
        return s.length()>160?s.substring(0,160):s;
    }
    private InputStream streamGet(String url) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestProperty("Authorization","Bearer "+tok());
        c.setConnectTimeout(30000); c.setReadTimeout(300000); c.setInstanceFollowRedirects(true);
        if(c.getResponseCode()>=400) throw new Exception(a.provider+" download failed: "+c.getResponseCode());
        return c.getInputStream();
    }
    private void streamPut(String url,InputStream in,long size,Map<String,String> headers) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestMethod("PUT"); c.setDoOutput(true);
        c.setConnectTimeout(30000); c.setReadTimeout(600000);
        if(headers!=null) for(Map.Entry<String,String> e:headers.entrySet()) c.setRequestProperty(e.getKey(),e.getValue());
        if(size>=0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(262144);
        try(OutputStream o=c.getOutputStream()){ Http.copy(in,o,byteProgress); }
        int code=c.getResponseCode();
        if(code>=400){ InputStream e=c.getErrorStream();
            throw new Exception(a.provider+" upload failed: "+code+" "+(e==null?"":cleanError(new String(Http.readAll(e),StandardCharsets.UTF_8)))); }
    }
    private static long parseDate(String s){
        if(s==null) return 0;
        String[] fmts={"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'","yyyy-MM-dd'T'HH:mm:ss'Z'","yyyy-MM-dd'T'HH:mm:ssXXX"};
        for(String f:fmts) try{
            SimpleDateFormat df=new SimpleDateFormat(f,Locale.US); df.setTimeZone(TimeZone.getTimeZone("UTC"));
            return df.parse(s).getTime();
        }catch(Exception ignored){}
        return 0;
    }

    // ---------- listing ----------
    public List<Entry> list(String folder) throws Exception {
        folder=Remote.norm(folder);
        switch(a.provider){
            case "Google Drive": return driveList(folder);
            case "OneDrive": return oneList(folder);
            case "Dropbox": return dropList(folder);
            case "Box": return boxList(folder);
            case "pCloud": return pcloudList(folder);
            case "Yandex.Disk": return yandexList(folder);
        }
        throw new Exception("Unsupported provider "+a.provider);
    }
    public List<Entry> listRecursive(String root) throws Exception {
        // Level-by-level parallel listing: many-folder trees scan far faster
        // than one folder at a time. Caches are concurrent; results deduped.
        List<Entry> out=Collections.synchronizedList(new ArrayList<>());
        List<String> level=new ArrayList<>(Collections.singletonList(Remote.norm(root)));
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(4);
        try{
            while(!level.isEmpty()){
                List<java.util.concurrent.Future<List<Entry>>> futs=new ArrayList<>();
                for(String dir:level){ final String d=dir; futs.add(pool.submit(()->list(d))); }
                List<String> next=new ArrayList<>();
                for(java.util.concurrent.Future<List<Entry>> f:futs)
                    for(Entry e:f.get()){ out.add(e); if(e.dir) next.add(e.path); }
                level=next;
            }
        } catch(java.util.concurrent.ExecutionException ee){
            Throwable c=ee.getCause(); throw c instanceof Exception?(Exception)c:new Exception(c);
        } finally { pool.shutdownNow(); }
        return out;
    }
    /** Folder-selector item counts. OneDrive/Box/pCloud/Yandex report the
        count inline in list(); Drive and Dropbox need one count query per
        folder (ids/entries only, parallel, capped). Best effort per folder:
        a failed count leaves childCount=-1 and the row shows date only. */
    public void fillChildCounts(List<Entry> folders) {
        if(folders==null||folders.isEmpty()) return;
        if(!a.provider.equals("Google Drive")&&!a.provider.equals("Dropbox")) return;
        java.util.concurrent.ExecutorService pool=
            java.util.concurrent.Executors.newFixedThreadPool(4);
        try{
            List<java.util.concurrent.Future<?>> futs=new ArrayList<>();
            for(Entry e:folders){
                if(!e.dir||e.childCount>=0) continue;
                final Entry en=e;
                futs.add(pool.submit(()->{
                    try{ countChildren(en); }catch(Exception ignored){}
                    return null;
                }));
            }
            for(java.util.concurrent.Future<?> f:futs)
                try{ f.get(); }catch(Exception ignored){}
        } finally { pool.shutdownNow(); }
    }
    private void countChildren(Entry en) throws Exception {
        final int cap=5000; int total=0;
        if(a.provider.equals("Google Drive")){
            String id=idCache.get(en.path);
            if(id==null) return;
            String page=null;
            do{
                String url="https://www.googleapis.com/drive/v3/files?pageSize=1000"
                    +"&supportsAllDrives=true&includeItemsFromAllDrives=true"
                    +"&fields=nextPageToken,files(id)&q="
                    +Http.enc("'"+id+"' in parents and trashed=false");
                if(page!=null) url+="&pageToken="+Http.enc(page);
                JSONObject o=call("GET",url,null);
                JSONArray f=o.optJSONArray("files");
                total+=f==null?0:f.length();
                page=o.optString("nextPageToken",null);
                if(total>=cap){ en.childCount=cap; en.childCountCapped=true; return; }
            }while(page!=null&&!page.isEmpty());
        } else { // Dropbox
            JSONObject body=new JSONObject();
            body.put("path",en.path); body.put("recursive",false);
            body.put("include_deleted",false); body.put("limit",2000);
            JSONObject o=call("POST","https://api.dropboxapi.com/2/files/list_folder",body);
            while(true){
                JSONArray e=o.optJSONArray("entries");
                total+=e==null?0:e.length();
                if(total>=cap){ en.childCount=cap; en.childCountCapped=true; return; }
                if(!o.optBoolean("has_more")) break;
                JSONObject b=new JSONObject(); b.put("cursor",o.getString("cursor"));
                o=call("POST","https://api.dropboxapi.com/2/files/list_folder/continue",b);
            }
        }
        en.childCount=total;
    }
    private String driveId(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")) return "root";
        if(idCache.containsKey(path)) return idCache.get(path);
        String parent=Remote.parent(path), pid=driveId(parent);
        for(Entry e:new ArrayList<>(driveList(parent))) if(e.path.equals(path)) return idCache.get(path);
        throw new Exception("Drive folder not found: "+path);
    }
    private List<Entry> driveList(String folder) throws Exception {
        // Parent listings cached for the whole sync (populated by the scan);
        // dedupe checks reuse them instead of one API call per file.
        // Invalidated only on 404 (stale ids) — see call().
        List<Entry> cached=listCache.get(folder);
        if(cached!=null) return cached;
        String pid=folder.equals("/")?"root":driveId(folder);
        List<Entry> out=new ArrayList<>(); String page=null;
        do{
            String url="https://www.googleapis.com/drive/v3/files?pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true&fields=nextPageToken,files(id,name,mimeType,size,modifiedTime,createdTime,thumbnailLink,hasThumbnail,md5Checksum,starred,shared,owners(displayName,emailAddress),imageMediaMetadata(width,height),videoMediaMetadata(width,height,durationMillis))&q="
                +Http.enc("'"+pid+"' in parents and trashed=false");
            if(page!=null) url+="&pageToken="+Http.enc(page);
            JSONObject o=call("GET",url,null);
            JSONArray f=o.optJSONArray("files");
            if(f!=null) for(int i=0;i<f.length();i++){
                JSONObject x=f.getJSONObject(i);
                boolean dir="application/vnd.google-apps.folder".equals(x.optString("mimeType"));
                String p=Remote.join(folder,x.getString("name"));
                boolean dup=false;
                for(Entry old:out) if(old.path.equals(p)){ dup=true; break; }
                if(dup) continue; // duplicate name in Drive: keep first, ignore copies
                idCache.put(p,x.getString("id"));
                Entry en=new Entry(p,dir,x.optLong("size"),parseDate(x.optString("modifiedTime")));
                en.id=x.optString("id"); en.mime=x.optString("mimeType");
                en.thumbUrl=x.optString("thumbnailLink"); en.hash=x.optString("md5Checksum");
                en.created=parseDate(x.optString("createdTime"));
                JSONObject im=x.optJSONObject("imageMediaMetadata");
                if(im!=null){ en.width=im.optInt("width"); en.height=im.optInt("height"); }
                JSONObject vm=x.optJSONObject("videoMediaMetadata");
                if(vm!=null){ en.width=vm.optInt("width"); en.height=vm.optInt("height");
                    en.durationMs=vm.optLong("durationMillis"); }
                en.starred=x.optBoolean("starred"); en.shared=x.optBoolean("shared");
                JSONArray ow=x.optJSONArray("owners");
                if(ow!=null&&ow.length()>0) en.owner=ow.getJSONObject(0).optString("displayName",
                    ow.getJSONObject(0).optString("emailAddress"));
                out.add(en);
            }
            page=o.optString("nextPageToken",null);
        }while(page!=null&&!page.isEmpty());
        List<Entry> syncOut=Collections.synchronizedList(out);
        listCache.put(folder,syncOut);
        return syncOut;
    }
    private String oneUrl(String path,String suffix){
        path=Remote.norm(path);
        if(path.equals("/")) return "https://graph.microsoft.com/v1.0/me/drive/root"+suffix;
        return "https://graph.microsoft.com/v1.0/me/drive/root:"+Http.encPath(path)+":"+suffix;
    }
    private List<Entry> oneList(String folder) throws Exception {
        List<Entry> out=new ArrayList<>();
        String url=oneUrl(folder,"/children")+"?$top=999&$expand=thumbnails&$select=id,name,size,lastModifiedDateTime,createdDateTime,folder,file,image,video,@microsoft.graph.downloadUrl";
        while(url!=null){
            JSONObject o=call("GET",url,null);
            JSONArray v=o.optJSONArray("value");
            if(v!=null) for(int i=0;i<v.length();i++){
                JSONObject x=v.getJSONObject(i);
                Entry en=new Entry(Remote.join(folder,x.getString("name")),x.has("folder"),
                    x.optLong("size"),parseDate(x.optString("lastModifiedDateTime")));
                JSONObject facet=x.optJSONObject("folder");
                if(facet!=null) en.childCount=facet.optInt("childCount",-1);
                en.id=x.optString("id"); en.created=parseDate(x.optString("createdDateTime"));
                en.downloadUrl=x.optString("@microsoft.graph.downloadUrl");
                JSONObject file=x.optJSONObject("file");
                if(file!=null){ en.mime=file.optString("mimeType");
                    JSONObject h=file.optJSONObject("hashes");
                    if(h!=null) en.hash=h.optString("sha1Hash",h.optString("quickXorHash")); }
                JSONObject img=x.optJSONObject("image");
                if(img!=null){ en.width=img.optInt("width"); en.height=img.optInt("height"); }
                JSONObject vid=x.optJSONObject("video");
                if(vid!=null){ en.width=vid.optInt("width"); en.height=vid.optInt("height");
                    en.durationMs=vid.optLong("duration"); }
                JSONArray th=x.optJSONArray("thumbnails");
                if(th!=null&&th.length()>0){ JSONObject t=th.getJSONObject(0);
                    JSONObject med=t.optJSONObject("medium"); if(med==null)med=t.optJSONObject("small");
                    if(med!=null) en.thumbUrl=med.optString("url"); }
                out.add(en);
            }
            url=o.has("@odata.nextLink")?o.getString("@odata.nextLink"):null;
        }
        return out;
    }
    private List<Entry> dropList(String folder) throws Exception {
        List<Entry> out=new ArrayList<>();
        JSONObject body=new JSONObject(); body.put("path",folder.equals("/")?"":folder);
        body.put("recursive",false); body.put("include_deleted",false);
        JSONObject o=call("POST","https://api.dropboxapi.com/2/files/list_folder",body);
        while(true){
            JSONArray e=o.optJSONArray("entries");
            if(e!=null) for(int i=0;i<e.length();i++){
                JSONObject x=e.getJSONObject(i);
                Entry en=new Entry(x.optString("path_display",Remote.join(folder,x.getString("name"))),
                    "folder".equals(x.optString(".tag")),x.optLong("size"),parseDate(x.optString("server_modified")));
                en.id=x.optString("id"); en.hash=x.optString("content_hash");
                en.shared=x.has("sharing_info"); out.add(en);
            }
            if(!o.optBoolean("has_more")) break;
            JSONObject b=new JSONObject(); b.put("cursor",o.getString("cursor"));
            o=call("POST","https://api.dropboxapi.com/2/files/list_folder/continue",b);
        }
        return out;
    }
    private String boxId(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")) return "0";
        if(idCache.containsKey(path)) return idCache.get(path);
        String parent=Remote.parent(path); boxList(parent);
        if(idCache.containsKey(path)) return idCache.get(path);
        throw new Exception("Box folder not found: "+path);
    }
    private List<Entry> boxList(String folder) throws Exception {
        String id=folder.equals("/")?"0":boxId(folder);
        List<Entry> out=new ArrayList<>(); int offset=0;
        while(true){
            JSONObject o=call("GET","https://api.box.com/2.0/folders/"+id
                +"/items?limit=1000&offset="+offset+"&fields=name,type,size,modified_at,created_at,owned_by,sha1",null);
            JSONArray e=o.optJSONArray("entries");
            if(e==null||e.length()==0) break;
            for(int i=0;i<e.length();i++){
                JSONObject x=e.getJSONObject(i);
                String p=Remote.join(folder,x.getString("name"));
                idCache.put(p,x.getString("id"));
                Entry en=new Entry(p,"folder".equals(x.optString("type")),
                    x.optLong("size"),parseDate(x.optString("modified_at")));
                JSONObject coll=x.optJSONObject("item_collection");
                if(coll!=null) en.childCount=coll.optInt("total_count",-1);
                en.id=x.optString("id"); en.hash=x.optString("sha1");
                en.created=parseDate(x.optString("created_at"));
                JSONObject ow=x.optJSONObject("owned_by");
                if(ow!=null) en.owner=ow.optString("name",ow.optString("login"));
                out.add(en);
            }
            offset+=e.length(); if(offset>=o.optInt("total_count",offset)) break;
        }
        return out;
    }
    private List<Entry> pcloudList(String folder) throws Exception {
        JSONObject o=call("GET","https://api.pcloud.com/listfolder?path="+Http.enc(folder),null);
        List<Entry> out=new ArrayList<>();
        JSONArray c=o.optJSONObject("metadata")==null?null:o.getJSONObject("metadata").optJSONArray("contents");
        if(c!=null) for(int i=0;i<c.length();i++){
            JSONObject x=c.getJSONObject(i);
            Entry en=new Entry(Remote.join(folder,x.getString("name")),x.optBoolean("isfolder"),
                x.optLong("size"),parseDate(x.optString("modified")));
            JSONArray inner=x.optJSONArray("contents");
            if(inner!=null) en.childCount=inner.length();
            en.id=x.optString("fileid",x.optString("folderid"));
            en.created=parseDate(x.optString("created"));
            if(x.optBoolean("thumb")) en.thumbUrl="pcloud-thumb:"+en.path;
            out.add(en);
        }
        return out;
    }
    private List<Entry> yandexList(String folder) throws Exception {
        JSONObject o;
        try{ o=call("GET","https://cloud-api.yandex.net/v1/disk/resources?limit=1000&preview_size=320x320&path="
            +Http.enc("disk:"+folder),null); }
        catch(Exception e){ if(e.getMessage().contains("404")) return new ArrayList<>(); throw e; }
        List<Entry> out=new ArrayList<>();
        JSONArray items=o.optJSONObject("_embedded")==null?null:o.getJSONObject("_embedded").optJSONArray("items");
        if(items!=null) for(int i=0;i<items.length();i++){
            JSONObject x=items.getJSONObject(i);
            Entry en=new Entry(Remote.join(folder,x.getString("name")),"dir".equals(x.optString("type")),
                x.optLong("size"),parseDate(x.optString("modified")));
            JSONObject emb=x.optJSONObject("_embedded");
            if(emb!=null) en.childCount=emb.optInt("total",-1);
            en.mime=x.optString("mime_type"); en.hash=x.optString("md5");
            en.created=parseDate(x.optString("created"));
            en.thumbUrl=x.optString("preview"); en.shared=!x.optString("public_url").isEmpty();
            out.add(en);
        }
        return out;
    }

    // ---------- download / upload ----------
    public InputStream download(String path) throws Exception {
        switch(a.provider){
            case "Google Drive": return streamGet("https://www.googleapis.com/drive/v3/files/"+driveId(path)+"?alt=media");
            case "OneDrive": return streamGet(oneUrl(path,"/content"));
            case "Dropbox": {
                HttpURLConnection c=(HttpURLConnection)new URL("https://content.dropboxapi.com/2/files/download").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true);
                c.setRequestProperty("Authorization","Bearer "+tok());
                c.setRequestProperty("Dropbox-API-Arg",new JSONObject().put("path",path).toString());
                c.setConnectTimeout(30000); c.setReadTimeout(300000);
                c.getOutputStream().close();
                if(c.getResponseCode()>=400) throw new Exception("Dropbox download failed: "+c.getResponseCode());
                return c.getInputStream();
            }
            case "Box": return streamGet("https://api.box.com/2.0/files/"+boxId(path)+"/content");
            case "pCloud": {
                JSONObject o=call("GET","https://api.pcloud.com/getfilelink?path="+Http.enc(path),null);
                JSONArray hosts=o.getJSONArray("hosts");
                return streamGet("https://"+hosts.getString(0)+o.getString("path"));
            }
            case "Yandex.Disk": {
                JSONObject o=call("GET","https://cloud-api.yandex.net/v1/disk/resources/download?path="
                    +Http.enc("disk:"+path),null);
                return streamGet(o.getString("href"));
            }
        }
        throw new Exception("Unsupported provider");
    }
    public boolean upload(String path,InputStream in,long size) throws Exception {
        return uploadInternal(path,in,size,false);
    }
    public boolean uploadForce(String path,InputStream in,long size) throws Exception {
        return uploadInternal(path,in,size,true);
    }
    private boolean uploadInternal(String path,InputStream in,long size,boolean force) throws Exception {
        mkdirs(Remote.parent(path));
        switch(a.provider){
            case "Google Drive": {
                // Dedupe from the cached parent listing (filled by the scan):
                // no extra API call per file. Cache cleared only on 404.
                String parent=Remote.parent(path);
                Entry existingEntry=null;
                for(Entry e:new ArrayList<>(driveList(parent))) if(e.path.equals(path)&&!e.dir) existingEntry=e;
                if(!force&&existingEntry!=null&&existingEntry.size==size&&size>=0){
                    return false; // identical file already in Drive: skip, no duplicate
                }
                String existing=existingEntry==null?null:idCache.get(path);
                if(existingEntry!=null&&existing==null){
                    listCache.remove(parent); // id unknown: one fresh listing
                    for(Entry e:new ArrayList<>(driveList(parent))) if(e.path.equals(path)&&!e.dir) existing=idCache.get(path);
                }
                String newId;
                try{
                    // Small files: one multipart request, no resumable handshake.
                    // Large files: resumable with 20 MiB chunks.
                    newId=(size>=0&&size<5L*1024*1024)
                        ?driveMultipart(path,in,size,existing)
                        :driveResumable(path,in,size,existing);
                }catch(Exception e){
                    if(e instanceof HttpError&&((HttpError)e).code==404){
                        idCache.clear(); listCache.clear(); knownDirs.clear();
                    }
                    throw e;
                }
                if(newId!=null&&!newId.isEmpty()) idCache.put(path,newId);
                // Keep cached parent listing truthful so a retry never duplicates.
                List<Entry> pl=listCache.get(parent);
                if(pl!=null) synchronized(pl){
                    boolean found=false;
                    for(Entry e:pl) if(e.path.equals(path)){ e.size=size; found=true; }
                    if(!found) pl.add(new Entry(path,false,size,System.currentTimeMillis()));
                }
                return true;
            }
            case "OneDrive": {
                JSONObject body=new JSONObject();
                body.put("item",new JSONObject().put("@microsoft.graph.conflictBehavior","replace"));
                JSONObject sess=call("POST",oneUrl(path,"/createUploadSession"),body);
                String up=sess.getString("uploadUrl");
                // chunked PUT (5 MiB) so large files work
                byte[] buf=new byte[10*1024*1024]; long sent=0; int n;
                if(size==0){ streamPut(up,new ByteArrayInputStream(new byte[0]),0,
                    Http.h("Content-Range","bytes 0-0/0")); return true; }
                while((n=readFully(in,buf))>0){
                    Map<String,String> h=new HashMap<>();
                    h.put("Content-Range","bytes "+sent+"-"+(sent+n-1)+"/"+(size>=0?size:"*"));
                    streamPut(up,new ByteArrayInputStream(buf,0,n),n,h);
                    sent+=n;
                }
                return true;
            }
            case "Dropbox": {
                HttpURLConnection c=(HttpURLConnection)new URL("https://content.dropboxapi.com/2/files/upload").openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true);
                c.setRequestProperty("Authorization","Bearer "+tok());
                c.setRequestProperty("Content-Type","application/octet-stream");
                JSONObject arg=new JSONObject(); arg.put("path",path); arg.put("mode","overwrite"); arg.put("mute",true);
                c.setRequestProperty("Dropbox-API-Arg",arg.toString());
                c.setConnectTimeout(30000); c.setReadTimeout(600000);
                if(size>=0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(262144);
                try(OutputStream o=c.getOutputStream()){ Http.copy(in,o); }
                if(c.getResponseCode()>=400) throw new Exception("Dropbox upload failed: "+c.getResponseCode());
                return true;
            }
            case "Box": {
                String existing=null; try{ existing=boxId(path); }catch(Exception ignored){}
                String boundary="----LightsAutosync"+System.currentTimeMillis();
                String url=existing!=null
                    ?"https://upload.box.com/api/2.0/files/"+existing+"/content"
                    :"https://upload.box.com/api/2.0/files/content";
                HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setChunkedStreamingMode(262144);
                c.setRequestProperty("Authorization","Bearer "+tok());
                c.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);
                c.setConnectTimeout(30000); c.setReadTimeout(600000);
                try(OutputStream o=c.getOutputStream()){
                    if(existing==null){
                        JSONObject attr=new JSONObject(); attr.put("name",Remote.name(path));
                        attr.put("parent",new JSONObject().put("id",boxId(Remote.parent(path))));
                        o.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"attributes\"\r\n\r\n"
                            +attr+"\r\n").getBytes(StandardCharsets.UTF_8));
                    }
                    o.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        +Remote.name(path)+"\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                    Http.copy(in,o);
                    o.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                if(c.getResponseCode()>=400) throw new Exception("Box upload failed: "+c.getResponseCode());
                idCache.remove(path); return true;
            }
            case "pCloud": {
                String boundary="----LightsAutosync"+System.currentTimeMillis();
                String url="https://api.pcloud.com/uploadfile?path="+Http.enc(Remote.parent(path))
                    +"&filename="+Http.enc(Remote.name(path))+"&nopartial=1";
                HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setChunkedStreamingMode(262144);
                c.setRequestProperty("Authorization","Bearer "+tok());
                c.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);
                c.setConnectTimeout(30000); c.setReadTimeout(600000);
                try(OutputStream o=c.getOutputStream()){
                    o.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        +Remote.name(path)+"\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                    Http.copy(in,o);
                    o.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
                }
                if(c.getResponseCode()>=400) throw new Exception("pCloud upload failed: "+c.getResponseCode());
                return true;
            }
            case "Yandex.Disk": {
                JSONObject o=call("GET","https://cloud-api.yandex.net/v1/disk/resources/upload?overwrite=true&path="
                    +Http.enc("disk:"+path),null);
                streamPut(o.getString("href"),in,size,null); return true;
            }
        }
        return true;
    }

    /** Chunked resumable Drive upload; updates existing id when given, else creates.
        Handles 308 resume-incomplete; 404 clears cache and throws for engine retry. */
    /** One-request multipart upload for small files (<5 MiB): metadata + media
        in a single POST/PATCH, skipping the resumable session handshake. */
    private String driveMultipart(String path,InputStream in,long size,String existingId) throws Exception {
        JSONObject meta=new JSONObject(); meta.put("name",Remote.name(path));
        String url,method;
        if(existingId!=null){
            url="https://www.googleapis.com/upload/drive/v3/files/"+existingId+"?uploadType=multipart&supportsAllDrives=true&fields=id";
            method="PATCH";
        } else {
            meta.put("parents",new JSONArray().put(driveId(Remote.parent(path))));
            url="https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&supportsAllDrives=true&fields=id";
            method="POST";
        }
        String boundary="----LightsAutosync"+System.nanoTime();
        byte[] head=("--"+boundary+"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"
            +meta+"\r\n--"+boundary+"\r\nContent-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8);
        byte[] tail=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method); c.setDoOutput(true);
        c.setConnectTimeout(30000); c.setReadTimeout(600000);
        c.setRequestProperty("Authorization","Bearer "+tok());
        c.setRequestProperty("Content-Type","multipart/related; boundary="+boundary);
        c.setFixedLengthStreamingMode(head.length+size+tail.length);
        try(OutputStream o=c.getOutputStream()){ o.write(head); Http.copy(in,o); o.write(tail); }
        int code=c.getResponseCode();
        if(code>=400){
            InputStream e=c.getErrorStream();
            String detail=e==null?"":cleanError(new String(Http.readAll(e),StandardCharsets.UTF_8));
            throw new HttpError(code,"Google Drive upload failed: "+code+" "+detail,
                retryAfter(c.getHeaderFields()));
        }
        try{ return new JSONObject(new String(Http.readAll(c.getInputStream()),
            StandardCharsets.UTF_8)).optString("id",""); }catch(Exception e){ return ""; }
    }
    private String driveResumable(String path,InputStream in,long size,String existingId) throws Exception {
        JSONObject meta=new JSONObject(); meta.put("name",Remote.name(path));
        String url; String method;
        if(existingId!=null){
            url="https://www.googleapis.com/upload/drive/v3/files/"+existingId+"?uploadType=resumable&supportsAllDrives=true&fields=id";
            method="PATCH";
        } else {
            meta.put("parents",new JSONArray().put(driveId(Remote.parent(path))));
            url="https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true&fields=id";
            method="POST";
        }
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method); c.setDoOutput(true);
        c.setRequestProperty("Authorization","Bearer "+tok());
        c.setRequestProperty("Content-Type","application/json");
        if(size>=0) c.setRequestProperty("X-Upload-Content-Length",String.valueOf(size));
        byte[] mb=meta.toString().getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode(mb.length);
        try(OutputStream o=c.getOutputStream()){ o.write(mb); }
        int initCode=c.getResponseCode();
        String loc=c.getHeaderField("Location");
        if(loc==null){
            InputStream e=c.getErrorStream();
            String detail=e==null?"":cleanError(new String(Http.readAll(e),StandardCharsets.UTF_8));
            throw new HttpError(initCode,"Google Drive upload failed: "+initCode+" "+detail,
                retryAfter(c.getHeaderFields()));
        }
        if(size==0){
            streamPut(loc,new ByteArrayInputStream(new byte[0]),0,
                Http.h("Content-Range","bytes 0-0/0"));
            return existingId==null?"":existingId;
        }
        byte[] buf=new byte[20*1024*1024]; // 20 MiB resumable chunks
        long sent=0; int n; String resultId="";
        while((n=readFully(in,buf))>0){
            boolean last=size>=0&&sent+n>=size;
            HttpURLConnection u=(HttpURLConnection)new URL(loc).openConnection();
            u.setRequestMethod("PUT"); u.setDoOutput(true);
            u.setConnectTimeout(30000); u.setReadTimeout(600000);
            u.setRequestProperty("Content-Range","bytes "+sent+"-"+(sent+n-1)+"/"+(size>=0?size:"*"));
            u.setFixedLengthStreamingMode(n);
            try(OutputStream o=u.getOutputStream()){ o.write(buf,0,n); }
            int code=u.getResponseCode();
            if(code==308){ sent+=n; continue; } // resume incomplete: next chunk
            if(code>=400){
                InputStream e=u.getErrorStream();
                String detail=e==null?"":cleanError(new String(Http.readAll(e),StandardCharsets.UTF_8));
                throw new HttpError(code,"Google Drive upload failed: "+code+" "+detail,
                    retryAfter(u.getHeaderFields()));
            }
            sent+=n;
            if(last){
                try{ resultId=new JSONObject(new String(Http.readAll(u.getInputStream()),
                    StandardCharsets.UTF_8)).optString("id",""); }catch(Exception ignored){}
                break;
            }
        }
        return resultId;
    }
    private static int readFully(InputStream in,byte[] buf) throws Exception {
        int total=0,n;
        while(total<buf.length&&(n=in.read(buf,total,buf.length-total))>0) total+=n;
        return total;
    }
    public void mkdirs(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")||knownDirs.contains(path)) return;
        synchronized(mkdirLock){ mkdirsLocked(path); }
        knownDirs.add(path);
    }
    private void mkdirsLocked(String path) throws Exception {
        String cur="";
        for(String seg:path.split("/")){
            if(seg.isEmpty()) continue;
            String parent=cur.isEmpty()?"/":cur; cur+="/"+seg;
            try{
                switch(a.provider){
                    case "Google Drive": {
                        try{ driveId(cur); }catch(Exception e){
                            JSONObject meta=new JSONObject(); meta.put("name",seg);
                            meta.put("mimeType","application/vnd.google-apps.folder");
                            meta.put("parents",new JSONArray().put(driveId(parent)));
                            JSONObject o=call("POST","https://www.googleapis.com/drive/v3/files",meta);
                            idCache.put(cur,o.getString("id"));
                        } break; }
                    case "OneDrive": {
                        JSONObject b=new JSONObject(); b.put("name",seg); b.put("folder",new JSONObject());
                        b.put("@microsoft.graph.conflictBehavior","fail");
                        try{ call("POST",oneUrl(parent,"/children"),b); }catch(Exception ignored){}
                        break; }
                    case "Dropbox": {
                        JSONObject b=new JSONObject(); b.put("path",cur);
                        try{ call("POST","https://api.dropboxapi.com/2/files/create_folder_v2",b); }catch(Exception ignored){}
                        break; }
                    case "Box": {
                        try{ boxId(cur); }catch(Exception e){
                            JSONObject b=new JSONObject(); b.put("name",seg);
                            b.put("parent",new JSONObject().put("id",boxId(parent)));
                            JSONObject o=call("POST","https://api.box.com/2.0/folders",b);
                            idCache.put(cur,o.getString("id"));
                        } break; }
                    case "pCloud":
                        try{ call("GET","https://api.pcloud.com/createfolder?path="+Http.enc(cur),null); }catch(Exception ignored){}
                        break;
                    case "Yandex.Disk":
                        try{ call("PUT","https://cloud-api.yandex.net/v1/disk/resources?path="+Http.enc("disk:"+cur),null); }catch(Exception ignored){}
                        break;
                }
            }catch(Exception e){ if(cur.equals(path)) throw e; }
        }
    }
    public void delete(String path,boolean dir) throws Exception {
        switch(a.provider){
            case "Google Drive": call("DELETE","https://www.googleapis.com/drive/v3/files/"+driveId(path),null); break;
            case "OneDrive": call("DELETE",oneUrl(path,""),null); break;
            case "Dropbox": call("POST","https://api.dropboxapi.com/2/files/delete_v2",
                new JSONObject().put("path",path)); break;
            case "Box": call("DELETE","https://api.box.com/2.0/"+(dir?"folders/":"files/")+boxId(path)+"?recursive=true",null); break;
            case "pCloud": call("GET","https://api.pcloud.com/"+(dir?"deletefolderrecursive":"deletefile")
                +"?path="+Http.enc(path),null); break;
            case "Yandex.Disk": call("DELETE","https://cloud-api.yandex.net/v1/disk/resources?path="
                +Http.enc("disk:"+path),null); break;
        }
        idCache.remove(path); knownDirs.remove(path);
        List<Entry> pl=listCache.get(Remote.parent(path));
        if(pl!=null) pl.removeIf(e->e.path.equals(path));
    }
    // ---------- Gallery: range / thumbnail / rename ----------
    public boolean supportsRange(){ return true; }
    private InputStream streamRange(String url,long offset,long length,boolean auth) throws Exception {
        if(offset<0||length==0||length<-1)
            throw new IllegalArgumentException("Invalid byte range");
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        if(auth) c.setRequestProperty("Authorization","Bearer "+tok());
        if(offset>0||length>=0) c.setRequestProperty("Range","bytes="+offset+"-"
            +(length>=0?(offset+length-1):""));
        c.setConnectTimeout(12000); c.setReadTimeout(60000); c.setInstanceFollowRedirects(true);
        int code=c.getResponseCode();
        if(code>=400){ c.disconnect(); throw new Exception(a.provider+" stream failed: "+code); }
        if(code!=200&&code!=206){ c.disconnect();
            throw new Exception(a.provider+" returned invalid range status: "+code); }
        if(code==200&&offset>0){ // server ignored Range: skip to the requested offset
            InputStream raw=c.getInputStream();
            long skipped=0;
            while(skipped<offset){
                long n=raw.skip(offset-skipped);
                if(n<=0){
                    if(raw.read()<0){ raw.close(); c.disconnect();
                        throw new EOFException("Range offset beyond EOF"); }
                    n=1;
                }
                skipped+=n;
            }
            return bounded(raw,length,c);
        }
        if(code==206){
            String contentRange=c.getHeaderField("Content-Range");
            if(contentRange==null||!contentRange.startsWith("bytes "+offset+"-")){
                c.disconnect();
                throw new IOException("Invalid Content-Range: "+contentRange);
            }
        }
        return bounded(c.getInputStream(),length,c);
    }
    /** Cap reads at the requested length and always disconnect on close. */
    private InputStream bounded(InputStream in,long length,HttpURLConnection c){
        return new FilterInputStream(in){
            long remaining=length;
            public int read() throws IOException {
                if(remaining==0) return -1;
                int v=super.read();
                if(v>=0&&remaining>0) remaining--;
                return v;
            }
            public int read(byte[] buffer,int offset,int count) throws IOException {
                if(remaining==0) return -1;
                int n=super.read(buffer,offset,
                    remaining<0?count:(int)Math.min(count,remaining));
                if(n>0&&remaining>0) remaining-=n;
                return n;
            }
            public void close() throws IOException {
                try{ super.close(); } finally { c.disconnect(); }
            }
        };
    }
    private final java.util.Map<String,Object[]> linkCache=new java.util.concurrent.ConcurrentHashMap<>();
    private String tempLink(String path) throws Exception {
        Object[] hit=linkCache.get(path);
        if(hit!=null&&(Long)hit[1]>System.currentTimeMillis()) return (String)hit[0];
        String link=tempLinkFresh(path);
        if(link!=null&&!link.isEmpty())
            linkCache.put(path,new Object[]{link,System.currentTimeMillis()+3*3600_000L});
        return link;
    }
    private String tempLinkFresh(String path) throws Exception {
        switch(a.provider){
            case "Dropbox": {
                JSONObject o=call("POST","https://api.dropboxapi.com/2/files/get_temporary_link",
                    new JSONObject().put("path",path));
                return o.getString("link"); }
            case "pCloud": {
                JSONObject o=call("GET","https://api.pcloud.com/getfilelink?path="+Http.enc(path),null);
                return "https://"+o.getJSONArray("hosts").getString(0)+o.getString("path"); }
            case "Yandex.Disk": {
                JSONObject o=call("GET","https://cloud-api.yandex.net/v1/disk/resources/download?path="
                    +Http.enc("disk:"+path),null);
                return o.getString("href"); }
            case "OneDrive": {
                JSONObject o=call("GET",oneUrl(path,"")+"?$select=@microsoft.graph.downloadUrl",null);
                return o.optString("@microsoft.graph.downloadUrl"); }
        }
        return null;
    }
    /** Direct Drive file-ID range request: skips resolving the ID from the
        path (folder lookups) when the gallery entry already carries it. */
    public InputStream downloadRange(Entry entry,long offset,long length) throws Exception {
        if(a.provider.equals("Google Drive")&&entry!=null
                &&entry.id!=null&&!entry.id.isEmpty()){
            return streamRange("https://www.googleapis.com/drive/v3/files/"
                +Http.enc(entry.id)+"?alt=media",offset,length,true);
        }
        return downloadRange(entry==null?"/":entry.path,offset,length);
    }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        switch(a.provider){
            case "Google Drive":
                return streamRange("https://www.googleapis.com/drive/v3/files/"
                    +driveId(path)+"?alt=media",offset,length,true);
            case "Box":
                return streamRange("https://api.box.com/2.0/files/"+boxId(path)+"/content",
                    offset,length,true);
            case "OneDrive": case "Dropbox": case "pCloud": case "Yandex.Disk": {
                String link=tempLink(path);
                if(link!=null&&!link.isEmpty()) return streamRange(link,offset,length,false);
                return Remote.super.downloadRange(path,offset,length);
            }
        }
        return Remote.super.downloadRange(path,offset,length);
    }
    public byte[] thumbnail(Entry e,int px) throws Exception {
        String url=e.thumbUrl;
        if(a.provider.equals("pCloud")&&url!=null&&url.startsWith("pcloud-thumb:")){
            JSONObject o=call("GET","https://api.pcloud.com/getthumblink?path="
                +Http.enc(e.path)+"&size="+px+"x"+px,null);
            JSONArray hosts=o.optJSONArray("hosts");
            if(hosts==null||hosts.length()==0) return null;
            url="https://"+hosts.getString(0)+o.optString("path");
        } else if(a.provider.equals("Dropbox")){
            // Images only via API; video posters fall back to type icon.
            String n=e.name().toLowerCase(Locale.US);
            if(!(n.endsWith(".jpg")||n.endsWith(".jpeg")||n.endsWith(".png")
                ||n.endsWith(".gif")||n.endsWith(".bmp")||n.endsWith(".tiff"))) return null;
            HttpURLConnection c=(HttpURLConnection)new URL(
                "https://content.dropboxapi.com/2/files/get_thumbnail_v2").openConnection();
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Authorization","Bearer "+tok());
            JSONObject arg=new JSONObject();
            arg.put("resource",new JSONObject().put(".tag","path").put("path",e.path));
            arg.put("format",new JSONObject().put(".tag","jpeg"));
            arg.put("size",new JSONObject().put(".tag",px<=256?"w256h256":"w640h480"));
            c.setRequestProperty("Dropbox-API-Arg",arg.toString());
            c.setConnectTimeout(20000); c.setReadTimeout(60000);
            c.getOutputStream().close();
            if(c.getResponseCode()>=400) return null;
            try(InputStream in=c.getInputStream()){ return Http.readAll(in); }
        } else if(a.provider.equals("Box")&&!e.dir){
            url="https://api.box.com/2.0/files/"+boxId(e.path)
                +"/thumbnail.png?min_width="+px+"&min_height="+px;
        }
        if(url==null||url.isEmpty()) return null;
        // Drive thumbnailLink may need auth; others are pre-signed. Bearer is
        // harmless on Google hosts, omitted elsewhere to avoid leaking token.
        boolean auth=url.contains("googleapis.com")||url.contains("googleusercontent.com")
            ||url.contains("api.box.com");
        try(InputStream in=streamRange(url,0,-1,auth)){ return Http.readAll(in); }
    }
    public void rename(String path,String newName) throws Exception {
        String dest=Remote.join(Remote.parent(path),newName);
        switch(a.provider){
            case "Google Drive":
                call("PATCH","https://www.googleapis.com/drive/v3/files/"+driveId(path)
                    +"?supportsAllDrives=true",new JSONObject().put("name",newName)); break;
            case "OneDrive":
                call("PATCH",oneUrl(path,""),new JSONObject().put("name",newName)); break;
            case "Dropbox": {
                JSONObject b=new JSONObject(); b.put("from_path",path); b.put("to_path",dest);
                call("POST","https://api.dropboxapi.com/2/files/move_v2",b); break; }
            case "Box": {
                String kind=isDirCached(path)?"folders/":"files/";
                try{ call("PUT","https://api.box.com/2.0/"+kind+boxId(path),
                    new JSONObject().put("name",newName)); }
                catch(Exception e){ String alt=kind.equals("files/")?"folders/":"files/";
                    call("PUT","https://api.box.com/2.0/"+alt+boxId(path),
                        new JSONObject().put("name",newName)); }
                break; }
            case "pCloud":
                try{ call("GET","https://api.pcloud.com/renamefile?path="+Http.enc(path)
                    +"&topath="+Http.enc(dest),null); }
                catch(Exception e){ call("GET","https://api.pcloud.com/renamefolder?path="
                    +Http.enc(path)+"&topath="+Http.enc(dest),null); }
                break;
            case "Yandex.Disk":
                call("POST","https://cloud-api.yandex.net/v1/disk/resources/move?from="
                    +Http.enc("disk:"+path)+"&path="+Http.enc("disk:"+dest),null); break;
            default: throw new Exception("Rename not supported for "+a.provider);
        }
        String id=idCache.remove(path); if(id!=null) idCache.put(dest,id);
        listCache.remove(Remote.parent(path));
    }
    private boolean isDirCached(String path){
        List<Entry> pl=listCache.get(Remote.parent(path));
        if(pl!=null) for(Entry e:pl) if(e.path.equals(path)) return e.dir;
        return false;
    }
    public long[] quota() throws Exception {
        switch(a.provider){
            case "Google Drive": {
                JSONObject o=call("GET","https://www.googleapis.com/drive/v3/about?fields=storageQuota",null);
                JSONObject q=o.optJSONObject("storageQuota"); if(q==null) return null;
                long used=q.optLong("usage"), limit=q.optLong("limit",-1);
                return new long[]{used,limit}; }
            case "OneDrive": {
                JSONObject o=call("GET","https://graph.microsoft.com/v1.0/me/drive?$select=quota",null);
                JSONObject q=o.optJSONObject("quota"); if(q==null) return null;
                return new long[]{q.optLong("used"),q.optLong("total",-1)}; }
            case "Dropbox": {
                JSONObject o=call("POST","https://api.dropboxapi.com/2/users/get_space_usage",new JSONObject());
                JSONObject alloc=o.optJSONObject("allocation");
                return new long[]{o.optLong("used"),alloc==null?-1:alloc.optLong("allocated",-1)}; }
            case "Box": {
                JSONObject o=call("GET","https://api.box.com/2.0/users/me?fields=space_amount,space_used",null);
                return new long[]{o.optLong("space_used"),o.optLong("space_amount",-1)}; }
            case "pCloud": {
                JSONObject o=call("GET","https://api.pcloud.com/userinfo",null);
                return new long[]{o.optLong("usedquota"),o.optLong("quota",-1)}; }
            case "Yandex.Disk": {
                JSONObject o=call("GET","https://cloud-api.yandex.net/v1/disk",null);
                return new long[]{o.optLong("used_space"),o.optLong("total_space",-1)}; }
        }
        return null;
    }
    public String accountInfo() throws Exception {
        try{
            switch(a.provider){
                case "Google Drive": {
                    JSONObject o=call("GET","https://www.googleapis.com/drive/v3/about?fields=user",null);
                    return o.getJSONObject("user").optString("emailAddress",a.provider); }
                case "OneDrive": {
                    JSONObject o=call("GET","https://graph.microsoft.com/v1.0/me?$select=mail,userPrincipalName",null);
                    String m=o.optString("mail"); return m.isEmpty()?o.optString("userPrincipalName",a.provider):m; }
                case "Dropbox": {
                    JSONObject o=call("POST","https://api.dropboxapi.com/2/users/get_current_account",new JSONObject());
                    return o.optString("email",a.provider); }
                case "Box": {
                    JSONObject o=call("GET","https://api.box.com/2.0/users/me?fields=login",null);
                    return o.optString("login",a.provider); }
                case "pCloud": {
                    JSONObject o=call("GET","https://api.pcloud.com/userinfo",null);
                    return o.optString("email",a.provider); }
                case "Yandex.Disk": {
                    JSONObject o=call("GET","https://cloud-api.yandex.net/v1/disk",null);
                    JSONObject u=o.optJSONObject("user");
                    return u==null?a.provider:u.optString("login",a.provider); }
            }
        }catch(Exception e){ if(a.accessToken.isEmpty()) throw e; }
        return a.provider;
    }
    public void close(){}
}
