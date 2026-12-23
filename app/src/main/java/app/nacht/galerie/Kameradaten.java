package app.nacht.galerie;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest Kamera, Objektiv und Aufnahmeort aller Bilder auf dem Handy, für Suche, Filter und Karte.
 * Läuft einmal im Hintergrund und merkt sich das Ergebnis, danach kommen nur noch neue Bilder dazu.
 */
final class Kameradaten {
    private static final Pattern ORT = Pattern.compile("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?).*");
    private static final Object SPERRE = new Object();
    /** MediaStore-Nummer -> [geändert, mit Ortsrecht gelesen, Hersteller, Modell, Objektiv, Breite, Länge] */
    private static JSONObject daten;
    private static boolean laeuft;
    private static int nr;
    private static int gesamt;

    private Kameradaten() {
    }

    /** Aktueller Stand. Startet das Einlesen, wenn etwas fehlt. */
    static String stand(Context k0) {
        Context k = k0.getApplicationContext();
        synchronized (SPERRE) {
            if (daten == null) daten = laden(k);
            if (!laeuft) {
                laeuft = true;
                nr = 0;
                gesamt = 0;
                Thread t = new Thread(() -> einlesen(k), "kameradaten");
                t.setPriority(Thread.MIN_PRIORITY);
                t.start();
            }
            return "{\"laeuft\":" + laeuft + ",\"nr\":" + nr + ",\"gesamt\":" + gesamt + ",\"d\":" + daten + "}";
        }
    }

    /** Nur wie weit das Einlesen ist, ohne die Daten. */
    static String kurz() {
        synchronized (SPERRE) {
            return "{\"laeuft\":" + laeuft + ",\"nr\":" + nr + ",\"gesamt\":" + gesamt + "}";
        }
    }

    static boolean mitOrt(Context k) {
        return k.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static File datei(Context k) {
        return new File(k.getFilesDir(), "kameradaten.json");
    }

    private static JSONObject laden(Context k) {
        try (InputStream in = new FileInputStream(datei(k))) {
            return new JSONObject(Immich.text(in));
        } catch (IOException | JSONException e) {
            return new JSONObject();
        }
    }

    private static void einlesen(Context k) {
        try {
            boolean ort = mitOrt(k);
            java.util.List<long[]> offen = new java.util.ArrayList<>();
            java.util.Set<String> da = new java.util.HashSet<>();
            String[] s = {MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DATE_MODIFIED};
            try (Cursor c = k.getContentResolver().query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), s,
                    MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (1,3)", null, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                if (c == null) return;
                while (c.moveToNext()) {
                    String id = c.getString(0);
                    da.add(id);
                    JSONArray alt;
                    synchronized (SPERRE) {
                        alt = daten.optJSONArray(id);
                    }
                    if (alt != null && alt.optLong(0) == c.getLong(2) && (alt.optInt(1) == 1 || !ort)) continue;
                    offen.add(new long[]{c.getLong(0), c.getInt(1), c.getLong(2)});
                }
            }
            synchronized (SPERRE) {
                gesamt = offen.size();
                java.util.List<String> weg = new java.util.ArrayList<>();
                for (java.util.Iterator<String> i = daten.keys(); i.hasNext(); ) {
                    String id = i.next();
                    if (!da.contains(id)) weg.add(id);
                }
                // Gelöschtes vergessen, aber nie wegen einer leeren Antwort alles neu lesen müssen
                if (!da.isEmpty()) for (String id : weg) daten.remove(id);
            }
            int seit = 0;
            for (long[] a : offen) {
                JSONArray z = new JSONArray().put(a[2]).put(ort ? 1 : 0);
                try {
                    lesen(k, a[0], a[1] == 3, ort, z);
                } catch (IOException | RuntimeException e) {
                    // Nicht jede Datei hat Kameradaten
                }
                synchronized (SPERRE) {
                    daten.put(String.valueOf(a[0]), z);
                    nr++;
                }
                if (++seit % 1000 == 0) sichern(k);
            }
            if (seit > 0) sichern(k);
        } catch (IOException | JSONException | RuntimeException e) {
            android.util.Log.w("NachtGalerie", "Kameradaten", e);
        } finally {
            synchronized (SPERRE) {
                laeuft = false;
            }
        }
    }

    private static void sichern(Context k) throws IOException {
        String t;
        synchronized (SPERRE) {
            t = daten.toString();
        }
        Konto.schreiben(datei(k), t);
    }

    private static void lesen(Context k, long id, boolean video, boolean ort, JSONArray z) throws IOException, JSONException {
        Uri u = ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
        // Ohne diesen Zusatz entfernt Android den Aufnahmeort
        if (ort) u = MediaStore.setRequireOriginal(u);
        try (ParcelFileDescriptor d = k.getContentResolver().openFileDescriptor(u, "r")) {
            if (d == null) return;
            if (video) {
                if (!ort) return;
                MediaMetadataRetriever m = new MediaMetadataRetriever();
                try {
                    m.setDataSource(d.getFileDescriptor());
                    double[] o = ausText(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION));
                    if (o != null) z.put("").put("").put("").put(o[0]).put(o[1]);
                } finally {
                    m.release();
                }
                return;
            }
            ExifInterface e = new ExifInterface(d.getFileDescriptor());
            float[] o = new float[2];
            boolean da = e.getLatLong(o) && gueltig(o[0], o[1]);
            z.put(wert(e, ExifInterface.TAG_MAKE)).put(wert(e, ExifInterface.TAG_MODEL)).put(wert(e, "LensModel"));
            if (da) z.put(runden(o[0])).put(runden(o[1]));
        }
    }

    /** Aufnahmeort eines Videos, zum Beispiel "+47.3769+008.5417/". */
    static double[] ausText(String s) {
        Matcher m = s == null ? null : ORT.matcher(s);
        if (m == null || !m.matches()) return null;
        double a = Double.parseDouble(m.group(1));
        double b = Double.parseDouble(m.group(2));
        return gueltig(a, b) ? new double[]{a, b} : null;
    }

    static boolean gueltig(double a, double b) {
        return Math.abs(a) <= 90 && Math.abs(b) <= 180 && (a != 0 || b != 0);
    }

    private static double runden(double d) {
        return Math.round(d * 1e5) / 1e5;
    }

    private static String wert(ExifInterface e, String feld) {
        String s = e.getAttribute(feld);
        return s == null ? "" : s.replace('\0', ' ').trim();
    }
}
