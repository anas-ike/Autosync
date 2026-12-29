package in.lightsout.autosync;

import jcifs.CIFSContext;
import jcifs.config.PropertyConfiguration;
import jcifs.context.BaseContext;
import jcifs.smb.NtlmPasswordAuthenticator;
import jcifs.smb.SmbFile;
import java.io.*;
import java.util.*;

/** LAN / SMB (SMB2/3 via jcifs-ng). Server field: host or host/share. */
public class SmbRemote implements Remote {
    private final Models.Account a; private CIFSContext ctx; private String base;
    public SmbRemote(Models.Account a){ this.a=a; }
    public void connect() throws Exception {
        Properties p=new Properties();
        p.setProperty("jcifs.smb.client.minVersion","SMB202");
        p.setProperty("jcifs.smb.client.maxVersion","SMB311");
        p.setProperty("jcifs.smb.client.responseTimeout","60000");
        ctx=new BaseContext(new PropertyConfiguration(p))
            .withCredentials(new NtlmPasswordAuthenticator(
                a.domain.isEmpty()?null:a.domain,a.username,a.password));
        String s=a.server.trim().replaceFirst("(?i)^smb://","");
        while(s.endsWith("/")) s=s.substring(0,s.length()-1);
        base="smb://"+s;
        // verify reachability (share listing may be restricted; folder check is enough)
        try{ new SmbFile(base+"/",ctx).exists(); }catch(Exception e){
            throw new Exception("SMB connect failed: "+e.getMessage());
        }
    }
    private SmbFile file(String path) throws Exception {
        String root=a.path==null||a.path.isEmpty()?"/":Remote.norm(a.path);
        String full=Remote.join(root,Remote.norm(path).substring(1));
        return new SmbFile(base+Http.encPath(full).replace("%20"," "),ctx);
    }
    public List<Entry> list(String folder) throws Exception {
        List<Entry> out=new ArrayList<>();
        SmbFile f=file(folder);
        if(!f.exists()||!f.isDirectory()) return out;
        SmbFile[] kids=f.listFiles();
        if(kids==null) return out;
        for(SmbFile k:kids){
            String n=k.getName().replaceAll("/$","");
            out.add(new Entry(Remote.join(folder,n),k.isDirectory(),k.length(),k.lastModified()));
        }
        return out;
    }
    public List<Entry> listRecursive(String root) throws Exception {
        List<Entry> out=new ArrayList<>(), q=new ArrayList<>(list(root));
        while(!q.isEmpty()){ Entry e=q.remove(0); out.add(e); if(e.dir) q.addAll(list(e.path)); }
        return out;
    }
    public InputStream download(String path) throws Exception { return file(path).getInputStream(); }
    public boolean upload(String path,InputStream in,long size) throws Exception {
        mkdirs(Remote.parent(path));
        try(OutputStream o=file(path).getOutputStream()){ Http.copy(in,o); }
        return true;
    }
    public void mkdirs(String path) throws Exception {
        String cur="";
        for(String seg:Remote.norm(path).split("/")){
            if(seg.isEmpty()) continue; cur+="/"+seg;
            SmbFile f=file(cur); if(!f.exists()) f.mkdir();
        }
    }
    public void delete(String path,boolean dir) throws Exception {
        SmbFile f=file(path); if(f.exists()) f.delete();
    }
    public boolean supportsRange(){ return true; }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        jcifs.smb.SmbRandomAccessFile raf=new jcifs.smb.SmbRandomAccessFile(file(path),"r");
        raf.seek(offset);
        return new FilterInputStream(new java.io.InputStream(){
            public int read() throws IOException { return raf.read(); }
            public int read(byte[] b,int o,int l) throws IOException { return raf.read(b,o,l); }
            public void close() throws IOException { raf.close(); }
        }){ long left=length;
            public int read() throws IOException { if(length>=0&&left--<=0)return -1; return super.read(); }
            public int read(byte[] b,int o,int l) throws IOException {
                if(length>=0){ if(left<=0)return -1; l=(int)Math.min(l,left); }
                int n=super.read(b,o,l); if(n>0&&length>=0)left-=n; return n; } };
    }
    public void rename(String path,String newName) throws Exception {
        file(path).renameTo(file(Remote.join(Remote.parent(path),newName)));
    }
    public long[] quota(){
        try{ SmbFile f=file("/");
            long total=f.getDiskFreeSpace(); // jcifs reports free space of share
            return total>0?new long[]{-1,total}:null;
        }catch(Exception e){ return null; }
    }
    public String accountInfo(){ return a.username+" @ "+a.server; }
    public void close(){}
}
