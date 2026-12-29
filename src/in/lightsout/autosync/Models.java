package in.lightsout.autosync;

import org.json.JSONObject;
import java.util.*;

public class Models {
    public static final String[] PROVIDERS = {
        "Google Drive","OneDrive","Dropbox","Box","MEGA","pCloud","Yandex.Disk",
        "Nextcloud","ownCloud","WebDAV","LAN/SMB","SFTP (ssh/scp)","FTP"
    };
    public static final String[] METHODS = {
        "Two-way","Upload only","Upload then delete","Upload mirror",
        "Download only","Download then delete","Download mirror"
    };
    public static boolean isOAuth(String p){
        return p.equals("Google Drive")||p.equals("OneDrive")||p.equals("Dropbox")
            ||p.equals("Box")||p.equals("pCloud")||p.equals("Yandex.Disk");
    }

    public static class Account {
        public String id=UUID.randomUUID().toString(), provider="", name="";
        public String server="", port="", path="/", domain="", username="";
        public String password="", privateKey="", authMode="Password"; // Password|Private key ; FTP encryption in authMode
        public String clientId="", clientSecret="", accessToken="", refreshToken="";
        public String treeUri=""; // SAF tree (Google Drive system picker)
        public String googleAccount=""; // direct Drive sign-in (device Google account email)
        public long tokenExpiry=0;
        public JSONObject toJson() throws Exception {
            JSONObject o=new JSONObject();
            o.put("id",id);o.put("provider",provider);o.put("name",name);o.put("server",server);
            o.put("port",port);o.put("path",path);o.put("domain",domain);o.put("username",username);
            o.put("password",Crypto.enc(password));o.put("privateKey",Crypto.enc(privateKey));
            o.put("authMode",authMode);o.put("clientId",clientId);
            o.put("clientSecret",Crypto.enc(clientSecret));
            o.put("accessToken",Crypto.enc(accessToken));o.put("refreshToken",Crypto.enc(refreshToken));
            o.put("tokenExpiry",tokenExpiry);o.put("treeUri",treeUri);o.put("googleAccount",googleAccount); return o;
        }
        public static Account fromJson(JSONObject o){
            Account a=new Account();
            a.id=o.optString("id",a.id);a.provider=o.optString("provider");a.name=o.optString("name");
            a.server=o.optString("server");a.port=o.optString("port");a.path=o.optString("path","/");
            a.domain=o.optString("domain");a.username=o.optString("username");
            a.password=Crypto.dec(o.optString("password"));a.privateKey=Crypto.dec(o.optString("privateKey"));
            a.authMode=o.optString("authMode","Password");a.clientId=o.optString("clientId");
            a.clientSecret=Crypto.dec(o.optString("clientSecret"));
            a.accessToken=Crypto.dec(o.optString("accessToken"));a.refreshToken=Crypto.dec(o.optString("refreshToken"));
            a.tokenExpiry=o.optLong("tokenExpiry");a.treeUri=o.optString("treeUri");
            a.googleAccount=o.optString("googleAccount"); return a;
        }
        public String label(){ return name.isEmpty()?provider+" "+username:name; }
    }

    public static class Pair {
        public String id=UUID.randomUUID().toString(), name="", accountId="";
        public String localUri="", localName="", remotePath="/";
        public String method="Two-way";
        public boolean excludeHidden=true, excludeSubfolders=false, deleteEmpty=false;
        public boolean instantUpload=false, selectByName=false, useDefaults=true, enabled=true;
        public String includePatterns="", excludePatterns="";
        public JSONObject toJson() throws Exception {
            JSONObject o=new JSONObject();
            o.put("id",id);o.put("name",name);o.put("accountId",accountId);o.put("localUri",localUri);
            o.put("localName",localName);o.put("remotePath",remotePath);o.put("method",method);
            o.put("excludeHidden",excludeHidden);o.put("excludeSubfolders",excludeSubfolders);
            o.put("deleteEmpty",deleteEmpty);o.put("instantUpload",instantUpload);
            o.put("selectByName",selectByName);o.put("useDefaults",useDefaults);o.put("enabled",enabled);
            o.put("includePatterns",includePatterns);o.put("excludePatterns",excludePatterns);
            return o;
        }
        public static Pair fromJson(JSONObject o){
            Pair p=new Pair();
            p.id=o.optString("id",p.id);p.name=o.optString("name");p.accountId=o.optString("accountId");
            p.localUri=o.optString("localUri");p.localName=o.optString("localName");
            p.remotePath=o.optString("remotePath","/");p.method=o.optString("method","Two-way");
            p.excludeHidden=o.optBoolean("excludeHidden",true);
            p.excludeSubfolders=o.optBoolean("excludeSubfolders");
            p.deleteEmpty=o.optBoolean("deleteEmpty");p.instantUpload=o.optBoolean("instantUpload");
            p.selectByName=o.optBoolean("selectByName");p.useDefaults=o.optBoolean("useDefaults",true);
            p.enabled=o.optBoolean("enabled",true);
            p.includePatterns=o.optString("includePatterns");p.excludePatterns=o.optString("excludePatterns");
            return p;
        }
    }

    /** Backup pool: one device folder -> ordered same-provider accounts.
        Whole files fill account 1, overflow to next. Manifest replicated
        to every pool account so preview survives local set deletion. */
    public static class Pool {
        public String id=UUID.randomUUID().toString(), name="", provider="";
        public String localUri="", localName="";
        public List<String> accountIds=new ArrayList<>();
        public boolean enabled=true; public long lastBackup=0;
        public JSONObject toJson() throws Exception {
            JSONObject o=new JSONObject();
            o.put("id",id);o.put("name",name);o.put("provider",provider);
            o.put("localUri",localUri);o.put("localName",localName);
            o.put("accountIds",new org.json.JSONArray(accountIds));
            o.put("enabled",enabled);o.put("lastBackup",lastBackup); return o;
        }
        public static Pool fromJson(JSONObject o){
            Pool p=new Pool(); p.id=o.optString("id",p.id);p.name=o.optString("name");
            p.provider=o.optString("provider");p.localUri=o.optString("localUri");
            p.localName=o.optString("localName");p.enabled=o.optBoolean("enabled",true);
            p.lastBackup=o.optLong("lastBackup");
            org.json.JSONArray a=o.optJSONArray("accountIds");
            if(a!=null) for(int i=0;i<a.length();i++) p.accountIds.add(a.optString(i));
            return p;
        }
    }

    public static class Settings {
        public boolean autosync=false, wifiOnly=false, chargingOnly=false, notify=true, hideExclusions=false;
        public int intervalMinutes=60, minBattery=15;
        public int parallelTransfers=4; // concurrent cloud transfers: 1/2/4/6/8
        public long maxFileMB=0; // 0 = unlimited
        public JSONObject toJson() throws Exception {
            JSONObject o=new JSONObject();
            o.put("autosync",autosync);o.put("wifiOnly",wifiOnly);o.put("chargingOnly",chargingOnly);
            o.put("notify",notify);o.put("hideExclusions",hideExclusions);
            o.put("intervalMinutes",intervalMinutes);o.put("minBattery",minBattery);o.put("maxFileMB",maxFileMB);
            o.put("parallelTransfers",parallelTransfers);
            return o;
        }
        public static Settings fromJson(JSONObject o){
            Settings s=new Settings(); if(o==null) return s;
            s.autosync=o.optBoolean("autosync");s.wifiOnly=o.optBoolean("wifiOnly");
            s.chargingOnly=o.optBoolean("chargingOnly");s.notify=o.optBoolean("notify",true);
            s.hideExclusions=o.optBoolean("hideExclusions");
            s.intervalMinutes=Math.max(15,o.optInt("intervalMinutes",60));
            s.minBattery=o.optInt("minBattery",15);s.maxFileMB=o.optLong("maxFileMB");
            int pt=o.optInt("parallelTransfers",4);
            s.parallelTransfers=(pt==1||pt==2||pt==4||pt==6||pt==8)?pt:4;
            return s;
        }
    }
}
