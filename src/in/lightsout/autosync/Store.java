package in.lightsout.autosync;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class Store {
    private static final Object LOG_LOCK=new Object();
    private final SharedPreferences sp;
    public final Context ctx;
    public Store(Context c){ ctx=c.getApplicationContext(); sp=c.getSharedPreferences("autosync",Context.MODE_PRIVATE); }

    public List<Models.Account> accounts(){
        List<Models.Account> out=new ArrayList<>();
        try{ JSONArray a=new JSONArray(sp.getString("accounts","[]"));
            for(int i=0;i<a.length();i++) out.add(Models.Account.fromJson(a.getJSONObject(i)));
        }catch(Exception ignored){}
        return out;
    }
    public void saveAccounts(List<Models.Account> list){
        try{ JSONArray a=new JSONArray(); for(Models.Account x:list) a.put(x.toJson());
            sp.edit().putString("accounts",a.toString()).apply();
        }catch(Exception ignored){}
    }
    public Models.Account account(String id){
        for(Models.Account a:accounts()) if(a.id.equals(id)) return a; return null;
    }
    public void upsertAccount(Models.Account acc){
        List<Models.Account> l=accounts(); boolean found=false;
        for(int i=0;i<l.size();i++) if(l.get(i).id.equals(acc.id)){ l.set(i,acc); found=true; }
        if(!found) l.add(acc); saveAccounts(l);
    }
    public List<Models.Pair> pairs(){
        List<Models.Pair> out=new ArrayList<>();
        try{ JSONArray a=new JSONArray(sp.getString("pairs","[]"));
            for(int i=0;i<a.length();i++) out.add(Models.Pair.fromJson(a.getJSONObject(i)));
        }catch(Exception ignored){}
        return out;
    }
    public void savePairs(List<Models.Pair> list){
        try{ JSONArray a=new JSONArray(); for(Models.Pair x:list) a.put(x.toJson());
            sp.edit().putString("pairs",a.toString()).apply();
        }catch(Exception ignored){}
    }
    public void upsertPair(Models.Pair p){
        List<Models.Pair> l=pairs(); boolean found=false;
        for(int i=0;i<l.size();i++) if(l.get(i).id.equals(p.id)){ l.set(i,p); found=true; }
        if(!found) l.add(p); savePairs(l);
    }
    public List<Models.Pool> pools(){
        List<Models.Pool> out=new ArrayList<>();
        try{ JSONArray a=new JSONArray(sp.getString("pools","[]"));
            for(int i=0;i<a.length();i++) out.add(Models.Pool.fromJson(a.getJSONObject(i)));
        }catch(Exception ignored){}
        return out;
    }
    public void savePools(List<Models.Pool> list){
        try{ JSONArray a=new JSONArray(); for(Models.Pool x:list) a.put(x.toJson());
            sp.edit().putString("pools",a.toString()).apply();
        }catch(Exception ignored){}
    }
    public void upsertPool(Models.Pool p){
        List<Models.Pool> l=pools(); boolean f=false;
        for(int i=0;i<l.size();i++) if(l.get(i).id.equals(p.id)){l.set(i,p);f=true;}
        if(!f)l.add(p); savePools(l);
    }
    public Models.Settings settings(){
        try{ return Models.Settings.fromJson(new JSONObject(sp.getString("settings","{}"))); }
        catch(Exception e){ return new Models.Settings(); }
    }
    public void saveSettings(Models.Settings s){
        try{ sp.edit().putString("settings",s.toJson().toString()).apply(); }catch(Exception ignored){}
    }
    // sync status / history / snapshots
    public JSONObject status(){
        try{ return new JSONObject(sp.getString("status","{}")); }catch(Exception e){ return new JSONObject(); }
    }
    public void saveStatus(JSONObject o){ sp.edit().putString("status",o.toString()).apply(); }
    public void log(String line){
        synchronized(LOG_LOCK){
            String h=line+"\n"+sp.getString("history","");
            if(h.length()>60000) h=h.substring(0,60000);
            sp.edit().putString("history",h).apply();
        }
    }
    public String history(){ return sp.getString("history",""); }
    public void clearHistory(){ sp.edit().remove("history").apply(); }
    public JSONObject snapshot(String pairId){
        try{ return new JSONObject(sp.getString("snap_"+pairId,"{}")); }catch(Exception e){ return new JSONObject(); }
    }
    public void saveSnapshot(String pairId,JSONObject o){ sp.edit().putString("snap_"+pairId,o.toString()).apply(); }
    public void put(String k,String v){ sp.edit().putString(k,v).apply(); }
    public String get(String k){ return sp.getString(k,""); }
}
