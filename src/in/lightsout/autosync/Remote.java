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
