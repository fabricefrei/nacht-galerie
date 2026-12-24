package app.nacht.galerie;

import android.content.Context;
import android.net.ConnectivityManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Alben von Immich, die auch ohne Verbindung da sein sollen. Gespeichert sind Vorschaubilder in Bildschirmgrösse und die Videos,
 * nicht die Originale. Welche Dateien dazu gehören, sagt ihr Name: Kennung, Art und Stand.
 */
final class Offline {
    private static final Object SPERRE = new Object();
    private static boolean laeuft;
    private static boolean nochmal;
    private static volatile String jetzt = "";
    private static volatile int nr;
    private static volatile int gesamt;
    private static volatile String fehler = "";

    private Offline() {
    }

    static File ordner(Context k) {
        return new File(k.getFilesDir(), "offline");
    }

    private static File datei(Context k) {
        return new File(k.getFilesDir(), "offline.json");
    }

    private static Set<String> alben(Context k) {
        Set<String> s = new LinkedHashSet<>();
        synchronized (SPERRE) {
            try (InputStream in = new FileInputStream(datei(k))) {
                JSONArray a = new JSONArray(Immich.text(in));
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
            } catch (IOException | JSONException e) {
                // Noch keine
            }
        }
        return s;
    }

    static void setzen(Context k, String album, boolean an) throws IOException {
        synchronized (SPERRE) {
            Set<String> s = alben(k);
            new Konto(k).album(album);
            if (an ? !s.add(album) : !s.remove(album)) return;
            Konto.schreiben(datei(k), new JSONArray(s).toString());
        }
        start(k);
    }

    static String stand(Context k) throws JSONException {
        long n = 0;
        File[] l = ordner(k).listFiles();
        if (l != null) for (File f : l) n += f.length();
        return new JSONObject().put("l", new JSONArray(alben(k))).put("jetzt", jetzt).put("nr", nr).put("gesamt", gesamt).put("gr", n).put("fehler", fehler).toString();
    }

    /** Nach einem Abgleich Neues dazuholen, über mobile Daten nur, wenn das Hochladen das auch darf. */
    static void nachziehen(Context k) {
        if (alben(k).isEmpty()) return;
        ConnectivityManager c = k.getSystemService(ConnectivityManager.class);
        if (c.isActiveNetworkMetered() && new Konto(k).p.getBoolean("nurWlan", true)) return;
        start(k);
    }

    static void vergessen(Context k) {
        synchronized (SPERRE) {
            datei(k).delete();
        }
        File[] l = ordner(k).listFiles();
        if (l != null) for (File f : l) f.delete();
    }

    private static void start(Context k) {
        synchronized (SPERRE) {
            nochmal = true;
            if (laeuft) return;
            laeuft = true;
        }
        new Thread(() -> {
            for (; ; ) {
                synchronized (SPERRE) {
                    if (!nochmal) {
                        laeuft = false;
                        jetzt = "";
                        return;
                    }
                    nochmal = false;
                }
                try {
                    fehler = "";
                    holen(k);
                } catch (IOException | JSONException | RuntimeException e) {
                    android.util.Log.w("NachtGalerie", "Offline", e);
                    fehler = e instanceof Immich.Fehler ? e.getMessage() : "Immich ist gerade nicht erreichbar";
                }
            }
        }, "Offline").start();
    }

    private static void holen(Context k) throws IOException, JSONException {
        Konto o = new Konto(k);
        Set<String> soll = new HashSet<>();
        for (String album : alben(k)) {
            Immich im = o.immich();
            jetzt = album;
            nr = gesamt = 0;
            String s;
            try {
                s = im.album(album);
            } catch (Immich.Fehler e) {
                if (e.code != 400 && e.code != 404) throw e;
                // Das Album gibt es nicht mehr, oder es ist nicht mehr mit mir geteilt
                synchronized (SPERRE) {
                    Set<String> rest = alben(k);
                    rest.remove(album);
                    Konto.schreiben(datei(k), new JSONArray(rest).toString());
                }
                continue;
            }
            Konto.schreiben(o.album(album), s);
            JSONArray l = new JSONArray(s);
            gesamt = l.length();
            for (int i = 0; i < l.length(); i++) {
                if (!alben(k).contains(album)) break;
                JSONArray z = l.getJSONArray(i);
                String id = z.getString(0).substring(1);
                long stand = z.getLong(11);
                for (String art : z.getInt(1) == 1 ? new String[]{"thumbnail", "preview", "video"} : new String[]{"thumbnail", "preview"}) {
                    try {
                        soll.add(im.festhalten(id, art, stand));
                    } catch (Immich.Fehler e) {
                        if (e.code == 401 || e.code == 403) throw e;
                        // Ein einzelnes Bild ohne Vorschau hält die übrigen nicht auf
                    }
                }
                nr = i + 1;
            }
        }
        // Erst wenn alle Alben gelesen sind, ist klar, was nicht mehr gebraucht wird
        File[] l = ordner(k).listFiles();
        if (l != null) for (File f : l) if (!soll.contains(f.getName())) f.delete();
    }
}
