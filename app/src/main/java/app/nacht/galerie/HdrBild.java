package app.nacht.galerie;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.ColorSpace;
import android.graphics.Gainmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.os.Build;
import android.util.Size;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Ein HDR-Foto aus einer Datei: das Bild zum Anzeigen und auf Wunsch scharfe Ausschnitte. */
final class HdrBild {
    /** Android kann HDR-Fotos ab Version 14 anzeigen. */
    static final boolean GEHT = Build.VERSION.SDK_INT >= 34;
    final Bitmap bild;
    /** Maße der Datei, vor dem Drehen nach {@link #drehung}. */
    final int breite;
    final int hoehe;
    /** Drehvermerk der Kamera, 1 bis 8. */
    final int drehung;
    private final File datei;
    private final Hdr.Info info;
    private BitmapRegionDecoder teile;
    private boolean zu;

    private HdrBild(Bitmap bild, int breite, int hoehe, int drehung, File datei, Hdr.Info info) {
        this.bild = bild;
        this.breite = breite;
        this.hoehe = hoehe;
        this.drehung = drehung;
        this.datei = datei;
        this.info = info;
    }

    boolean quer() {
        return drehung >= 5;
    }

    /**
     * @param ablage Ordner für die bereinigte Fassung einer HDR-PNG
     * @return null, wenn das Foto kein HDR enthält
     */
    static HdrBild lade(File f, int kante, File ablage) throws IOException {
        Hdr.Info info;
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) {
            info = Hdr.png(in);
        }
        if (info != null) {
            File roh = bereinigt(f, ablage);
            return new HdrBild(png(roh, info, kante, GEHT), info.breite, info.hoehe, 1, roh, info);
        }
        if (!GEHT) return null;
        int art;
        try (InputStream in = new FileInputStream(f)) {
            art = Hdr.art(Hdr.anfang(in));
        }
        // Die meisten Fotos haben kein HDR, die gar nicht erst öffnen
        if (art == Hdr.KEIN) return null;
        if (art == Hdr.HEIF) return heif(ImageDecoder.createSource(f));
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        int w = o.outWidth;
        int h = o.outHeight;
        Bitmap b = lies(f, stufe(w, h, kante), Bitmap.Config.ARGB_8888);
        if (b == null || !mitGainmap(b)) return null;
        return new HdrBild(b, w, h, new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1), f, null);
    }

    /**
     * HEIC und AVIF dreht Android beim Lesen selbst richtig. Ausschnitte nachladen geht damit nicht verlässlich, darum gleich etwas grösser.
     *
     * @return null, wenn kein HDR dabei ist
     */
    @TargetApi(34)
    static HdrBild heif(ImageDecoder.Source q) throws IOException {
        int[] g = new int[2];
        Bitmap b = ImageDecoder.decodeBitmap(q, (d, i, s) -> {
            Size z = i.getSize();
            g[0] = z.getWidth();
            g[1] = z.getHeight();
            float m = Math.min(1, 4096f / Math.max(g[0], g[1]));
            if (m < 1) d.setTargetSize(Math.max(1, Math.round(g[0] * m)), Math.max(1, Math.round(g[1] * m)));
        });
        if (b.hasGainmap()) return new HdrBild(b, g[0], g[1], 1, null, null);
        b.recycle();
        return null;
    }

    /**
     * Fertiges Bild aus dem Editor.
     *
     * @param a Angaben zur Gainmap wie im Paket des Rechenkerns, in Blendenstufen
     */
    @TargetApi(34)
    static HdrBild fertig(Bitmap bild, Bitmap karte, JSONObject a) throws JSONException {
        float[] min = stufen(a.getJSONArray("min"));
        float[] max = stufen(a.getJSONArray("max"));
        float[] gamma = liste(a.getJSONArray("gamma"));
        float[] sdr = liste(a.getJSONArray("versatzSdr"));
        float[] hdr = liste(a.getJSONArray("versatzHdr"));
        Gainmap g = new Gainmap(karte);
        g.setRatioMin(min[0], min[1], min[2]);
        g.setRatioMax(max[0], max[1], max[2]);
        g.setGamma(gamma[0], gamma[1], gamma[2]);
        g.setEpsilonSdr(sdr[0], sdr[1], sdr[2]);
        g.setEpsilonHdr(hdr[0], hdr[1], hdr[2]);
        // Unter 1 nimmt Android nicht an
        float von = Math.max(1, verhaeltnis(a.getDouble("kapMin")));
        g.setMinDisplayRatioForHdrTransition(von);
        g.setDisplayRatioForFullHdr(Math.max(von, verhaeltnis(a.getDouble("kapMax"))));
        bild.setGainmap(g);
        return new HdrBild(bild, bild.getWidth(), bild.getHeight(), 1, null, null);
    }

    private static float verhaeltnis(double stufe) {
        return (float) Math.pow(2, stufe);
    }

    private static float[] stufen(JSONArray a) throws JSONException {
        float[] f = liste(a);
        for (int i = 0; i < 3; i++) f[i] = verhaeltnis(f[i]);
        return f;
    }

    private static float[] liste(JSONArray a) throws JSONException {
        return new float[]{(float) a.getDouble(0), (float) a.getDouble(1), (float) a.getDouble(2)};
    }

    /** Speicher sofort freigeben, das Bild darf auf keiner Fläche mehr liegen. */
    @TargetApi(34)
    void freigeben() {
        Gainmap g = bild.isRecycled() ? null : bild.getGainmap();
        bild.recycle();
        if (g != null) g.getGainmapContents().recycle();
    }

    /** HDR-PNG als normales Bild mit richtigen Farben, für Raster und Editor. */
    static Bitmap normal(File f, Hdr.Info info, int kante, File ablage) throws IOException {
        ablage.mkdirs();
        File roh = File.createTempFile("neu", null, ablage);
        Bitmap b;
        try {
            bereinige(f, roh);
            // Grösser lesen und dann genau verkleinern, sonst bliebe manchmal nur die halbe Kante
            b = png(roh, info, Math.max(kante, Math.min(2 * kante - 1, 6400)), false);
        } finally {
            roh.delete();
        }
        float m = (float) kante / Math.max(b.getWidth(), b.getHeight());
        if (m >= 1) return b;
        Bitmap k = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * m)), Math.max(1, Math.round(b.getHeight() * m)), true);
        if (k != b) b.recycle();
        return k;
    }

    /** Bleibt für scharfe Ausschnitte liegen. */
    private static File bereinigt(File f, File ablage) throws IOException {
        ablage.mkdirs();
        // Beim Benutzen ändert sich das Datum der Dateien in der Ablage, dort steckt der Stand schon im Namen
        String was = ablage.equals(f.getParentFile()) ? f.getName() : f.getPath() + f.lastModified();
        File z = new File(ablage, "ohne-" + Integer.toHexString(was.hashCode()) + "-" + f.length() + ".png");
        if (z.length() > 0) {
            z.setLastModified(System.currentTimeMillis());
            return z;
        }
        File t = File.createTempFile("neu", null, ablage);
        try {
            bereinige(f, t);
            if (!t.renameTo(z)) throw new IOException("Der Zwischenspeicher ist voll");
        } finally {
            t.delete();
        }
        Medien.platzMachen(ablage, z);
        return z;
    }

    private static void bereinige(File von, File nach) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(von), 65536); OutputStream out = new BufferedOutputStream(new FileOutputStream(nach), 65536)) {
            Hdr.ohneFarbangaben(in, out);
        }
    }

    @TargetApi(34)
    private static boolean mitGainmap(Bitmap b) {
        return b.hasGainmap();
    }

    private static int stufe(int w, int h, int kante) {
        int s = 1;
        while (Math.max(w, h) / s > kante) s *= 2;
        return s;
    }

    private static Bitmap lies(File f, int stufe, Bitmap.Config art) throws IOException {
        while (true) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = stufe;
                o.inPreferredConfig = art;
                return BitmapFactory.decodeFile(f.getPath(), o);
            } catch (OutOfMemoryError e) {
                if (stufe >= 32) throw new IOException("Dafür reicht der Speicher nicht");
                stufe *= 2;
            }
        }
    }

    private static Bitmap.Config zehnBit() {
        return Build.VERSION.SDK_INT >= 33 ? Bitmap.Config.RGBA_1010102 : Bitmap.Config.ARGB_8888;
    }

    private static Bitmap png(File f, Hdr.Info i, int kante, boolean gain) throws IOException {
        int s = stufe(i.breite, i.hoehe, kante);
        // Android lässt beim Verkleinern Punkte aus. Doppelt so gross lesen und mitteln gibt ein ruhigeres Bild.
        boolean halb = s >= 2 && (long) i.breite * i.hoehe / (s / 2) / (s / 2) <= (gain ? 45_000_000L : 20_000_000L);
        Bitmap b = lies(f, halb ? s / 2 : s, zehnBit());
        if (b == null) throw new IOException("Die PNG-Datei ist beschädigt");
        return rechne(b, i, halb, gain);
    }

    private static Bitmap rechne(Bitmap roh, Hdr.Info info, boolean halb, boolean mitGain) {
        Hdr.Umrechner u = new Hdr.Umrechner(info);
        int w0 = roh.getWidth();
        int f = halb ? 2 : 1;
        int w = w0 / f;
        int h = roh.getHeight() / f;
        IntBuffer quelle = null;
        int schritt = roh.getRowBytes() / 4;
        if (Build.VERSION.SDK_INT >= 33 && roh.getConfig() == Bitmap.Config.RGBA_1010102) {
            ByteBuffer q = ByteBuffer.allocateDirect(roh.getRowBytes() * roh.getHeight()).order(ByteOrder.nativeOrder());
            roh.copyPixelsToBuffer(q);
            q.rewind();
            quelle = q.asIntBuffer();
        }
        int gw = (w + 1) / 2;
        int gh = (h + 1) / 2;
        ByteBuffer basis = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        IntBuffer bi = basis.asIntBuffer();
        ByteBuffer karte = ByteBuffer.allocateDirect(gw * gh * 4).order(ByteOrder.nativeOrder());
        IntBuffer ki = karte.asIntBuffer();
        int[] a = new int[w0];
        int[] b = new int[w0];
        int[] z = new int[w];
        int[] aus = new int[w];
        int[] g = new int[w];
        int[] summe = new int[gw];
        int[] zahl = new int[gw];
        for (int y = 0; y < h; y++) {
            zeile(roh, quelle, schritt, y * f, a, w0);
            int[] q = a;
            if (halb) {
                zeile(roh, quelle, schritt, y * 2 + 1, b, w0);
                for (int x = 0; x < w; x++) z[x] = Hdr.Umrechner.mittel(a[2 * x], a[2 * x + 1], b[2 * x], b[2 * x + 1]);
                q = z;
            }
            u.zeile(q, aus, g, w);
            bi.put(aus, 0, w);
            for (int x = 0; x < w; x++) {
                summe[x / 2] += g[x];
                zahl[x / 2]++;
            }
            if (y % 2 == 1 || y == h - 1) {
                for (int x = 0; x < gw; x++) {
                    int v = summe[x] / zahl[x];
                    ki.put(0xFF000000 | v << 16 | v << 8 | v);
                    summe[x] = 0;
                    zahl[x] = 0;
                }
            }
        }
        roh.recycle();
        Bitmap bild = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, false, ColorSpace.get(ColorSpace.Named.DISPLAY_P3));
        bild.copyPixelsFromBuffer(basis);
        if (mitGain) {
            Bitmap k = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888, false);
            k.copyPixelsFromBuffer(karte);
            gainmapAn(bild, k, u.max);
        }
        return bild;
    }

    private static void zeile(Bitmap roh, IntBuffer quelle, int schritt, int y, int[] ziel, int n) {
        if (quelle != null) {
            quelle.position(y * schritt);
            quelle.get(ziel, 0, n);
        } else {
            roh.getPixels(ziel, 0, n, 0, y, n, 1);
            for (int i = 0; i < n; i++) ziel[i] = Hdr.Umrechner.von8(ziel[i]);
        }
    }

    @TargetApi(34)
    private static void gainmapAn(Bitmap bild, Bitmap karte, float max) {
        Gainmap g = new Gainmap(karte);
        g.setRatioMin(1, 1, 1);
        g.setRatioMax(max, max, max);
        g.setGamma(1, 1, 1);
        g.setEpsilonSdr(0, 0, 0);
        g.setEpsilonHdr(0, 0, 0);
        g.setMinDisplayRatioForHdrTransition(1);
        g.setDisplayRatioForFullHdr(max);
        bild.setGainmap(g);
    }

    /** Scharfer Ausschnitt in Dateikoordinaten. Läuft im Hintergrund, nie zwei gleichzeitig. */
    @TargetApi(34)
    synchronized Bitmap ausschnitt(Rect r, int stufe) {
        if (zu || datei == null) return null;
        try {
            if (teile == null) teile = BitmapRegionDecoder.newInstance(datei.getPath());
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = stufe;
            if (info != null) o.inPreferredConfig = zehnBit();
            Bitmap b = teile.decodeRegion(r, o);
            return b == null || info == null ? b : rechne(b, info, false, true);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    synchronized void schliessen() {
        zu = true;
        if (teile != null) teile.recycle();
        teile = null;
    }

    /** Dateikoordinaten nach aufrechtem Bild. */
    void aufrichten(Matrix m) {
        float w = breite;
        float h = hoehe;
        switch (drehung) {
            case 2: m.postScale(-1, 1); m.postTranslate(w, 0); break;
            case 3: m.postRotate(180); m.postTranslate(w, h); break;
            case 4: m.postScale(1, -1); m.postTranslate(0, h); break;
            case 5: m.postRotate(90); m.postScale(-1, 1); break;
            case 6: m.postRotate(90); m.postTranslate(h, 0); break;
            case 7: m.postRotate(-90); m.postScale(-1, 1); m.postTranslate(h, w); break;
            case 8: m.postRotate(-90); m.postTranslate(0, w); break;
            default:
        }
    }
}
