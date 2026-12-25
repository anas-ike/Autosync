package in.lightsout.autosync;

import android.accounts.*;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * Direct Google Drive sign-in through Android's account system.
 * The app is registered as an Android OAuth client (package + signing
 * certificate) in the user's Firebase/Google Cloud project, so choosing
 * the Google account on the device is enough — no Client ID to paste,
 * no Play Services / Firebase SDK needed.
 */
public class GoogleAuth {
    public static final String ACCOUNT_TYPE="com.google";
    public static final String TOKEN_TYPE="oauth2:https://www.googleapis.com/auth/drive";

    public interface Callback { void onResult(String email,String token,String error); }

    /** Shows the system account chooser (and consent if needed). */
    public static void chooseAndConnect(Activity activity,Callback cb){
        AccountManager am=AccountManager.get(activity);
        am.getAuthTokenByFeatures(ACCOUNT_TYPE,TOKEN_TYPE,null,activity,null,null,
            future->{
                try{
                    Bundle b=future.getResult();
                    Intent intent=b.getParcelable(AccountManager.KEY_INTENT);
                    if(intent!=null){ activity.startActivityForResult(intent,MainActivity.REQ_GOOGLE_CONSENT); return; }
                    String email=b.getString(AccountManager.KEY_ACCOUNT_NAME);
                    String token=b.getString(AccountManager.KEY_AUTHTOKEN);
                    if(email==null||token==null) cb.onResult(null,null,
                        "No Google account was selected. Add a Google account in Android Settings, then try again.");
                    else cb.onResult(email,token,null);
                }catch(OperationCanceledException e){
                    cb.onResult(null,null,"Google sign-in was cancelled.");
                }catch(Exception e){
                    cb.onResult(null,null,friendly(e));
                }
            },new Handler(Looper.getMainLooper()));
    }

    /** Blocking fresh-token fetch for sync (call off the UI thread). */
    public static String fetchToken(Context ctx,String email) throws Exception {
        AccountManager am=AccountManager.get(ctx);
        Account account=new Account(email,ACCOUNT_TYPE);
        try{
            Bundle b=am.getAuthToken(account,TOKEN_TYPE,null,false,null,null).getResult();
            Intent intent=b.getParcelable(AccountManager.KEY_INTENT);
            if(intent!=null) throw new Exception(
                "Google Drive permission is needed again — open More → the Drive account → Connect Google Drive account and allow access.");
            String token=b.getString(AccountManager.KEY_AUTHTOKEN);
            if(token==null) throw new Exception("Could not get a Google Drive token for "+email+". Reconnect the account.");
            return token;
        }catch(OperationCanceledException e){
            throw new Exception("Google sign-in was cancelled.");
        }catch(AuthenticatorException|java.io.IOException e){
            throw new Exception(friendly(e));
        }
    }

    public static void invalidate(Context ctx,String token){
        if(token==null||token.isEmpty()) return;
        try{ AccountManager.get(ctx).invalidateAuthToken(ACCOUNT_TYPE,token); }catch(Exception ignored){}
    }

    static String friendly(Exception e){
        String m=e.getMessage()==null?"":e.getMessage();
        if(m.contains("SERVICE_DISABLED")||m.contains("accessNotConfigured")
                ||m.contains("has not been used")||m.contains("is disabled"))
            return "Google Drive API is not enabled for this app yet. Enable \"Google Drive API\" "
                +"in Google Cloud Console (project lightsoutautosync), wait a minute, then reconnect.";
        if(m.contains("UNREGISTERED_ON_API_CONSOLE")||m.contains("invalid_client")
                ||m.contains("DEVELOPER_ERROR"))
            return "This app build is not registered for Google sign-in (package/certificate mismatch). "
                +"Check the SHA-1 fingerprint in Firebase project settings.";
        if(m.contains("NetworkError")||m.contains("network"))
            return "Network error while contacting Google. Check your connection and try again.";
        return "Google sign-in failed: "+(m.isEmpty()?e.getClass().getSimpleName():m);
    }
}
