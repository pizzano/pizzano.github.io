package no.kolgrill.browsermini;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.view.View;
import android.webkit.*;
import android.widget.*;

public final class MainActivity extends Activity {
    private static final String HOME="https://chatgpt.com/";
    private WebView web;
    private TextView address,status;
    private Button mic;
    private boolean micEnabled=false;
    private PermissionRequest pending;
    private boolean trusted(Uri u){
        return u!=null && "https".equals(u.getScheme()) &&
            "chatgpt.com".equals(u.getHost()) && (u.getPort()==-1 || u.getPort()==443);
    }
    private Uri current(){return Uri.parse(web.getUrl()==null?"":web.getUrl());}
    private boolean granted(){return checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;}
    private void show(String s){status.setText(s);}
    private Button button(String label,Runnable action){
        Button b=new Button(this);b.setText(label);b.setTextSize(12);b.setAllCaps(false);
        b.setOnClickListener(v->action.run());return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(8,45,37));
        if(android.os.Build.VERSION.SDK_INT>=35){
            root.setOnApplyWindowInsetsListener((v,insets)->{
                android.graphics.Insets b=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.ime());
                v.setPadding(b.left,b.top,b.right,b.bottom);return insets;
            });
        }
        address=new TextView(this);address.setTextColor(Color.WHITE);address.setPadding(12,8,12,4);address.setText("KØL Browser Mini | chatgpt.com");
        root.addView(address);
        LinearLayout bar=new LinearLayout(this);
        bar.addView(button("Ana sayfa",()->web.loadUrl(HOME)),new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(button("Yenile",()->web.reload()),new LinearLayout.LayoutParams(0,-2,1));
        mic=button("Mikrofonu aç",()->{
            if(!trusted(current())){show("Önce chatgpt.com sayfasını açın.");return;}
            if(granted()){micEnabled=true;show("Mikrofon izni hazır. ChatGPT Voice'u başlatın.");mic.setText("Mikrofon açık");}
            else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},41);
        });
        bar.addView(mic,new LinearLayout.LayoutParams(0,-2,1.3f));root.addView(bar);
        status=new TextView(this);status.setPadding(12,4,12,8);status.setTextColor(Color.WHITE);
        root.addView(status);show("Mikrofon: kapalı");
        root.addView(button("Mikrofon testi (yerel)",()->testMic()));
        web=new WebView(this);root.addView(web,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,true);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){
                if(!req.isForMainFrame())return false;
                Uri u=req.getUrl();
                if(!"https".equals(u.getScheme()))return true;
                String h=u.getHost();
                if(h==null || (u.getPort()!=-1 && u.getPort()!=443))return true;
                if(h.equals("chatgpt.com")||h.equals("www.chatgpt.com")||h.equals("auth.openai.com")||h.equals("auth0.openai.com")||h.equals("login.openai.com")||h.equals("openai.com"))return false;
                if(req.hasGesture()){
                    new AlertDialog.Builder(MainActivity.this).setMessage("Harici tarayıcıda aç: "+h)
                    .setNegativeButton("İptal",null).setPositiveButton("Aç",(d,w)->{
                        try{startActivity(new Intent(Intent.ACTION_VIEW,u));}catch(Exception e){show("Harici tarayıcı açılamadı.");}
                    }).show();
                }else show("Giriş yönlendirmesi: "+h+" — bu giriş yöntemi WebView'da desteklenmeyebilir.");
                return true;
            }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap icon){
                Uri u=Uri.parse(url);address.setText("KØL Browser Mini | "+u.getScheme()+"://"+u.getHost());
                if(!trusted(u)){micEnabled=false;mic.setText("Mikrofonu aç");show("Mikrofon: kapalı");}
            }
            @Override public void onReceivedSslError(WebView v,SslErrorHandler h,SslError e){h.cancel();show("HTTPS sertifika hatası; bağlantı durduruldu.");}
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())show("Sayfa hatası: "+e.getErrorCode());
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onPermissionRequest(PermissionRequest req){
                boolean onlyAudio=req.getResources().length==1&&PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(req.getResources()[0]);
                if(trusted(req.getOrigin())&&trusted(current())&&onlyAudio&&micEnabled&&granted()){
                    req.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});show("WebView: mikrofon erişimi verildi.");
                }else{
                    req.deny();show("Mikrofon isteği reddedildi. Önce Mikrofonu aç düğmesine basın. Kaynak: "+req.getOrigin().getHost());
                }
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest req){show("WebView: mikrofon isteği iptal edildi.");}
        });
        web.loadUrl(HOME);
    }
    private void testMic(){
        if(!trusted(current())||!micEnabled||!granted()){show("Önce chatgpt.com üzerinde Mikrofonu aç düğmesine basın.");return;}
        show("Yerel mikrofon testi çalışıyor...");
        web.evaluateJavascript("(async()=>{try{const s=await navigator.mediaDevices.getUserMedia({audio:true});const t=s.getAudioTracks()[0];const result=t&&t.readyState===\'live\'?\'OK: ses akışı açıldı\':\'HATA: ses akışı yok\';s.getTracks().forEach(t=>t.stop());document.documentElement.dataset.kolMicTest=result;}catch(e){document.documentElement.dataset.kolMicTest=e.name+\': \'+e.message;}})();",null);
        web.postDelayed(()->{if(!trusted(current()))return;web.evaluateJavascript("document.documentElement.dataset.kolMicTest||\'Yanıt yok; yeniden deneyin\'",value->show("Test: "+value));},2000);
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results){
        super.onRequestPermissionsResult(code,names,results);
        if(code==41){
            micEnabled=granted()&&trusted(current());
            mic.setText(micEnabled?"Mikrofon açık":"Mikrofonu aç");
            show(micEnabled?"Mikrofon izni hazır. Voice'u başlatın.":"Android mikrofon izni verilmedi.");
        }
    }
    @Override public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else super.onBackPressed();}
    @Override protected void onDestroy(){micEnabled=false;if(web!=null){web.stopLoading();web.destroy();}super.onDestroy();}
}
