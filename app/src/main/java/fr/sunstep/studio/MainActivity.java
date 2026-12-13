package fr.sunstep.studio;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.DisplayCutout;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.webkit.WebViewAssetLoader;

import java.io.OutputStream;

/**
 * SunStair Studio installé.
 * La page du Studio est servie en https depuis l'appli
 * (https://appassets.androidplatform.net/assets/www/index.html) :
 * le coffre (crypto.subtle) et la grande base (IndexedDB) fonctionnent.
 * Rien n'est chargé depuis un autre site pour afficher le Studio.
 */
public class MainActivity extends ComponentActivity {

    private static final String HOTE = "appassets.androidplatform.net";
    private static final String ACCUEIL = "https://" + HOTE + "/assets/www/index.html";

    private WebView web;
    private WebViewAssetLoader chargeur;
    private ValueCallback<Uri[]> fichiersEnAttente;
    private ActivityResultLauncher<Intent> choixFichiers;
    /** Zones sûres (en px CSS) envoyées à la page : --sa-top, --sa-bottom, --sa-left, --sa-right. */
    private String zonesJs = null;
    /** Heure du dernier geste « retour » sans rien à fermer : un second geste dans les 2 s quitte. */
    private long dernierRetour = 0;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle etat) {
        super.onCreate(etat);

        choixFichiers = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), resultat -> {
                    if (fichiersEnAttente == null) return;
                    Uri[] choisis = WebChromeClient.FileChooserParams.parseResult(
                            resultat.getResultCode(), resultat.getData());
                    fichiersEnAttente.onReceiveValue(choisis);
                    fichiersEnAttente = null;
                });

        chargeur = new WebViewAssetLoader.Builder()
                .setDomain(HOTE)
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        FrameLayout racine = new FrameLayout(this);
        racine.setBackgroundColor(Color.parseColor("#0F1814"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0F1814"));
        racine.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(racine);

        // Plein écran immersif : barres système cachées (un glissement depuis le bord les montre
        // un instant). La page reçoit les zones sûres (encoche, barres) en variables CSS ;
        // seul le clavier réduit la vue.
        pleinEcran();
        racine.setOnApplyWindowInsetsListener((v, insets) -> {
            int haut, bas, gauche, droite, clavier = 0;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets b = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                clavier = insets.getInsets(WindowInsets.Type.ime()).bottom;
                haut = b.top; bas = b.bottom; gauche = b.left; droite = b.right;
            } else {
                haut = insets.getSystemWindowInsetTop(); bas = insets.getSystemWindowInsetBottom();
                gauche = insets.getSystemWindowInsetLeft(); droite = insets.getSystemWindowInsetRight();
                DisplayCutout c = insets.getDisplayCutout();
                if (c != null) {
                    haut = Math.max(haut, c.getSafeInsetTop()); bas = Math.max(bas, c.getSafeInsetBottom());
                    gauche = Math.max(gauche, c.getSafeInsetLeft()); droite = Math.max(droite, c.getSafeInsetRight());
                }
            }
            v.setPadding(0, 0, 0, clavier);
            if (clavier > 0) bas = 0;
            float d = getResources().getDisplayMetrics().density;
            zonesJs = "(function(){var s=document.documentElement.style;"
                    + "s.setProperty('--sa-top','" + Math.round(haut / d) + "px');"
                    + "s.setProperty('--sa-bottom','" + Math.round(bas / d) + "px');"
                    + "s.setProperty('--sa-left','" + Math.round(gauche / d) + "px');"
                    + "s.setProperty('--sa-right','" + Math.round(droite / d) + "px');})();";
            envoyerZones();
            return insets;
        });

        WebSettings r = web.getSettings();
        r.setJavaScriptEnabled(true);
        r.setDomStorageEnabled(true);
        r.setDatabaseEnabled(true);
        r.setAllowFileAccess(false);
        r.setAllowContentAccess(false);
        r.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        r.setSupportMultipleWindows(true);
        r.setJavaScriptCanOpenWindowsAutomatically(true);
        r.setMediaPlaybackRequiresUserGesture(true);
        r.setTextZoom(100);

        web.addJavascriptInterface(new Pont(), "AndroidBridge");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
                return chargeur.shouldInterceptRequest(req.getUrl());
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                envoyerZones();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOTE.equals(u.getHost())) return false;
                ouvrirDehors(u);
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> rappel,
                                             FileChooserParams params) {
                if (fichiersEnAttente != null) fichiersEnAttente.onReceiveValue(null);
                fichiersEnAttente = rappel;
                try {
                    Intent i = params.createIntent();
                    if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    }
                    choixFichiers.launch(i);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fichiersEnAttente = null;
                    Toast.makeText(MainActivity.this, "Aucune appli pour choisir un fichier",
                            Toast.LENGTH_SHORT).show();
                    return false;
                }
            }

            // window.open(…) et liens target=_blank : la page s'ouvre dans le navigateur du téléphone
            // (paiement Stripe, WhatsApp, GitHub…). Le Studio reste ouvert derrière.
            @Override
            public boolean onCreateWindow(WebView v, boolean dialogue, boolean geste, Message msg) {
                WebView relais = new WebView(MainActivity.this);
                relais.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest req) {
                        Uri u = req.getUrl();
                        if (HOTE.equals(u.getHost())) {
                            web.loadUrl(u.toString());
                        } else {
                            ouvrirDehors(u);
                        }
                        w.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport t = (WebView.WebViewTransport) msg.obj;
                t.setWebView(relais);
                msg.sendToTarget();
                return true;
            }
        });

        // Liens de téléchargement classiques (blob: ou data:) : on les enregistre aussi.
        web.setDownloadListener((url, agent, disposition, mime, taille) -> {
            String nom = URLUtil.guessFileName(url, disposition, mime);
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                String js = "(async()=>{try{const r=await fetch(" + jsTexte(url) + ");const b=await r.blob();"
                        + "const u=new Uint8Array(await b.arrayBuffer());let s='';"
                        + "for(let i=0;i<u.length;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,i+32768));"
                        + "AndroidBridge.saveFile(" + jsTexte(nom) + ",btoa(s),b.type||" + jsTexte(mime == null ? "" : mime) + ");"
                        + "}catch(e){}})();";
                web.evaluateJavascript(js, null);
            } else {
                ouvrirDehors(Uri.parse(url));
            }
        });

        // Geste « retour » : la page recule d'un cran (fenêtre, aperçu, section, « Mes applis »).
        // S'il n'y a plus rien à fermer, un second geste dans les 2 secondes quitte l'appli.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (web == null) {
                    finish();
                    return;
                }
                web.evaluateJavascript(
                        "(function(){try{return !!(window.sunstairBack&&window.sunstairBack())}catch(e){return false}})()",
                        r -> {
                            if ("true".equals(r)) return;
                            if (web != null && web.canGoBack()) {
                                web.goBack();
                                return;
                            }
                            long maintenant = SystemClock.uptimeMillis();
                            if (maintenant - dernierRetour < 2000) {
                                finish();
                            } else {
                                dernierRetour = maintenant;
                                Toast.makeText(MainActivity.this, "Refaites le geste pour quitter le Studio",
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
            }
        });

        if (etat != null) {
            web.restoreState(etat);
        } else {
            web.loadUrl(ACCUEIL);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) pleinEcran();
    }

    /** Cache la barre d'état et la barre de navigation ; un glissement depuis le bord les montre un instant. */
    @SuppressWarnings("deprecation")
    private void pleinEcran() {
        Window w = getWindow();
        WindowManager.LayoutParams a = w.getAttributes();
        a.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        w.setAttributes(a);
        w.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN);
        }
    }

    private void envoyerZones() {
        if (web != null && zonesJs != null) web.evaluateJavascript(zonesJs, null);
    }

    @Override
    protected void onSaveInstanceState(Bundle sortie) {
        super.onSaveInstanceState(sortie);
        if (web != null) web.saveState(sortie);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    private void ouvrirDehors(Uri u) {
        String s = u.getScheme();
        if (s == null) return;
        if (!(s.equals("https") || s.equals("http") || s.equals("mailto") || s.equals("tel")
                || s.equals("sms") || s.equals("whatsapp") || s.equals("geo"))) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aucune appli pour ouvrir ce lien", Toast.LENGTH_SHORT).show();
        }
    }

    private static String jsTexte(String s) {
        StringBuilder b = new StringBuilder("'");
        for (char c : s.toCharArray()) {
            if (c == '\\' || c == '\'') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('\'').toString();
    }

    /** Pont appelé par la page : window.AndroidBridge.saveFile(nom, base64, type). */
    private class Pont {
        @JavascriptInterface
        public boolean saveFile(String nom, String base64, String type) {
            try {
                String propre = (nom == null ? "fichier" : nom).replaceAll("[\\\\/:*?\"<>|]", "_");
                if (propre.isEmpty()) propre = "fichier";
                byte[] donnees = Base64.decode(base64, Base64.DEFAULT);
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, propre);
                v.put(MediaStore.MediaColumns.MIME_TYPE,
                        (type == null || type.isEmpty()) ? "application/octet-stream" : type);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/SunStair");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                ContentResolver cr = getContentResolver();
                Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return false;
                try (OutputStream o = cr.openOutputStream(u)) {
                    if (o == null) return false;
                    o.write(donnees);
                }
                ContentValues fin = new ContentValues();
                fin.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(u, fin, null, null);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
