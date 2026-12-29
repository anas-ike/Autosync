package in.lightsout.autosync;

import com.jcraft.jsch.*;
import java.io.*;
import java.util.*;

public class SftpRemote implements Remote {
    private final Models.Account a; private Session session; private ChannelSftp sftp;
    public SftpRemote(Models.Account a){ this.a=a; }
    public void connect() throws Exception {
        JSch jsch=new JSch();
        String host=a.server.trim().replaceFirst("(?i)^sftp://","");
        int slash=host.indexOf('/'); if(slash>0) host=host.substring(0,slash);
        int port=22; try{ if(!a.port.isEmpty()) port=Integer.parseInt(a.port); }catch(Exception ignored){}
        if(a.authMode.equals("Private key")&&!a.privateKey.isEmpty()){
            jsch.addIdentity("key",a.privateKey.getBytes("UTF-8"),null,
                a.password.isEmpty()?null:a.password.getBytes("UTF-8"));
        }
        session=jsch.getSession(a.username,host,port);
        if(!a.authMode.equals("Private key")) session.setPassword(a.password);
        Properties cfg=new Properties();
        cfg.put("StrictHostKeyChecking","no"); // first-connect trust; documented in README
        session.setConfig(cfg); session.setTimeout(30000); session.connect(30000);
        Channel ch=session.openChannel("sftp"); ch.connect(30000);
        sftp=(ChannelSftp)ch;
    }
    private String abs(String path){
        String root=a.path==null||a.path.isEmpty()?"/":Remote.norm(a.path);
        return Remote.join(root,Remote.norm(path).substring(1));
    }
    public List<Entry> list(String folder) throws Exception {
        List<Entry> out=new ArrayList<>();
        Vector<?> v;
        try{ v=sftp.ls(abs(folder)); }catch(SftpException e){ return out; }
        for(Object o:v){
            ChannelSftp.LsEntry e=(ChannelSftp.LsEntry)o;
            String n=e.getFilename(); if(n.equals(".")||n.equals("..")) continue;
            SftpATTRS at=e.getAttrs();
            out.add(new Entry(Remote.join(folder,n),at.isDir(),at.getSize(),at.getMTime()*1000L));
        }
        return out;
    }
    public List<Entry> listRecursive(String root) throws Exception {
        List<Entry> out=new ArrayList<>(), q=new ArrayList<>(list(root));
        while(!q.isEmpty()){ Entry e=q.remove(0); out.add(e); if(e.dir) q.addAll(list(e.path)); }
        return out;
    }
    public InputStream download(String path) throws Exception { return sftp.get(abs(path)); }
    public boolean upload(String path,InputStream in,long size) throws Exception {
        mkdirs(Remote.parent(path));
        sftp.put(in,abs(path),ChannelSftp.OVERWRITE);
        return true;
    }
    public void mkdirs(String path) throws Exception {
        String cur="";
        for(String seg:Remote.norm(path).split("/")){
            if(seg.isEmpty()) continue; cur+="/"+seg;
            try{ sftp.mkdir(abs(cur)); }catch(SftpException ignored){}
        }
    }
    public void delete(String path,boolean dir) throws Exception {
        if(dir){
            for(Entry e:list(path)) delete(e.path,e.dir);
            try{ sftp.rmdir(abs(path)); }catch(SftpException ignored){}
        } else sftp.rm(abs(path));
    }
    public boolean supportsRange(){ return true; }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        // JSch get with skip offset = true random access read
        InputStream in=sftp.get(abs(path),null,offset);
        if(length<0) return in;
        return new FilterInputStream(in){ long left=length;
            public int read() throws IOException { if(left--<=0)return -1; return super.read(); }
            public int read(byte[] b,int o,int l) throws IOException {
                if(left<=0)return -1; int n=super.read(b,o,(int)Math.min(l,left));
                if(n>0)left-=n; return n; } };
    }
    public void rename(String path,String newName) throws Exception {
        sftp.rename(abs(path),abs(Remote.join(Remote.parent(path),newName)));
    }
    public long[] quota(){
        try{
            SftpStatVFS v=sftp.statVFS(abs("/"));
            long total=v.getBlocks()*v.getBlockSize(), free=v.getAvailBlocks()*v.getBlockSize();
            return new long[]{total-free,total};
        }catch(Exception e){ return null; }
    }
    public String accountInfo(){ return a.username+" @ "+a.server; }
    public void close(){ try{ if(sftp!=null)sftp.exit(); if(session!=null)session.disconnect(); }catch(Exception ignored){} }
}
