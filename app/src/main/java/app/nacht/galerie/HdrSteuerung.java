package app.nacht.galerie;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.webkit.JavascriptInterface;

import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Verbindet die Oberfläche (dort "window.Hdr") mit der HDR-Fläche und holt die Fotos dafür. */
final class HdrSteuerung {
    private static final int KANTE = 3200;
    private final Activity fenster;
    private final Medien medien;
    private final Consumer<String> js;
    private final ExecutorService holen = Executors.newCachedThreadPool();
    private final ExecutorService rechnen = Executors.newSingleThreadExecutor();
    final HdrFlaeche flaeche;
    private volatile int aktuell;
    private volatile Auftrag auftrag;

    private static final class Auftrag {
        int nr;
        String id;
        String mime;
        String stand;
        boolean raw;
        /** Es liegt schon die Originaldatei auf der Fläche, nicht nur die Vorschau von Immich. */
        volatile boolean original;
        volatile boolean laedt;
    }

    HdrSteuerung(Activity fenster, Medien medien, Consumer<String> js) {
        this.fenster = fenster;
        this.medien = medien;
        this.js = js;
        flaeche = new HdrFlaeche(fenster, r -> starte(rechnen, r));
    }

    void ende() {
        aktuell = -1;
        zeigt = false;
        haupt.removeCallbacksAndMessages(null);
        flaeche.setze(null, false);
        holen.shutdownNow();
        // Schliesst das letzte Foto noch
        rechnen.shutdown();
    }

    // ---- Aufrufe aus der Oberfläche. Sie laufen auf einem eigenen Faden, nicht auf dem Hauptfaden. ----

    @JavascriptInterface
    public void zeige(int nr, String id, String mime, String stand, boolean raw) {
        Auftrag a = new Auftrag();
        a.nr = nr;
        a.id = id;
        a.mime = mime;
        a.stand = stand;
        a.raw = raw;
        aktuell = nr;
        auftrag = a;
        starte(() -> suche(a));
    }

    @JavascriptInterface
    public void ende(int nr) {
        if (aktuell == nr) aktuell = -1;
    }

    /** Beim Vergrössern: statt der Vorschau von Immich das Original nehmen. Geht das nicht, meldet «grob», dass die normale Fassung schärfer ist. */
    @JavascriptInterface
    public void scharf(int nr) {
        Auftrag a = auftrag;
        if (a != null && a.nr == nr && !a.raw && !a.original && a.id.startsWith("i")) starte(() -> original(a, true));
    }

    /** Der Nutzer will das HDR-Original auch über mobile Daten. */
    @JavascriptInterface
    public void laden(int nr) {
        Auftrag a = auftrag;
        if (a != null && a.nr == nr) starte(() -> original(a, false));
    }

    @JavascriptInterface
    public void lage(float x, float y, float zoom) {
        float d = fenster.getResources().getDisplayMetrics().density;
        fenster.runOnUiThread(() -> flaeche.lage(x * d, y * d, zoom));
    }

    @JavascriptInterface
    public void sichtbar(boolean ja) {
        fenster.runOnUiThread(() -> {
            flaeche.setVisibility(ja ? android.view.View.VISIBLE : android.view.View.INVISIBLE);
            haupt.removeCallbacks(pruefen);
            leuchten(ja);
            zeigt = ja;
            versuche = 0;
            if (ja) haupt.postDelayed(pruefen, 900);
            if (!ja && aktuell != gezeigt) flaeche.setze(null, false);
        });
    }

    // ---- Leuchten: nur, solange ein HDR-Foto zu sehen ist ----

    private final android.os.Handler haupt = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pruefen = this::pruefe;
    private boolean zeigt;
    /** Nummer des Fotos, das auf der Fläche liegt. */
    private int gezeigt;
    private int versuche;

    /**
     * Ab Android 15 bleibt das Fenster nach dem ersten HDR-Foto im HDR-Modus, und nur der gewünschte Spielraum wechselt.
     * Bei Spielraum 1 behandelt Android es wie ein normales Fenster. Den Modus bei jedem Foto umzuschalten baut dagegen
     * jedes Mal die Zeichenfläche neu auf, und beim zweiten Öffnen blieb der Bildschirm dunkel.
     */
    private void leuchten(boolean ja) {
        android.view.Window w = fenster.getWindow();
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            if (!ja && w.getColorMode() != ActivityInfo.COLOR_MODE_HDR) return;
            // 8 reicht für Lichter bis 1600 Nits. Wie viel es wirklich gibt, entscheidet Android.
            w.setDesiredHdrHeadroom(ja ? 8 : 1);
            w.setColorMode(ActivityInfo.COLOR_MODE_HDR);
        } else {
            w.setColorMode(ja ? ActivityInfo.COLOR_MODE_HDR : ActivityInfo.COLOR_MODE_DEFAULT);
        }
    }

    /** Leuchtet das Display trotz HDR-Foto nicht auf, den Wunsch noch einmal neu stellen: höchstens dreimal, vor Android 15 nur einmal, weil es dort flackern kann. */
    private void pruefe() {
        if (!zeigt || !HdrBild.GEHT || versuche >= (android.os.Build.VERSION.SDK_INT >= 35 ? 3 : 1)) return;
        float s = spielraum();
        if (s == 0 || s > 1.05f) return;
        versuche++;
        leuchten(false);
        helligkeitSetzen(true);
        haupt.postDelayed(() -> {
            if (!zeigt) return;
            leuchten(true);
            helligkeitSetzen(false);
            flaeche.invalidate();
            haupt.postDelayed(pruefen, 900);
        }, 120);
    }

    // ---- Feste Bildschirmhelligkeit ----

    private volatile int nits;

    /** Weiss so hell wie angegeben, 0 überlässt es wieder Android. */
    @JavascriptInterface
    public void hell(int nits) {
        if (this.nits == nits) return;
        this.nits = nits;
        fenster.runOnUiThread(() -> helligkeitSetzen(false));
    }

    /** So viel heller als Weiss wird der Bildschirm gerade. 0, wenn Android es nicht sagt. */
    private float spielraum() {
        android.view.Display d = HdrBild.GEHT ? fenster.getDisplay() : null;
        return d == null ? 0 : verhaeltnis(d);
    }

    @android.annotation.TargetApi(34)
    private static float verhaeltnis(android.view.Display d) {
        return d.isHdrSdrRatioAvailable() ? d.getHdrSdrRatio() : 0;
    }

    /** @param anstoss einen kaum sichtbar anderen Wert setzen, damit Android die Helligkeit sicher neu anwendet */
    private void helligkeitSetzen(boolean anstoss) {
        android.view.WindowManager.LayoutParams p = fenster.getWindow().getAttributes();
        float neu = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (nits > 0) neu = Math.max(.005f, Helligkeit.fenster(nits) - (anstoss ? .002f : 0));
        if (p.screenBrightness == neu) return;
        p.screenBrightness = neu;
        fenster.getWindow().setAttributes(p);
    }

    // ---- Arbeit im Hintergrund ----

    private void starte(Runnable r) {
        starte(holen, r);
    }

    private static void starte(ExecutorService wo, Runnable r) {
        try {
            wo.execute(r);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Das Fenster wird gerade geschlossen
        }
    }

    private void melde(Auftrag a, String was) {
        fenster.runOnUiThread(() -> {
            if (a.nr == aktuell) js.accept("window.hdrMeldung&&hdrMeldung(" + a.nr + ",'" + was + "')");
        });
    }

    private void suche(Auftrag a) {
        try {
            if (!a.id.startsWith("i")) {
                if (!a.raw && a.mime.matches("image/(hei[cf]|avif)")) {
                    if (!male(a, () -> HdrBild.heif(medien.quelle(a.id)), false)) melde(a, "nein");
                    else a.original = true;
                    return;
                }
                File f = a.raw ? null : medien.hdrDatei(a.id, a.mime, a.stand);
                if (f == null || !male(a, f, false)) melde(a, "nein");
                else a.original = true;
                return;
            }
            Immich im = medien.immich();
            String id = a.id.substring(1);
            // Ab Version 4 steckt HDR schon in der Vorschau
            File v = im.vorschauDatei(id, "preview", a.stand);
            if (male(a, v, false)) return;
            if (a.raw || !a.mime.matches("image/(png|jpe?g|hei[cf]|avif)") || !medien.hdrOriginal(im, id, a.stand)) {
                melde(a, "nein");
            } else if (medien.hdrOriginalDa(id, a.stand) || ungetaktet()) {
                original(a, false);
            } else {
                melde(a, "wlan");
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            // Vielleicht klappt es beim nächsten Öffnen
            melde(a, "weg");
        }
    }

    private void original(Auftrag a, boolean gleich) {
        synchronized (a) {
            if (a.original || a.laedt) return;
            a.laedt = true;
        }
        try {
            String id = a.id.substring(1);
            Immich im = medien.immich();
            if (gleich && !medien.hdrOriginal(im, id, a.stand)) {
                melde(a, "grob");
                return;
            }
            File f = medien.hdrLaden(im, id, a.stand, () -> a.nr == aktuell);
            if (male(a, f, gleich)) {
                a.original = true;
            } else {
                medien.hdrKeines(id, a.stand);
                melde(a, gleich ? "grob" : "nein");
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            // Ohne Verbindung gibt es auch keine schärfere normale Fassung, dann bleibt HDR
            boolean netz = e instanceof IOException && !(e instanceof Immich.Fehler);
            if (!gleich) melde(a, "fehler");
            else if (!netz) melde(a, "grob");
        } finally {
            a.laedt = false;
        }
    }

    private interface Lader {
        HdrBild lade() throws IOException;
    }

    private boolean male(Auftrag a, File f, boolean gleicheLage) throws IOException {
        return male(a, () -> HdrBild.lade(f, KANTE, medien.hdrAblage()), gleicheLage);
    }

    private boolean male(Auftrag a, Lader l, boolean gleicheLage) throws IOException {
        if (a.nr != aktuell) return true;
        HdrBild b;
        // Nacheinander, damit der Speicher bei schnellem Blättern reicht
        synchronized (HdrSteuerung.class) {
            if (a.nr != aktuell) return true;
            b = l.lade();
        }
        if (b == null) return false;
        fenster.runOnUiThread(() -> {
            if (a.nr != aktuell) return;
            gezeigt = a.nr;
            flaeche.setze(b, gleicheLage);
            if (!gleicheLage) js.accept("window.hdrMeldung&&hdrMeldung(" + a.nr + ",'da')");
        });
        return true;
    }

    private boolean ungetaktet() {
        ConnectivityManager c = fenster.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = c.getNetworkCapabilities(c.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    /** Bricht das Schreiben ab, sobald niemand mehr auf die Datei wartet. */
    static OutputStream abbrechbar(OutputStream o, java.util.function.BooleanSupplier weiter) {
        return new FilterOutputStream(o) {
            @Override
            public void write(byte[] b, int von, int n) throws IOException {
                if (!weiter.getAsBoolean()) throw new InterruptedIOException();
                out.write(b, von, n);
            }
        };
    }
}
