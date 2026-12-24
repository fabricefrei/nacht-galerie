package app.nacht.galerie;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Entfernt Ort, Kamera, Zeit und alle anderen Zusatzdaten aus Bildern, ohne sie neu zu rechnen. Ohne Android-Klassen, damit es sich einzeln testen lässt. */
final class Angaben {
    private Angaben() {
    }

    /** Dateiendung des Formats, das ohne() beherrscht, oder null. */
    static String format(byte[] b) {
        if (b.length > 3 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xD8) return "jpg";
        if (hat(b, 1, "PNG")) return "png";
        if (hat(b, 0, "RIFF") && hat(b, 8, "WEBP")) return "webp";
        return hat(b, 0, "GIF8") ? "gif" : null;
    }

    /** Das Bild ohne Zusatzdaten, oder null, wenn das Format unbekannt oder die Datei beschädigt ist. */
    static byte[] ohne(byte[] b) {
        String f = format(b);
        if (f == null) return null;
        try {
            return f.equals("jpg") ? jpg(b) : f.equals("png") ? png(b) : f.equals("webp") ? webp(b) : b;
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean hat(byte[] b, int p, String s) {
        byte[] t = s.getBytes(StandardCharsets.ISO_8859_1);
        return b.length >= p + t.length && Arrays.equals(Arrays.copyOfRange(b, p, p + t.length), t);
    }

    /**
     * Behält nur, was zum Bild selbst gehört, dazu Farbprofil und Drehung. Alles nach dem Ende des Bilds fällt weg:
     * Dort hängen bewegte Fotos und Zusatzbilder, oft mit eigenen Ortsangaben.
     */
    private static byte[] jpg(byte[] b) {
        ByteArrayOutputStream kopf = new ByteArrayOutputStream();
        ByteArrayOutputStream rest = new ByteArrayOutputStream(b.length);
        int drehung = 1;
        int p = 2;
        while (true) {
            if ((b[p] & 255) != 0xFF) throw new IllegalArgumentException();
            while ((b[p + 1] & 255) == 0xFF) p++;
            int m = b[p + 1] & 255;
            if (m == 0xD9) break;
            int n = 2 + zwei(b, p + 2);
            if (n < 4 || p + n > b.length) throw new IllegalArgumentException();
            boolean zusatz = m >= 0xE0 && m <= 0xEF || m == 0xFE;
            if (m == 0xE1 && hat(b, p + 4, "Exif")) drehung = drehung(b, p + 10, p + n);
            if (m == 0xE0 && hat(b, p + 4, "JFIF")) kopf.write(b, p, n);
            else if (!zusatz || m == 0xE2 && hat(b, p + 4, "ICC_PROFILE") || m == 0xEE && hat(b, p + 4, "Adobe")) rest.write(b, p, n);
            p += n;
            if (m != 0xDA) continue;
            // Bilddaten bis zum nächsten Abschnitt. FF00 und FFD0 bis FFD7 gehören dazu.
            int a = p;
            while (p + 1 < b.length && ((b[p] & 255) != 0xFF || b[p + 1] == 0 || (b[p + 1] & 255) >= 0xD0 && (b[p + 1] & 255) <= 0xD7)) p++;
            if (p + 1 >= b.length) {
                // Abgeschnittene Datei: zeigen, was da ist
                rest.write(b, a, b.length - a);
                break;
            }
            rest.write(b, a, p - a);
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream(rest.size() + 64);
        o.write(0xFF);
        o.write(0xD8);
        o.write(kopf.toByteArray(), 0, kopf.size());
        if (drehung > 1) {
            byte[] e = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) drehung, 0, 0, 0, 0, 0, 0};
            o.write(e, 0, e.length);
        }
        o.write(rest.toByteArray(), 0, rest.size());
        o.write(0xFF);
        o.write(0xD9);
        return o.toByteArray();
    }

    private static int zwei(byte[] b, int p) {
        return (b[p] & 255) << 8 | b[p + 1] & 255;
    }

    /** Drehvermerk 1 bis 8 aus den Exif-Daten zwischen a und ende. */
    private static int drehung(byte[] b, int a, int ende) {
        try {
            java.nio.ByteBuffer d = java.nio.ByteBuffer.wrap(b, a, ende - a).slice();
            d.order(d.get(0) == 'I' ? java.nio.ByteOrder.LITTLE_ENDIAN : java.nio.ByteOrder.BIG_ENDIAN);
            int i = d.getInt(4);
            for (int k = 0, n = d.getShort(i) & 0xFFFF; k < n; k++) {
                int q = i + 2 + k * 12;
                if ((d.getShort(q) & 0xFFFF) != 0x112) continue;
                int o = d.getShort(q + 8);
                return o >= 1 && o <= 8 ? o : 1;
            }
        } catch (IndexOutOfBoundsException e) {
            // Beschädigte Zusatzdaten
        }
        return 1;
    }

    private static byte[] png(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
        o.write(b, 0, 8);
        for (int p = 8; p + 12 <= b.length; ) {
            int n = java.nio.ByteBuffer.wrap(b).getInt(p);
            if (n < 0 || p + 12L + n > b.length) throw new IllegalArgumentException();
            String t = new String(b, p + 4, 4, StandardCharsets.ISO_8859_1);
            if (!t.matches("eXIf|tEXt|zTXt|iTXt|tIME")) o.write(b, p, n + 12);
            p += n + 12;
            if (t.equals("IEND")) return o.toByteArray();
        }
        throw new IllegalArgumentException();
    }

    private static byte[] webp(byte[] b) {
        java.nio.ByteBuffer d = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
        o.write(b, 0, 12);
        int ende = (int) Math.min(b.length, 8L + (d.getInt(4) & 0xFFFFFFFFL));
        for (int p = 12; p + 8 <= ende; ) {
            int n = d.getInt(p + 4);
            if (n < 0 || p + 8L + n > b.length) throw new IllegalArgumentException();
            int g = Math.min(8 + n + (n & 1), b.length - p);
            if (hat(b, p, "VP8X")) {
                byte[] x = Arrays.copyOfRange(b, p, p + g);
                x[8] &= ~0x0C;
                o.write(x, 0, g);
            } else if (!hat(b, p, "EXIF") && !hat(b, p, "XMP ")) {
                o.write(b, p, g);
            }
            p += g;
        }
        byte[] e = o.toByteArray();
        java.nio.ByteBuffer.wrap(e).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(4, e.length - 8);
        return e;
    }
}
