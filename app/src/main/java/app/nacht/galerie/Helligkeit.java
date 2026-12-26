package app.nacht.galerie;

import org.xmlpull.v1.XmlPullParser;

import android.util.Xml;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Rechnet eine Helligkeit in Nits in den Wert um, den Android für ein Fenster erwartet (0 bis 1).
 * Dafür zählt die Kennlinie des Bildschirms. Sie steht in den Gerätedateien, wenn Android sie die App lesen lässt.
 */
final class Helligkeit {
    /** Normales Weiss in HDR-Fotos nach ITU-R BT.2408. */
    static final int WEISS = 203;
    private static float[] werte;
    private static float[] nits;

    private Helligkeit() {
    }

    static synchronized float fenster(float ziel) {
        if (werte == null) lies();
        for (int i = 1; i < nits.length; i++) {
            if (ziel <= nits[i] || i == nits.length - 1) {
                float t = (ziel - nits[i - 1]) / (nits[i] - nits[i - 1]);
                return Math.max(.005f, Math.min(1, werte[i - 1] + t * (werte[i] - werte[i - 1])));
            }
        }
        return .1f;
    }

    private static void lies() {
        for (String o : new String[]{"/product/etc/displayconfig", "/vendor/etc/displayconfig"}) {
            File[] l = new File(o).listFiles((d, n) -> n.endsWith(".xml"));
            if (l == null) continue;
            java.util.Arrays.sort(l);
            for (File f : l) {
                try (InputStream in = new FileInputStream(f)) {
                    if (kennlinie(in)) return;
                } catch (IOException | RuntimeException | org.xmlpull.v1.XmlPullParserException e) {
                    // Nächste Datei versuchen
                }
            }
        }
        // Angabe von Google für das Pixel 10 Pro XL: 2200 Nits auf der ganzen Fläche
        werte = new float[]{0, 1};
        nits = new float[]{2, 2200};
    }

    private static boolean kennlinie(InputStream in) throws IOException, org.xmlpull.v1.XmlPullParserException {
        XmlPullParser p = Xml.newPullParser();
        p.setInput(in, null);
        java.util.List<Float> w = new java.util.ArrayList<>();
        java.util.List<Float> n = new java.util.ArrayList<>();
        boolean drin = false;
        for (int e = p.next(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
            if (e == XmlPullParser.START_TAG) {
                if (p.getName().equals("screenBrightnessMap")) drin = true;
                else if (drin && p.getName().equals("value")) w.add(Float.parseFloat(p.nextText().trim()));
                else if (drin && p.getName().equals("nits")) n.add(Float.parseFloat(p.nextText().trim()));
            } else if (e == XmlPullParser.END_TAG && p.getName().equals("screenBrightnessMap")) {
                break;
            }
        }
        if (w.size() < 2 || w.size() != n.size()) return false;
        float[] a = new float[w.size()];
        float[] b = new float[a.length];
        for (int i = 0; i < a.length; i++) {
            a[i] = w.get(i);
            b[i] = n.get(i);
            if (i > 0 && (a[i] <= a[i - 1] || b[i] <= b[i - 1])) return false;
        }
        werte = a;
        nits = b;
        return true;
    }
}
