package in.lightsout.autosync;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;

/** WebDAV, Nextcloud and ownCloud. */
public class WebDavRemote implements Remote {
    private final Models.Account a; private String base;
    public WebDavRemote(Models.Account a){ this.a=a; }
    public void connect() throws Exception {
        String s=a.server.trim();
        if(!s.startsWith("http")) s="https://"+s;
        while(s.endsWith("/")) s=s.substring(0,s.length()-1);
        if(a.provider.equals("Nextcloud")||a.provider.equals("ownCloud")){
            if(!s.contains("/remote.php/")) s=s+"/remote.php/dav/files/"+Http.enc(a.username);
        }
        base=s;
        Http.Resp r=propfind("/",0);
        if(r.code==401||r.code==403) throw new Exception("WebDAV login failed ("+r.code+"). Check username / app password.");
        if(r.code>=400&&r.code!=404) throw new Exception("WebDAV server error "+r.code);
    }
    private String url(String path){ return base+Http.encPath(Remote.norm(path)); }
    private Http.Resp propfind(String path,int depth) throws Exception {
        String body="<?xml version=\"1.0\"?><propfind xmlns=\"DAV:\"><prop><resourcetype/><getcontentlength/><getlastmodified/><quota-used-bytes/><quota-available-bytes/></prop></propfind>";
        return Http.req("PROPFIND",url(path),
            Http.h("Authorization",Http.basic(a.username,a.password),"Depth",String.valueOf(depth)),
            body.getBytes(StandardCharsets.UTF_8),"application/xml");
    }
    private List<Entry> parse(String xml,String root){
        List<Entry> out=new ArrayList<>();
        Matcher m=Pattern.compile("<[^:>]*:?response[^>]*>(.*?)</[^:>]*:?response>",Pattern.DOTALL).matcher(xml);
        String basePath=""; try{ basePath=new URL(base).getPath(); }catch(Exception ignored){}
        while(m.find()){
            String block=m.group(1);
            String href=tag(block,"href"); if(href==null) continue;
            try{ href=URLDecoder.decode(href,"UTF-8"); }catch(Exception ignored){}
            if(!basePath.isEmpty()&&href.startsWith(basePath)) href=href.substring(basePath.length());
            String p=Remote.norm(href);
            if(p.equals(Remote.norm(root))) continue;
            boolean dir=block.contains("collection");
            long size=0; String cl=tag(block,"getcontentlength");
            if(cl!=null) try{ size=Long.parseLong(cl.trim()); }catch(Exception ignored){}
            long mt=0; String lm=tag(block,"getlastmodified");
            if(lm!=null) try{ mt=new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz",Locale.US).parse(lm.trim()).getTime(); }catch(Exception ignored){}
            out.add(new Entry(p,dir,size,mt));
        }
        return out;
    }
    private static String tag(String xml,String name){
        Matcher m=Pattern.compile("<[^:>]*:?"+name+"[^>]*>(.*?)</[^:>]*:?"+name+">",Pattern.DOTALL).matcher(xml);
        return m.find()?m.group(1):null;
    }
    public List<Entry> list(String folder) throws Exception {
        Http.Resp r=propfind(folder,1);
        if(r.code==404) return new ArrayList<>();
        if(r.code>=400) throw new Exception("PROPFIND "+folder+" failed: "+r.code);
        return parse(r.body,folder);
    }
    public List<Entry> listRecursive(String root) throws Exception {
        Http.Resp r=propfind(root,1);
        if(r.code==404) return new ArrayList<>();
        if(r.code>=400) throw new Exception("PROPFIND "+root+" failed: "+r.code);
        List<Entry> out=new ArrayList<>(), queue=parse(r.body,root);
        // Depth:infinity is disabled on Nextcloud, so walk Depth:1
        while(!queue.isEmpty()){
            Entry e=queue.remove(0); out.add(e);
            if(e.dir) queue.addAll(list(e.path));
        }
        return out;
    }
    public InputStream download(String path) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url(path)).openConnection();
        c.setRequestProperty("Authorization",Http.basic(a.username,a.password));
        c.setConnectTimeout(30000); c.setReadTimeout(300000);
        if(c.getResponseCode()>=400) throw new Exception("Download "+path+" failed: "+c.getResponseCode());
        return c.getInputStream();
    }
    public boolean upload(String path,InputStream in,long size) throws Exception {
        mkdirs(Remote.parent(path));
        HttpURLConnection c=(HttpURLConnection)new URL(url(path)).openConnection();
        c.setRequestMethod("PUT"); c.setDoOutput(true);
        c.setRequestProperty("Authorization",Http.basic(a.username,a.password));
        c.setConnectTimeout(30000); c.setReadTimeout(300000);
        if(size>=0) c.setFixedLengthStreamingMode(size); else c.setChunkedStreamingMode(65536);
        try(OutputStream o=c.getOutputStream()){ Http.copy(in,o); }
        int code=c.getResponseCode();
        if(code>=400) throw new Exception("Upload "+path+" failed: "+code);
        return true;
    }
    public void mkdirs(String path) throws Exception {
        path=Remote.norm(path); if(path.equals("/")) return;
        String cur="";
        for(String seg:path.split("/")){
            if(seg.isEmpty()) continue; cur+="/"+seg;
            Http.Resp r=Http.req("MKCOL",url(cur),
                Http.h("Authorization",Http.basic(a.username,a.password)),null,null);
            if(r.code>=400&&r.code!=405&&r.code!=301) { /* may already exist */ }
        }
    }
    public void delete(String path,boolean dir) throws Exception {
        Http.Resp r=Http.req("DELETE",url(path),
            Http.h("Authorization",Http.basic(a.username,a.password)),null,null);
        if(r.code>=400&&r.code!=404) throw new Exception("Delete "+path+" failed: "+r.code);
    }
    public boolean supportsRange(){ return true; }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url(path)).openConnection();
        c.setRequestProperty("Authorization",Http.basic(a.username,a.password));
        if(offset>0||length>=0)c.setRequestProperty("Range","bytes="+offset+"-"+(length>=0?offset+length-1:""));
        c.setConnectTimeout(30000); c.setReadTimeout(300000);
        if(c.getResponseCode()>=400) throw new Exception("Stream failed: "+c.getResponseCode());
        InputStream in=c.getInputStream();
        if(c.getResponseCode()==200&&offset>0){ long sk=0; while(sk<offset){long n=in.skip(offset-sk); if(n<=0){if(in.read()<0)break;n=1;} sk+=n;} }
        return in;
    }
    public void rename(String path,String newName) throws Exception {
        String dest=Remote.join(Remote.parent(path),newName);
        Http.Resp r=Http.req("MOVE",url(path),Http.h("Authorization",
            Http.basic(a.username,a.password),"Destination",url(dest),"Overwrite","F"),null,null);
        if(r.code>=400) throw new Exception("Rename failed: "+r.code);
    }
    public byte[] thumbnail(Entry e,int px) throws Exception {
        if(!(a.provider.equals("Nextcloud")||a.provider.equals("ownCloud"))||e.dir) return null;
        // Nextcloud preview endpoint (server may disable it -> null, icon shown)
        String root=base.replaceFirst("/remote\\.php/.*","");
        String u=root+"/index.php/core/preview.png?file="+Http.enc(e.path)
            +"&x="+px+"&y="+px+"&a=1";
        HttpURLConnection c=(HttpURLConnection)new URL(u).openConnection();
        c.setRequestProperty("Authorization",Http.basic(a.username,a.password));
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        if(c.getResponseCode()>=400) return null;
        try(InputStream in=c.getInputStream()){ return Http.readAll(in); }
    }
    public long[] quota() throws Exception {
        Http.Resp r=propfind("/",0);
        String used=tag(r.body,"quota-used-bytes"), avail=tag(r.body,"quota-available-bytes");
        if(used==null||avail==null) return null;
        try{ long u=Long.parseLong(used.trim()), av=Long.parseLong(avail.trim());
            if(av<0) return new long[]{u,-1}; return new long[]{u,u+av};
        }catch(Exception e){ return null; }
    }
    public String accountInfo(){ return a.username+" @ "+a.server; }
    public void close(){}
}
