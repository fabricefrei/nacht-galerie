package app.nacht.galerie;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Kleiner HTTP-Server nur auf 127.0.0.1. Er gibt der Oberfläche Bilder und Videos.
 * Jede Adresse beginnt mit einem zufälligen Schlüssel, damit andere Apps nichts lesen können.
 */
final class MiniServer {
    interface Quelle {
        /** pfad ohne Schlüssel, zum Beispiel "thumb/12" */
        Antwort antworte(String methode, String pfad, Map<String, String> frage, InputStream inhalt) throws Exception;
    }

    static final class Antwort {
        final int code;
        final String typ;
        final InputStream daten;
        final long laenge;
        boolean merken;
        /** Das Original hat ein HDR-Zusatzbild, das hier fehlt. Der Editor holt es dann über kern/gain. */
        boolean ohneHdr;
        /** Gesetzt, wenn die Quelle den Bereich schon selbst ausgeschnitten hat (Videos von Immich). */
        String bereich;

        Antwort(int code, String typ, InputStream daten, long laenge) {
            this.code = code;
            this.typ = typ;
            this.daten = daten;
            this.laenge = laenge;
        }

        static Antwort bytes(String typ, byte[] b) {
            return new Antwort(200, typ, new ByteArrayInputStream(b), b.length);
        }

        static Antwort json(String s) {
            return bytes("application/json; charset=utf-8", s.getBytes(StandardCharsets.UTF_8));
        }

        static Antwort fehler(int code, String text) {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            return new Antwort(code, "text/plain; charset=utf-8", new ByteArrayInputStream(b), b.length);
        }

        Antwort merken() {
            merken = true;
            return this;
        }
    }

    private final Quelle quelle;
    private final ServerSocket socket;
    /** Zweiter Anschluss für Bilder vom Immich-Server: Der Browser öffnet je Anschluss nur sechs Verbindungen gleichzeitig. */
    private final ServerSocket zweiter;
    private final ExecutorService faeden = Executors.newCachedThreadPool();
    private final String schluessel;

    MiniServer(Quelle quelle) throws IOException {
        this.quelle = quelle;
        socket = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        zweiter = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        byte[] z = new byte[16];
        new SecureRandom().nextBytes(z);
        StringBuilder s = new StringBuilder();
        for (byte b : z) s.append(String.format(Locale.ROOT, "%02x", b));
        schluessel = s.toString();
        faeden.execute(() -> annehmen(socket));
        faeden.execute(() -> annehmen(zweiter));
    }

    String adresse() {
        return "http://127.0.0.1:" + socket.getLocalPort() + "/" + schluessel + "/";
    }

    void stopp() {
        try {
            socket.close();
            zweiter.close();
        } catch (IOException ignoriert) {
        }
        faeden.shutdownNow();
    }

    private void annehmen(ServerSocket wo) {
        while (!wo.isClosed()) {
            try {
                Socket s = wo.accept();
                faeden.execute(() -> bedienen(s));
            } catch (IOException | RuntimeException e) {
                if (wo.isClosed()) return;
            }
        }
    }

    private void bedienen(Socket s) {
        try (Socket zu = s) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 65536);
            while (eine(in, out)) out.flush();
            out.flush();
        } catch (IOException ignoriert) {
            // Die Oberfläche bricht Ladevorgänge beim Scrollen ab, das ist normal.
        }
    }

    private boolean eine(InputStream in, OutputStream out) throws IOException {
        String erste = zeile(in);
        if (erste == null || erste.isEmpty()) return false;
        String[] t = erste.split(" ");
        Map<String, String> kopf = new HashMap<>();
        for (String z = zeile(in); z != null && !z.isEmpty(); z = zeile(in)) {
            int i = z.indexOf(':');
            if (i > 0) kopf.put(z.substring(0, i).toLowerCase(Locale.ROOT), z.substring(i + 1).trim());
        }
        if (t.length < 2) return false;
        long n = 0;
        try {
            n = Long.parseLong(kopf.getOrDefault("content-length", "0"));
        } catch (NumberFormatException ignoriert) {
        }
        Begrenzt inhalt = new Begrenzt(in, n);
        String ziel = t[1];
        String frage = "";
        int q = ziel.indexOf('?');
        if (q >= 0) {
            frage = ziel.substring(q + 1);
            ziel = ziel.substring(0, q);
        }
        String anfang = "/" + schluessel + "/";
        Antwort a;
        String host = String.valueOf(kopf.get("host"));
        if (!host.equals("127.0.0.1:" + socket.getLocalPort()) && !host.equals("127.0.0.1:" + zweiter.getLocalPort()) || !ziel.startsWith(anfang)) {
            a = Antwort.fehler(403, "Kein Zugriff");
        } else if (ziel.equals(anfang + "zweit")) {
            a = Antwort.bytes("text/plain; charset=utf-8", ("http://127.0.0.1:" + zweiter.getLocalPort() + anfang).getBytes(StandardCharsets.UTF_8));
        } else {
            try {
                Map<String, String> f = new HashMap<>();
                if (kopf.get("range") != null) f.put("~range", kopf.get("range"));
                for (String p : frage.split("&")) {
                    int i = p.indexOf('=');
                    if (i > 0) f.put(p.substring(0, i), URLDecoder.decode(p.substring(i + 1), "UTF-8"));
                }
                a = quelle.antworte(t[0], URLDecoder.decode(ziel.substring(anfang.length()), "UTF-8"), f, inhalt);
                if (a == null) a = Antwort.fehler(404, "Nicht gefunden");
            } catch (Exception | OutOfMemoryError e) {
                a = Antwort.fehler(500, Immich.klartext(e));
            }
        }
        inhalt.rest();
        try (InputStream d = a.daten) {
            long von = 0;
            long bis = a.laenge - 1;
            int code = a.code;
            String b = kopf.get("range");
            if (code == 200 && a.bereich == null && b != null && b.startsWith("bytes=") && a.laenge > 0) {
                String[] g = b.substring(6).split(",")[0].split("-", 2);
                try {
                    if (g[0].isEmpty()) {
                        von = Math.max(0, a.laenge - Long.parseLong(g[1]));
                    } else {
                        von = Long.parseLong(g[0]);
                        if (g.length > 1 && !g[1].isEmpty()) bis = Math.min(bis, Long.parseLong(g[1]));
                    }
                    code = von > bis ? 416 : 206;
                } catch (NumberFormatException e) {
                    von = 0;
                }
            }
            if (a.bereich != null) code = 206;
            long zahl = code == 416 ? 0 : bis - von + 1;
            StringBuilder k = new StringBuilder("HTTP/1.1 ").append(code).append(code < 400 ? " OK" : " Fehler").append("\r\n");
            k.append("Content-Type: ").append(a.typ).append("\r\nContent-Length: ").append(zahl).append("\r\nAccept-Ranges: bytes\r\n");
            k.append("X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n");
            k.append(a.merken ? "Cache-Control: private, max-age=31536000, immutable\r\n" : "Cache-Control: no-store\r\n");
            if (a.ohneHdr) k.append("X-Ohne-Hdr: 1\r\n");
            if (a.bereich != null) k.append("Content-Range: ").append(a.bereich).append("\r\n");
            else if (code == 206) k.append("Content-Range: bytes ").append(von).append('-').append(bis).append('/').append(a.laenge).append("\r\n");
            if (code == 416) k.append("Content-Range: bytes */").append(a.laenge).append("\r\n");
            out.write(k.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
            // Sofort losschicken: So zeigt der Ladebalken den echten Stand, und ein Abbruch fällt gleich auf
            out.flush();
            if (!"HEAD".equals(t[0]) && zahl > 0) {
                ueberspringen(d, von);
                byte[] p = new byte[65536];
                while (zahl > 0) {
                    int r = d.read(p, 0, (int) Math.min(p.length, zahl));
                    if (r < 0) throw new EOFException();
                    out.write(p, 0, r);
                    out.flush();
                    zahl -= r;
                }
            }
        }
        return !"close".equalsIgnoreCase(kopf.get("connection"));
    }

    private static void ueberspringen(InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) throw new EOFException();
                s = 1;
            }
            n -= s;
        }
    }

    private static String zeile(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0) return s.length() == 0 ? null : s.toString();
            if (c != '\r') s.append((char) c);
            if (s.length() > 16384) throw new IOException("Kopfzeile zu lang");
        }
        return s.toString();
    }

    /** Liest höchstens so viele Bytes, wie der Aufruf angekündigt hat. */
    private static final class Begrenzt extends FilterInputStream {
        private static final String ABGEBROCHEN = "Die Übertragung wurde abgebrochen";
        private long rest;

        Begrenzt(InputStream in, long rest) {
            super(in);
            this.rest = rest;
        }

        @Override
        public int read() throws IOException {
            if (rest <= 0) return -1;
            int c = in.read();
            if (c < 0) throw new EOFException(ABGEBROCHEN);
            rest--;
            return c;
        }

        @Override
        public int read(byte[] b, int o, int n) throws IOException {
            if (rest <= 0) return -1;
            int r = in.read(b, o, (int) Math.min(n, rest));
            // Sonst sähe eine abgebrochene Übertragung wie ein vollständiges Bild aus
            if (r < 0) throw new EOFException(ABGEBROCHEN);
            rest -= r;
            return r;
        }

        @Override
        public long skip(long n) throws IOException {
            long s = in.skip(Math.min(n, rest));
            rest -= s;
            return s;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(rest, in.available());
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        @Override
        public void close() {
            // Die Verbindung bleibt offen.
        }

        void rest() throws IOException {
            byte[] b = new byte[8192];
            while (rest > 0 && read(b, 0, b.length) >= 0) {
                // Rest verwerfen
            }
        }
    }
}
