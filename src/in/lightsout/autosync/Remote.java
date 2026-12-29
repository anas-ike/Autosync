package in.lightsout.autosync;

import java.io.InputStream;
import java.util.List;

public interface Remote {
    class Entry {
        public String path; public boolean dir; public long size; public long mtime;
        /** Items inside a folder, -1 when the provider does not report it.
            Never guessed: only set from a real API field or count query. */
        public int childCount=-1; public boolean childCountCapped=false;
        /** Selector: item count still loading (skeleton meta shown). */
        public boolean metaPending=false;
        // Gallery metadata (real provider fields only, never invented)
        public String id="", mime="", thumbUrl="", downloadUrl="", owner="", hash="";
        public long created=0; public boolean starred=false, shared=false;
        public int width=0, height=0; public long durationMs=0;
        public String name(){ return Remote.name(path); }
        public Entry(String p,boolean d,long s,long m){ path=norm(p); dir=d; size=s; mtime=m; }
    }
    static String norm(String p){
        if(p==null||p.isEmpty()) return "/";
        p=p.replace('\\','/');
        if(!p.startsWith("/")) p="/"+p;
        while(p.length()>1&&p.endsWith("/")) p=p.substring(0,p.length()-1);
        return p;
    }
    static String join(String a,String b){
        a=norm(a); if(b==null||b.isEmpty()) return a;
        if(b.startsWith("/")) b=b.substring(1);
        return norm((a.equals("/")?"":a)+"/"+b);
    }
    static String parent(String p){
        p=norm(p); int i=p.lastIndexOf('/'); return i<=0?"/":p.substring(0,i);
    }
    static String name(String p){ p=norm(p); return p.substring(p.lastIndexOf('/')+1); }

    /** Byte-level progress during transfers; return false to abort (pair turned OFF). */
    interface ByteProgress { boolean onBytes(long delta); }
    default void setByteProgress(ByteProgress bp){}
    void connect() throws Exception;
    /** Recursive listing under root (root itself excluded). */
    List<Entry> listRecursive(String root) throws Exception;
    /** Immediate children of a folder, for the remote folder browser. */
    List<Entry> list(String folder) throws Exception;
    /** Selector-only: fill Entry.childCount where the provider can report
        it cheaply (extra count queries). Best effort — failures leave -1. */
    default void fillChildCounts(List<Entry> folders) throws Exception {}
    InputStream download(String path) throws Exception;
    /** Range read for streaming/preview. Default: download + skip (slow
        fallback); HTTP/SFTP/SMB/SAF override with true random access. */
    default InputStream downloadRange(String path,long offset,long length) throws Exception {
        InputStream in=download(path); long skipped=0;
        while(skipped<offset){ long n=in.skip(offset-skipped); if(n<=0){ if(in.read()<0) break; n=1; } skipped+=n; }
        if(length<0) return in;
        return new java.io.FilterInputStream(in){ long left=length;
            public int read() throws java.io.IOException { if(left--<=0) return -1; return super.read(); }
            public int read(byte[] b,int o,int l) throws java.io.IOException {
                if(left<=0) return -1; int n=super.read(b,o,(int)Math.min(l,left));
                if(n>0) left-=n; return n; } };
    }
    default boolean supportsRange(){ return false; }
    /** Rename in place (same folder). */
    default void rename(String path,String newName) throws Exception {
        throw new Exception("Rename is not supported for this provider yet");
    }
    /** Thumbnail bytes or null (caller shows type icon / skeleton). */
    default byte[] thumbnail(Entry e,int px) throws Exception { return null; }
    /** Extra details lines for Details sheet. */
    default java.util.Map<String,String> details(Entry e) throws Exception {
        java.util.LinkedHashMap<String,String> m=new java.util.LinkedHashMap<>();
        if(!e.id.isEmpty()) m.put("File ID",e.id);
        if(!e.mime.isEmpty()) m.put("Type",e.mime);
        if(!e.owner.isEmpty()) m.put("Owner",e.owner);
        if(!e.hash.isEmpty()) m.put("Hash",e.hash);
        if(e.created>0) m.put("Created",new java.util.Date(e.created).toString());
        if(e.starred) m.put("Starred","Yes");
        if(e.shared) m.put("Shared","Yes");
        return m;
    }
    /** @return true if uploaded, false if identical file already there (skipped). */
    boolean upload(String path, InputStream in, long size) throws Exception;
    /** Force upload even if identical file exists (updates existing file, no duplicate). */
    default boolean uploadForce(String path, InputStream in, long size) throws Exception {
        return upload(path,in,size);
    }
    void mkdirs(String path) throws Exception;
    void delete(String path, boolean dir) throws Exception;
    /** @return {usedBytes,totalBytes} or null if provider does not report it. */
    long[] quota() throws Exception;
    String accountInfo() throws Exception;
    void close();
}
