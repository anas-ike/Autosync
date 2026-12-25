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
    private final Map<String,String> idCache=new HashMap<>();
    public CloudRemote(Models.Account a,Store store){ this.a=a; this.store=store; }
    public void connect() throws Exception {
        if(!a.googleAccount.isEmpty()){
            a.accessToken=GoogleAuth.fetchToken(store.ctx,a.googleAccount);
            a.tokenExpiry=System.currentTimeMillis()+50*60*1000L;
        } else OAuth.ensureFresh(a,store);
        accountInfo();
    }
    private String tok(){ return a.accessToken; }
    private JSONObject call(String method,String url,JSONObject body) throws Exception {
        Http.Resp r=Http.json(method,url,tok(),body);
        if(r.code==401){
            if(!a.googleAccount.isEmpty()){
                GoogleAuth.invalidate(store.ctx,tok());
                a.accessToken=GoogleAuth.fetchToken(store.ctx,a.googleAccount);
            } else { OAuth.refresh(a); if(store!=null)store.upsertAccount(a); }
            r=Http.json(method,url,tok(),body);
        }
        if(r.code>=400){
            if(a.provider.equals("Google Drive")&&(r.body.contains("SERVICE_DISABLED")
                    ||r.body.contains("accessNotConfigured")||r.body.contains("has not been used")))
                throw new Exception(GoogleAuth.friendly(new Exception("SERVICE_DISABLED")));
            if(r.code==404) idCache.clear();
            throw new Exception(a.provider+" API "+r.code+": "+cleanError(r.body));
        }
        return r.body.isEmpty()?new JSONObject():new JSONObject(r.body);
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
        if(size>=0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(65536);
        try(OutputStream o=c.getOutputStream()){ Http.copy(in,o); }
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
        List<Entry> out=new ArrayList<>(), q=new ArrayList<>(list(root));
        while(!q.isEmpty()){ Entry e=q.remove(0); out.add(e); if(e.dir) q.addAll(list(e.path)); }
        return out;
    }
    private String driveId(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")) return "root";
        if(idCache.containsKey(path)) return idCache.get(path);
        String parent=Remote.parent(path), pid=driveId(parent);
        for(Entry e:driveList(parent)) if(e.path.equals(path)) return idCache.get(path);
        throw new Exception("Drive folder not found: "+path);
    }
    private List<Entry> driveList(String folder) throws Exception {
        String pid=folder.equals("/")?"root":driveId(folder);
        List<Entry> out=new ArrayList<>(); String page=null;
        do{
            String url="https://www.googleapis.com/drive/v3/files?pageSize=1000&fields=nextPageToken,files(id,name,mimeType,size,modifiedTime)&q="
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
                out.add(new Entry(p,dir,x.optLong("size"),parseDate(x.optString("modifiedTime"))));
            }
            page=o.optString("nextPageToken",null);
        }while(page!=null&&!page.isEmpty());
        return out;
    }
    private String oneUrl(String path,String suffix){
        path=Remote.norm(path);
        if(path.equals("/")) return "https://graph.microsoft.com/v1.0/me/drive/root"+suffix;
        return "https://graph.microsoft.com/v1.0/me/drive/root:"+Http.encPath(path)+":"+suffix;
    }
    private List<Entry> oneList(String folder) throws Exception {
        List<Entry> out=new ArrayList<>();
        String url=oneUrl(folder,"/children")+"?$top=999&$select=name,size,lastModifiedDateTime,folder,file";
        while(url!=null){
            JSONObject o=call("GET",url,null);
            JSONArray v=o.optJSONArray("value");
            if(v!=null) for(int i=0;i<v.length();i++){
                JSONObject x=v.getJSONObject(i);
                out.add(new Entry(Remote.join(folder,x.getString("name")),x.has("folder"),
                    x.optLong("size"),parseDate(x.optString("lastModifiedDateTime"))));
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
                out.add(new Entry(x.optString("path_display",Remote.join(folder,x.getString("name"))),
                    "folder".equals(x.optString(".tag")),x.optLong("size"),parseDate(x.optString("server_modified"))));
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
                +"/items?limit=1000&offset="+offset+"&fields=name,type,size,modified_at",null);
            JSONArray e=o.optJSONArray("entries");
            if(e==null||e.length()==0) break;
            for(int i=0;i<e.length();i++){
                JSONObject x=e.getJSONObject(i);
                String p=Remote.join(folder,x.getString("name"));
                idCache.put(p,x.getString("id"));
                out.add(new Entry(p,"folder".equals(x.optString("type")),
                    x.optLong("size"),parseDate(x.optString("modified_at"))));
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
            out.add(new Entry(Remote.join(folder,x.getString("name")),x.optBoolean("isfolder"),
                x.optLong("size"),parseDate(x.optString("modified"))));
        }
        return out;
    }
    private List<Entry> yandexList(String folder) throws Exception {
        JSONObject o;
        try{ o=call("GET","https://cloud-api.yandex.net/v1/disk/resources?limit=1000&path="
            +Http.enc("disk:"+folder),null); }
        catch(Exception e){ if(e.getMessage().contains("404")) return new ArrayList<>(); throw e; }
        List<Entry> out=new ArrayList<>();
        JSONArray items=o.optJSONObject("_embedded")==null?null:o.getJSONObject("_embedded").optJSONArray("items");
        if(items!=null) for(int i=0;i<items.length();i++){
            JSONObject x=items.getJSONObject(i);
            out.add(new Entry(Remote.join(folder,x.getString("name")),"dir".equals(x.optString("type")),
                x.optLong("size"),parseDate(x.optString("modified"))));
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
                // Fresh parent listing (bypass stale cache) to dedupe before creating.
                String parent=Remote.parent(path);
                idCache.remove(path);
                Entry existingEntry=null;
                for(Entry e:driveList(parent)) if(e.path.equals(path)&&!e.dir) existingEntry=e;
                if(!force&&existingEntry!=null&&existingEntry.size==size&&size>=0){
                    return false; // identical file already in Drive: skip, no duplicate
                }
                String existing=existingEntry==null?null:idCache.get(path);
                try{
                    driveResumable(path,in,size,existing);
                }catch(Exception e){
                    // Stale folder/file id or expired session: clear cache so the
                    // engine retry re-resolves the path and starts a fresh session.
                    idCache.clear();
                    throw e;
                }
                idCache.remove(path); return true;
            }
            case "OneDrive": {
                JSONObject body=new JSONObject();
                body.put("item",new JSONObject().put("@microsoft.graph.conflictBehavior","replace"));
                JSONObject sess=call("POST",oneUrl(path,"/createUploadSession"),body);
                String up=sess.getString("uploadUrl");
                // chunked PUT (5 MiB) so large files work
                byte[] buf=new byte[5*1024*1024]; long sent=0; int n;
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
                if(size>=0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(65536);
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
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setChunkedStreamingMode(65536);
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
                c.setRequestMethod("POST"); c.setDoOutput(true); c.setChunkedStreamingMode(65536);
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
    private void driveResumable(String path,InputStream in,long size,String existingId) throws Exception {
        JSONObject meta=new JSONObject(); meta.put("name",Remote.name(path));
        String url; String method;
        if(existingId!=null){
            url="https://www.googleapis.com/upload/drive/v3/files/"+existingId+"?uploadType=resumable";
            method="PATCH";
        } else {
            meta.put("parents",new JSONArray().put(driveId(Remote.parent(path))));
            url="https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable";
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
            if(initCode==404) idCache.clear();
            throw new Exception("Google Drive upload failed: "+initCode+" "+detail);
        }
        if(size==0){
            streamPut(loc,new ByteArrayInputStream(new byte[0]),0,
                Http.h("Content-Range","bytes 0-0/0"));
            return;
        }
        byte[] buf=new byte[8*1024*1024]; long sent=0; int n;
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
                if(code==404) idCache.clear();
                throw new Exception("Google Drive upload failed: "+code+" "+detail);
            }
            sent+=n;
            if(last) break;
        }
    }
    private static int readFully(InputStream in,byte[] buf) throws Exception {
        int total=0,n;
        while(total<buf.length&&(n=in.read(buf,total,buf.length-total))>0) total+=n;
        return total;
    }
    public void mkdirs(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")) return;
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
        idCache.remove(path);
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
