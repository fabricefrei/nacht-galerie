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
     * Behält nur, was zum Bild selbst gehört, dazu Farbprofil, Drehung und das HDR-Zusatzbild. Alles andere nach dem Ende des Bilds
     * fällt weg: Dort hängen bewegte Fotos und weitere Bilder, oft mit eigenen Ortsangaben.
     */
    private static byte[] jpg(byte[] b) {
        Teil t = teil(b, 0);
        Teil z = t.hdr() ? zusatzbild(b, t.ende) : null;
        if (z == null) return zusammen(t, null, null, null);
        // Von den Angaben zum Zusatzbild bleiben nur die Zahlen, neu geschrieben
        byte[] bild = zusammen(z, z.xmp == null ? null : werte(z.xmp), z.iso, null);
        byte[] xmp = verzeichnis(bild.length, t.xmp != null);
        int laenge = zusammen(t, xmp, t.iso, new byte[MPF]).length;
        int vorher = 2 + t.kopf.size() + (t.drehung > 1 ? 36 : 0) + xmp.length + (t.iso == null ? 0 : t.iso.length);
        byte[] haupt = zusammen(t, xmp, t.iso, mpf(laenge, bild.length, vorher + 8));
        byte[] o = Arrays.copyOf(haupt, haupt.length + bild.length);
        System.arraycopy(bild, 0, o, haupt.length, bild.length);
        return o;
    }

    private static final String XMP = "http://ns.adobe.com/xap/1.0/\0";
    private static final String HDR = "http://ns.adobe.com/hdr-gain-map/1.0/";
    private static final String ISO = "urn:iso:std:iso:ts:21496:-1\0";
    /** Länge des Abschnitts, der auf das Zusatzbild zeigt. */
    private static final int MPF = 90;

    /** Ein JPG aus der Datei, schon ohne Zusatzdaten. */
    private static final class Teil {
        final ByteArrayOutputStream kopf = new ByteArrayOutputStream();
        final ByteArrayOutputStream rest = new ByteArrayOutputStream();
        int drehung = 1;
        /** Stelle nach dem Bild. */
        int ende;
        /** Beschreibung des HDR-Zusatzbilds als Text oder als Abschnitt nach ISO 21496-1, sonst null. */
        String xmp;
        byte[] iso;

        boolean hdr() {
            return xmp != null || iso != null;
        }
    }

    private static Teil teil(byte[] b, int start) {
        Teil t = new Teil();
        int p = start + 2;
        while (true) {
            if ((b[p] & 255) != 0xFF) throw new IllegalArgumentException();
            while ((b[p + 1] & 255) == 0xFF) p++;
            int m = b[p + 1] & 255;
            if (m == 0xD9) {
                t.ende = p + 2;
                return t;
            }
            int n = 2 + zwei(b, p + 2);
            if (n < 4 || p + n > b.length) throw new IllegalArgumentException();
            boolean zusatz = m >= 0xE0 && m <= 0xEF || m == 0xFE;
            if (m == 0xE1 && hat(b, p + 4, "Exif")) t.drehung = drehung(b, p + 10, p + n);
            if (m == 0xE1 && t.xmp == null && hat(b, p + 4, XMP)) {
                String x = new String(b, p + 4, n - 4, StandardCharsets.UTF_8);
                if (x.contains(HDR)) t.xmp = x;
            }
            if (m == 0xE2 && t.iso == null && hat(b, p + 4, ISO)) t.iso = Arrays.copyOfRange(b, p, p + n);
            if (m == 0xE0 && hat(b, p + 4, "JFIF")) t.kopf.write(b, p, n);
            else if (!zusatz || m == 0xE2 && hat(b, p + 4, "ICC_PROFILE") || m == 0xEE && hat(b, p + 4, "Adobe")) t.rest.write(b, p, n);
            p += n;
            if (m != 0xDA) continue;
            // Bilddaten bis zum nächsten Abschnitt. FF00 und FFD0 bis FFD7 gehören dazu.
            int a = p;
            while (p + 1 < b.length && ((b[p] & 255) != 0xFF || b[p + 1] == 0 || (b[p + 1] & 255) >= 0xD0 && (b[p + 1] & 255) <= 0xD7)) p++;
            if (p + 1 >= b.length) {
                // Abgeschnittene Datei: zeigen, was da ist
                t.rest.write(b, a, b.length - a);
                t.ende = b.length;
                return t;
            }
            t.rest.write(b, a, p - a);
        }
    }

    private static byte[] zusammen(Teil t, byte[] xmp, byte[] iso, byte[] mpf) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(t.rest.size() + 2048);
        o.write(0xFF);
        o.write(0xD8);
        o.write(t.kopf.toByteArray(), 0, t.kopf.size());
        if (t.drehung > 1) {
            byte[] e = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) t.drehung, 0, 0, 0, 0, 0, 0};
            o.write(e, 0, e.length);
        }
        for (byte[] x : new byte[][]{xmp, iso, mpf}) if (x != null) o.write(x, 0, x.length);
        o.write(t.rest.toByteArray(), 0, t.rest.size());
        o.write(0xFF);
        o.write(0xD9);
        return o.toByteArray();
    }

    // ---- HDR-Zusatzbild (Ultra HDR) ----

    /** Das erste angehängte JPG, das sich als HDR-Zusatzbild ausweist, oder null. */
    private static Teil zusatzbild(byte[] b, int von) {
        for (int p = von; p + 4 < b.length; p++) {
            if ((b[p] & 255) != 0xFF || (b[p + 1] & 255) != 0xD8 || (b[p + 2] & 255) != 0xFF) continue;
            try {
                Teil t = teil(b, p);
                if (t.xmp != null && !t.xmp.contains("GainMapMax")) t.xmp = null;
                if (t.hdr()) return t;
                p = t.ende - 1;
            } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
                // Kein ganzes JPG, weitersuchen
            }
        }
        return null;
    }

    private static byte[] werte(String xmp) {
        StringBuilder a = new StringBuilder();
        StringBuilder l = new StringBuilder();
        for (String k : new String[]{"Version", "GainMapMin", "GainMapMax", "Gamma", "OffsetSDR", "OffsetHDR", "HDRCapacityMin", "HDRCapacityMax", "BaseRenditionIsHDR"}) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("hdrgm:" + k + "\\s*=\\s*[\"']([-+.0-9eE]+|True|False)[\"']").matcher(xmp);
            if (m.find()) {
                a.append(" hdrgm:").append(k).append("=\"").append(m.group(1)).append('"');
                continue;
            }
            // Je Farbe ein eigener Wert, oder ein einzelner als Element
            m = java.util.regex.Pattern.compile("<hdrgm:" + k + "\\s*>(.*?)</hdrgm:" + k + "\\s*>", java.util.regex.Pattern.DOTALL).matcher(xmp);
            if (!m.find()) continue;
            StringBuilder w = new StringBuilder();
            int n = 0;
            String erster = "";
            java.util.regex.Matcher z = java.util.regex.Pattern.compile("(?:^|>)\\s*([-+.0-9eE]+|True|False)\\s*(?:<|$)").matcher(m.group(1));
            for (int p = 0; z.find(p); p = z.end(1)) {
                if (n++ == 0) erster = z.group(1);
                w.append("<rdf:li>").append(z.group(1)).append("</rdf:li>");
            }
            if (n == 1) a.append(" hdrgm:").append(k).append("=\"").append(erster).append('"');
            else if (n > 1) l.append("<hdrgm:").append(k).append("><rdf:Seq>").append(w).append("</rdf:Seq></hdrgm:").append(k).append('>');
        }
        return xmp(a.toString(), l.toString());
    }

    private static byte[] verzeichnis(int laenge, boolean version) {
        String e = "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"";
        return xmp(" xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"" + (version ? " hdrgm:Version=\"1.0\"" : ""),
                "<Container:Directory><rdf:Seq>" + e + "Primary\" Item:Mime=\"image/jpeg\"/></rdf:li>" + e + "GainMap\" Item:Mime=\"image/jpeg\" Item:Length=\"" + laenge + "\"/></rdf:li></rdf:Seq></Container:Directory>");
    }

    private static byte[] xmp(String angaben, String inhalt) {
        byte[] t = (XMP + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description rdf:about=\"\" xmlns:hdrgm=\"" + HDR + "\"" + angaben + ">"
                + inhalt + "</rdf:Description></rdf:RDF></x:xmpmeta>").getBytes(StandardCharsets.UTF_8);
        return java.nio.ByteBuffer.allocate(t.length + 4).putShort((short) 0xFFE1).putShort((short) (t.length + 2)).put(t).array();
    }

    /** Verweis auf das Zusatzbild nach dem Multi-Picture Format. Entfernungen zählen ab der Stelle nach der Kennung. */
    private static byte[] mpf(int haupt, int zusatz, int ab) {
        java.nio.ByteBuffer d = java.nio.ByteBuffer.allocate(MPF);
        d.putShort((short) 0xFFE2).putShort((short) (MPF - 2)).put(new byte[]{'M', 'P', 'F', 0, 'M', 'M', 0, 42}).putInt(8).putShort((short) 3);
        d.putShort((short) 0xB000).putShort((short) 7).putInt(4).put(new byte[]{'0', '1', '0', '0'});
        d.putShort((short) 0xB001).putShort((short) 4).putInt(1).putInt(2);
        d.putShort((short) 0xB002).putShort((short) 7).putInt(32).putInt(50).putInt(0);
        d.putInt(0x030000).putInt(haupt).putInt(0).putInt(0);
        d.putInt(0).putInt(zusatz).putInt(haupt - ab).putInt(0);
        return d.array();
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
