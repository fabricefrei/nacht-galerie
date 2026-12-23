package app.nacht.galerie;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Einstellungen für Immich. Liegt im privaten Speicher der App und wird nicht gesichert oder übertragen. */
final class Konto {
    private static final Object SPERRE = new Object();
    private final Context k;
    final SharedPreferences p;

    Konto(Context k) {
        this.k = k.getApplicationContext();
        p = this.k.getSharedPreferences("immich", Context.MODE_PRIVATE);
    }

    boolean da() {
        return p.getString("schluessel", null) != null;
    }

    Immich immich() throws IOException {
        if (!da()) throw new IOException("Immich ist nicht verbunden");
        return neu(p.getString("adresse", ""), p.getString("schluessel", ""));
    }

    Immich neu(String adresse, String schluessel) {
        return new Immich(adresse, schluessel, new File(k.getCacheDir(), "immich"));
    }

    File liste() {
        return new File(k.getFilesDir(), "immich-liste.json");
    }

    File alben() {
        return new File(k.getFilesDir(), "immich-alben.json");
    }

    /** Gemerkter Inhalt eines Albums. Der Name kommt aus der Oberfläche, darum streng geprüft. */
    File album(String id) throws IOException {
        if (id == null || !id.matches("[0-9a-fA-F-]{36}")) throw new IOException("Dieses Album gibt es nicht");
        return new File(k.getFilesDir(), "immich-album-" + id + ".json");
    }

    boolean ordnerAn(String ordner) {
        String s = p.getString("ordner", null);
        if (s == null) return ordner.equalsIgnoreCase("Camera") || ordner.equals("Nacht Galerie");
        try {
            JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) if (a.getString(i).equals(ordner)) return true;
        } catch (JSONException ignoriert) {
        }
        return false;
    }

    /** Schon hochgeladen: MediaStore-Nummer -> [geändert, Prüfsumme, Immich-Kennung] */
    JSONObject stand() {
        synchronized (SPERRE) {
            try (InputStream in = new FileInputStream(new File(k.getFilesDir(), "immich-stand.json"))) {
                return new JSONObject(Immich.text(in));
            } catch (IOException | JSONException e) {
                return new JSONObject();
            }
        }
    }

    void merken(String id, long geaendert, String summe, String immich) throws IOException, JSONException {
        synchronized (SPERRE) {
            JSONObject s = stand();
            s.put(id, new JSONArray().put(geaendert).put(summe).put(immich));
            schreiben(new File(k.getFilesDir(), "immich-stand.json"), s.toString());
        }
    }

    /** Angefangene, noch nicht hochgeladene Dateien. Sie kommen beim nächsten Mal zuletzt, damit eine schwierige nicht alle anderen aufhält. */
    java.util.Set<String> hinten() {
        return new java.util.HashSet<>(p.getStringSet("hinten", java.util.Collections.emptySet()));
    }

    void hinten(String id, boolean an) {
        java.util.Set<String> s = hinten();
        if (an ? s.add(id) : s.remove(id)) p.edit().putStringSet("hinten", s).apply();
    }

    void vergessen() {
        synchronized (SPERRE) {
            p.edit().clear().apply();
            liste().delete();
            File[] a = k.getFilesDir().listFiles((d, n) -> n.startsWith("immich-alb"));
            if (a != null) for (File f : a) f.delete();
            new File(k.getFilesDir(), "immich-stand.json").delete();
            File[] l = new File(k.getCacheDir(), "immich").listFiles();
            if (l != null) for (File f : l) f.delete();
        }
    }

    static void schreiben(File ziel, String text) throws IOException {
        File n = File.createTempFile("zustand", null, ziel.getParentFile());
        try (FileOutputStream o = new FileOutputStream(n)) {
            o.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!n.renameTo(ziel)) {
            n.delete();
            throw new IOException("Speichern fehlgeschlagen");
        }
    }
}
