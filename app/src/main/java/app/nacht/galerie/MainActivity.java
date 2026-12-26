package app.nacht.galerie;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public class MainActivity extends Activity implements Medien.Fenster {
    private static final int RECHTE = 1;
    private static final int ANFRAGE = 2;
    private static final int DATEI = 3;
    private final Handler haupt = new Handler(Looper.getMainLooper());
    private final Object einzeln = new Object();
    private final Runnable melden = () -> js("window.neuLaden&&neuLaden()");
    private volatile CompletableFuture<Boolean> offen;
    private volatile CompletableFuture<Uri> dateiOffen;
    private MiniServer server;
    private WebView web;
    private android.widget.ImageView hell;
    private String raender = "";
    private boolean gefragt;
    private final List<Uri> fremde = new java.util.concurrent.CopyOnWriteArrayList<>();

    private final ContentObserver beobachter = new ContentObserver(haupt) {
        @Override
        public void onChange(boolean selbst) {
            haupt.removeCallbacks(melden);
            haupt.postDelayed(melden, 700);
        }
    };

    @Override
    protected void onCreate(Bundle zustand) {
        super.onCreate(zustand);
        getWindow().setDecorFitsSystemWindows(false);
        try {
            server = new MiniServer(new Medien(this, this));
        } catch (IOException e) {
            Toast.makeText(this, "Die Galerie konnte nicht starten: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(schrift(getResources().getConfiguration()));
        String start = server.adresse();
        String auftrag = auftrag(getIntent());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
                return !q.getUrl().toString().startsWith(start);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                js(raender);
                js("window.AUFTRAG=" + auftrag + ";window.auftrag&&auftrag()");
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                recreate();
                return true;
            }
        });
        FrameLayout rahmen = new FrameLayout(this);
        rahmen.setBackgroundColor(Color.BLACK);
        // Fotos mit HDR liegen hinter der durchsichtigen Seite, die Knöpfe bleiben darüber
        hell = new android.widget.ImageView(this);
        hell.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        hell.setVisibility(View.GONE);
        rahmen.addView(hell, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rahmen.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        rahmen.setOnApplyWindowInsetsListener((v, i) -> {
            Insets r = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int tastatur = i.getInsets(WindowInsets.Type.ime()).bottom;
            v.setPadding(0, 0, 0, tastatur);
            float d = getResources().getDisplayMetrics().density;
            // Die Ränder können vor der Seite da sein, onPageFinished setzt sie dann nochmals
            raender = String.format(Locale.ROOT, "document.documentElement&&(document.documentElement.style.cssText='--ro:%.1fpx;--ru:%.1fpx;--rl:%.1fpx;--rr:%.1fpx')",
                    r.top / d, (tastatur > 0 ? 0 : r.bottom) / d, r.left / d, r.right / d);
            js(raender);
            return WindowInsets.CONSUMED;
        });
        setContentView(rahmen);
        web.loadUrl(start);
        getContentResolver().registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, beobachter);
        if (!darfLesen()) fragen();
        Hochladen.planen(this, false);
    }

    /** Schriftgrösse aus den Einstellungen des Handys, in Prozent. */
    private static int schrift(Configuration c) {
        return Math.round(100 * c.fontScale);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (web != null) web.getSettings().setTextZoom(schrift(c));
    }

    /** Was eine andere App von der Galerie will: ein Bild zeigen, bearbeiten oder auswählen lassen. */
    private String auftrag(Intent i) {
        String a = i == null || i.getAction() == null ? "" : i.getAction();
        try {
            if (Intent.ACTION_PICK.equals(a) || Intent.ACTION_GET_CONTENT.equals(a)) {
                String t = String.valueOf(i.getType());
                return new org.json.JSONObject().put("art", "waehlen").put("mehrere", i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
                        .put("typ", t.startsWith("image/") ? "foto" : t.startsWith("video/") ? "video" : "alles").toString();
            }
            Uri u = i == null ? null : i.getData();
            if (u == null || Intent.ACTION_MAIN.equals(a)) return "null";
            org.json.JSONObject o = new org.json.JSONObject().put("art", Intent.ACTION_EDIT.equals(a) ? "bearbeiten" : "zeigen");
            String t = i.getType() != null && !i.getType().endsWith("/*") ? i.getType() : String.valueOf(getContentResolver().getType(u));
            String nr = u.getLastPathSegment();
            if (MediaStore.AUTHORITY.equals(u.getAuthority()) && nr != null && nr.matches("[0-9]+")) o.put("id", Long.parseLong(nr));
            fremde.add(u);
            String name = "Bild";
            try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
            } catch (RuntimeException e) {
                // Manche Apps nennen keinen Namen.
            }
            return o.put("fremd", "x" + (fremde.size() - 1)).put("name", name).put("mime", t).put("vid", t.startsWith("video/") ? 1 : 0).toString();
        } catch (org.json.JSONException | RuntimeException e) {
            return "null";
        }
    }

    @Override
    public Uri fremd(int nr) {
        return fremde.get(nr);
    }

    private void js(String s) {
        if (web != null && !s.isEmpty()) web.evaluateJavascript(s, null);
    }

    private boolean hat(String recht) {
        return checkSelfPermission(recht) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean darfAlles() {
        if (Build.VERSION.SDK_INT >= 33) return hat(Manifest.permission.READ_MEDIA_IMAGES) && hat(Manifest.permission.READ_MEDIA_VIDEO);
        return hat(Manifest.permission.READ_EXTERNAL_STORAGE);
    }

    private boolean darfLesen() {
        return darfAlles() || Build.VERSION.SDK_INT >= 34 && hat(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }

    private void fragen() {
        gefragt = true;
        List<String> r = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            r.add(Manifest.permission.READ_MEDIA_IMAGES);
            r.add(Manifest.permission.READ_MEDIA_VIDEO);
            if (Build.VERSION.SDK_INT >= 34) r.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
        } else {
            r.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        r.add(Manifest.permission.ACCESS_MEDIA_LOCATION);
        requestPermissions(r.toArray(new String[0]), RECHTE);
    }

    @Override
    public void onRequestPermissionsResult(int nr, String[] rechte, int[] ergebnis) {
        super.onRequestPermissionsResult(nr, rechte, ergebnis);
        haupt.post(melden);
    }

    /** Zeigt ein Foto in voller Helligkeit, wenn Handy und Datei das hergeben. null nimmt es wieder weg. */
    @Override
    public boolean hell(android.graphics.ImageDecoder.Source quelle) throws IOException {
        if (Build.VERSION.SDK_INT < 34) return false;
        if (quelle == null) {
            runOnUiThread(() -> {
                web.setBackgroundColor(Color.BLACK);
                hell.setVisibility(View.GONE);
                hell.setImageDrawable(null);
                getWindow().setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_DEFAULT);
            });
            return true;
        }
        android.graphics.Bitmap b = android.graphics.ImageDecoder.decodeBitmap(quelle, (d, info, q) -> {
            float m = Math.min(1f, 3000f / Math.max(info.getSize().getWidth(), info.getSize().getHeight()));
            if (m < 1f) d.setTargetSize(Math.max(1, Math.round(info.getSize().getWidth() * m)), Math.max(1, Math.round(info.getSize().getHeight() * m)));
        });
        if (!b.hasGainmap()) return false;
        CompletableFuture<Boolean> f = new CompletableFuture<>();
        runOnUiThread(() -> {
            getWindow().setColorMode(android.content.pm.ActivityInfo.COLOR_MODE_HDR);
            hell.setImageBitmap(b);
            hell.setVisibility(View.VISIBLE);
            web.setBackgroundColor(Color.TRANSPARENT);
            hell.post(() -> f.complete(true));
        });
        try {
            return f.get(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public String status() {
        boolean hdr = Build.VERSION.SDK_INT >= 34 && getDisplay() != null && getDisplay().isHdr();
        boolean ohne = Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(this);
        return "{\"darf\":" + darfLesen() + ",\"alles\":" + darfAlles() + ",\"ohneNachfrage\":" + ohne + ",\"kannOhne\":" + (Build.VERSION.SDK_INT >= 31) + ",\"ort\":" + hat(Manifest.permission.ACCESS_MEDIA_LOCATION) + ",\"hdr\":" + hdr + "}";
    }

    /** Griffe und Regler im Editor von der Zurück-Geste ausnehmen: je Stelle Mitte und halbe Höhe in dp. Android erlaubt je Seite höchstens 200 dp. */
    private void ecken(String[] t) {
        if (web == null) return;
        float d = getResources().getDisplayMetrics().density;
        int breit = Math.round(48 * d);
        List<Rect> l = new ArrayList<>();
        for (int n = 1; n + 1 < t.length; n += 2) {
            int y = Math.round(Integer.parseInt(t[n]) * d);
            int halb = Math.round(Integer.parseInt(t[n + 1]) * d);
            l.add(new Rect(0, y - halb, breit, y + halb));
            l.add(new Rect(web.getWidth() - breit, y - halb, web.getWidth(), y + halb));
        }
        web.setSystemGestureExclusionRects(l);
    }

    /** Läuft auf einem Faden des Servers, nie auf dem Hauptfaden. */
    @Override
    public boolean anfrage(String befehl, List<Uri> uris) throws Exception {
        if (befehl.startsWith("griff-")) {
            String[] t = befehl.split("-");
            runOnUiThread(() -> ecken(t));
            return true;
        }
        switch (befehl) {
            case "teilen":
                runOnUiThread(() -> teilen(uris));
                return true;
            case "fertig":
                runOnUiThread(this::finish);
                return true;
            case "gewaehlt":
                runOnUiThread(() -> {
                    Intent i = new Intent();
                    if (!uris.isEmpty()) {
                        i.setData(uris.get(0));
                        ClipData c = ClipData.newUri(getContentResolver(), "", uris.get(0));
                        for (int n = 1; n < uris.size(); n++) c.addItem(new ClipData.Item(uris.get(n)));
                        i.setClipData(c);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        setResult(RESULT_OK, i);
                    }
                    finish();
                });
                return true;
            case "wach":
            case "schlaf":
                // Während einer Diashow soll der Bildschirm anbleiben
                runOnUiThread(() -> findViewById(android.R.id.content).setKeepScreenOn(befehl.equals("wach")));
                return true;
            case "standard":
                runOnUiThread(() -> starte(new Intent(Build.VERSION.SDK_INT >= 31 ? Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS : Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
                return true;
            case "ortsrecht":
                runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.ACCESS_MEDIA_LOCATION}, RECHTE));
                return true;
            case "osm":
                runOnUiThread(() -> starte(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))));
                return true;
            case "installieren":
                runOnUiThread(() -> starte(new Intent(Intent.ACTION_VIEW).setDataAndType(uris.get(0), "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK)));
                return true;
            case "kamera":
                runOnUiThread(() -> starte(new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)));
                return true;
            case "rechte":
                runOnUiThread(() -> {
                    if (gefragt && !darfLesen() && !shouldShowRequestPermissionRationale(Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE)) {
                        starte(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    } else {
                        fragen();
                    }
                });
                return true;
            case "ohneNachfrage":
                if (Build.VERSION.SDK_INT < 31) return false;
                runOnUiThread(() -> starte(new Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:" + getPackageName()))));
                return true;
            case "schreiben":
                return bestaetigen(MediaStore.createWriteRequest(getContentResolver(), uris));
            case "papierkorb":
                return bestaetigen(MediaStore.createTrashRequest(getContentResolver(), uris, true));
            case "zurueckholen":
                return bestaetigen(MediaStore.createTrashRequest(getContentResolver(), uris, false));
            case "loeschen":
                return bestaetigen(MediaStore.createDeleteRequest(getContentResolver(), uris));
            default:
                return false;
        }
    }

    private boolean bestaetigen(PendingIntent p) throws Exception {
        synchronized (einzeln) {
            CompletableFuture<Boolean> f = new CompletableFuture<>();
            offen = f;
            runOnUiThread(() -> {
                try {
                    startIntentSenderForResult(p.getIntentSender(), ANFRAGE, null, 0, 0, 0);
                } catch (Exception e) {
                    f.complete(false);
                }
            });
            return f.get();
        }
    }

    @Override
    public Uri datei(boolean speichern, String name) throws Exception {
        synchronized (einzeln) {
            CompletableFuture<Uri> f = new CompletableFuture<>();
            dateiOffen = f;
            // Beim Öffnen alle Dateien zeigen: Manche Ablagen melden für JSON einen anderen Typ
            Intent i = new Intent(speichern ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE).setType(speichern ? "application/json" : "*/*");
            if (speichern) i.putExtra(Intent.EXTRA_TITLE, name);
            else i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/Nacht Galerie"));
            runOnUiThread(() -> {
                try {
                    startActivityForResult(i, DATEI);
                } catch (RuntimeException e) {
                    f.completeExceptionally(e);
                }
            });
            try {
                return f.get();
            } catch (java.util.concurrent.ExecutionException e) {
                throw new IOException("Auf diesem Handy fehlt eine App zum Auswählen von Dateien");
            }
        }
    }

    @Override
    protected void onActivityResult(int nr, int ergebnis, Intent daten) {
        super.onActivityResult(nr, ergebnis, daten);
        CompletableFuture<Boolean> f = offen;
        if (nr == ANFRAGE && f != null) f.complete(ergebnis == RESULT_OK);
        CompletableFuture<Uri> d = dateiOffen;
        if (nr == DATEI && d != null) d.complete(ergebnis == RESULT_OK && daten != null ? daten.getData() : null);
    }

    private void starte(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Dafür ist keine App installiert", Toast.LENGTH_SHORT).show();
        }
    }

    private void teilen(List<Uri> uris) {
        if (uris.isEmpty()) return;
        boolean video = false;
        boolean bild = false;
        ClipData c = null;
        for (Uri u : uris) {
            String t = getContentResolver().getType(u);
            if (t != null && t.startsWith("video/")) video = true;
            else bild = true;
            if (c == null) c = ClipData.newRawUri("", u);
            else c.addItem(new ClipData.Item(u));
        }
        Intent i = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        i.setType(video && bild ? "*/*" : video ? "video/*" : "image/*");
        if (uris.size() == 1) i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
        i.setClipData(c);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        starte(Intent.createChooser(i, null));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.zurueck?zurueck():false", r -> {
            if ("true".equals(r)) return;
            if (getClass() == MainActivity.class) moveTaskToBack(true);
            else finish();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            haupt.postDelayed(melden, 300);
        }
    }

    @Override
    protected void onPause() {
        js("document.querySelectorAll('video').forEach(v=>v.pause())");
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        getContentResolver().unregisterContentObserver(beobachter);
        haupt.removeCallbacksAndMessages(null);
        CompletableFuture<Boolean> f = offen;
        if (f != null) f.complete(false);
        CompletableFuture<Uri> d = dateiOffen;
        if (d != null) d.complete(null);
        if (server != null) server.stopp();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
