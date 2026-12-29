package in.lightsout.autosync;

import android.content.Context;
import java.io.InputStream;
import java.util.*;

/**
 * Remote side backed by an Android Storage Access Framework tree.
 * Used for Google Drive system-picker accounts: the user picks their
 * Google account / Drive folder in Android's own picker, no OAuth
 * client ID or tokens needed. Paths are relative to the picked root.
 */
public class SafRemote implements Remote {
    private final Models.Account account;
    private final LocalTree tree;
    private Map<String,LocalTree.Node> cache;

    public SafRemote(Context ctx,Models.Account a){
        account=a;
        tree=new LocalTree(ctx,a.treeUri);
    }
    public void connect() throws Exception {
        if(account.treeUri==null||account.treeUri.isEmpty())
            throw new Exception("No Drive folder selected. Edit the account and choose your Google Drive folder.");
        refresh();
    }
    private Map<String,LocalTree.Node> refresh() throws Exception {
        cache=tree.scan(true);
        return cache;
    }
    private Map<String,LocalTree.Node> nodes() throws Exception {
        return cache!=null?cache:refresh();
    }
    public List<Entry> listRecursive(String root) throws Exception {
        root=Remote.norm(root);
        List<Entry> out=new ArrayList<>();
        for(LocalTree.Node n:refresh().values()){
            if(n.rel.equals(root)) continue;
            if(root.equals("/")||n.rel.startsWith(root+"/"))
                out.add(new Entry(n.rel,n.dir,n.size,n.mtime));
        }
        return out;
    }
    public List<Entry> list(String folder) throws Exception {
        folder=Remote.norm(folder);
        List<Entry> out=new ArrayList<>();
        for(LocalTree.Node n:refresh().values()){
            if(n.rel.equals(folder)) continue;
            if(Remote.parent(n.rel).equals(folder))
                out.add(new Entry(n.rel,n.dir,n.size,n.mtime));
        }
        return out;
    }
    public InputStream download(String path) throws Exception {
        LocalTree.Node n=nodes().get(Remote.norm(path));
        if(n==null||n.dir) throw new Exception("Not found in Drive: "+path);
        return tree.open(n);
    }
    public boolean upload(String path,InputStream in,long size) throws Exception {
        nodes(); // populate cache so existing files are overwritten, not duplicated
        tree.write(Remote.norm(path),in);
        return true;
    }
    public void mkdirs(String path) throws Exception {
        nodes();
        tree.ensureDir(Remote.norm(path));
    }
    public void delete(String path,boolean dir) throws Exception {
        path=Remote.norm(path);
        List<LocalTree.Node> targets=new ArrayList<>();
        for(LocalTree.Node n:refresh().values())
            if(n.rel.equals(path)||n.rel.startsWith(path+"/")) targets.add(n);
        targets.sort((x,y)->y.rel.length()-x.rel.length());
        for(LocalTree.Node n:targets) tree.delete(n);
    }
    public boolean supportsRange(){ return true; }
    public InputStream downloadRange(String path,long offset,long length) throws Exception {
        LocalTree.Node n=nodes().get(Remote.norm(path));
        if(n==null||n.dir) throw new Exception("Not found: "+path);
        InputStream in=tree.openRange(n,offset);
        if(length<0) return in;
        return new java.io.FilterInputStream(in){ long left=length;
            public int read() throws java.io.IOException { if(left--<=0)return -1; return super.read(); }
            public int read(byte[] b,int o,int l) throws java.io.IOException {
                if(left<=0)return -1; int n2=super.read(b,o,(int)Math.min(l,left));
                if(n2>0)left-=n2; return n2; } };
    }
    public void rename(String path,String newName) throws Exception {
        LocalTree.Node n=nodes().get(Remote.norm(path));
        if(n==null) throw new Exception("Not found: "+path);
        tree.rename(n,newName);
    }
    public long[] quota(){ return null; } // system picker does not report Drive quota
    public String accountInfo(){
        return "Google Drive"+(account.name.isEmpty()?"":" — "+account.name)+" (system picker)";
    }
    public void close(){}
}
