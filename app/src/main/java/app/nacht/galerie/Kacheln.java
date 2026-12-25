package app.nacht.galerie;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Holt Kartenbilder von OpenStreetMap und legt sie ab. Hält sich an deren Regeln: eigener Name in der Anfrage,
 * mindestens sieben Tage aufbewahren, danach nur nachfragen, ob sich etwas geändert hat, und nichts auf Vorrat laden.
 */
final class Kacheln {
    private static final long WOCHE = 7 * 24 * 3600 * 1000L;
    private static final Pattern ALTER = Pattern.compile("max-age=(\\d+)");
    private static final Semaphore GLEICHZEITIG = new Semaphore(6);
    private static final Set<String> UNTERWEGS = ConcurrentHashMap.newKeySet();
    private static final ExecutorService NEBENHER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kacheln");
        t.setDaemon(true);
        return t;
    });
    private final String basis;
    private final String name;
    private final File ablage;

    Kacheln(String basis, String name, File ablage) {
        this.basis = basis;
        this.name = name;
        this.ablage = ablage;
    }

    byte[] hole(String zt, String xt, String yt) throws IOException {
        int z = Integer.parseInt(zt);
        int x = Integer.parseInt(xt);
        int y = Integer.parseInt(yt);
        if (z < 0 || z > 19 || x < 0 || y < 0 || x >= 1 << z || y >= 1 << z) throw new IOException("Diese Kachel gibt es nicht");
        File bild = new File(ablage, z + "_" + x + "_" + y + ".png");
        File dazu = new File(ablage, z + "_" + x + "_" + y + ".txt");
        // Zeile 1: gültig bis, Zeile 2: Kennung der Fassung
        String[] m = bild.exists() && dazu.exists() ? new String(Files.readAllBytes(dazu.toPath()), StandardCharsets.UTF_8).split("\n", -1) : null;
        if (m == null) return fragen(z, x, y, bild, dazu, null);
        byte[] alt = Files.readAllBytes(bild.toPath());
        // Eine abgelaufene Kachel sofort zeigen und nebenher nachfragen, ob es eine neuere gibt
        if (System.currentTimeMillis() >= Long.parseLong(m[0]) && UNTERWEGS.add(bild.getName())) {
            NEBENHER.execute(() -> {
                try {
                    fragen(z, x, y, bild, dazu, m);
                } catch (IOException | RuntimeException e) {
                    // Ohne Netz bleibt die ältere Karte
                } finally {
                    UNTERWEGS.remove(bild.getName());
                }
            });
        }
        return alt;
    }

    private byte[] fragen(int z, int x, int y, File bild, File dazu, String[] m) throws IOException {
        GLEICHZEITIG.acquireUninterruptibly();
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(basis + "/" + z + "/" + x + "/" + y + ".png").openConnection();
            boolean fertig = false;
            try {
                c.setConnectTimeout(8000);
                c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", name);
                if (m != null && m.length > 1 && !m[1].isEmpty()) c.setRequestProperty("If-None-Match", m[1]);
                int code = c.getResponseCode();
                if (code != 200 && (code != 304 || m == null)) throw new IOException("Kartendienst antwortet mit " + code);
                long dauer = WOCHE;
                String k = c.getHeaderField("Cache-Control");
                Matcher a = ALTER.matcher(k == null ? "" : k);
                if (a.find()) dauer = Math.max(WOCHE, Long.parseLong(a.group(1)) * 1000);
                String fassung = c.getHeaderField("ETag");
                if (fassung == null) fassung = m != null && m.length > 1 ? m[1] : "";
                byte[] b;
                if (code == 200) {
                    try (InputStream in = c.getInputStream()) {
                        b = Immich.alles(in);
                    }
                    ablegen(bild, b);
                } else {
                    b = Files.readAllBytes(bild.toPath());
                }
                ablegen(dazu, (System.currentTimeMillis() + dauer + "\n" + fassung).getBytes(StandardCharsets.UTF_8));
                fertig = true;
                return b;
            } finally {
                // Nur nach einem Fehler trennen: Sonst dient die Verbindung gleich der nächsten Kachel
                if (!fertig) c.disconnect();
            }
        } finally {
            GLEICHZEITIG.release();
        }
    }

    private void ablegen(File ziel, byte[] b) throws IOException {
        if (!ablage.isDirectory() && !ablage.mkdirs() && !ablage.isDirectory()) throw new IOException("Kein Platz für die Karte");
        File n = File.createTempFile("kachel", null, ablage);
        try (FileOutputStream o = new FileOutputStream(n)) {
            o.write(b);
        }
        if (!n.renameTo(ziel)) n.delete();
    }

    /** Hält den Zwischenspeicher klein, älteste zuerst. */
    void aufraeumen(long grenze) {
        File[] l = ablage.listFiles();
        if (l == null) return;
        long s = 0;
        for (File f : l) s += f.length();
        if (s <= grenze) return;
        Arrays.sort(l, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : l) {
            if (s <= grenze * 3 / 4) return;
            s -= f.length();
            f.delete();
        }
    }
}
