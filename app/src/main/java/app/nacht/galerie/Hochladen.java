package app.nacht.galerie;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Lädt neue Fotos und Videos im Hintergrund zu Immich hoch. Android startet den Auftrag bei neuen Aufnahmen. */
public final class Hochladen extends JobService {
    private static final int NEU = 11;
    private static final int REGEL = 12;
    private static final int SOFORT = 13;
    private static final Object EINER = new Object();
    private volatile boolean stopp;

    /** Stand des laufenden Uploads, den die Oberfläche regelmässig abfragt. */
    private static final class Lauf {
        volatile int nr;
        volatile int gesamt;
        volatile long id;
        volatile String name = "";
        volatile boolean pruef;
        volatile long gelesen;
        volatile long groesse;
        volatile long summeVorher;
        volatile long summe;
    }

    private static volatile Lauf lauf;
    /** In dieser Sitzung hochgeladen: MediaStore-Nummer und Immich-Kennung. */
    private static final JSONArray FERTIG = new JSONArray();

    private static final class Aufnahme {
        long id;
        boolean video;
        String name;
        String typ;
        long aufgenommen;
        long geaendert;
        long groesse;

        Uri uri() {
            return MediaStore.setRequireOriginal(ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id));
        }
    }

    /** ab: So viele fertige kennt die Oberfläche schon, sie kommen nicht nochmals mit. */
    static String fortschritt(Context k, int ab) throws JSONException {
        JSONObject j = new JSONObject();
        Lauf l = lauf;
        synchronized (FERTIG) {
            JSONArray f = new JSONArray();
            for (int i = Math.max(0, ab); i < FERTIG.length(); i++) f.put(FERTIG.get(i));
            j.put("fertig", f).put("fn", FERTIG.length());
        }
        if (l != null && l.gesamt > 0) {
            long n = Math.min(l.gelesen, l.groesse);
            return j.put("laeuft", true).put("nr", l.nr).put("gesamt", l.gesamt).put("id", l.id).put("name", l.name).put("pruef", l.pruef)
                    .put("n", n).put("gr", l.groesse).put("sum", l.summe).put("sumN", l.summeVorher + (l.pruef ? 0 : n)).toString();
        }
        Konto o = new Konto(k);
        int offen = 0;
        try {
            offen = offene(k, o).size();
        } catch (RuntimeException ignoriert) {
            // Ohne Recht auf die Fotos gibt es nichts zu zählen
        }
        ConnectivityManager c = k.getSystemService(ConnectivityManager.class);
        boolean kein = c == null || c.getActiveNetwork() == null;
        String netz = kein ? "kein" : o.p.getBoolean("nurWlan", true) && c.isActiveNetworkMetered() ? "wlan" : "da";
        return j.put("laeuft", false).put("offen", offen).put("netz", netz).put("fehler", o.p.getString("fehler", "")).toString();
    }

    /** Alles, was laut Einstellungen noch auf den Server gehört. */
    private static List<Aufnahme> offene(Context k, Konto o) {
        List<Aufnahme> l = new ArrayList<>();
        String[] s = {MediaStore.MediaColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE};
        String wo = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (1,3) AND " + MediaStore.MediaColumns.DATE_ADDED + ">=?";
        String[] seit = {String.valueOf(o.p.getLong("seit", 0))};
        JSONObject stand = o.stand();
        try (Cursor c = k.getContentResolver().query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), s, wo, seit, MediaStore.MediaColumns.DATE_ADDED)) {
            while (c != null && c.moveToNext()) {
                if (!o.ordnerAn(c.getString(5) == null ? "" : c.getString(5))) continue;
                Aufnahme a = new Aufnahme();
                a.id = c.getLong(0);
                a.geaendert = c.getLong(4);
                JSONArray alt = stand.optJSONArray(String.valueOf(a.id));
                if (alt != null && alt.optLong(0) == a.geaendert) continue;
                a.video = c.getInt(1) == 3;
                a.name = c.getString(2);
                a.aufgenommen = c.isNull(3) || c.getLong(3) <= 0 ? a.geaendert * 1000 : c.getLong(3);
                a.typ = c.getString(6);
                a.groesse = c.getLong(7);
                l.add(a);
            }
        }
        return l;
    }

    static void planen(Context k, boolean sofort) {
        JobScheduler s = k.getSystemService(JobScheduler.class);
        Konto o = new Konto(k);
        if (!o.da() || !o.p.getBoolean("hochladen", false)) {
            s.cancel(NEU);
            s.cancel(REGEL);
            s.cancel(SOFORT);
            return;
        }
        ComponentName n = new ComponentName(k, Hochladen.class);
        int netz = o.p.getBoolean("nurWlan", true) ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY;
        int f = JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS;
        s.schedule(new JobInfo.Builder(NEU, n).setRequiredNetworkType(netz)
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, f))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, f))
                .setTriggerContentUpdateDelay(5000).setTriggerContentMaxDelay(60000).build());
        if (s.getPendingJob(REGEL) == null || sofort) {
            s.schedule(new JobInfo.Builder(REGEL, n).setRequiredNetworkType(netz).setPeriodic(6 * 3600 * 1000L).setPersisted(true).build());
        }
        if (sofort) s.schedule(new JobInfo.Builder(SOFORT, n).setRequiredNetworkType(netz).build());
    }

    private static Aufnahme aufnahme(ContentResolver r, long nr) throws IOException {
        String[] s = {MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE};
        try (Cursor z = r.query(ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), nr), s, null, null, null)) {
            if (z == null || !z.moveToFirst()) throw new IOException("Dieses Bild gibt es nicht mehr");
            Aufnahme a = new Aufnahme();
            a.id = nr;
            a.video = z.getInt(0) == 3;
            a.name = z.getString(1);
            a.geaendert = z.getLong(3);
            a.aufgenommen = z.isNull(2) || z.getLong(2) <= 0 ? a.geaendert * 1000 : z.getLong(2);
            a.typ = z.getString(4);
            return a;
        }
    }

    /**
     * Vergleicht Bilder mit der Prüfsumme, die Immich für sein Gegenstück meldet: [[Nummer, Prüfsumme, Kennung]].
     * Was gleich ist, wird wie selbst hochgeladen gemerkt und kommt zurück. Geht auch ohne Verbindung zum Server.
     */
    static JSONArray verknuepfen(Context c, JSONArray l) throws JSONException {
        Konto k = new Konto(c);
        ContentResolver r = c.getContentResolver();
        JSONArray o = new JSONArray();
        for (int i = 0; i < l.length(); i++) {
            JSONArray z = l.getJSONArray(i);
            try {
                Aufnahme a = aufnahme(r, z.getLong(0));
                Uri u = a.uri();
                if (!Immich.pruefsumme(() -> oeffne(r, u)).equals(z.getString(1))) continue;
                k.merken(z.getString(0), a.geaendert, z.getString(1), z.getString(2));
                o.put(z.getLong(0));
            } catch (IOException | RuntimeException e) {
                // Nicht lesbar, also gilt das Bild nicht als gleich
            }
        }
        return o;
    }

    /** Welche dieser Bilder liegen Byte für Byte gleich auf Immich? Was sich nicht sicher sagen lässt, fehlt in der Antwort: [[Nummer, Kennung]] */
    static JSONArray gleich(Context c, JSONArray ids) throws IOException, JSONException {
        // Ohne dieses Recht entfernt Android den Aufnahmeort, die Prüfsummen könnten nie stimmen
        if (c.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw new IOException("Zum Vergleichen fehlt das Recht, den Aufnahmeort zu lesen");
        }
        Konto k = new Konto(c);
        ContentResolver r = c.getContentResolver();
        JSONObject stand = k.stand();
        java.util.Map<String, String> summen = new java.util.LinkedHashMap<>();
        for (int i = 0; i < ids.length(); i++) {
            String nr = String.valueOf(ids.getLong(i));
            try {
                Aufnahme a = aufnahme(r, ids.getLong(i));
                JSONArray alt = stand.optJSONArray(nr);
                Uri u = a.uri();
                summen.put(nr, alt != null && alt.optLong(0) == a.geaendert ? alt.getString(1) : Immich.pruefsumme(() -> oeffne(r, u)));
            } catch (IOException | RuntimeException e) {
                // Nicht lesbar, also bleibt das Bild auf dem Handy
            }
        }
        return k.immich().vorhanden(summen);
    }

    /** Ein einzelnes Bild sofort hochladen, zum Beispiel für ein Album. Gibt die Kennung auf Immich zurück. */
    static String einzeln(Context c, long nr) throws IOException, JSONException {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw new IOException("Zum Hochladen fehlt das Recht, den Aufnahmeort zu lesen");
        }
        Konto k = new Konto(c);
        ContentResolver r = c.getContentResolver();
        Aufnahme a = aufnahme(r, nr);
        JSONArray alt = k.stand().optJSONArray(String.valueOf(nr));
        if (alt != null && alt.optLong(0) == a.geaendert) return alt.getString(2);
        Uri u = a.uri();
        long n;
        try (android.os.ParcelFileDescriptor d = r.openFileDescriptor(u, "r")) {
            n = d == null ? 0 : d.getStatSize();
        }
        if (n <= 0) throw new IOException("Die Datei ist nicht lesbar");
        String summe = Immich.pruefsumme(() -> oeffne(r, u));
        String id = k.immich().hochladen(a.name, a.typ, n, a.aufgenommen, a.geaendert * 1000, summe, () -> oeffne(r, u));
        k.merken(String.valueOf(nr), a.geaendert, summe, id);
        return id;
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        stopp = false;
        new Thread(() -> {
            boolean nochmal = false;
            try {
                synchronized (EINER) {
                    nochmal = laufen() && p.getJobId() != REGEL;
                }
            } catch (IOException | JSONException | RuntimeException e) {
                new Konto(this).p.edit().putString("fehler", Immich.klartext(e)).apply();
                nochmal = p.getJobId() != REGEL;
            }
            if (!stopp) {
                jobFinished(p, nochmal && p.getJobId() == SOFORT);
                planen(this, nochmal && p.getJobId() == NEU);
            }
        }, "hochladen").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        stopp = true;
        if (p.getJobId() == NEU) planen(this, true);
        return p.getJobId() != NEU;
    }

    /** Gibt true zurück, wenn wegen der Verbindung etwas liegen blieb und bald ein neuer Versuch nötig ist. */
    private boolean laufen() throws IOException, JSONException {
        Konto k = new Konto(this);
        if (!k.da() || !k.p.getBoolean("hochladen", false)) return false;
        // Ohne dieses Recht entfernt Android den Aufnahmeort. Die Datei wäre dann verändert und doppelt auf dem Server.
        if (checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw new IOException("Zum Hochladen fehlt das Recht, den Aufnahmeort zu lesen");
        }
        Immich im = k.immich();
        ContentResolver r = getContentResolver();
        boolean fertig = false;
        int probleme = 0;
        String letzter = null;
        boolean nochmal = false;
        boolean weg = false;
        List<Aufnahme> liste = offene(this, k);
        java.util.Set<String> hinten = k.hinten();
        liste.sort(java.util.Comparator.comparing(a -> hinten.contains(String.valueOf(a.id))));
        // Ohne Server gar nicht erst grosse Dateien für die Prüfsumme lesen
        if (!liste.isEmpty() && !im.erreichbar()) {
            weg = nochmal = true;
            liste.clear();
        }
        Lauf l = new Lauf();
        for (Aufnahme a : liste) l.summe += a.groesse;
        l.gesamt = liste.size();
        lauf = l;
        try {
            for (Aufnahme a : liste) {
                if (stopp) break;
                l.gelesen = 0;
                l.pruef = true;
                l.groesse = a.groesse;
                l.name = a.name;
                l.id = a.id;
                l.nr++;
                Uri u = a.uri();
                try {
                    long n;
                    try (android.os.ParcelFileDescriptor d = r.openFileDescriptor(u, "r")) {
                        if (d == null) continue;
                        n = d.getStatSize();
                    }
                    if (n <= 0) continue;
                    l.groesse = n;
                    String summe = Immich.pruefsumme(() -> oeffne(r, u));
                    if (stopp) break;
                    l.pruef = false;
                    k.hinten(String.valueOf(a.id), true);
                    String id = im.hochladen(a.name, a.typ, n, a.aufgenommen, a.geaendert * 1000, summe, () -> new Zaehler(oeffne(r, u), l));
                    k.merken(String.valueOf(a.id), a.geaendert, summe, id);
                    k.hinten(String.valueOf(a.id), false);
                    synchronized (FERTIG) {
                        FERTIG.put(new JSONArray().put(a.id).put(id));
                    }
                    fertig = true;
                    // Gleich zählen: Android kann die App mitten im Hochladen beenden
                    k.p.edit().putInt("anzahl", k.p.getInt("anzahl", 0) + 1).apply();
                } catch (Immich.Fehler e) {
                    if (e.code == 401 || e.code == 403) throw e;
                    probleme++;
                    letzter = Immich.klartext(e);
                } catch (java.io.FileNotFoundException | SecurityException e) {
                    probleme++;
                    letzter = "Eine Datei war nicht lesbar";
                } catch (IOException e) {
                    if (stopp) break;
                    nochmal = true;
                    // Bricht nur diese eine Datei ab, geht es mit der nächsten weiter. Ohne Server hätte das keinen Sinn.
                    if (!im.erreichbar()) {
                        weg = true;
                        break;
                    }
                    probleme++;
                    letzter = "Die Verbindung brach ab, ein neuer Versuch folgt von selbst.";
                } finally {
                    l.summeVorher += a.groesse;
                    l.gelesen = 0;
                }
            }
        } finally {
            lauf = null;
        }
        android.content.SharedPreferences.Editor e = k.p.edit();
        if (!weg || fertig) e.putLong("zuletzt", System.currentTimeMillis());
        if (weg) e.putString("fehler", "Immich ist nicht erreichbar. Der Rest folgt von selbst, sobald die Verbindung wieder steht.");
        else if (probleme > 0) e.putString("fehler", (probleme == 1 ? "Eine Datei wurde" : probleme + " Dateien wurden") + " nicht hochgeladen. " + letzter);
        else e.remove("fehler");
        e.apply();
        return nochmal;
    }

    private static InputStream oeffne(ContentResolver r, Uri u) throws IOException {
        InputStream in = r.openInputStream(u);
        if (in == null) throw new IOException("Datei nicht lesbar");
        return in;
    }

    /** Zählt mit, wie viel von der Datei schon auf dem Weg zum Server ist. */
    private static final class Zaehler extends FilterInputStream {
        private final Lauf l;

        Zaehler(InputStream in, Lauf l) {
            super(in);
            this.l = l;
        }

        @Override
        public int read(byte[] b, int von, int n) throws IOException {
            int g = super.read(b, von, n);
            if (g > 0) l.gelesen += g;
            return g;
        }
    }
}
