package app.nacht.galerie;

import android.app.ActivityManager;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Gainmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Rechenkern in Rust (Ordner kern/): RAW entwickeln, Gainmap lesen, Ultra HDR schreiben.
 * Fehlt er, etwa auf 32-Bit-Handys, meldet «stand» das, und die Oberfläche rechnet wie bisher selbst.
 */
final class Kern {
    /** Vom Kern gemeldet, der Text darf so in der Oberfläche stehen. Der Kern erzeugt ihn über den Namen der Klasse. */
    static final class Fehler extends IOException {
        Fehler(String text) {
            super(text);
        }
    }

    // Zeiger sind nur unter SPERRE gültig. Ein Paket gehört genau einem Strom und braucht sie nicht.
    private static native int[] groesse(String pfad) throws Fehler;

    private static native long auf(String pfad, boolean voll) throws Fehler;

    private static native void zu(long h);

    private static native String daten(long h) throws Fehler;

    private static native long rechne(long h, String regler, int kante, float[] feld) throws Fehler;

    private static native long gain(String pfad) throws Fehler;

    private static native long laenge(long paket);

    private static native void lies(long paket, long ab, byte[] ziel, int o, int n) throws Fehler;

    private static native void frei(long paket);

    private static native void packe(String bild, byte[] gain, String angaben, String ziel) throws Fehler;

    private static final boolean DA = laden();

    private static boolean laden() {
        try {
            System.loadLibrary("nacht_android");
            return true;
        } catch (UnsatisfiedLinkError | SecurityException e) {
            android.util.Log.i("NachtGalerie", "Ohne Rechenkern: " + e.getMessage());
            return false;
        }
    }

    /** Eine geöffnete Aufnahme. nr ist die Kennung für die Oberfläche, damit nie ein Zeiger nach aussen geht. */
    private static final class Platz {
        /** Zählt die Wünsche, etwas zu öffnen. Nur der neueste zählt. */
        final AtomicLong wunsch = new AtomicLong();
        long nr;
        long zeiger;
        /** Das Fenster, das sie geöffnet hat. */
        Kern wer;

        void leeren() {
            if (zeiger != 0) zu(zeiger);
            zeiger = 0;
            nr = 0;
            wer = null;
        }
    }

    /** Die Datei, aus der gerade entwickelt wird. Von Immich soll sie fürs Sichern nicht nochmals kommen. */
    private static final class Quelle {
        final String name;
        final File datei;
        final boolean kopie;

        Quelle(String name, File datei, boolean kopie) {
            this.name = name;
            this.datei = datei;
            this.kopie = kopie;
        }

        void weg() {
            if (kopie) datei.delete();
        }
    }

    // Gilt für die ganze App: Mehr als eine Vorschau und eine volle Aufnahme passen nicht in den Speicher
    private static final Object SPERRE = new Object();
    private static final Platz VORSCHAU = new Platz();
    private static final Platz VOLL = new Platz();
    private static final AtomicLong RECHNUNG = new AtomicLong();
    private static long letzteNr;
    private static Quelle quelle;

    private final Context k;
    private final Function<String, Uri> uris;
    /** Das Fenster ist geschlossen. */
    private volatile boolean fertig;

    Kern(Context k, Function<String, Uri> uris) {
        this.k = k;
        this.uris = uris;
    }

    /** q ist null bei GET. */
    MiniServer.Antwort antworte(String[] t, JSONObject q) throws Exception {
        String was = t.length > 1 ? t[1] : "";
        try {
            if (q == null) {
                if (was.equals("stand")) return MiniServer.Antwort.json("{\"da\":" + DA + ",\"hdr\":" + bildschirm() + "}");
                return was.equals("gain") && t.length > 2 ? gainVon(t[2]) : null;
            }
            if (!DA) return MiniServer.Antwort.fehler(503, "Der Rechenkern läuft auf diesem Handy nicht");
            switch (was) {
                case "oeffne":
                    return oeffne(q.getString("id"), q.optBoolean("voll"));
                case "rechne":
                    return rechne(q);
                case "schliesse":
                    schliesse(q.optLong("h", 0));
                    return MiniServer.Antwort.json("{\"ok\":true}");
                default:
                    return null;
            }
        } catch (Fehler e) {
            return MiniServer.Antwort.fehler(422, e.getMessage());
        } catch (JSONException e) {
            return MiniServer.Antwort.fehler(400, "Unvollständige Anfrage: " + e.getMessage());
        }
    }

    private boolean bildschirm() {
        if (Build.VERSION.SDK_INT < 34) return false;
        android.view.Display d = k.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(android.view.Display.DEFAULT_DISPLAY);
        return d != null && d.isHdr();
    }

    // ---------- RAW ----------

    private MiniServer.Antwort oeffne(String id, boolean voll) throws IOException, JSONException {
        Platz p = voll ? VOLL : VORSCHAU;
        long wunsch = p.wunsch.incrementAndGet();
        Quelle neu = null;
        try {
            neu = holen(id, () -> fertig || p.wunsch.get() != wunsch);
            synchronized (SPERRE) {
                // Oder inzwischen kam ein anderes Bild, und dessen Öffnen hat die gemeinsame Kopie entfernt
                if (fertig || p.wunsch.get() != wunsch || !neu.datei.canRead()) return ueberholt();
                p.leeren();
                // Eine neue Vorschau heisst: ein anderes Bild. Von der letzten vollen Aufnahme bleibt dann auch nichts.
                if (!voll) VOLL.leeren();
                if (quelle != neu) {
                    if (quelle != null) quelle.weg();
                    quelle = neu;
                }
                String pfad = neu.datei.getPath();
                int[] g = groesse(pfad);
                if (bedarf(g[0], g[1], voll) > freierSpeicher()) return MiniServer.Antwort.fehler(507, "Zu wenig freier Speicher für dieses Foto");
                p.zeiger = auf(pfad, voll);
                p.nr = ++letzteNr;
                p.wer = this;
                return MiniServer.Antwort.json(new JSONObject(daten(p.zeiger)).put("h", p.nr).toString());
            }
        } catch (Ueberholt e) {
            return ueberholt();
        } finally {
            synchronized (SPERRE) {
                if (neu != null && neu != quelle) neu.weg();
                aufraeumen();
            }
        }
    }

    /**
     * Speicher in Bytes. Gemessen mit 26 Megapixeln in voller Auflösung: 32 Bytes je Bildpunkt beim Öffnen und 30 beim Rechnen,
     * dazu kommt das fertige Bild in der Oberfläche. Die Vorschau braucht rund 11.
     */
    static long bedarf(long breite, long hoehe, boolean voll) {
        return breite * hoehe * (voll ? 45 : 14);
    }

    private long freierSpeicher() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        k.getSystemService(ActivityManager.class).getMemoryInfo(m);
        // Unterhalb der Schwelle beginnt Android, Apps zu beenden
        return m.availMem - m.threshold;
    }

    private static MiniServer.Antwort ueberholt() {
        return MiniServer.Antwort.fehler(409, "Von einer neueren Anfrage überholt");
    }

    private MiniServer.Antwort rechne(JSONObject q) throws IOException, JSONException {
        long nr = q.getLong("h");
        JSONObject r = q.optJSONObject("regler");
        JSONArray a = q.optJSONArray("ausschnitt");
        float[] feld = {0, 0, 1, 1};
        if (a != null) for (int i = 0; i < 4; i++) feld[i] = (float) a.getDouble(i);
        long meine = RECHNUNG.incrementAndGet();
        synchronized (SPERRE) {
            if (RECHNUNG.get() != meine) return ueberholt();
            Platz p = nr != 0 && nr == VORSCHAU.nr ? VORSCHAU : nr != 0 && nr == VOLL.nr ? VOLL : null;
            if (p == null) return MiniServer.Antwort.fehler(410, "Die Aufnahme ist nicht mehr geöffnet");
            return paket(rechne(p.zeiger, r == null ? "{}" : r.toString(), q.optInt("kante", 0), feld));
        }
    }

    /** Schliesst eine Aufnahme, bei 0 alle dieses Fensters. Ein zweites Fenster lässt die des ersten so in Ruhe. */
    private void schliesse(long nr) {
        if (!DA) return;
        synchronized (SPERRE) {
            for (Platz p : new Platz[]{VORSCHAU, VOLL}) if (nr == 0 ? p.wer == this : p.nr == nr) p.leeren();
            aufraeumen();
        }
    }

    /** Das Fenster geht zu: Was noch am Öffnen ist, bricht ab. */
    void ende() {
        fertig = true;
        schliesse(0);
    }

    private static void aufraeumen() {
        if (quelle == null || VORSCHAU.zeiger != 0 || VOLL.zeiger != 0) return;
        quelle.weg();
        quelle = null;
    }

    // ---------- Dateien ----------

    private static final class Ueberholt extends IOException {
    }

    private interface Halt {
        boolean ist();
    }

    /** Der Kern braucht einen echten Pfad. Lässt Android die App nicht direkt an die Datei, entsteht eine Kopie im Zwischenspeicher. */
    private Quelle holen(String id, Halt halt) throws IOException {
        boolean server = id.startsWith("i");
        Uri u = server ? null : uris.apply(id);
        String name = server ? id : u.toString();
        synchronized (SPERRE) {
            if (quelle != null && quelle.name.equals(name) && quelle.datei.canRead()) return quelle;
        }
        File f = server ? null : "file".equals(u.getScheme()) ? new File(u.getPath()) : pfad(u);
        if (f != null && f.canRead()) return new Quelle(name, f, false);
        File ordner = new File(k.getCacheDir(), "kern");
        // Reste, falls Android die App beim letzten Mal mittendrin beendet hat
        File[] alt = ordner.listFiles();
        if (alt != null) for (File x : alt) if (x.lastModified() < System.currentTimeMillis() - 3_600_000L && !istOffen(x)) x.delete();
        ordner.mkdirs();
        Quelle neu = new Quelle(name, File.createTempFile("bild", null, ordner), true);
        try (OutputStream o = new FileOutputStream(neu.datei) {
            @Override
            public void write(byte[] b, int ab, int n) throws IOException {
                if (halt.ist()) throw new Ueberholt();
                super.write(b, ab, n);
            }
        }) {
            if (server) {
                new Konto(k).immich().laden(id.substring(1), o);
            } else {
                try (InputStream in = k.getContentResolver().openInputStream(u)) {
                    if (in == null) throw new IOException("Datei nicht lesbar");
                    kopiere(in, o, Long.MAX_VALUE);
                }
            }
            return neu;
        } catch (IOException | RuntimeException e) {
            neu.weg();
            throw e;
        }
    }

    private static boolean istOffen(File f) {
        synchronized (SPERRE) {
            return quelle != null && quelle.datei.equals(f);
        }
    }

    @SuppressWarnings("deprecation")
    private File pfad(Uri u) {
        if (!MediaStore.AUTHORITY.equals(u.getAuthority())) return null;
        try (Cursor c = k.getContentResolver().query(u, new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
            return c != null && c.moveToFirst() && c.getString(0) != null ? new File(c.getString(0)) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Kopiert höchstens n Bytes und gibt zurück, wie viele es waren. */
    private static long kopiere(InputStream in, OutputStream out, long n) throws IOException {
        byte[] b = new byte[65536];
        long g = 0;
        for (int r; g < n && (r = in.read(b, 0, (int) Math.min(b.length, n - g))) >= 0; g += r) out.write(b, 0, r);
        return g;
    }

    // ---------- Gainmap ----------

    private MiniServer.Antwort gainVon(String id) throws IOException, JSONException {
        Quelle q = holen(id, () -> false);
        try {
            MiniServer.Antwort a = null;
            if (DA) {
                long p = gain(q.datei.getPath());
                if (p != 0) a = paket(p);
            }
            if (a == null && Build.VERSION.SDK_INT >= 34) a = gainVonAndroid(q.datei);
            return a != null ? a : MiniServer.Antwort.fehler(404, "Dieses Bild hat kein HDR");
        } finally {
            synchronized (SPERRE) {
                if (q != quelle) q.weg();
            }
        }
    }

    /** Für Dateien, die der Kern nicht zerlegen kann, etwa HEIC. Android liefert Verhältnisse, das Paket enthält Blendenstufen. */
    @android.annotation.TargetApi(34)
    private static MiniServer.Antwort gainVonAndroid(File f) throws JSONException {
        Bitmap b;
        int[] ganz = new int[2];
        try {
            b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (d, info, quelle) -> {
                Size g = info.getSize();
                ganz[0] = g.getWidth();
                ganz[1] = g.getHeight();
                float m = Math.min(1f, 4096f / Math.max(g.getWidth(), g.getHeight()));
                if (m < 1f) d.setTargetSize(Math.max(1, Math.round(g.getWidth() * m)), Math.max(1, Math.round(g.getHeight() * m)));
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } catch (IOException | RuntimeException e) {
            return null;
        }
        Gainmap g = b.getGainmap();
        if (g == null) {
            b.recycle();
            return null;
        }
        Bitmap c = g.getGainmapContents();
        int w = c.getWidth();
        int h = c.getHeight();
        boolean grau = c.getConfig() == Bitmap.Config.ALPHA_8;
        int[] zeile = new int[w];
        ByteBuffer bild = ByteBuffer.allocate(w * h * 4);
        Bitmap lesbar = grau || c.getConfig() == Bitmap.Config.ARGB_8888 ? c : c.copy(Bitmap.Config.ARGB_8888, false);
        for (int y = 0; y < h; y++) {
            lesbar.getPixels(zeile, 0, w, 0, y, w, 1);
            for (int p : zeile) bild.putInt(grau ? (p >>> 24) * 0x01010100 | 255 : p << 8 | 255);
        }
        JSONObject a = new JSONObject().put("min", stufen(g.getRatioMin())).put("max", stufen(g.getRatioMax())).put("gamma", liste(g.getGamma()))
                .put("versatzSdr", liste(g.getEpsilonSdr())).put("versatzHdr", liste(g.getEpsilonHdr()))
                .put("kapMin", stufe(g.getMinDisplayRatioForHdrTransition())).put("kapMax", stufe(g.getDisplayRatioForFullHdr()));
        b.recycle();
        JSONObject kopf = new JSONObject().put("w", 0).put("h", 0).put("gw", w).put("gh", h).put("ganz", new JSONArray().put(ganz[0]).put(ganz[1])).put("gain", a);
        return MiniServer.Antwort.bytes("application/octet-stream", paketAus(kopf.toString(), bild.array()));
    }

    /** Gleicher Aufbau wie kern/src/paket.rs */
    static byte[] paketAus(String kopf, byte[] bild) {
        byte[] j = kopf.getBytes(StandardCharsets.UTF_8);
        int n = (j.length + 7) / 8 * 8;
        byte[] voll = Arrays.copyOf(j, n);
        Arrays.fill(voll, j.length, n, (byte) ' ');
        return ByteBuffer.allocate(8 + n + bild.length).order(ByteOrder.LITTLE_ENDIAN).put(new byte[]{'N', 'K', 'P', '1'}).putInt(n).put(voll).put(bild).array();
    }

    private static double stufe(double v) {
        return Math.log(Math.max(v, 1e-6)) / Math.log(2);
    }

    private static JSONArray stufen(float[] f) throws JSONException {
        JSONArray a = new JSONArray();
        for (float v : f) a.put(stufe(v));
        return a;
    }

    private static JSONArray liste(float[] f) throws JSONException {
        JSONArray a = new JSONArray();
        for (float v : f) a.put((double) v);
        return a;
    }

    // ---------- Sichern ----------

    /**
     * Schreibt das hochgeladene Bild nach ziel. Hängt eine Gainmap daran (Parameter gain mit den Angaben und bild mit der Länge des Bilds),
     * kommt sie zurück, sonst null.
     */
    static byte[] annehmen(Map<String, String> f, InputStream inhalt, File ziel) throws IOException {
        boolean mit = f.get("gain") != null && f.get("bild") != null;
        long n = mit ? Long.parseLong(f.get("bild")) : Long.MAX_VALUE;
        try (OutputStream o = new FileOutputStream(ziel)) {
            if (kopiere(inhalt, o, n) < n && mit) throw new EOFException("Das Bild ist nicht vollständig angekommen");
        }
        if (!mit) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
        kopiere(inhalt, o, Long.MAX_VALUE);
        return o.toByteArray();
    }

    /**
     * Macht aus dem fertigen JPG ein Ultra-HDR-Foto. Kameradaten müssen schon drin sein. Geht es nicht, bleibt das Bild, wie es ist:
     * Lieber ohne HDR gesichert als gar nicht.
     */
    static boolean packe(File bild, byte[] gain, String angaben) {
        if (!DA) return false;
        File neu = new File(bild.getPath() + ".hdr");
        try {
            packe(bild.getPath(), gain, angaben, neu.getPath());
            return neu.renameTo(bild);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            android.util.Log.w("NachtGalerie", "Ohne HDR gesichert", e);
            return false;
        } finally {
            neu.delete();
        }
    }

    // ---------- Pakete ----------

    private static MiniServer.Antwort paket(long p) {
        Strom s = new Strom(p);
        return new MiniServer.Antwort(200, "application/octet-stream", s, s.rest());
    }

    /** Reicht ein fertiges Paket aus dem Speicher des Kerns weiter, ohne Umweg über den kleinen Speicher von Java. */
    private static final class Strom extends InputStream {
        private long paket;
        private final long laenge;
        private long ab;

        Strom(long paket) {
            this.paket = paket;
            laenge = laenge(paket);
        }

        synchronized long rest() {
            return laenge - ab;
        }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
        }

        @Override
        public synchronized int read(byte[] b, int o, int n) throws IOException {
            if (paket == 0) throw new IOException("Schon geschlossen");
            if (n == 0) return 0;
            if (ab >= laenge) return -1;
            int g = (int) Math.min(n, laenge - ab);
            lies(paket, ab, b, o, g);
            ab += g;
            return g;
        }

        @Override
        public synchronized long skip(long n) {
            long g = Math.max(0, Math.min(n, laenge - ab));
            ab += g;
            return g;
        }

        @Override
        public synchronized void close() {
            if (paket != 0) frei(paket);
            paket = 0;
        }
    }
}
