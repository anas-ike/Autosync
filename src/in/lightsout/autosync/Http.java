package in.lightsout.autosync;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class Http {
    public static class Resp { public int code; public String body=""; public Map<String,List<String>> headers; }
    public static Resp req(String method,String url,Map<String,String> headers,byte[] body,String contentType) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setRequestMethod(method); c.setConnectTimeout(30000); c.setReadTimeout(120000);
        c.setInstanceFollowRedirects(false);
        if(headers!=null) for(Map.Entry<String,String> e:headers.entrySet()) c.setRequestProperty(e.getKey(),e.getValue());
        if(body!=null){ c.setDoOutput(true); if(contentType!=null) c.setRequestProperty("Content-Type",contentType);
            c.setFixedLengthStreamingMode(body.length);
            try(OutputStream o=c.getOutputStream()){ o.write(body); } }
        Resp r=new Resp(); r.code=c.getResponseCode(); r.headers=c.getHeaderFields();
        InputStream in=r.code>=400?c.getErrorStream():c.getInputStream();
        if(in!=null) r.body=new String(readAll(in),StandardCharsets.UTF_8);
        return r;
    }
    public static Resp json(String method,String url,String bearer,JSONObject body) throws Exception {
        Map<String,String> h=new HashMap<>();
        if(bearer!=null&&!bearer.isEmpty()) h.put("Authorization","Bearer "+bearer);
        return req(method,url,h,body==null?null:body.toString().getBytes(StandardCharsets.UTF_8),"application/json");
    }
    public static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream b=new ByteArrayOutputStream(); byte[] buf=new byte[262144]; int n;
        while((n=in.read(buf))>0) b.write(buf,0,n); in.close(); return b.toByteArray();
    }
    public static long copy(InputStream in,OutputStream out) throws Exception {
        return copy(in,out,null);
    }
    public static long copy(InputStream in,OutputStream out,Remote.ByteProgress bp) throws Exception {
        byte[] buf=new byte[1048576]; int n; long total=0;
        while((n=in.read(buf))>0){ out.write(buf,0,n); total+=n;
            if(bp!=null&&!bp.onBytes(n)) throw new Exception("Transfer stopped"); }
        out.flush(); return total;
    }
    public static String enc(String s){ try{ return URLEncoder.encode(s,"UTF-8").replace("+","%20"); }catch(Exception e){ return s; } }
    public static String encPath(String p){
        StringBuilder b=new StringBuilder();
        for(String seg:p.split("/")){ if(seg.isEmpty()) continue; b.append('/').append(enc(seg)); }
        return b.length()==0?"/":b.toString();
    }
    public static String basic(String u,String p){
        return "Basic "+android.util.Base64.encodeToString((u+":"+p).getBytes(StandardCharsets.UTF_8),android.util.Base64.NO_WRAP);
    }
    public static Map<String,String> h(String... kv){
        Map<String,String> m=new HashMap<>(); for(int i=0;i+1<kv.length;i+=2) m.put(kv[i],kv[i+1]); return m;
    }
    public static String form(Map<String,String> m){
        StringBuilder b=new StringBuilder();
        for(Map.Entry<String,String> e:m.entrySet()){
            if(b.length()>0)b.append('&'); b.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
        } return b.toString();
    }
}
