package app.nacht.galerie;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Sicherung von Favoriten, Stichworten, Alben und Bearbeitungswerten. Den Inhalt stellt die Oberfläche zusammen (sicherung.js).
 * Die automatische Sicherung liegt unter «Documents/Nacht Galerie» und bleibt dort, wenn die App deinstalliert wird.
 */
final class Sicherung {
    private static final String ORDNER = Environment.DIRECTORY_DOCUMENTS + "/Nacht Galerie/";
    private static final String ANFANG = "nacht-galerie-";
    /** So viele Tage mit Änderungen bleiben liegen. */
    private static final int BEHALTEN = 7;
    private static final int GRENZE = 50_000_000;

    private Sicherung() {
    }

    static String name() {
        return ANFANG + java.time.LocalDate.now() + ".json";
    }

    private static SharedPreferences merker(Context k) {
        return k.getSharedPreferences("sicherung", Context.MODE_PRIVATE);
    }

    static String stand(Context k) throws JSONException {
        SharedPreferences p = merker(k);
        return new JSONObject().put("zuletzt", p.getLong("zuletzt", 0)).put("fehler", p.getString("fehler", "")).toString();
    }

    /** Eine Datei je Tag, die ältesten fallen weg. Nach einer Neuinstallation gehören frühere Dateien nicht mehr der App und bleiben unberührt. */
    static synchronized void automatisch(Context k, String text) throws IOException {
        try {
            ContentResolver r = k.getContentResolver();
            Uri wo = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            List<Uri> alte = new ArrayList<>();
            boolean vonHeute = false;
            String heute = name().replace(".json", "");
            try (Cursor c = r.query(wo, new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME},
                    MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                    new String[]{ORDNER, k.getPackageName(), ANFANG + "%"}, MediaStore.MediaColumns.DATE_ADDED + " DESC," + MediaStore.MediaColumns._ID + " DESC")) {
                while (c != null && c.moveToNext()) {
                    if (alte.isEmpty()) vonHeute = String.valueOf(c.getString(1)).startsWith(heute);
                    alte.add(ContentUris.withAppendedId(wo, c.getLong(0)));
                }
            }
            if (alte.isEmpty() || !text.equals(inhalt(r, alte.get(0)))) {
                if (!vonHeute || !ersetzen(r, alte.get(0), text)) {
                    neu(r, wo, text);
                    for (int i = BEHALTEN - 1; i < alte.size(); i++) r.delete(alte.get(i), null, null);
                }
            }
            merker(k).edit().putLong("zuletzt", System.currentTimeMillis()).remove("fehler").apply();
        } catch (IOException | RuntimeException e) {
            merker(k).edit().putString("fehler", String.valueOf(e.getMessage())).apply();
            throw e;
        }
    }

    private static void neu(ContentResolver r, Uri wo, String text) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name());
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, ORDNER);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri ziel = r.insert(wo, v);
        if (ziel == null) throw new IOException("Android hat keinen Speicherplatz bereitgestellt");
        try {
            schreiben(r, ziel, text);
        } catch (IOException | RuntimeException e) {
            r.delete(ziel, null, null);
            throw e;
        }
        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        r.update(ziel, v, null, null);
    }

    private static boolean ersetzen(ContentResolver r, Uri ziel, String text) {
        try {
            schreiben(r, ziel, text);
            return true;
        } catch (IOException | RuntimeException e) {
            // Von Hand gelöscht oder verschoben, dann entsteht eine neue Datei.
            return false;
        }
    }

    private static String inhalt(ContentResolver r, Uri u) {
        try {
            return lesen(r, u);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static void schreiben(ContentResolver r, Uri ziel, String text) throws IOException {
        try (OutputStream o = r.openOutputStream(ziel, "wt")) {
            if (o == null) throw new IOException("Datei nicht beschreibbar");
            o.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String lesen(ContentResolver r, Uri u) throws IOException {
        try (InputStream in = r.openInputStream(u)) {
            if (in == null) throw new IOException("Datei nicht lesbar");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[65536];
            for (int n = in.read(b); n >= 0; n = in.read(b)) {
                o.write(b, 0, n);
                if (o.size() > GRENZE) throw new IOException("Diese Datei ist zu gross für eine Sicherung");
            }
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
