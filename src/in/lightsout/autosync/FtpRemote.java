package in.lightsout.autosync;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** FTP / explicit FTPS / implicit FTPS, passive mode. */
public class FtpRemote implements Remote {
    private final Models.Account a;
    private Socket sock; private BufferedReader in; private BufferedWriter out;
    private boolean tls;
    public FtpRemote(Models.Account a){ this.a=a; }
    private int port(int def){ try{ return a.port.isEmpty()?def:Integer.parseInt(a.port); }catch(Exception e){ return def; } }
    public void connect() throws Exception {
        String mode=a.authMode; // No encryption | Explicit FTPS | Implicit FTPS
        boolean implicit=mode.equals("Implicit FTPS");
        String host=a.server.trim().replaceFirst("(?i)^ftps?://","");
        int slash=host.indexOf('/'); if(slash>0) host=host.substring(0,slash);
        sock=new Socket(); sock.connect(new InetSocketAddress(host,port(implicit?990:21)),30000);
        sock.setSoTimeout(120000);
        if(implicit){ wrapTls(host); }
        streams(); readReply();
        if(mode.equals("Explicit FTPS")){
            cmd("AUTH TLS"); wrapTls(host); streams();
            cmd("PBSZ 0"); cmd("PROT P"); tls=true;
        }
        cmd("USER "+a.username);
        int c=cmdCode("PASS "+a.password);
        if(c>=400) throw new Exception("FTP login failed ("+c+")");
        cmd("TYPE I"); cmd("OPTS UTF8 ON");
        if(!a.path.isEmpty()&&!a.path.equals("/")) cmd("CWD "+a.path);
    }
    private void wrapTls(String host) throws Exception {
        SSLSocket s=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault())
            .createSocket(sock,host,sock.getPort(),true);
        s.startHandshake(); sock=s; tls=true;
    }
    private void streams() throws Exception {
        in=new BufferedReader(new InputStreamReader(sock.getInputStream(),StandardCharsets.UTF_8));
        out=new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(),StandardCharsets.UTF_8));
    }
    private String readReply() throws Exception {
        String line=in.readLine(); if(line==null) throw new Exception("FTP connection closed");
        StringBuilder all=new StringBuilder(line);
        if(line.length()>3&&line.charAt(3)=='-'){
            String code=line.substring(0,3);
            while((line=in.readLine())!=null){ all.append('\n').append(line);
                if(line.startsWith(code+" ")) break; }
        }
        return all.toString();
    }
    private int cmdCode(String c) throws Exception {
        out.write(c+"\r\n"); out.flush();
        String r=readReply();
        try{ return Integer.parseInt(r.substring(0,3)); }catch(Exception e){ return 0; }
    }
    private void cmd(String c) throws Exception {
        int code=cmdCode(c);
        if(code>=400) throw new Exception("FTP "+c.split(" ")[0]+" failed: "+code);
    }
    private Socket dataSocket() throws Exception {
        out.write("PASV\r\n"); out.flush();
        String r=readReply();
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\)").matcher(r);
        if(!m.find()) throw new Exception("FTP PASV failed: "+r);
        String host=m.group(1)+"."+m.group(2)+"."+m.group(3)+"."+m.group(4);
        int p=Integer.parseInt(m.group(5))*256+Integer.parseInt(m.group(6));
        Socket d=new Socket(); d.connect(new InetSocketAddress(host,p),30000); d.setSoTimeout(300000);
        if(tls){
            SSLSocket s=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault())
                .createSocket(d,host,p,true);
            // session reuse is required by some FTPS servers; best effort
            s.startHandshake(); return s;
        }
        return d;
    }
    private String abs(String path){
        String root=a.path==null||a.path.isEmpty()?"/":Remote.norm(a.path);
        return Remote.join(root,Remote.norm(path).substring(1));
    }
    public List<Entry> list(String folder) throws Exception {
        Socket d=dataSocket();
        int code=cmdCode("MLSD "+abs(folder));
        List<Entry> out=new ArrayList<>();
        if(code<400){
            BufferedReader r=new BufferedReader(new InputStreamReader(d.getInputStream(),StandardCharsets.UTF_8));
            String line;
            while((line=r.readLine())!=null){
                int sp=line.indexOf(' '); if(sp<0) continue;
                String facts=line.substring(0,sp), name=line.substring(sp+1);
                if(name.equals(".")||name.equals("..")) continue;
                boolean dir=facts.toLowerCase().contains("type=dir");
                long size=0,mt=0;
                for(String f:facts.split(";")){
                    String[] kv=f.split("=",2); if(kv.length<2) continue;
                    if(kv[0].equalsIgnoreCase("size")) try{size=Long.parseLong(kv[1]);}catch(Exception ignored){}
                    if(kv[0].equalsIgnoreCase("modify")) try{
                        mt=new SimpleDateFormat("yyyyMMddHHmmss",Locale.US).parse(kv[1].substring(0,14)).getTime();
                    }catch(Exception ignored){}
                }
                out.add(new Entry(Remote.join(folder,name),dir,size,mt));
            }
            d.close(); readReply(); return out;
        }
        d.close();
        // fallback LIST
        d=dataSocket(); code=cmdCode("LIST "+abs(folder));
        if(code>=400){ d.close(); return out; }
        BufferedReader r=new BufferedReader(new InputStreamReader(d.getInputStream(),StandardCharsets.UTF_8));
        String line;
        while((line=r.readLine())!=null){
            String[] parts=line.trim().split("\\s+",9);
            if(parts.length<9) continue;
            String name=parts[8]; if(name.equals(".")||name.equals("..")) continue;
            boolean dir=line.startsWith("d");
            long size=0; try{ size=Long.parseLong(parts[4]); }catch(Exception ignored){}
            out.add(new Entry(Remote.join(folder,name),dir,size,0));
        }
        d.close(); readReply(); return out;
    }
    public List<Entry> listRecursive(String root) throws Exception {
        List<Entry> out=new ArrayList<>(), q=new ArrayList<>(list(root));
        while(!q.isEmpty()){ Entry e=q.remove(0); out.add(e); if(e.dir) q.addAll(list(e.path)); }
        return out;
    }
    public InputStream download(String path) throws Exception {
        final Socket d=dataSocket();
        int code=cmdCode("RETR "+abs(path));
        if(code>=400){ d.close(); throw new Exception("FTP RETR failed: "+code); }
        final InputStream raw=d.getInputStream();
        return new FilterInputStream(raw){
            public void close() throws IOException { super.close(); d.close();
                try{ readReply(); }catch(Exception ignored){} }
        };
    }
    public boolean upload(String path,InputStream inStream,long size) throws Exception {
        mkdirs(Remote.parent(path));
        Socket d=dataSocket();
        int code=cmdCode("STOR "+abs(path));
        if(code>=400){ d.close(); throw new Exception("FTP STOR failed: "+code); }
        try(OutputStream o=d.getOutputStream()){ Http.copy(inStream,o); }
        d.close(); readReply();
        return true;
    }
    public void mkdirs(String path) throws Exception {
        String cur="";
        for(String seg:Remote.norm(path).split("/")){
            if(seg.isEmpty()) continue; cur+="/"+seg;
            cmdCode("MKD "+abs(cur));
        }
    }
    public void delete(String path,boolean dir) throws Exception {
        if(dir){
            for(Entry e:list(path)) delete(e.path,e.dir);
            cmdCode("RMD "+abs(path));
        } else {
            int c=cmdCode("DELE "+abs(path));
            if(c>=400&&c!=550) throw new Exception("FTP delete failed: "+c);
        }
    }
    public boolean supportsRange(){ return true; }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        if(offset>0){ int rc=cmdCode("REST "+offset);
            if(rc>=400) return Remote.super.downloadRange(path,offset,length); }
        InputStream in=download(path);
        if(length<0) return in;
        return new FilterInputStream(in){ long left=length;
            public int read() throws IOException { if(left--<=0)return -1; return super.read(); }
            public int read(byte[] b,int o,int l) throws IOException {
                if(left<=0)return -1; int n=super.read(b,o,(int)Math.min(l,left));
                if(n>0)left-=n; return n; } };
    }
    public void rename(String path,String newName) throws Exception {
        int c=cmdCode("RNFR "+abs(path));
        if(c>=400) throw new Exception("FTP rename failed: "+c);
        c=cmdCode("RNTO "+abs(Remote.join(Remote.parent(path),newName)));
        if(c>=400) throw new Exception("FTP rename failed: "+c);
    }
    public long[] quota(){ return null; }
    public String accountInfo(){ return a.username+" @ "+a.server; }
    public void close(){ try{ cmdCode("QUIT"); sock.close(); }catch(Exception ignored){} }
}
