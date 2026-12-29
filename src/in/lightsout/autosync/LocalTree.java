package in.lightsout.autosync;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.util.*;

/** Local folder via Storage Access Framework — no broad storage permission needed. */
public class LocalTree {
    public static class Node {
        public String rel, docId, name, mime; public boolean dir; public long size, mtime;
    }
    private final Context ctx; private final Uri treeUri; private final String rootId;
    private final Map<String,Node> byRel=new java.util.concurrent.ConcurrentHashMap<>();
    public LocalTree(Context ctx,String uri){
        this.ctx=ctx; treeUri=Uri.parse(uri);
        rootId=DocumentsContract.getTreeDocumentId(treeUri);
    }
    private Uri docUri(String docId){ return DocumentsContract.buildDocumentUriUsingTree(treeUri,docId); }
    public Map<String,Node> scan(boolean recursive) throws Exception {
        byRel.clear();
        Node root=new Node(); root.rel="/"; root.docId=rootId; root.dir=true; root.name="";
        byRel.put("/",root);
        scanInto(root,recursive);
        return byRel;
    }
    private void scanInto(Node parent,boolean recursive){
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(treeUri,parent.docId);
        String[] cols={DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        try(Cursor c=ctx.getContentResolver().query(children,cols,null,null,null)){
            if(c==null) return;
            while(c.moveToNext()){
                Node n=new Node();
                n.docId=c.getString(0); n.name=c.getString(1); n.mime=c.getString(2);
                n.dir=DocumentsContract.Document.MIME_TYPE_DIR.equals(n.mime);
                n.size=c.isNull(3)?0:c.getLong(3);
                n.mtime=c.isNull(4)?0:c.getLong(4);
                n.rel=Remote.join(parent.rel,n.name);
                byRel.put(n.rel,n);
                if(n.dir&&recursive) scanInto(n,true);
            }
        }catch(Exception ignored){}
    }
    public InputStream openRange(Node n,long offset) throws Exception {
        android.os.ParcelFileDescriptor pfd=ctx.getContentResolver()
            .openFileDescriptor(docUri(n.docId),"r");
        if(pfd==null) throw new Exception("Cannot open "+n.rel);
        java.io.FileInputStream in=new java.io.FileInputStream(pfd.getFileDescriptor());
        if(offset>0) in.getChannel().position(offset);
        return in;
    }
    public void rename(Node n,String newName) throws Exception {
        Uri out=DocumentsContract.renameDocument(ctx.getContentResolver(),docUri(n.docId),newName);
        if(out==null) throw new Exception("Rename failed");
        byRel.remove(n.rel); n.name=newName;
        n.rel=Remote.join(Remote.parent(n.rel),newName);
        n.docId=DocumentsContract.getDocumentId(out); byRel.put(n.rel,n);
    }
    public InputStream open(Node n) throws Exception {
        InputStream in=ctx.getContentResolver().openInputStream(docUri(n.docId));
        if(in==null) throw new Exception("Cannot open "+n.rel);
        return in;
    }
    public synchronized Node ensureDir(String rel) throws Exception {
        rel=Remote.norm(rel);
        if(byRel.containsKey(rel)&&byRel.get(rel).dir) return byRel.get(rel);
        Node parent=ensureDir(Remote.parent(rel));
        Uri created=DocumentsContract.createDocument(ctx.getContentResolver(),docUri(parent.docId),
            DocumentsContract.Document.MIME_TYPE_DIR,Remote.name(rel));
        if(created==null) throw new Exception("Cannot create folder "+rel);
        Node n=new Node(); n.rel=rel; n.dir=true; n.name=Remote.name(rel);
        n.docId=DocumentsContract.getDocumentId(created);
        byRel.put(rel,n); return n;
    }
    public void write(String rel,InputStream in) throws Exception {
        // ensureDir/create are synchronized; the byte copy itself runs parallel
        Node parent=ensureDir(Remote.parent(rel));
        Node existing=byRel.get(rel);
        Uri target;
        if(existing!=null&&!existing.dir){
            target=docUri(existing.docId);
        } else {
            String mime=mimeFor(rel);
            target=DocumentsContract.createDocument(ctx.getContentResolver(),docUri(parent.docId),
                mime,Remote.name(rel));
            if(target==null) throw new Exception("Cannot create file "+rel);
            Node n=new Node(); n.rel=rel; n.name=Remote.name(rel); n.mime=mime;
            n.docId=DocumentsContract.getDocumentId(target); byRel.put(rel,n);
        }
        // "wt" truncates before writing
        try(OutputStream o=ctx.getContentResolver().openOutputStream(target,"wt")){
            if(o==null) throw new Exception("Cannot write "+rel);
            Http.copy(in,o);
        }
    }
    public synchronized void delete(Node n){
        try{ DocumentsContract.deleteDocument(ctx.getContentResolver(),docUri(n.docId)); }
        catch(Exception ignored){}
        byRel.remove(n.rel);
    }
    public synchronized void deleteEmptyDirs(){
        List<Node> dirs=new ArrayList<>();
        for(Node n:byRel.values()) if(n.dir&&!n.rel.equals("/")) dirs.add(n);
        dirs.sort((x,y)->y.rel.length()-x.rel.length());
        for(Node d:dirs){
            boolean hasChild=false;
            for(String rel:byRel.keySet())
                if(!rel.equals(d.rel)&&Remote.parent(rel).equals(d.rel)){ hasChild=true; break; }
            if(!hasChild) delete(d);
        }
    }
    private static String mimeFor(String name){
        String ext=name.contains(".")?name.substring(name.lastIndexOf('.')+1).toLowerCase():"";
        String m=android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m==null?"application/octet-stream":m;
    }
}
