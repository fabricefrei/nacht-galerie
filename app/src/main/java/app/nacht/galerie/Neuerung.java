package app.nacht.galerie;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Neue Versionen der App aus den Releases auf GitHub. Was neu ist und ob die Version wirklich neuer ist, liest die App
 * aus der geladenen Datei selbst (rund 2 MB). Bei einem privaten Repo gibt GitHub nichts heraus.
 */
final class Neuerung {
    private static final Object SPERRE = new Object();
    /** Die einzige Stelle mit der Adresse des Repos. */
    private static final String REPO = "fabricefrei/nacht-galerie";
    private static final String GITHUB = "https://api.github.com";
    /** Obtainium, F-Droid und Verwandte halten installierte Apps selbst aktuell. Der Play Store steht hier, weil sich Obtainium auf Wunsch für ihn ausgibt. */
    private static final Set<String> VERWALTER = new HashSet<>(Arrays.asList("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid", "dev.bikram.obtainx",
            "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid", "com.android.vending"));
    private static final long GRENZE = 200_000_000L;
    private final Context k;
    private final SharedPreferences p;

    Neuerung(Context k) {
        this.k = k.getApplicationContext();
        p = this.k.getSharedPreferences("update", Context.MODE_PRIVATE);
    }

    private File ordner() {
        return new File(k.getCacheDir(), "update");
    }

    /** Die geladene und geprüfte neue Version. */
    private File datei() {
        return new File(ordner(), "nacht-galerie.apk");
    }

    private PackageInfo eigene(int was) throws IOException {
        try {
            return k.getPackageManager().getPackageInfo(k.getPackageName(), was);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException(e);
        }
    }

    static String version(Context k) {
        try {
            return k.getPackageManager().getPackageInfo(k.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    /** Wer die App installiert hat und darum auch ihre Updates bringt, oder null, wenn sie selbst suchen soll. */
    private String verwalter() {
        PackageManager m = k.getPackageManager();
        try {
            String von = m.getInstallSourceInfo(k.getPackageName()).getInstallingPackageName();
            if (von == null || !VERWALTER.contains(von)) return null;
            if (von.equals("com.android.vending")) return "deinen App-Store";
            return m.getApplicationLabel(m.getApplicationInfo(von, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Wartet nicht auf eine laufende Suche, sonst stünde die Oberfläche so lange still. */
    String stand() throws IOException, JSONException {
        PackageInfo ich = eigene(0);
        JSONObject o = new JSONObject().put("v", ich.versionName).put("zeit", p.getLong("zeit", 0))
                .put("darf", k.getPackageManager().canRequestPackageInstalls());
        String von = verwalter();
        if (von != null) o.put("von", von);
        if (von != null || p.getLong("code", 0) <= ich.getLongVersionCode()) datei().delete();
        else if (datei().exists()) {
            o.put("neu", new JSONObject().put("v", p.getString("name", "")).put("text", p.getString("text", "")).put("gr", datei().length())
                    .put("spaeter", p.getLong("spaeter", 0) == p.getLong("code", 0)));
        }
        return o.toString();
    }

    void pruefen() throws IOException, JSONException {
        synchronized (SPERRE) {
            suchen();
        }
    }

    void spaeter() {
        p.edit().putLong("spaeter", p.getLong("code", 0)).apply();
    }

    Uri uri() throws IOException {
        if (!datei().exists()) throw new Immich.Fehler(410, "Die neue Version ist nicht mehr da. Prüfe nochmals auf Updates.");
        return androidx.core.content.FileProvider.getUriForFile(k, k.getPackageName() + ".teilen", datei());
    }

    private void suchen() throws IOException, JSONException {
        // [Adresse der APK, woran sie wiederzuerkennen ist], oder null, wenn die neueste schon läuft
        String[] apk = github();
        long ich = eigene(0).getLongVersionCode();
        // Dieselbe APK wie beim letzten Mal: nur neu laden, wenn sie gebraucht wird und Android den Zwischenspeicher geleert hat
        if (apk != null && (!apk[1].equals(p.getString("marke", "")) || p.getLong("code", 0) > ich && !datei().exists())) uebernehmen(apk[0], apk[1], ich);
        p.edit().putLong("zeit", System.currentTimeMillis()).apply();
    }

    private String[] github() throws IOException, JSONException {
        JSONObject r;
        try {
            r = new JSONObject(holen(GITHUB + "/repos/" + REPO + "/releases/latest"));
        } catch (Immich.Fehler e) {
            throw e.code == 404 ? new Immich.Fehler(404, "Auf GitHub liegt keine öffentliche Version") : e;
        }
        if (r.optString("tag_name").equals("v" + eigene(0).versionName)) return null;
        JSONArray l = r.getJSONArray("assets");
        for (int i = 0; i < l.length(); i++) {
            JSONObject d = l.getJSONObject(i);
            if (d.getString("name").endsWith(".apk")) return new String[]{d.getString("browser_download_url"), "github-" + d.getLong("id")};
        }
        throw new Immich.Fehler(404, "Auf GitHub liegt keine öffentliche Version");
    }

    private void uebernehmen(String von, String marke, long ich) throws IOException {
        File neu = new File(ordner(), "laden.apk");
        ordner().mkdirs();
        try {
            HttpURLConnection c = verbinden(von);
            long soll = c.getContentLengthLong();
            try (InputStream in = c.getInputStream(); OutputStream o = new FileOutputStream(neu)) {
                kopiere(in, o);
            } finally {
                c.disconnect();
            }
            if (soll >= 0 && neu.length() != soll) throw new java.net.ProtocolException("unvollständig");
            PackageManager m = k.getPackageManager();
            PackageInfo i = m.getPackageArchiveInfo(neu.getPath(), PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES);
            if (i == null || !k.getPackageName().equals(i.packageName)) throw new Immich.Fehler(502, "Die gefundene Datei ist nicht die Nacht Galerie");
            // Android prüft das beim Installieren nochmals. Hier geht es darum, nichts anzubieten, was dann scheitert.
            if (!passt(i.signingInfo, eigene(PackageManager.GET_SIGNING_CERTIFICATES).signingInfo)) {
                throw new Immich.Fehler(502, "Die gefundene Version hat einen anderen Signaturschlüssel und lässt sich nicht installieren");
            }
            long code = i.getLongVersionCode();
            String text = code > ich ? neues(neu) : "";
            datei().delete();
            // Zuerst merken, dann umbenennen: stand() räumt eine Datei weg, die nach dem gemerkten Code nicht neuer ist
            p.edit().putString("marke", marke).putLong("code", code).putString("name", i.versionName).putString("text", text).apply();
            if (code > ich && !neu.renameTo(datei())) throw new IOException("Speichern fehlgeschlagen");
        } finally {
            neu.delete();
        }
    }

    /** Gleicher Schlüssel, oder der neue ist im Nachweis der APK vom bisherigen bestätigt. */
    private static boolean passt(SigningInfo neu, SigningInfo ich) {
        if (neu == null || ich == null) return true;
        if (neu.hasMultipleSigners() || ich.hasMultipleSigners()) return new HashSet<>(Arrays.asList(neu.getApkContentsSigners())).equals(new HashSet<>(Arrays.asList(ich.getApkContentsSigners())));
        Set<Signature> kette = new HashSet<>(Arrays.asList(neu.getSigningCertificateHistory()));
        kette.addAll(Arrays.asList(neu.getApkContentsSigners()));
        return kette.containsAll(Arrays.asList(ich.getApkContentsSigners()));
    }

    /** Was neu ist, steht in der APK selbst. */
    private static String neues(File apk) throws IOException {
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("assets/neues.txt");
            if (e == null || e.getSize() > 20_000) return "";
            try (InputStream in = z.getInputStream(e)) {
                return Immich.text(in).trim();
            }
        }
    }

    private static String holen(String wo) throws IOException {
        HttpURLConnection c = verbinden(wo);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            kopiere(in, o);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static HttpURLConnection verbinden(String wo) throws IOException {
        HttpURLConnection c;
        try {
            c = (HttpURLConnection) new URL(wo).openConnection();
        } catch (ClassCastException e) {
            throw new IOException(e);
        }
        c.setConnectTimeout(8000);
        c.setReadTimeout(30000);
        // Unkomprimiert, sonst fehlt die Länge zum Vergleichen
        c.setRequestProperty("Accept-Encoding", "identity");
        int code = c.getResponseCode();
        if (code != 200) {
            c.disconnect();
            throw new Immich.Fehler(code, "Die neue Version lässt sich gerade nicht laden (" + code + ")");
        }
        return c;
    }

    private static void kopiere(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536];
        long summe = 0;
        for (int n = in.read(b); n >= 0; n = in.read(b)) {
            summe += n;
            if (summe > GRENZE) throw new IOException("Die Datei ist zu gross");
            out.write(b, 0, n);
        }
    }

    static String klartext(Exception e) {
        return e instanceof Immich.Fehler || !(e instanceof IOException) ? Immich.klartext(e) : "Keine Verbindung zu GitHub";
    }
}
