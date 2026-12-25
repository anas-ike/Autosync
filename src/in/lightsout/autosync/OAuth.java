package in.lightsout.autosync;

import android.util.Base64;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

/**
 * OAuth2 (authorization code + PKCE where supported) with the user's own
 * client ID. No third-party credentials are embedded in this app.
 * Redirect URI to register with the provider: lightsautosync://oauth
 */
public class OAuth {
    public static final String REDIRECT="lightsautosync://oauth";
    public static String[] endpoints(String provider){
        switch(provider){
            case "Google Drive": return new String[]{
                "https://accounts.google.com/o/oauth2/v2/auth","https://oauth2.googleapis.com/token",
                "https://www.googleapis.com/auth/drive"};
            case "OneDrive": return new String[]{
                "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
                "https://login.microsoftonline.com/common/oauth2/v2.0/token",
                "Files.ReadWrite.All offline_access User.Read"};
            case "Dropbox": return new String[]{
                "https://www.dropbox.com/oauth2/authorize","https://api.dropboxapi.com/oauth2/token",
                "files.content.write files.content.read files.metadata.read account_info.read"};
            case "Box": return new String[]{
                "https://account.box.com/api/oauth2/authorize","https://api.box.com/oauth2/token","root_readwrite"};
            case "pCloud": return new String[]{
                "https://my.pcloud.com/oauth2/authorize","https://api.pcloud.com/oauth2_token",""};
            case "Yandex.Disk": return new String[]{
                "https://oauth.yandex.com/authorize","https://oauth.yandex.com/token",
                "cloud_api:disk.read cloud_api:disk.write cloud_api:disk.info"};
            default: return null;
        }
    }
    public static String verifier(){
        byte[] b=new byte[32]; new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);
    }
    public static String challenge(String v) throws Exception {
        byte[] d=MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.US_ASCII));
        return Base64.encodeToString(d,Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING);
    }
    public static String authUrl(Models.Account a,String verifier) throws Exception {
        String[] e=endpoints(a.provider);
        StringBuilder u=new StringBuilder(e[0]);
        u.append("?response_type=code&client_id=").append(Http.enc(a.clientId));
        u.append("&redirect_uri=").append(Http.enc(REDIRECT));
        if(!e[2].isEmpty()) u.append("&scope=").append(Http.enc(e[2]));
        u.append("&code_challenge=").append(challenge(verifier)).append("&code_challenge_method=S256");
        if(a.provider.equals("Google Drive")) u.append("&access_type=offline&prompt=consent");
        if(a.provider.equals("Dropbox")) u.append("&token_access_type=offline");
        return u.toString();
    }
    public static void exchange(Models.Account a,String code,String verifier) throws Exception {
        String[] e=endpoints(a.provider);
        Map<String,String> f=new HashMap<>();
        f.put("grant_type","authorization_code"); f.put("code",code);
        f.put("client_id",a.clientId); f.put("redirect_uri",REDIRECT);
        f.put("code_verifier",verifier);
        if(!a.clientSecret.isEmpty()) f.put("client_secret",a.clientSecret);
        Http.Resp r=Http.req("POST",e[1],null,Http.form(f).getBytes(StandardCharsets.UTF_8),
            "application/x-www-form-urlencoded");
        apply(a,r);
    }
    public static void refresh(Models.Account a) throws Exception {
        if(a.refreshToken.isEmpty()) throw new Exception(a.provider+" session expired — reconnect the account.");
        String[] e=endpoints(a.provider);
        Map<String,String> f=new HashMap<>();
        f.put("grant_type","refresh_token"); f.put("refresh_token",a.refreshToken);
        f.put("client_id",a.clientId);
        if(!a.clientSecret.isEmpty()) f.put("client_secret",a.clientSecret);
        Http.Resp r=Http.req("POST",e[1],null,Http.form(f).getBytes(StandardCharsets.UTF_8),
            "application/x-www-form-urlencoded");
        apply(a,r);
    }
    private static void apply(Models.Account a,Http.Resp r) throws Exception {
        JSONObject o;
        try{ o=new JSONObject(r.body); }catch(Exception ex){ throw new Exception("OAuth failed ("+r.code+"): "+r.body); }
        if(r.code>=400||!o.has("access_token"))
            throw new Exception("OAuth failed ("+r.code+"): "+o.optString("error_description",o.optString("error",r.body)));
        a.accessToken=o.getString("access_token");
        if(o.has("refresh_token")) a.refreshToken=o.getString("refresh_token");
        a.tokenExpiry=System.currentTimeMillis()+o.optLong("expires_in",3600)*1000L;
    }
    public static void ensureFresh(Models.Account a,Store store) throws Exception {
        if(!a.googleAccount.isEmpty()) return; // direct Drive: token fetched fresh by CloudRemote
        if(a.accessToken.isEmpty()) throw new Exception(a.provider+" is not connected yet. Open More → Accounts and connect it.");
        if(a.tokenExpiry>0&&System.currentTimeMillis()>a.tokenExpiry-60000&&!a.refreshToken.isEmpty()){
            refresh(a); if(store!=null) store.upsertAccount(a);
        }
    }
}
