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
        Immich im = new Immich(adresse, schluessel, new File(k.getCacheDir(), "immich"));
        im.fest = Offline.ordner(k);
        return im;
    }

    File liste() {
        return new File(k.getFilesDir(), "immich-liste.json");
    }

    /** Zuletzt an Immich übertragene Herzen: Kennung -> [Zeitpunkt, gesetzt] */
    private static final java.util.Map<String, Object[]> HERZEN = new java.util.HashMap<>();
    /** Zuletzt auf Immich gelöscht oder zurückgeholt: Kennung -> [Zeitpunkt, 0 zurück, 1 im Papierkorb, 2 endgültig weg] */
    private static final java.util.Map<String, long[]> WEG = new java.util.HashMap<>();

    /** Übertragene Herzen auch in der gemerkten Liste nachführen, sonst sähe der alte Stand wie eine Änderung auf Immich aus. */
    void herzen(JSONArray ids, boolean an) throws IOException, JSONException {
        synchronized (SPERRE) {
            long jetzt = System.nanoTime();
            for (int i = 0; i < ids.length(); i++) HERZEN.put(ids.getString(i), new Object[]{jetzt, an});
            nachfuehren(jetzt);
        }
    }

    /** Gelöschtes und Zurückgeholtes in der gemerkten Liste nachführen, sonst wäre es bis zum nächsten Abgleich am falschen Ort. */
    void weg(java.util.List<String> ids, int stand) throws IOException, JSONException {
        synchronized (SPERRE) {
            long jetzt = System.nanoTime();
            for (String i : ids) WEG.put("i" + i, new long[]{jetzt, stand});
            nachfuehren(jetzt);
        }
    }

    private void nachfuehren(long seit) throws IOException, JSONException {
        if (!liste().exists()) return;
        try (InputStream in = new FileInputStream(liste())) {
            schreiben(liste(), nachgefuehrt(Immich.text(in), seit));
        }
    }

    /** Neue Liste vom Server. Was seit dem Beginn der Abfrage übertragen wurde, fehlt darin vielleicht noch. */
    void listeSchreiben(String text, long seit) throws IOException, JSONException {
        synchronized (SPERRE) {
            schreiben(liste(), nachgefuehrt(text, seit));
        }
    }

    private static String nachgefuehrt(String text, long seit) throws JSONException {
        if (HERZEN.values().stream().noneMatch(h -> (long) h[0] - seit >= 0) && WEG.values().stream().noneMatch(w -> w[0] - seit >= 0)) return text;
        JSONArray l = new JSONArray(text);
        JSONArray neu = new JSONArray();
        for (int i = 0; i < l.length(); i++) {
            JSONArray z = l.getJSONArray(i);
            Object[] h = HERZEN.get(z.getString(0));
            if (h != null && (long) h[0] - seit >= 0) z.put(12, (boolean) h[1] ? 1 : 0);
            long[] w = WEG.get(z.getString(0));
            if (w != null && w[0] - seit >= 0) {
                if (w[1] == 2) continue;
                z.put(10, w[1]);
            }
            neu.put(z);
        }
        return neu.toString();
    }

    File alben() {
        return new File(k.getFilesDir(), "immich-alben.json");
    }

    File stapel() {
        return new File(k.getFilesDir(), "immich-stapel.json");
    }

    File personen() {
        return new File(k.getFilesDir(), "immich-personen.json");
    }

    /** Zuletzt geholte Tags mit ihren Bildern, siehe Immich.tags(). */
    File tags() {
        return new File(k.getFilesDir(), "immich-tags.json");
    }

    /** Ein Tag und die darüber beim nächsten Mal ganz holen, weil die App selbst etwas daran ändert. null: alle. */
    void tagVergessen(String wert) throws IOException, JSONException {
        synchronized (SPERRE) {
            if (wert == null) tags().delete();
            if (!tags().exists()) return;
            JSONArray l;
            try (InputStream in = new FileInputStream(tags())) {
                l = new JSONArray(Immich.text(in));
            }
            JSONArray neu = new JSONArray();
            for (int i = 0; i < l.length(); i++) {
                String v = l.getJSONObject(i).getString("v");
                if (!wert.equals(v) && !wert.startsWith(v + "/")) neu.put(l.getJSONObject(i));
            }
            schreiben(tags(), neu.toString());
        }
    }

    /** Alles für den Abgleich Gemerkte verwerfen, der nächste holt die ganze Liste. */
    void neuAnfangen() {
        p.edit().remove("abgleich").apply();
        tags().delete();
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
            JSONObject s;
            try (InputStream in = new FileInputStream(new File(k.getFilesDir(), "immich-stand.json"))) {
                s = new JSONObject(Immich.text(in));
            } catch (IOException | JSONException e) {
                s = new JSONObject();
            }
            if (!neues().exists()) return s;
            try (InputStream in = new FileInputStream(neues())) {
                for (String z : Immich.text(in).split("\n")) {
                    try {
                        JSONArray a = new JSONArray(z);
                        s.put(a.getString(0), new JSONArray().put(a.getLong(1)).put(a.getString(2)).put(a.getString(3)));
                    } catch (JSONException e) {
                        // Leere oder beim Schreiben abgebrochene Zeile
                    }
                }
            } catch (IOException e) {
                android.util.Log.w("NachtGalerie", "stand", e);
            }
            return s;
        }
    }

    /** Was seit dem letzten Zusammenfassen dazukam, eine Zeile je Bild. So schreibt nicht jeder Upload die ganze Datei neu. */
    private File neues() {
        return new File(k.getFilesDir(), "immich-stand-neu.txt");
    }

    void merken(String id, long geaendert, String summe, String immich) throws IOException, JSONException {
        synchronized (SPERRE) {
            // Der Umbruch steht vorne, damit eine abgebrochene Zeile die nächste nicht mitnimmt
            String z = "\n" + new JSONArray().put(id).put(geaendert).put(summe).put(immich);
            try (FileOutputStream o = new FileOutputStream(neues(), true)) {
                o.write(z.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                o.getFD().sync();
            }
            if (neues().length() < 50_000) return;
            schreiben(new File(k.getFilesDir(), "immich-stand.json"), stand().toString());
            neues().delete();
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
            personen().delete();
            tags().delete();
            stapel().delete();
            Offline.vergessen(k);
            new File(k.getFilesDir(), "immich-stand.json").delete();
            neues().delete();
            File[] l = new File(k.getCacheDir(), "immich").listFiles();
            if (l != null) for (File f : l) f.delete();
            l = new File(k.getCacheDir(), "hdr").listFiles();
            if (l != null) for (File f : l) f.delete();
            k.getSharedPreferences("hdr-original", Context.MODE_PRIVATE).edit().clear().apply();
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
