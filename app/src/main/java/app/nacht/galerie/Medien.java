package app.nacht.galerie;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Liest und schreibt Bilder und Videos über den MediaStore von Android. */
final class Medien implements MiniServer.Quelle {
    /** Dinge, für die Android ein Fenster zeigt. Blockiert, bis die Antwort da ist. */
    interface Fenster {
        boolean anfrage(String befehl, List<Uri> uris) throws Exception;

        /** Lässt eine Datei zum Speichern oder Öffnen auswählen. null, wenn abgebrochen wurde. */
        Uri datei(boolean speichern, String name) throws Exception;

        /** Datei, die eine andere App zum Öffnen übergeben hat. */
        Uri fremd(int nr);

        String status();

        /** Der Editor zeigt sein Bild in HDR, siehe HdrSteuerung. */
        default MiniServer.Antwort hdrLive(Map<String, String> f, InputStream inhalt) throws Exception {
            return null;
        }
    }

    private static final Uri ALLE = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
    private static final Uri BILDER = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
    private static final Uri VIDEOS = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
    private final Context k;
    private final ContentResolver r;
    private final Fenster fenster;
    private final Kacheln karte;
    private final Kern kern;

    Medien(Context k, Fenster fenster) {
        this.k = k.getApplicationContext();
        this.r = k.getContentResolver();
        this.fenster = fenster;
        kern = new Kern(this.k, id -> uri(id, java.util.Collections.emptyMap()));
        karte = new Kacheln("https://tile.openstreetmap.org", "NachtGalerie/" + Neuerung.version(this.k) + " (Galerie-App fuer Android)", new File(this.k.getCacheDir(), "karte"));
        new Thread(() -> karte.aufraeumen(120_000_000L), "karte").start();
    }

    /** Das Fenster geht zu. Kann auf eine laufende Rechnung warten, darum nicht auf dem Hauptfaden. */
    void ende() {
        kern.ende();
    }

    @Override
    public MiniServer.Antwort antworte(String methode, String pfad, Map<String, String> f, InputStream inhalt) throws Exception {
        String[] t = pfad.split("/");
        if (t[0].equals("gesicht")) return MiniServer.Antwort.bytes("image/jpeg", new Konto(k).immich().vorschau(t[1], "gesicht", f.getOrDefault("g", "0"))).merken();
        if (t[0].equals("immich")) return immich(t, f, inhalt, "POST".equals(methode));
        if (t.length > 1 && t[1].startsWith("i") && t[0].matches("thumb|gross|datei|edit")) return immichBild(t[0], t[1].substring(1), f);
        boolean post = "POST".equals(methode);
        switch (t[0]) {
            case "liste":
                return MiniServer.Antwort.json(liste());
            case "status":
                return MiniServer.Antwort.json(fenster.status());
            case "meta":
                return MiniServer.Antwort.json(t.length > 1 ? Kameradaten.kurz() : Kameradaten.stand(k));
            case "kachel":
                return MiniServer.Antwort.bytes("image/png", karte.hole(t[1], t[2], t[3]));
            case "wandeln":
                return post ? wandeln(inhalt) : null;
            case "zustand":
                return post ? zustandSchreiben(inhalt) : zustandLesen();
            case "sicherung":
                return sicherung(t[1], inhalt, post);
            case "thumb":
                if ("1".equals(f.get("raw"))) {
                    try {
                        return jpeg(rawBild(uri(t[1], f), 400), 84).merken();
                    } catch (IOException | RuntimeException e) {
                        // Dann das Vorschaubild von Android nehmen
                    }
                }
                return MiniServer.Antwort.bytes("image/jpeg", mini(t[1], f)).merken();
            case "gross":
                return jpeg("1".equals(f.get("raw")) ? rawBild(uri(t[1], f), 2560) : normal(uri(t[1], f), 2560), 91).merken();
            case "edit":
                return jpeg(normal(uri(t[1], f), 6400), 97);
            case "datei":
                return "1".equals(f.get("vid")) ? datei(uri(t[1], f)) : ohneHdr(datei(uri(t[1], f)));
            case "info":
                return MiniServer.Antwort.json(info(uri(t[1], f)));
            case "sichern":
                return post ? MiniServer.Antwort.json(sichern(f, inhalt)) : null;
            case "video":
                return video(t[1], post ? lesen(inhalt) : null);
            case "summen":
                return post ? MiniServer.Antwort.json(summen(lesen(inhalt))) : null;
            case "kopieren": {
                if (!post) return null;
                android.content.ClipboardManager c = k.getSystemService(android.content.ClipboardManager.class);
                c.setPrimaryClip(android.content.ClipData.newPlainText("Text", lesen(inhalt).getString("text")));
                return MiniServer.Antwort.json("{\"ok\":true}");
            }
            case "kern":
                return kern.antworte(t, post ? lesen(inhalt) : null);
            case "hdr":
                return post && t.length > 1 && t[1].equals("live") ? fenster.hdrLive(f, inhalt) : null;
            case "update":
                return update(t.length > 1 ? t[1] : "", post ? lesen(inhalt) : null);
            case "offline":
                return MiniServer.Antwort.json(offline(post ? lesen(inhalt) : null));
            case "ordnen":
                return ordnen(t[1], post ? lesen(inhalt) : null);
            case "tu":
                return post ? MiniServer.Antwort.json("{\"ok\":" + tu(t[1], text(inhalt)) + "}") : null;
            default:
                return seite(pfad.isEmpty() ? "index.html" : pfad);
        }
    }

    private MiniServer.Antwort update(String was, JSONObject q) throws Exception {
        Neuerung n = new Neuerung(k);
        try {
            if (q != null) {
                if (was.equals("pruefen")) n.pruefen();
                else if (was.equals("spaeter")) n.spaeter();
                else if (was.equals("installieren")) fenster.anfrage("installieren", java.util.Collections.singletonList(n.uri()));
                else return null;
            }
            return MiniServer.Antwort.json(n.stand());
        } catch (IOException | JSONException | RuntimeException e) {
            return MiniServer.Antwort.fehler(502, Neuerung.klartext(e));
        }
    }

    private MiniServer.Antwort seite(String name) throws IOException {
        if (name.contains("..")) return null;
        String typ = name.endsWith(".html") ? "text/html; charset=utf-8" : name.endsWith(".js") ? "text/javascript; charset=utf-8" : "application/octet-stream";
        try (InputStream in = k.getAssets().open(name)) {
            return MiniServer.Antwort.bytes(typ, alles(in));
        } catch (java.io.FileNotFoundException e) {
            return null;
        }
    }

    /** Prüfsummen von Dateien auf dem Handy: [[id, Video]] rein, [[id, Summe]] zurück. Unlesbare fehlen. */
    private String summen(JSONObject q) throws JSONException {
        JSONArray o = new JSONArray();
        JSONArray l = q.getJSONArray("l");
        for (int i = 0; i < l.length(); i++) {
            JSONArray z = l.getJSONArray(i);
            Uri u = uri(z.getString(0), java.util.Collections.singletonMap("vid", z.getString(1)));
            try {
                o.put(new JSONArray().put(z.getLong(0)).put(Immich.pruefsumme(() -> r.openInputStream(u))));
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("NachtGalerie", "summen", e);
            }
        }
        return o.toString();
    }

    private String offline(JSONObject q) throws IOException, JSONException {
        if (q != null) Offline.setzen(k, q.getString("id"), q.getBoolean("an"));
        return Offline.stand(k);
    }

    private Uri uri(String id, Map<String, String> f) {
        if (id.startsWith("x")) return fenster.fremd(Integer.parseInt(id.substring(1)));
        return ContentUris.withAppendedId("1".equals(f.get("vid")) ? VIDEOS : BILDER, Long.parseLong(id));
    }

    /** Je Eintrag: id, Video, Name, Zeit, Breite, Höhe, Dauer, Grösse, Ordner, Typ, im Papierkorb, geändert, hinzugefügt */
    private String liste() {
        String[] s = {MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_ADDED};
        Bundle b = new Bundle();
        b.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.Files.FileColumns.MEDIA_TYPE + " IN ("
                + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + "," + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")");
        b.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
        StringBuilder o = new StringBuilder("[");
        try (Cursor c = r.query(ALLE, s, b, null)) {
            while (c != null && c.moveToNext()) {
                long geaendert = c.getLong(4);
                long zeit = c.isNull(3) || c.getLong(3) <= 0 ? geaendert * 1000 : c.getLong(3);
                if (o.length() > 1) o.append(',');
                o.append('[').append(c.getLong(0)).append(',').append(c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ? 1 : 0)
                        .append(',').append(quote(c.getString(2))).append(',').append(zeit).append(',').append(c.getInt(5)).append(',').append(c.getInt(6))
                        .append(',').append(c.getLong(7)).append(',').append(c.getLong(8)).append(',').append(quote(c.getString(9)))
                        .append(',').append(quote(c.getString(10))).append(',').append(c.getInt(11)).append(',').append(geaendert).append(',').append(c.getLong(12))
                        /* 1: echtes Aufnahmedatum. Android setzt sonst teils die Dateizeit ein. */
                        .append(',').append(!c.isNull(3) && c.getLong(3) > 0 && c.getLong(3) / 1000 != geaendert ? 1 : 0).append(']');
            }
        }
        return o.append(']').toString();
    }

    private static String quote(String s) {
        return JSONObject.quote(s == null ? "" : s);
    }

    private Bitmap dekodiere(Uri u, int max) throws IOException {
        return ImageDecoder.decodeBitmap("file".equals(u.getScheme()) ? ImageDecoder.createSource(new File(u.getPath())) : ImageDecoder.createSource(r, u), (d, info, quelle) -> {
            Size g = info.getSize();
            float m = Math.min(1f, (float) max / Math.max(g.getWidth(), g.getHeight()));
            if (m < 1f) d.setTargetSize(Math.max(1, Math.round(g.getWidth() * m)), Math.max(1, Math.round(g.getHeight() * m)));
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    /**
     * Eingebettetes Bild einer RAW-Datei. Android beachtet dabei die Drehung aus den Kameradaten meist nicht,
     * darum wird sie hier nachgeholt, wenn Hoch- und Querformat nicht zusammenpassen.
     */
    private Bitmap rawBild(Uri u, int max) throws IOException {
        Bitmap b = dekodiere(u, max);
        int o = 1;
        try (InputStream in = r.openInputStream(u)) {
            if (in != null) o = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException | RuntimeException e) {
            return b;
        }
        boolean quer = b.getWidth() >= b.getHeight();
        int grad = o == 6 && quer ? 90 : o == 8 && quer ? 270 : o == 3 && !"image/x-fuji-raf".equals(r.getType(u)) ? 180 : 0;
        if (grad == 0) return b;
        Matrix d = new Matrix();
        d.postRotate(grad);
        Bitmap n = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), d, true);
        if (n != b) b.recycle();
        return n;
    }

    private static MiniServer.Antwort jpeg(Bitmap b, int q) {
        return MiniServer.Antwort.bytes("image/jpeg", alsJpeg(b, q));
    }

    private static byte[] alsJpeg(Bitmap b, int q) {
        // Sonst schreibt Android das HDR-Zusatzbild mit, und die Oberfläche zeigt je nach Handy nur schwarz
        if (HdrBild.GEHT) ohneGainmap(b);
        ByteArrayOutputStream o = new ByteArrayOutputStream(262144);
        b.compress(Bitmap.CompressFormat.JPEG, q, o);
        b.recycle();
        return o.toByteArray();
    }

    @android.annotation.TargetApi(34)
    private static void ohneGainmap(Bitmap b) {
        if (b.hasGainmap()) b.setGainmap(null);
    }

    // ---- HDR ----

    File hdrAblage() {
        return new File(k.getCacheDir(), "hdr");
    }

    Immich immich() throws IOException {
        return new Konto(k).immich();
    }

    ImageDecoder.Source quelle(String id) {
        return ImageDecoder.createSource(r, uri(id, java.util.Collections.emptyMap()));
    }

    private InputStream auf(Uri u) throws IOException {
        InputStream in = "file".equals(u.getScheme()) ? new FileInputStream(u.getPath()) : r.openInputStream(u);
        if (in == null) throw new IOException("Datei nicht lesbar");
        return in;
    }

    private int art(Uri u) {
        try (InputStream in = auf(u)) {
            return Hdr.art(Hdr.anfang(in));
        } catch (IOException | RuntimeException e) {
            return Hdr.KEIN;
        }
    }

    /** Fremde Dateien zählt jedes Fenster ab x0, darum gehört ihre Adresse in den Namen. */
    private static String name(String id, Uri u) {
        return id.startsWith("x") ? id + "-" + Integer.toHexString(u.toString().hashCode()) : id;
    }

    /** Datei für die HDR-Anzeige oder null, wenn das Foto kein HDR enthält. */
    File hdrDatei(String id, String mime, String stand) throws IOException {
        if (mime.startsWith("video/")) return null;
        Uri u = uri(id, java.util.Collections.emptyMap());
        if (art(u) == Hdr.KEIN) return null;
        // Fremde Dateien haben keine feste Kennung, deshalb nie eine frühere Kopie nehmen
        return kopie("h-" + name(id, u) + "-" + stand, id.startsWith("x"), o -> {
            try (InputStream in = auf(u)) {
                kopiere(in, o);
            }
        });
    }

    private File hdrPlatz(String id, String stand) {
        return new File(hdrAblage(), "o-" + id + "-" + stand);
    }

    boolean hdrOriginalDa(String id, String stand) {
        return hdrPlatz(id, stand).length() > 0;
    }

    /** Steckt im Original auf dem Server HDR? Die Antwort wird gemerkt. */
    boolean hdrOriginal(Immich im, String id, String stand) throws IOException {
        if (!id.matches("[0-9a-fA-F-]{36}") || !stand.matches("[0-9]+")) return false;
        if (hdrOriginalDa(id, stand)) return true;
        android.content.SharedPreferences m = k.getSharedPreferences("hdr-original", Context.MODE_PRIVATE);
        String s = merk(id, stand);
        if (m.contains(s)) return m.getBoolean(s, false);
        boolean ja = Hdr.art(im.anfang(id)) != Hdr.KEIN;
        if (m.getAll().size() > 5000) m.edit().clear().apply();
        m.edit().putBoolean(s, ja).apply();
        return ja;
    }

    /** Nach einem Android-Update neu prüfen, dann lassen sich vielleicht mehr Formate lesen. */
    private static String merk(String id, String stand) {
        return id + "-" + stand + "-" + android.os.Build.VERSION.SDK_INT;
    }

    /** Das Original sah nach HDR aus, Android kann es aber nicht lesen: nicht jedes Mal wieder laden. */
    void hdrKeines(String id, String stand) {
        hdrPlatz(id, stand).delete();
        k.getSharedPreferences("hdr-original", Context.MODE_PRIVATE).edit().putBoolean(merk(id, stand), false).apply();
    }

    File hdrLaden(Immich im, String id, String stand, java.util.function.BooleanSupplier weiter) throws IOException {
        return kopie("o-" + id + "-" + stand, false, o -> im.laden(id, HdrSteuerung.abbrechbar(o, weiter)));
    }

    private interface Schreiber {
        void schreibe(OutputStream o) throws IOException;
    }

    private File kopie(String name, boolean neu, Schreiber s) throws IOException {
        File ordner = hdrAblage();
        ordner.mkdirs();
        File z = new File(ordner, name);
        if (!neu && z.length() > 0) {
            z.setLastModified(System.currentTimeMillis());
            return z;
        }
        File t = File.createTempFile("neu", null, ordner);
        try {
            try (OutputStream o = new java.io.BufferedOutputStream(new FileOutputStream(t), 65536)) {
                s.schreibe(o);
            }
            if (!t.renameTo(z)) throw new IOException("Der Zwischenspeicher ist voll");
        } finally {
            t.delete();
        }
        platzMachen(ordner, z);
        return z;
    }

    /** Höchstens 800 MB. Was am längsten nicht gebraucht wurde, geht zuerst. */
    static synchronized void platzMachen(File ordner, File behalten) {
        File[] l = ordner.listFiles();
        if (l == null) return;
        long n = 0;
        for (File f : l) n += f.length();
        java.util.Arrays.sort(l, java.util.Comparator.comparingLong(File::lastModified));
        for (File f : l) {
            if (n <= 800_000_000L) return;
            // Angefangene Dateien gehören jemand anderem
            if (f.equals(behalten) || f.getName().startsWith("neu")) continue;
            n -= f.length();
            f.delete();
        }
    }

    /** Bild für die Oberfläche. HDR-PNGs rechnet die App selbst um, Android macht daraus flaue Bilder. */
    private Bitmap normal(Uri u, int max) throws IOException {
        if (art(u) != Hdr.PNG) return dekodiere(u, max);
        if ("file".equals(u.getScheme())) return normal(new File(u.getPath()), max);
        File t = File.createTempFile("png", null, k.getCacheDir());
        try {
            try (InputStream in = auf(u); OutputStream o = new FileOutputStream(t)) {
                kopiere(in, o);
            }
            return normal(t, max);
        } finally {
            t.delete();
        }
    }

    private Bitmap normal(File f, int max) throws IOException {
        Hdr.Info i;
        try (InputStream in = new java.io.BufferedInputStream(new FileInputStream(f))) {
            i = Hdr.png(in);
        }
        if (i == null) return dekodiere(Uri.fromFile(f), max);
        // Jeweils nur eins, grosse PNGs brauchen viel Speicher
        synchronized (Hdr.class) {
            return HdrBild.normal(f, i, max, hdrAblage());
        }
    }

    private byte[] mini(String id, Map<String, String> f) throws IOException {
        Uri u = uri(id, f);
        boolean png = !"1".equals(f.get("vid")) && "image/png".equals(r.getType(u)) && art(u) == Hdr.PNG;
        if (!png) return alsJpeg(id.startsWith("x") ? dekodiere(u, 400) : r.loadThumbnail(u, new Size(400, 400), null), 84);
        File z = kopie("m-" + name(id, u) + "-" + Long.parseLong(f.getOrDefault("g", "0")), id.startsWith("x"), o -> o.write(alsJpeg(normal(u, 720), 84)));
        try (InputStream in = new FileInputStream(z)) {
            return alles(in);
        }
    }

    /** Originaldatei für Vergrösserung und Editor, aber ohne HDR-Teile, mit denen die Oberfläche nicht umgehen kann. */
    private MiniServer.Antwort ohneHdr(MiniServer.Antwort a) throws IOException {
        if (!a.typ.startsWith("image/") && !a.typ.startsWith("application/octet-stream")) return a;
        InputStream in = a.daten;
        try {
            byte[] v = Hdr.anfang(in);
            int art = Hdr.art(v);
            InputStream ganz = new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(v), in);
            if (art != Hdr.ULTRA && art != Hdr.PNG) return new MiniServer.Antwort(a.code, a.typ, ganz, a.laenge);
            try (InputStream zu = ganz) {
                if (art == Hdr.ULTRA) {
                    byte[] b = alles(zu);
                    if (a.laenge > 0 && b.length != a.laenge) throw new IOException("Die Übertragung ist abgebrochen");
                    MiniServer.Antwort o = MiniServer.Antwort.bytes("image/jpeg", Hdr.ohneGainmap(b));
                    o.ohneHdr = true;
                    return o;
                }
                File t = File.createTempFile("png", null, k.getCacheDir());
                try {
                    try (OutputStream o = new FileOutputStream(t)) {
                        kopiere(zu, o);
                    }
                    return jpeg(normal(t, 6400), 97);
                } finally {
                    t.delete();
                }
            }
        } catch (IOException | RuntimeException e) {
            in.close();
            throw e;
        }
    }

    private MiniServer.Antwort datei(Uri u) throws IOException {
        AssetFileDescriptor a = r.openAssetFileDescriptor(u, "r");
        if (a == null) return null;
        String typ = r.getType(u);
        long n = a.getLength();
        if (n < 0) n = a.getParcelFileDescriptor().getStatSize();
        return new MiniServer.Antwort(200, typ == null ? "application/octet-stream" : typ, a.createInputStream(), n);
    }

    private MiniServer.Antwort immichBild(String art, String id, Map<String, String> f) throws IOException {
        Immich im = new Konto(k).immich();
        boolean video = "1".equals(f.get("vid"));
        String stand = f.getOrDefault("g", "0");
        if (art.equals("thumb")) return MiniServer.Antwort.bytes("image/webp", Hdr.ohneGainmap(im.vorschau(id, "thumbnail", stand))).merken();
        if (art.equals("gross")) return MiniServer.Antwort.bytes("image/jpeg", Hdr.ohneGainmap(im.vorschau(id, "preview", stand))).merken();
        if (art.equals("datei")) {
            if (!video) return ohneHdr(im.datei(id, false, null));
            File fest = im.festDatei(id, "video", Long.parseLong(stand));
            return fest != null ? new MiniServer.Antwort(200, "video/mp4", new FileInputStream(fest), fest.length()) : im.datei(id, true, f.get("~range"));
        }
        // HEIC und Ähnliches: Original laden und von Android umwandeln lassen
        File tmp = File.createTempFile("server", null, k.getCacheDir());
        try {
            try (OutputStream o = new FileOutputStream(tmp)) {
                im.laden(id, o);
            }
            return jpeg(normal(tmp, 6400), 97);
        } finally {
            tmp.delete();
        }
    }

    /** HEIC und Ähnliches, von der Oberfläche schon geladen: von Android in ein JPG umwandeln lassen. */
    private MiniServer.Antwort wandeln(InputStream inhalt) throws IOException {
        File tmp = File.createTempFile("wandeln", null, k.getCacheDir());
        try {
            try (OutputStream o = new FileOutputStream(tmp)) {
                byte[] b = new byte[65536];
                for (int n; (n = inhalt.read(b)) > 0; ) o.write(b, 0, n);
            }
            return jpeg(normal(tmp, 6400), 97);
        } finally {
            tmp.delete();
        }
    }

    private static JSONObject lesen(InputStream in) throws IOException, JSONException {
        String s = text(in);
        return s.isEmpty() ? new JSONObject() : new JSONObject(s);
    }

    private static List<String> kennungen(JSONObject q) throws JSONException {
        List<String> l = new ArrayList<>();
        JSONArray a = q.getJSONArray("ids");
        for (int i = 0; i < a.length(); i++) l.add(a.getString(i).substring(1));
        return l;
    }

    /** Fertig gerechnetes Video, das noch auf seinen Platz wartet. */
    private File videoFertig() {
        return new File(k.getCacheDir(), "video-fertig.mp4");
    }

    private interface Arbeit {
        Object tun() throws Exception;
    }

    /** Ergebnis des letzten Auftrags: null solange er läuft. */
    private volatile JSONObject videoErgebnis = new JSONObject();
    private boolean videoArbeitet;

    /** Umrechnen und Hochladen dauern oft länger, als der Browser auf eine Antwort wartet. Darum fragt die Oberfläche nach dem Stand. */
    private synchronized void auftrag(Arbeit a) throws IOException {
        if (videoArbeitet) throw new IOException("Es läuft schon ein anderer Auftrag");
        videoArbeitet = true;
        videoErgebnis = null;
        new Thread(() -> {
            JSONObject e = new JSONObject();
            try {
                try {
                    e.put("erg", a.tun());
                } catch (Exception x) {
                    android.util.Log.w("NachtGalerie", "Video", x);
                    e.put("fehler", Immich.klartext(x));
                }
            } catch (JSONException x) {
                throw new IllegalStateException(x);
            } finally {
                synchronized (this) {
                    videoArbeitet = false;
                    videoErgebnis = e;
                }
            }
        }, "Video").start();
    }

    private String videoRechnen(JSONObject q) throws IOException, JSONException {
        String id = q.getString("id");
        File quelle = null;
        File ziel = videoFertig();
        try {
            Uri u;
            if (id.startsWith("i")) {
                quelle = File.createTempFile("video", null, k.getCacheDir());
                try (OutputStream o = new FileOutputStream(quelle)) {
                    new Konto(k).immich().laden(id.substring(1), o);
                }
                u = Uri.fromFile(quelle);
            } else {
                u = uri(id, java.util.Collections.singletonMap("vid", "1"));
            }
            JSONArray a = q.optJSONArray("f");
            float[] w = a == null ? null : new float[]{(float) a.getDouble(0), (float) a.getDouble(1), (float) a.getDouble(2), (float) a.getDouble(3)};
            Video.rechnen(k, u, ziel, q.getLong("von"), q.getLong("bis"), w, q.getLong("zeit"));
            return "";
        } catch (IOException | RuntimeException e) {
            ziel.delete();
            throw e;
        } finally {
            if (quelle != null) quelle.delete();
        }
    }

    private JSONObject videoSichern(JSONObject q) throws IOException, JSONException {
        try {
            return new JSONObject().put("gr", videoFertig().length()).put("id", q.getString("id").startsWith("i") ? "i" + videoHoch(q) : videoAblegen(q));
        } finally {
            videoFertig().delete();
        }
    }

    private MiniServer.Antwort video(String was, JSONObject q) throws IOException, JSONException {
        if (q == null) {
            JSONObject e = videoErgebnis;
            return MiniServer.Antwort.json(e != null ? e.toString() : "{\"p\":" + Video.stand() + "}");
        }
        switch (was) {
            case "abbruch":
                Video.abbrechen();
                return MiniServer.Antwort.json("{}");
            case "rechnen":
                Video.bereit();
                auftrag(() -> videoRechnen(q));
                return MiniServer.Antwort.json("{}");
            case "sichern":
                auftrag(() -> videoSichern(q));
                return MiniServer.Antwort.json("{}");
            case "teilen":
                Video.bereit();
                auftrag(() -> teilenOhne(q.getJSONArray("l"), q.optBoolean("orig")));
                return MiniServer.Antwort.json("{}");
            case "hoch":
                auftrag(() -> Hochladen.einzeln(k, q.getLong("id")));
                return MiniServer.Antwort.json("{}");
            case "fertig": {
                // Erst jetzt wird das neue Video sichtbar, oder es verschwindet wieder, weil das Original bleiben soll
                Uri u = ContentUris.withAppendedId(VIDEOS, q.getLong("id"));
                if (q.getBoolean("ok")) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    r.update(u, v, null, null);
                } else {
                    r.delete(u, null, null);
                }
                return MiniServer.Antwort.json("{}");
            }
            default:
                return null;
        }
    }

    /**
     * Kopien ohne Ort, Kamera und Zeit anlegen und diese teilen. Die Originale bleiben unverändert.
     *
     * @param orig alles unverändert teilen. Nur was allein auf Immich liegt, braucht dann eine Kopie.
     */
    private String teilenOhne(JSONArray l, boolean orig) throws Exception {
        File alle = new File(k.getCacheDir(), "teilen");
        // Die andere App liest vielleicht noch, darum bleiben die Kopien einen Tag liegen
        File[] frueher = alle.listFiles();
        if (frueher != null) for (File d : frueher) {
            if (d.lastModified() > System.currentTimeMillis() - 86_400_000L) continue;
            File[] x = d.listFiles();
            if (x != null) for (File y : x) y.delete();
            d.delete();
        }
        File ordner = new File(alle, String.valueOf(System.currentTimeMillis()));
        if (!ordner.mkdirs()) throw new IOException("Kein Speicherplatz");
        List<Uri> fertig = new ArrayList<>();
        for (int i = 0; i < l.length(); i++) {
            JSONArray z = l.getJSONArray(i);
            String id = z.getString(0);
            boolean video = z.getInt(1) == 1;
            if (orig) {
                if (Video.abgebrochen()) throw new Video.Abgebrochen();
                if (!id.startsWith("i")) {
                    fertig.add(uri(id, java.util.Collections.singletonMap("vid", video ? "1" : "0")));
                    continue;
                }
                String n = z.getString(2).replaceAll("[/\\\\]", "_");
                int p = n.lastIndexOf('.');
                File f = frei(ordner, p > 0 ? n.substring(0, p) : n, p > 0 ? n.substring(p + 1) : video ? "mp4" : "jpg");
                try (OutputStream o = new FileOutputStream(f)) {
                    new Konto(k).immich().laden(id.substring(1), o);
                }
                fertig.add(androidx.core.content.FileProvider.getUriForFile(k, k.getPackageName() + ".teilen", f));
                continue;
            }
            File tmp = null;
            try {
                Uri u;
                if (id.startsWith("i")) {
                    tmp = File.createTempFile("teilen", null, k.getCacheDir());
                    try (OutputStream o = new FileOutputStream(tmp)) {
                        new Konto(k).immich().laden(id.substring(1), o);
                    }
                    u = Uri.fromFile(tmp);
                } else {
                    u = uri(id, java.util.Collections.singletonMap("vid", video ? "1" : "0"));
                }
                if (Video.abgebrochen()) throw new Video.Abgebrochen();
                boolean raw = z.getString(2).matches("(?i).*\\.(dng|cr2|cr3|nef|nrw|arw|raf|orf|rw2|pef|srw)");
                String name = z.getString(2).replaceAll("[/\\\\]", "_").replaceAll("\\.[^.]*$", "");
                fertig.add(androidx.core.content.FileProvider.getUriForFile(k, k.getPackageName() + ".teilen", video ? ohneVideo(u, ordner, name) : ohneBild(u, ordner, name, raw)));
            } finally {
                if (tmp != null) tmp.delete();
            }
        }
        fenster.anfrage("teilen", fertig);
        return "";
    }

    private static File frei(File ordner, String name, String endung) {
        File f = new File(ordner, name + "." + endung);
        for (int i = 2; f.exists(); i++) f = new File(ordner, name + "_" + i + "." + endung);
        return f;
    }

    private File ohneVideo(Uri u, File ordner, String name) throws IOException {
        File f = frei(ordner, name, "mp4");
        Video.ohneAngaben(k, u, f);
        return f;
    }

    private File ohneBild(Uri u, File ordner, String name, boolean raw) throws IOException {
        byte[] b = new byte[12];
        try (InputStream in = r.openInputStream(u)) {
            if (in == null) throw new IOException("Datei nicht lesbar");
            for (int n = 0, g; n < 12 && (g = in.read(b, n, 12 - n)) > 0; ) n += g;
        }
        String art = Angaben.format(b);
        if (art != null) {
            try (InputStream in = r.openInputStream(u)) {
                b = Angaben.ohne(alles(in));
            }
        }
        if (art == null || b == null) {
            // HEIC, RAW und Ähnliches: neu als JPG speichern, dabei fallen alle Angaben weg
            art = "jpg";
            Bitmap m = raw ? rawBild(u, 6400) : dekodiere(u, 6400);
            ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
            m.compress(Bitmap.CompressFormat.JPEG, 95, o);
            m.recycle();
            b = o.toByteArray();
        }
        File f = frei(ordner, name, art);
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
        return f;
    }

    /** Dateien auf dem Handy umbenennen oder in einen anderen Ordner verschieben. Android fragt vorher nach. */
    private MiniServer.Antwort ordnen(String was, JSONObject q) throws Exception {
        if (q == null) return was.equals("liste") ? MiniServer.Antwort.json(ordnerListe()) : null;
        ContentValues v = new ContentValues();
        JSONArray l;
        if (was.equals("name")) {
            String n = q.getString("name");
            if (n.isEmpty() || n.startsWith(".") || n.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")) throw new IOException("Dieser Name geht nicht");
            l = new JSONArray().put(new JSONArray().put(q.getLong("id")).put(q.getInt("vid")));
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, n);
        } else if (was.equals("ort")) {
            String p = q.getString("pfad");
            if (!p.matches("(DCIM|Pictures|Movies)/.*") || p.contains("..")) throw new IOException("In diesen Ordner lässt Android nichts verschieben");
            l = q.getJSONArray("l");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, p);
        } else {
            return null;
        }
        List<Uri> uris = new ArrayList<>();
        for (int i = 0; i < l.length(); i++) uris.add(uri(l.getJSONArray(i).getString(0), java.util.Collections.singletonMap("vid", l.getJSONArray(i).getString(1))));
        if (!fenster.anfrage("schreiben", uris)) return MiniServer.Antwort.json("{\"ok\":false}");
        Konto o = new Konto(k);
        JSONObject stand = o.stand();
        int gut = 0;
        String name = "";
        for (Uri u : uris) {
            try {
                long vorher = geaendert(u);
                if (r.update(u, v, null, null) == 0) continue;
                gut++;
                // Hat Android dabei die Änderungszeit angepasst, ist es trotzdem noch dieselbe Datei wie auf Immich
                String nr = String.valueOf(ContentUris.parseId(u));
                JSONArray s = stand.optJSONArray(nr);
                long nachher = geaendert(u);
                if (s != null && s.optLong(0) == vorher && nachher != vorher) o.merken(nr, nachher, s.getString(1), s.getString(2));
            } catch (RuntimeException e) {
                android.util.Log.w("NachtGalerie", "ordnen", e);
                if (was.equals("name")) throw new IOException("Android hat das Umbenennen nicht erlaubt");
            }
        }
        if (was.equals("name")) {
            if (gut == 0) throw new IOException("Android hat das Umbenennen nicht erlaubt");
            try (Cursor c = r.query(uris.get(0), new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) name = c.getString(0);
            }
        }
        return MiniServer.Antwort.json(new JSONObject().put("ok", true).put("gut", gut).put("nein", uris.size() - gut).put("name", name).toString());
    }

    private long geaendert(Uri u) {
        try (Cursor c = r.query(u, new String[]{MediaStore.MediaColumns.DATE_MODIFIED}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    /** Ordner mit Bildern, in die Android Bilder schreiben lässt, der grösste zuerst: [{pfad, name, n}] */
    private String ordnerListe() throws JSONException {
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        for (Uri u : new Uri[]{BILDER, VIDEOS}) {
            try (Cursor c = r.query(u, new String[]{MediaStore.MediaColumns.RELATIVE_PATH}, null, null, null)) {
                while (c != null && c.moveToNext()) if (c.getString(0) != null && c.getString(0).matches("(DCIM|Pictures|Movies)/.+")) m.merge(c.getString(0), 1, Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        JSONArray o = new JSONArray();
        for (Map.Entry<String, Integer> e : l) {
            String[] t = e.getKey().split("/");
            o.put(new JSONObject().put("pfad", e.getKey()).put("name", t[t.length - 1]).put("n", e.getValue()));
        }
        return o.toString();
    }

    private String videoHoch(JSONObject q) throws IOException, JSONException {
        File d = videoFertig();
        Immich.Oeffner auf = () -> new FileInputStream(d);
        return new Konto(k).immich().hochladen(q.getString("name"), "video/mp4", d.length(), q.getLong("zeit"), System.currentTimeMillis(), Immich.pruefsumme(auf), auf);
    }

    /** Legt das Video noch unsichtbar in den MediaStore, beim Ersetzen in den Ordner des Originals. */
    private long videoAblegen(JSONObject q) throws IOException, JSONException {
        String pfad = null;
        if (q.getBoolean("ersetze")) {
            try (Cursor c = r.query(ContentUris.withAppendedId(VIDEOS, q.getLong("id")), new String[]{MediaStore.MediaColumns.RELATIVE_PATH}, null, null, null)) {
                if (c != null && c.moveToFirst()) pfad = c.getString(0);
            }
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, q.getString("name"));
        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, pfad == null ? Environment.DIRECTORY_MOVIES + "/Nacht Galerie" : pfad);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri ort = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Uri ziel;
        try {
            ziel = r.insert(ort, v);
        } catch (IllegalArgumentException e) {
            // In manche Ordner lässt Android keine Videos schreiben, zum Beispiel in «Download»
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Nacht Galerie");
            ziel = r.insert(ort, v);
        }
        if (ziel == null) throw new IOException("Android hat keinen Speicherplatz bereitgestellt");
        try (InputStream in = new FileInputStream(videoFertig()); OutputStream o = r.openOutputStream(ziel, "w")) {
            if (o == null) throw new IOException("Datei nicht beschreibbar");
            kopiere(in, o);
        } catch (IOException | RuntimeException e) {
            r.delete(ziel, null, null);
            throw e;
        }
        return ContentUris.parseId(ziel);
    }

    private static final Object ABGLEICH = new Object();
    private static final long TAG = 86_400_000L;

    /** Liste nachführen. Einmal am Tag kommt sie im WLAN trotzdem ganz, über mobile Daten einmal in der Woche. Sagt, ob es die ganze war. */
    private boolean abgleich(Konto o, Immich im) throws IOException, JSONException {
        synchronized (ABGLEICH) {
            long seit = System.nanoTime();
            JSONObject merk = new JSONObject(o.p.getString("abgleich", "{}"));
            long her = System.currentTimeMillis() - merk.optLong("ganz");
            boolean ganz = !o.liste().exists() || her < 0 || her > (k.getSystemService(android.net.ConnectivityManager.class).isActiveNetworkMetered() ? 7 * TAG : TAG);
            String neu = im.abgleich(ganz ? "[]" : gemerkt(o.liste(), "[]"), merk, ganz);
            if (neu != null) o.listeSchreiben(neu, seit);
            boolean voll = merk.getBoolean("voll");
            if (voll) merk.put("ganz", System.currentTimeMillis());
            // Tags ändern den Zeitpunkt eines Bilds nicht, darum auch sie ab und zu ganz holen
            if (ganz) o.tagVergessen(null);
            if (o.da()) o.p.edit().putString("abgleich", merk.toString()).apply();
            return voll;
        }
    }

    private MiniServer.Antwort immich(String[] t, Map<String, String> f, InputStream inhalt, boolean post) throws Exception {
        Konto o = new Konto(k);
        String was = t[1];
        if (!post) {
            if (was.equals("konto")) return MiniServer.Antwort.json(konto(o));
            if (was.equals("fortschritt")) return MiniServer.Antwort.json(Hochladen.fortschritt(k, Integer.parseInt(f.getOrDefault("ab", "0"))));
            if (was.equals("stand")) return MiniServer.Antwort.json(o.stand().toString());
            if (was.equals("liste")) {
                if (!o.da() || !o.liste().exists()) return MiniServer.Antwort.json("[]");
                try (InputStream in = new FileInputStream(o.liste())) {
                    return MiniServer.Antwort.bytes("application/json; charset=utf-8", alles(in));
                }
            }
            if (was.equals("personen")) return MiniServer.Antwort.json(gemerkt(o.personen(), "[]"));
            if (was.equals("alben")) return MiniServer.Antwort.json(gemerkt(o.alben(), "{}"));
            if (was.equals("album")) return MiniServer.Antwort.json(gemerkt(o.album(f.get("id")), ""));
            if (was.equals("leute")) return MiniServer.Antwort.json(o.immich().leute());
            if (was.equals("koennen")) return MiniServer.Antwort.json(o.immich().koennen());
            if (was.equals("aehnlich")) return MiniServer.Antwort.json(o.immich().aehnlich(f.get("id").substring(1)));
            if (was.equals("text")) return MiniServer.Antwort.json(o.immich().text(f.get("id").substring(1)));
            if (was.equals("doppelt")) return MiniServer.Antwort.json(o.immich().doppelte());
            if (was.equals("aktiv")) return MiniServer.Antwort.json(o.immich().aktivitaet(f.get("album"), f.get("bild") == null ? null : f.get("bild").substring(1)));
            if (was.equals("stapel")) return MiniServer.Antwort.json(gemerkt(o.stapel(), "[]"));
            if (was.equals("suche")) return MiniServer.Antwort.json(o.immich().suche(f.get("q")));
            return null;
        }
        if (was.equals("sichern")) return MiniServer.Antwort.json(serverSichern(o.immich(), f, inhalt));
        JSONObject q = lesen(inhalt);
        switch (was) {
            case "verbinden": {
                String a = Immich.adresse(q.getString("adresse"));
                String s = q.getString("schluessel").trim();
                int v = o.neu(a, s).testen();
                o.neuAnfangen();
                o.p.edit().putString("adresse", a).putString("schluessel", s).putInt("version", v).remove("fehler").apply();
                break;
            }
            case "trennen":
                o.vergessen();
                Hochladen.planen(k, false);
                break;
            case "einstellen": {
                android.content.SharedPreferences.Editor e = o.p.edit();
                if (q.has("hochladen")) {
                    // Eine Meldung vom letzten Mal sagt nichts mehr über jetzt
                    e.remove("fehler");
                    e.putBoolean("hochladen", q.getBoolean("hochladen"));
                    if (!o.p.contains("seit")) e.putLong("seit", System.currentTimeMillis() / 1000);
                }
                if (q.has("nurWlan")) e.putBoolean("nurWlan", q.getBoolean("nurWlan"));
                if (q.has("alles")) e.putLong("seit", q.getBoolean("alles") ? 0 : System.currentTimeMillis() / 1000);
                if (q.has("ordner")) e.putString("ordner", q.getJSONArray("ordner").toString());
                e.commit();
                Hochladen.planen(k, true);
                break;
            }
            case "jetzt":
                Hochladen.planen(k, true);
                break;
            case "abgleich": {
                Immich im = o.immich();
                boolean voll = abgleich(o, im);
                im.aufraeumen(400_000_000L);
                alben(o, im);
                Offline.nachziehen(k);
                return MiniServer.Antwort.json("{\"voll\":" + voll + "}");
            }
            case "alben": {
                Immich im = o.immich();
                JSONObject erg = q.has("tu") ? im.albumTu(q) : null;
                if (q.optString("tu").equals("weg")) o.album(q.getString("id")).delete();
                return MiniServer.Antwort.json(alben(o, im).put("erg", erg).toString());
            }
            case "doppeltNein":
                o.immich().nichtDoppelt(q.getString("id"));
                break;
            case "uebertragen":
                o.immich().uebertragen(q.getString("alt").substring(1), q.getString("neu").substring(1), false);
                o.tagVergessen(null);
                break;
            case "aktiv":
                o.immich().aktivTu(q);
                break;
            case "stapel": {
                Immich im = o.immich();
                if (q.has("tu")) im.stapelTu(q);
                String s = im.stapel();
                Konto.schreiben(o.stapel(), s);
                return MiniServer.Antwort.json(s);
            }
            case "personen": {
                String s = o.immich().personen();
                Konto.schreiben(o.personen(), s);
                return MiniServer.Antwort.json(s);
            }
            case "person":
                return MiniServer.Antwort.json(o.immich().personBilder(q.getString("id")));
            case "album": {
                String s = o.immich().album(q.getString("id"));
                Konto.schreiben(o.album(q.getString("id")), s);
                return MiniServer.Antwort.json(s);
            }
            case "hoch":
                return MiniServer.Antwort.json(new JSONObject().put("id", Hochladen.einzeln(k, q.getLong("id"))).toString());
            case "papierkorb":
                o.immich().papierkorb(kennungen(q));
                o.weg(kennungen(q), 1);
                break;
            case "zurueckholen":
                o.immich().zurueckholen(kennungen(q));
                o.weg(kennungen(q), 0);
                break;
            case "ersetzt": {
                // Album, Herz und Freigaben gehen auf die neue Fassung über, erst dann kommt die alte in den Papierkorb
                String alt = q.getString("alt").substring(1);
                o.immich().uebertragen(alt, q.getString("neu").substring(1), true);
                o.tagVergessen(null);
                o.immich().papierkorb(java.util.Collections.singletonList(alt));
                o.weg(java.util.Collections.singletonList(alt), 1);
                break;
            }
            case "endgueltig":
                o.weg(o.immich().endgueltig(kennungen(q)), 2);
                break;
            case "verknuepfen":
                return MiniServer.Antwort.json(Hochladen.verknuepfen(k, q.getJSONArray("l")).toString());
            case "gleich":
                return MiniServer.Antwort.json(Hochladen.gleich(k, q.getJSONArray("ids")).toString());
            case "favorit":
                o.immich().favorit(kennungen(q), q.getBoolean("an"));
                o.herzen(q.getJSONArray("ids"), q.getBoolean("an"));
                break;
            case "stichworte":
                synchronized (ABGLEICH) {
                    String l = o.immich().tags(new JSONArray(gemerkt(o.tags(), "[]")));
                    Konto.schreiben(o.tags(), l);
                    return MiniServer.Antwort.json(l);
                }
            case "stichwortVon":
                return MiniServer.Antwort.json(o.immich().tagsVon(kennungen(q)));
            case "stichwortTu":
                synchronized (ABGLEICH) {
                    o.tagVergessen(q.getString("tag"));
                    return MiniServer.Antwort.json(o.immich().tagTu(q.getString("tag"), kennungen(q), q.getBoolean("an")));
                }
            case "laden":
                return MiniServer.Antwort.json(new JSONObject().put("id", aufsHandy(o, q)).toString());
            default:
                return null;
        }
        return MiniServer.Antwort.json(konto(o));
    }

    /** Albenliste holen und merken. Fehlt dem Schlüssel das Recht dazu, steht das in der Liste, damit die App es erklären kann. */
    private static JSONObject alben(Konto o, Immich im) throws IOException, JSONException {
        JSONObject a;
        try {
            a = im.alben();
        } catch (Immich.Fehler e) {
            a = new JSONObject().put("fehler", Immich.klartext(e));
        }
        Konto.schreiben(o.alben(), a.toString());
        return a;
    }

    private static String gemerkt(File f, String sonst) throws IOException {
        if (!f.exists()) return sonst;
        try (InputStream in = new FileInputStream(f)) {
            return Immich.text(in);
        }
    }

    private static String konto(Konto o) throws JSONException {
        JSONObject j = new JSONObject().put("da", o.da());
        if (!o.da()) return j.toString();
        j.put("adresse", o.p.getString("adresse", "").replaceAll("/api$", "")).put("version", o.p.getInt("version", 0))
                .put("hochladen", o.p.getBoolean("hochladen", false)).put("nurWlan", o.p.getBoolean("nurWlan", true)).put("alles", o.p.getLong("seit", 1) == 0)
                .put("anzahl", o.p.getInt("anzahl", 0)).put("zuletzt", o.p.getLong("zuletzt", 0)).put("fehler", o.p.getString("fehler", ""));
        String s = o.p.getString("ordner", null);
        return j.put("ordner", s == null ? new JSONArray().put("Camera").put("Nacht Galerie") : new JSONArray(s)).toString();
    }

    /** Lädt ein Bild oder Video vom Server unverändert auf das Handy. */
    private long aufsHandy(Konto o, JSONObject q) throws IOException, JSONException {
        boolean video = q.getInt("vid") == 1;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, q.getString("name"));
        v.put(MediaStore.MediaColumns.MIME_TYPE, q.getString("mime"));
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, (video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES) + "/Von Immich");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri ziel = r.insert(video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (ziel == null) throw new IOException("Android hat keinen Speicherplatz bereitgestellt");
        String id = q.getString("id").substring(1);
        java.security.MessageDigest summe;
        try (OutputStream out = r.openOutputStream(ziel, "w")) {
            if (out == null) throw new IOException("Datei nicht beschreibbar");
            summe = java.security.MessageDigest.getInstance("SHA-1");
            o.immich().laden(id, new java.security.DigestOutputStream(out, summe));
        } catch (java.security.NoSuchAlgorithmException e) {
            r.delete(ziel, null, null);
            throw new IOException(e);
        } catch (IOException | RuntimeException e) {
            r.delete(ziel, null, null);
            throw e;
        }
        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        r.update(ziel, v, null, null);
        // Gleich merken, dass es dasselbe Bild ist. Sonst stünde es ohne Aufnahmedatum in der Datei doppelt in der Galerie.
        long nr = ContentUris.parseId(ziel);
        try (Cursor c = r.query(ziel, new String[]{MediaStore.MediaColumns.DATE_MODIFIED}, null, null, null)) {
            if (c != null && c.moveToFirst()) o.merken(String.valueOf(nr), c.getLong(0), java.util.Base64.getEncoder().encodeToString(summe.digest()), id);
        }
        return nr;
    }

    /** Bearbeitete Fassung eines Serverbilds als neues Bild zu Immich. Eine frühere Fassung aus dieser App kommt dort in den Papierkorb. */
    private String serverSichern(Immich im, Map<String, String> f, InputStream inhalt) throws IOException, JSONException {
        long zeit = Long.parseLong(f.get("zeit"));
        File tmp = File.createTempFile("bild", ".jpg", k.getCacheDir());
        try {
            byte[] gain = Kern.annehmen(f, inhalt, tmp);
            if (tmp.length() == 0) throw new IOException("Leeres Bild");
            exif(tmp, serverDaten(im, f.get("orig")), zeit, f.get("ort"));
            Boolean hdr = gain == null ? null : (Boolean) Kern.packe(tmp, gain, f.get("gain"));
            Immich.Oeffner auf = () -> new FileInputStream(tmp);
            String id = im.hochladen(f.get("name"), "image/jpeg", tmp.length(), zeit, System.currentTimeMillis(), Immich.pruefsumme(auf), auf);
            String alt = f.get("ersetze");
            if (alt != null && !alt.substring(1).equals(id)) {
                try {
                    im.papierkorb(java.util.Collections.singletonList(alt.substring(1)));
                } catch (IOException e) {
                    // Dann bleiben eben beide Fassungen auf dem Server.
                }
            }
            return new JSONObject().put("id", "i" + id).put("neu", alt == null).put("gr", tmp.length()).put("hdr", hdr).toString();
        } finally {
            tmp.delete();
        }
    }

    private String info(Uri u) throws JSONException {
        JSONObject o = new JSONObject();
        try (InputStream in = r.openInputStream(u)) {
            if (in == null) return "{}";
            ExifInterface e = new ExifInterface(in);
            String[][] felder = {{"make", ExifInterface.TAG_MAKE}, {"model", ExifInterface.TAG_MODEL}, {"iso", ExifInterface.TAG_ISO_SPEED_RATINGS},
                    {"blende", ExifInterface.TAG_F_NUMBER}, {"zeit", ExifInterface.TAG_EXPOSURE_TIME}, {"brennweite", ExifInterface.TAG_FOCAL_LENGTH},
                    {"objektiv", "LensModel"}};
            for (String[] x : felder) {
                String v = e.getAttribute(x[1]);
                if (v != null) o.put(x[0], "brennweite".equals(x[0]) ? String.valueOf(e.getAttributeDouble(x[1], 0)) : v.trim());
            }
        } catch (IOException | RuntimeException e) {
            // Videos und manche Formate haben keine Kameradaten.
        }
        return o.toString();
    }

    /**
     * Speichert das bearbeitete Bild. Das Original wird nie verändert: Es entsteht eine neue Datei,
     * oder eine frühere Bearbeitung aus dieser App wird ersetzt (Parameter "ersetze").
     */
    private String sichern(Map<String, String> f, InputStream inhalt) throws IOException, JSONException {
        long zeit = Long.parseLong(f.get("zeit"));
        boolean gif = String.valueOf(f.get("name")).endsWith(".gif");
        Uri ziel = null;
        boolean neu = true;
        if (f.get("ersetze") != null) {
            Uri alt = ContentUris.withAppendedId(BILDER, Long.parseLong(f.get("ersetze")));
            try (Cursor c = r.query(alt, new String[]{MediaStore.MediaColumns.OWNER_PACKAGE_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && k.getPackageName().equals(c.getString(0))) {
                    ziel = alt;
                    neu = false;
                }
            }
        }
        if (neu) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.get("name"));
            v.put(MediaStore.MediaColumns.MIME_TYPE, gif ? "image/gif" : "image/jpeg");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nacht Galerie");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            ziel = r.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (ziel == null) throw new IOException("Android hat keinen Speicherplatz bereitgestellt");
        }
        // Erst vollständig zwischenspeichern, damit eine alte Bearbeitung bei einem Abbruch heil bleibt.
        File tmp = File.createTempFile("bild", ".jpg", k.getCacheDir());
        Boolean hdr = null;
        try {
            byte[] gain = Kern.annehmen(f, inhalt, tmp);
            if (tmp.length() == 0) throw new IOException("Leeres Bild");
            if (!gif) exif(tmp, handyDaten(f.get("orig")), zeit, f.get("ort"));
            if (gain != null) hdr = Kern.packe(tmp, gain, f.get("gain"));
            // Eine frühere Bearbeitung wird beim Öffnen geleert, darum vorher nachsehen, ob die neue Platz hat
            if (Environment.getExternalStorageDirectory().getUsableSpace() < tmp.length() + 5_000_000) throw new IOException("Zu wenig freier Speicherplatz");
            try (InputStream in = new FileInputStream(tmp); OutputStream o = r.openOutputStream(ziel, "wt")) {
                if (o == null) throw new IOException("Datei nicht beschreibbar");
                kopiere(in, o);
            }
        } catch (IOException | RuntimeException | Error e) {
            if (neu) r.delete(ziel, null, null);
            throw e;
        } finally {
            tmp.delete();
        }
        if (neu) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            r.update(ziel, v, null, null);
        }
        return new JSONObject().put("id", ContentUris.parseId(ziel)).put("neu", neu).put("hdr", hdr).toString();
    }

    /** Aufnahmedatum, Kamera und Ort vom Original übernehmen. */
    /** Kameradaten des Originals auf dem Handy, oder null. */
    private ExifInterface handyDaten(String id) {
        if (id == null || !id.matches("[0-9]+")) return null;
        try (InputStream in = r.openInputStream(ContentUris.withAppendedId(BILDER, Long.parseLong(id)))) {
            return in == null ? null : new ExifInterface(in);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Kameradaten des Originals auf Immich, oder null. Aus einer Datei, weil manche Formate beim Lesen springen. */
    private ExifInterface serverDaten(Immich im, String id) {
        if (id == null || !id.startsWith("i")) return null;
        File t = null;
        try {
            t = File.createTempFile("orig", null, k.getCacheDir());
            try (OutputStream o = new FileOutputStream(t)) {
                im.laden(id.substring(1), o);
            }
            return new ExifInterface(t.getAbsolutePath());
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (t != null) t.delete();
        }
    }

    /** 47.37 als Grad, Minuten und Sekunden, wie es in den Kameradaten steht */
    static String grad(double w) {
        w = Math.abs(w);
        long s = Math.round(w * 360000);
        return s / 360000 + "/1," + s / 6000 % 60 + "/1," + s % 6000 + "/100";
    }

    private static void exif(File ziel, ExifInterface a, long zeit, String ort) {
        try {
            ExifInterface n = new ExifInterface(ziel.getAbsolutePath());
            if (a != null) {
                String[] tags = {ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_F_NUMBER,
                        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
                        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF};
                for (String x : tags) if (a.getAttribute(x) != null) n.setAttribute(x, a.getAttribute(x));
            }
            if (ort != null) {
                double breite = Double.parseDouble(ort.split(",")[0]);
                double laenge = Double.parseDouble(ort.split(",")[1]);
                n.setAttribute(ExifInterface.TAG_GPS_LATITUDE, grad(breite));
                n.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, breite < 0 ? "S" : "N");
                n.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, grad(laenge));
                n.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, laenge < 0 ? "W" : "E");
            }
            String[] d = datum(a == null ? null : a.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), a == null ? null : a.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL), zeit);
            n.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, d[0]);
            n.setAttribute(ExifInterface.TAG_DATETIME, d[0]);
            if (d[1] != null) {
                n.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, d[1]);
                n.setAttribute(ExifInterface.TAG_OFFSET_TIME, d[1]);
            }
            n.setAttribute(ExifInterface.TAG_ORIENTATION, "1");
            n.saveAttributes();
        } catch (IOException | RuntimeException e) {
            // Das Bild selbst ist wichtiger als die Zusatzdaten.
        }
    }

    /**
     * Aufnahmezeit [Datum, Zeitzone] für die bearbeitete Fassung. Sie übernimmt die Angaben des Originals unverändert, auch eine
     * fehlende Zeitzone, damit jedes Programm beide gleich liest. Hat das Original keine Zeit oder wurde sie auf Immich
     * geändert, gilt zeit in der Zeitzone des Handys.
     */
    static String[] datum(String original, String zone, long zeit) {
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", java.util.Locale.ROOT);
        java.time.Instant i = java.time.Instant.ofEpochMilli(zeit);
        try {
            java.time.LocalDateTime o = java.time.LocalDateTime.parse(original.trim(), f);
            // Ohne Zeitzone weicht die Zeit nur um eine ganze Zonenverschiebung ab, in Schritten von 15 Minuten
            long ab = o.toEpochSecond(java.time.ZoneOffset.UTC) - i.getEpochSecond();
            boolean gleich = zone == null ? Math.abs(ab) <= 14 * 3600 && ab % 900 == 0
                    : o.toEpochSecond(java.time.ZoneOffset.of(zone.trim())) == i.getEpochSecond();
            if (gleich) return new String[]{original.trim(), zone == null ? null : zone.trim()};
        } catch (RuntimeException e) {
            // Kein lesbares Datum im Original
        }
        java.time.ZoneOffset z = java.time.ZoneId.systemDefault().getRules().getOffset(i);
        return new String[]{f.format(i.atOffset(z)), z.getTotalSeconds() == 0 ? "+00:00" : z.getId()};
    }

    private boolean tu(String befehl, String text) throws Exception {
        List<Uri> uris = new ArrayList<>();
        JSONArray a = text.isEmpty() ? new JSONArray() : new JSONArray(text);
        for (int i = 0; i < a.length(); i++) {
            JSONArray x = a.getJSONArray(i);
            uris.add(uri(x.getString(0), java.util.Collections.singletonMap("vid", x.getString(1))));
        }
        if ("eigenesWeg".equals(befehl)) {
            // Nur Dateien, die diese App selbst angelegt hat (Rückgängig nach dem Sichern).
            int n = 0;
            for (Uri u : uris) n += r.delete(u, MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?", new String[]{k.getPackageName()});
            return n == uris.size();
        }
        return fenster.anfrage(befehl, uris);
    }

    private File zustandDatei() {
        return new File(k.getFilesDir(), "zustand.json");
    }

    private MiniServer.Antwort zustandLesen() throws IOException {
        File f = zustandDatei();
        if (!f.exists()) return MiniServer.Antwort.json("{}");
        try (InputStream in = new FileInputStream(f)) {
            return MiniServer.Antwort.bytes("application/json; charset=utf-8", alles(in));
        }
    }

    private synchronized MiniServer.Antwort zustandSchreiben(InputStream inhalt) throws IOException, JSONException {
        String s = text(inhalt);
        new JSONObject(s);
        Konto.schreiben(zustandDatei(), s);
        return MiniServer.Antwort.json("{\"ok\":true}");
    }

    private MiniServer.Antwort sicherung(String was, InputStream inhalt, boolean post) throws Exception {
        if (!post) return was.equals("stand") ? MiniServer.Antwort.json(Sicherung.stand(k)) : null;
        if (was.equals("laden")) {
            Uri u = fenster.datei(false, null);
            return MiniServer.Antwort.json(u == null ? "null" : Sicherung.lesen(r, u));
        }
        String s = text(inhalt);
        new JSONObject(s);
        if (was.equals("auto")) {
            Sicherung.automatisch(k, s);
            return MiniServer.Antwort.json("{\"ok\":true}");
        }
        if (!was.equals("speichern")) return null;
        Uri u = fenster.datei(true, Sicherung.name());
        if (u != null) Sicherung.schreiben(r, u, s);
        return MiniServer.Antwort.json("{\"ok\":" + (u != null) + "}");
    }

    private static void kopiere(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536];
        for (int n = in.read(b); n >= 0; n = in.read(b)) out.write(b, 0, n);
    }

    private static byte[] alles(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        kopiere(in, o);
        return o.toByteArray();
    }

    private static String text(InputStream in) throws IOException {
        return new String(alles(in), java.nio.charset.StandardCharsets.UTF_8);
    }
}
