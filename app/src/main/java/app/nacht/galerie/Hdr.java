package app.nacht.galerie;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Erkennt HDR-Fotos und rechnet sie um. Ohne Android-Klassen, damit es sich einzeln testen lässt.
 * HDR gibt es in drei Formen: Ultra-HDR-JPG (normales Bild plus Zusatzbild "Gainmap"), HEIC oder AVIF mit Zusatzbild und PNG mit HLG- oder PQ-Kurve.
 */
final class Hdr {
    static final int KEIN = 0;
    static final int ULTRA = 1;
    static final int PNG = 2;
    /** HEIC oder AVIF mit Zusatzbild. Ob Android es lesen kann, zeigt sich erst beim Öffnen. */
    static final int HEIF = 3;
    /** So viele Bytes vom Anfang genügen, um HDR zu erkennen. */
    static final int ANFANG = 131072;
    private static final byte[] ISO = "urn:iso:std:iso:ts:21496:-1".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] XMP = "ns.adobe.com/hdr-gain-map/1.0/".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FTYP = {'f', 't', 'y', 'p'};
    private static final byte[] TMAP = {'t', 'm', 'a', 'p'};
    private static final byte[] MPF = {'M', 'P', 'F', 0};
    private static final byte[] SIGNATUR = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    private static final Set<String> FARBE = new HashSet<>(Arrays.asList("cICP", "cHRM", "gAMA", "iCCP", "sRGB", "mDCV", "mDCv", "cLLI", "cLLi"));

    private Hdr() {
    }

    static int art(byte[] anfang) {
        if (gainmap(anfang)) return ULTRA;
        if (hat(anfang, 4, 8, FTYP)) return hat(anfang, 8, anfang.length, TMAP) ? HEIF : KEIN;
        try {
            return png(new ByteArrayInputStream(anfang)) != null ? PNG : KEIN;
        } catch (IOException e) {
            return KEIN;
        }
    }

    static byte[] anfang(InputStream in) throws IOException {
        byte[] b = new byte[ANFANG];
        int n = 0;
        while (n < ANFANG) {
            int r = in.read(b, n, ANFANG - n);
            if (r < 0) break;
            n += r;
        }
        return Arrays.copyOf(b, n);
    }

    // ---- JPG ----

    private static boolean gainmap(byte[] b) {
        if (b.length < 4 || b[0] != (byte) 0xFF || b[1] != (byte) 0xD8) return false;
        for (int p = 2; p + 4 <= b.length && b[p] == (byte) 0xFF; ) {
            int m = b[p + 1] & 255;
            if (m == 0xFF) {
                p++;
                continue;
            }
            if (m == 0xDA || m == 0xD9) return false;
            int n = (b[p + 2] & 255) << 8 | b[p + 3] & 255;
            if (n < 2) return false;
            if ((m == 0xE1 || m == 0xE2) && (hat(b, p + 4, p + 2 + n, ISO) || hat(b, p + 4, p + 2 + n, XMP))) return true;
            p += 2 + n;
        }
        return false;
    }

    private static boolean hat(byte[] b, int von, int bis, byte[] was) {
        bis = Math.min(bis, b.length) - was.length;
        suche:
        for (int i = von; i <= bis; i++) {
            for (int k = 0; k < was.length; k++) if (b[i + k] != was[k]) continue suche;
            return true;
        }
        return false;
    }

    /**
     * Nimmt das Zusatzbild aus einem Ultra-HDR-JPG. Das normale Bild bleibt Byte für Byte gleich, nichts wird neu komprimiert.
     * Die Oberfläche (WebView) zeigt solche Dateien je nach Handy sonst schwarz.
     */
    static byte[] ohneGainmap(byte[] b) {
        if (!gainmap(b)) return b;
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
        o.write(b, 0, 2);
        int p = 2;
        while (p + 4 <= b.length && b[p] == (byte) 0xFF) {
            int m = b[p + 1] & 255;
            if (m == 0xFF) {
                p++;
                continue;
            }
            if (m == 0xDA) break;
            int ende = p + 2 + ((b[p + 2] & 255) << 8 | b[p + 3] & 255);
            if (ende > b.length) return b;
            boolean weg = m == 0xE1 && hat(b, p + 4, ende, XMP) || m == 0xE2 && (hat(b, p + 4, Math.min(ende, p + 40), ISO) || hat(b, p + 4, Math.min(ende, p + 8), MPF));
            if (!weg) o.write(b, p, ende - p);
            p = ende;
        }
        // Bilddaten bis zum Ende des ersten Bildes. Dahinter liegt nur noch das Zusatzbild.
        int bis = bildende(b, p);
        o.write(b, p, bis - p);
        return o.toByteArray();
    }

    private static int bildende(byte[] b, int p) {
        while (p + 1 < b.length) {
            if (b[p] != (byte) 0xFF) {
                p++;
                continue;
            }
            int m = b[p + 1] & 255;
            if (m == 0xD9) return p + 2;
            // Füllbyte, Neustartmarken: weiter in den Bilddaten
            if (m == 0 || m >= 0xD0 && m <= 0xD7) p += 2;
            else if (m == 0xFF) p++;
            else if (p + 3 < b.length) p += 2 + Math.max(2, (b[p + 2] & 255) << 8 | b[p + 3] & 255);
            else break;
        }
        return b.length;
    }

    // ---- PNG ----

    static final class Info {
        int breite;
        int hoehe;
        boolean hlg;
        /** 9 = BT.2020, 12 = Display P3, 1 = BT.709 */
        int raum;
        float spitze = 1000;
    }

    /** null, wenn es keine PNG oder keine HDR-PNG ist. Liest nur bis zu den Bilddaten. */
    static Info png(InputStream ein) throws IOException {
        DataInputStream d = new DataInputStream(ein);
        try {
            byte[] s = new byte[8];
            d.readFully(s);
            if (!Arrays.equals(s, SIGNATUR)) return null;
            Info i = new Info();
            byte[] c = null;
            float cll = 0;
            float master = 0;
            while (true) {
                int n = d.readInt();
                String t = typ(d);
                if (n < 0) return null;
                if (t.equals("IDAT") || t.equals("IEND")) break;
                String k = t.toLowerCase(java.util.Locale.ROOT);
                if (t.equals("IHDR") || k.equals("cicp") || k.equals("mdcv") || k.equals("clli")) {
                    if (n > 1024) return null;
                    byte[] w = new byte[n];
                    d.readFully(w);
                    if (t.equals("IHDR") && n >= 13) {
                        i.breite = zahl(w, 0);
                        i.hoehe = zahl(w, 4);
                    } else if (k.equals("cicp") && n >= 4) {
                        c = w;
                    } else if (k.equals("clli") && n >= 8) {
                        cll = zahl(w, 0) * 0.0001f;
                    } else if (k.equals("mdcv") && n >= 24) {
                        master = zahl(w, 16) * 0.0001f;
                    }
                } else {
                    weiter(d, n);
                }
                weiter(d, 4);
            }
            if (c == null || i.breite <= 0 || i.hoehe <= 0 || c[2] != 0 || c[3] != 1 || c[1] != 18 && c[1] != 16) return null;
            i.hlg = c[1] == 18;
            i.raum = c[0] == 11 ? 12 : c[0];
            if (i.raum != 9 && i.raum != 12 && i.raum != 1) return null;
            if (!i.hlg) i.spitze = Math.min(10000, cll >= 250 ? cll : master >= 250 ? master : 1000);
            return i;
        } catch (EOFException e) {
            return null;
        }
    }

    /** Kopiert die PNG ohne Farbangaben. So kommen beim Lesen auf jeder Android-Version die unveränderten Werte an. */
    static void ohneFarbangaben(InputStream ein, OutputStream aus) throws IOException {
        DataInputStream d = new DataInputStream(ein);
        byte[] b = new byte[65536];
        d.readFully(b, 0, 8);
        aus.write(b, 0, 8);
        while (true) {
            int n = d.readInt();
            String t = typ(d);
            if (n < 0) throw new IOException("Die PNG-Datei ist beschädigt");
            if (FARBE.contains(t)) {
                weiter(d, n + 4L);
                continue;
            }
            aus.write(new byte[]{(byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n});
            aus.write(t.getBytes(StandardCharsets.ISO_8859_1));
            for (long rest = n + 4L; rest > 0; ) {
                int r = d.read(b, 0, (int) Math.min(b.length, rest));
                if (r < 0) throw new EOFException("Die PNG-Datei ist abgeschnitten");
                aus.write(b, 0, r);
                rest -= r;
            }
            if (t.equals("IEND")) return;
        }
    }

    private static String typ(DataInputStream d) throws IOException {
        byte[] t = new byte[4];
        d.readFully(t);
        return new String(t, StandardCharsets.ISO_8859_1);
    }

    private static int zahl(byte[] b, int o) {
        return (b[o] & 255) << 24 | (b[o + 1] & 255) << 16 | (b[o + 2] & 255) << 8 | b[o + 3] & 255;
    }

    private static void weiter(DataInputStream d, long n) throws IOException {
        while (n > 0) {
            long s = d.skip(n);
            if (s <= 0) {
                if (d.read() < 0) throw new EOFException();
                s = 1;
            }
            n -= s;
        }
    }

    // ---- Umrechnen ----

    /**
     * Macht aus HLG- oder PQ-Werten ein normales Bild (Display P3) und dazu die Verstärkung bis HDR.
     * Alle drei Farben werden gleich stark abgedunkelt, darum bleibt der Farbton gleich.
     */
    static final class Umrechner {
        private static final int N = 4096;
        private static final double KNIE = .6;
        private static final double WEISS = 203;
        final float max;
        private final boolean hlg;
        private final float[] linear = new float[1024];
        private final float[] hell;
        private final float[] m;
        private final float[] ootf = new float[N + 1];
        private final float[] dunkler = new float[N + 1];
        private final int[] gain = new int[N + 1];
        private final int[] srgb = new int[N + 1];

        Umrechner(Info i) {
            hlg = i.hlg;
            max = (float) (i.spitze / WEISS);
            hell = i.raum == 9 ? new float[]{.2627f, .6780f, .0593f} : i.raum == 12 ? new float[]{.2290f, .6917f, .0793f} : new float[]{.2126f, .7152f, .0722f};
            m = i.raum == 9 ? new float[]{1.34358f, -.28218f, -.06140f, -.06530f, 1.07579f, -.01049f, .00282f, -.01960f, 1.01678f}
                    : i.raum == 12 ? new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1} : new float[]{.82246f, .17754f, 0, .03319f, .96681f, 0, .01708f, .07240f, .91052f};
            for (int k = 0; k < 1024; k++) {
                double e = k / 1023.0;
                if (hlg) {
                    linear[k] = (float) (e <= .5 ? e * e / 3 : (Math.exp((e - .55991073) / .17883277) + .28466892) / 12);
                } else {
                    double p = Math.pow(e, 1 / 78.84375);
                    linear[k] = (float) (10000 * Math.pow(Math.max(p - .8359375, 0) / (18.8515625 - 18.6875 * p), 1 / .1593017578125) / WEISS);
                }
            }
            for (int k = 0; k <= N; k++) {
                double q = (double) k / N * k / N;
                ootf[k] = (float) (1000 / WEISS * Math.pow(q, .2));
                double v = q * max;
                double a = v <= KNIE ? 1 : (KNIE + (1 - KNIE) * (1 - Math.exp(-(v - KNIE) / (1 - KNIE)))) / v;
                dunkler[k] = (float) a;
                gain[k] = (int) Math.max(0, Math.min(255, Math.round(Math.log(1 / a) / Math.log(max) * 255)));
                srgb[k] = (int) Math.round((q <= .0031308 ? 12.92 * q : 1.055 * Math.pow(q, 1 / 2.4) - .055) * 255);
            }
        }

        /** ein: R | G&lt;&lt;10 | B&lt;&lt;20. bild: Speicherfolge R, G, B, A. staerke: 0 bis 255. */
        void zeile(int[] ein, int[] bild, int[] staerke, int n) {
            float kehr = 1 / max;
            for (int i = 0; i < n; i++) {
                int p = ein[i];
                float r = linear[p & 1023];
                float g = linear[p >>> 10 & 1023];
                float b = linear[p >>> 20 & 1023];
                if (hlg) {
                    float s = ootf[Math.min(N, (int) (Math.sqrt(r * hell[0] + g * hell[1] + b * hell[2]) * N + .5))];
                    r *= s;
                    g *= s;
                    b *= s;
                }
                float x = Math.max(0, m[0] * r + m[1] * g + m[2] * b);
                float y = Math.max(0, m[3] * r + m[4] * g + m[5] * b);
                float z = Math.max(0, m[6] * r + m[7] * g + m[8] * b);
                int k = Math.min(N, (int) (Math.sqrt(Math.max(x, Math.max(y, z)) * kehr) * N + .5));
                float f = dunkler[k];
                staerke[i] = gain[k];
                bild[i] = 0xFF000000 | wert(z * f) << 16 | wert(y * f) << 8 | wert(x * f);
            }
        }

        private int wert(float v) {
            return srgb[v >= 1 ? N : (int) (Math.sqrt(v) * N + .5)];
        }

        static int von8(int argb) {
            return zehn(argb >>> 16 & 255) | zehn(argb >>> 8 & 255) << 10 | zehn(argb & 255) << 20;
        }

        private static int zehn(int v) {
            return (v * 1023 + 127) / 255;
        }

        static int mittel(int a, int b, int c, int d) {
            int o = 0;
            for (int s = 0; s <= 20; s += 10) o |= ((a >>> s & 1023) + (b >>> s & 1023) + (c >>> s & 1023) + (d >>> s & 1023) + 2 >> 2) << s;
            return o;
        }
    }
}
