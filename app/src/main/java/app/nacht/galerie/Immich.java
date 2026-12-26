package app.nacht.galerie;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

/** Verbindung zu einem Immich-Server (Version 2 bis 4). Ohne Android-Klassen, damit sie sich einzeln testen lässt. */
class Immich {
    interface Oeffner {
        InputStream oeffne() throws IOException;
    }

    static final class Fehler extends IOException {
        final int code;

        Fehler(int code, String text) {
            super(text);
            this.code = code;
        }
    }

    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F-]{36}");
    final String basis;
    private final String schluessel;
    private final File ablage;
    private volatile int version;
    /** Ordner mit Bildern, die ohne Verbindung da sein sollen (siehe Offline.java), oder null. */
    File fest;

    Immich(String adresse, String schluessel, File ablage) {
        this.basis = adresse;
        this.schluessel = schluessel;
        this.ablage = ablage;
    }

    /** Macht aus "nas:2283/" ein "http://nas:2283/api". */
    static String adresse(String s) {
        s = s.trim();
        if (!s.matches("(?i)https?://.*")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.endsWith("/api") ? s : s + "/api";
    }

    private HttpURLConnection auf(String methode, String pfad) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(basis + pfad).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(60000);
        // Den API-Schlüssel nie an eine andere Adresse weiterreichen.
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod(methode);
        c.setRequestProperty("x-api-key", schluessel);
        c.setRequestProperty("Accept", "application/json, */*");
        return c;
    }

    /** Meldung für die Oberfläche. Netzfehler ohne technischen Text, alles andere wie es ist. */
    static String klartext(Throwable e) {
        String t = String.valueOf(e.getMessage());
        if (e instanceof Fehler) return t;
        if (e instanceof java.net.SocketException || e instanceof java.net.SocketTimeoutException || e instanceof java.net.UnknownHostException
                || e instanceof javax.net.ssl.SSLException || e instanceof java.net.ProtocolException
                || e instanceof IOException && Pattern.compile("unexpected end of stream|okhttp", Pattern.CASE_INSENSITIVE).matcher(t).find())
            return "Immich ist gerade nicht erreichbar";
        // Zum Beispiel die Anmeldeseite eines Vorschalt-Servers statt einer Antwort von Immich
        if (e instanceof JSONException) return "Die Antwort war nicht lesbar";
        return e instanceof IOException && e.getMessage() != null ? t : String.valueOf(e);
    }

    private static HttpURLConnection pruefen(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 200 && code < 300) return c;
        String t = "";
        try (InputStream e = c.getErrorStream()) {
            if (e != null) t = text(e);
        } catch (IOException ignoriert) {
        }
        c.disconnect();
        if (code == 401) throw new Fehler(code, "Der API-Schlüssel stimmt nicht");
        if (code == 403) throw new Fehler(code, "Dem API-Schlüssel fehlt eine Berechtigung" + recht(t));
        if (code >= 300 && code < 400) throw new Fehler(code, "Der Server leitet weiter, gib die endgültige Adresse ein (oft https statt http)");
        if (t.contains("not enabled")) throw new Fehler(code, "Diese Funktion ist in deinem Immich ausgeschaltet");
        try {
            // Immich antwortet mit {"message": Text oder Liste, ...}
            Object m = new JSONObject(t).opt("message");
            if (m instanceof JSONArray) m = ((JSONArray) m).join(", ").replace("\"", "");
            if (m != null) t = m.toString();
        } catch (JSONException ignoriert) {
            // Keine Antwort von Immich selbst, zum Beispiel eine Seite eines Vorschalt-Servers
            if (t.trim().startsWith("<")) t = "";
        }
        throw new Fehler(code, "Immich meldet Fehler " + code + (t.isEmpty() ? "" : ": " + (t.length() > 200 ? t.substring(0, 200) : t)));
    }

    private static String recht(String t) {
        java.util.regex.Matcher m = Pattern.compile("[a-zA-Z]+\\.[a-zA-Z]+").matcher(t);
        return m.find() ? ": " + m.group() : "";
    }

    String json(String methode, String pfad, JSONObject inhalt) throws IOException {
        HttpURLConnection c = auf(methode, pfad);
        try {
            if (inhalt != null) {
                byte[] b = inhalt.toString().getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(b);
                }
            }
            pruefen(c);
            wegBis = 0;
            try (InputStream in = c.getInputStream()) {
                return text(in);
            }
        } finally {
            c.disconnect();
        }
    }

    int version() throws IOException {
        if (version == 0) {
            try {
                version = new JSONObject(json("GET", "/server/version", null)).getInt("major");
            } catch (JSONException e) {
                throw new IOException("Unter dieser Adresse antwortet kein Immich");
            }
        }
        return version;
    }

    /** Antwortet der Server gerade? Fragt bis zu dreimal nach, damit ein kurzer Aussetzer im WLAN nicht zählt. */
    boolean erreichbar() {
        for (int i = 0; i < 3; i++) {
            try {
                if (i > 0) Thread.sleep(i * 2000L);
                HttpURLConnection c = auf("GET", "/server/version");
                c.setReadTimeout(10000);
                try (InputStream in = pruefen(c).getInputStream()) {
                    // Die Anmeldeseite eines fremden WLANs antwortet auch, aber nicht so
                    return new JSONObject(text(in)).has("major");
                } finally {
                    c.disconnect();
                }
            } catch (InterruptedException e) {
                return false;
            } catch (IOException | JSONException e) {
                // Nächster Versuch
            }
        }
        return false;
    }

    /** Prüft Adresse und Schlüssel. */
    int testen() throws IOException, JSONException {
        int v = version();
        json("POST", "/search/metadata", new JSONObject().put("size", 1));
        return v;
    }

    /** Aufbau der Zeilen in zeilen(). Ändert er sich, muss die gemerkte Liste einmal ganz neu kommen. */
    private static final int FORM = 1;
    /** Spätester Änderungszeitpunkt aller Bilder, die in dieser Verbindung geliefert wurden. */
    private long neuste;

    /**
     * Bringt die gemerkte Liste auf den neusten Stand und gibt sie zurück, oder null, wenn alles gleich blieb.
     * Geholt wird nur, was sich seit dem letzten Mal geändert hat. Endgültig Gelöschtes meldet Immich so nicht. Darum vergleicht die App
     * danach die Anzahl Bilder. Passt sie nicht mehr, kommt die ganze Liste neu. merk trägt den Stand von einem Abgleich zum nächsten.
     */
    String abgleich(String alt, JSONObject merk, boolean ganz) throws IOException, JSONException {
        merk.put("voll", false);
        long seit = merk.optLong("seit");
        if (!ganz && seit > 0 && merk.optInt("form") == FORM) {
            try {
                String neu = aenderungen(alt, merk, seit);
                if (neu != null) return neu.equals(new JSONArray(alt).toString()) ? null : neu;
            } catch (Fehler e) {
                if (e.code == 401 || e.code == 403) throw e;
                // Eine Version, die das nicht kennt: alles holen
            }
        }
        neuste = 0;
        String neu = liste();
        merk.put("voll", true).put("form", FORM).put("seit", 0);
        try {
            JSONArray l = new JSONArray(neu);
            // Immich zählt vielleicht auch, was die App nicht zeigt. Der Unterschied bleibt gleich, solange nichts fehlt.
            merk.put("mehr", anzahl(false) - zahl(l, false)).put("mehrWeg", anzahl(true) - zahl(l, true)).put("seit", neuste);
        } catch (Fehler e) {
            // Ohne Zählung kommt auch das nächste Mal alles
        }
        return neu;
    }

    /** Geändertes einarbeiten. null, wenn die Anzahl danach nicht stimmt. */
    private String aenderungen(String alt, JSONObject merk, long seit) throws IOException, JSONException {
        java.util.Map<String, JSONArray> alle = new java.util.LinkedHashMap<>();
        JSONArray l = new JSONArray(alt);
        for (int i = 0; i < l.length(); i++) alle.put(l.getJSONArray(i).getString(0), l.getJSONArray(i));
        neuste = seit;
        // Etwas Überlappung, falls Immich eine Änderung erst nach einer späteren fertig gespeichert hat
        JSONObject q = new JSONObject().put("updatedAfter", Instant.ofEpochMilli(seit - 120000).toString()).put("withDeleted", true);
        seiten(q, b -> {
            for (int i = 0; i < b.length(); i++) {
                JSONArray eins = new JSONArray().put(b.getJSONObject(i));
                StringBuilder o = new StringBuilder("[");
                zeilen(eins, o, false, false);
                if (o.length() == 1) zeilen(eins, o, false, true);
                String id = "i" + b.getJSONObject(i).getString("id");
                if (o.length() == 1) alle.remove(id);
                else alle.put(id, new JSONArray(o.append(']').toString()).getJSONArray(0));
            }
        });
        JSONArray neu = new JSONArray(alle.values());
        if (anzahl(false) - zahl(neu, false) != merk.optInt("mehr")) return null;
        if (anzahl(true) - zahl(neu, true) != merk.optInt("mehrWeg")) {
            // Nach 30 Tagen leert Immich den Papierkorb selbst, dafür genügt es, ihn neu zu holen
            for (java.util.Iterator<JSONArray> i = alle.values().iterator(); i.hasNext(); ) if (i.next().optInt(10) == 1) i.remove();
            StringBuilder o = new StringBuilder("[");
            sammeln(o, null, null, true);
            JSONArray w = new JSONArray(o.append(']').toString());
            for (int i = 0; i < w.length(); i++) alle.put(w.getJSONArray(i).getString(0), w.getJSONArray(i));
            neu = new JSONArray(alle.values());
            merk.put("mehrWeg", anzahl(true) - zahl(neu, true));
        }
        merk.put("seit", neuste);
        return neu.toString();
    }

    private static int zahl(JSONArray l, boolean weg) throws JSONException {
        int n = 0;
        for (int i = 0; i < l.length(); i++) if (l.getJSONArray(i).optInt(10) == 1 == weg) n++;
        return n;
    }

    /** Wie viele eigene Bilder Immich in der Zeitleiste oder im Papierkorb zählt. */
    private int anzahl(boolean weg) throws IOException, JSONException {
        JSONArray l = new JSONArray(json("GET", "/timeline/buckets?" + (weg ? "isTrashed=true" : "visibility=timeline"), null));
        int n = 0;
        for (int i = 0; i < l.length(); i++) n += l.getJSONObject(i).getInt("count");
        return n;
    }

    /** Alle Fotos und Videos der Zeitleiste und des Papierkorbs, im gleichen Aufbau wie Medien.liste(), dazu Favorit und Prüfsumme. */
    String liste() throws IOException, JSONException {
        StringBuilder o = new StringBuilder("[");
        sammeln(o, null, null, false);
        int n = o.length();
        try {
            sammeln(o, null, null, true);
        } catch (Fehler e) {
            if (e.code != 400) throw e;
            // Kennt eine Version die Suche im Papierkorb nicht, bleibt er in der App leer
            o.setLength(n);
        }
        return o.append(']').toString();
    }

    /** Inhalt eines Albums, auch Fotos von anderen. Gleicher Aufbau wie liste(), dazu der Besitzer. */
    String album(String album) throws IOException, JSONException {
        StringBuilder o = new StringBuilder("[");
        if (version() >= 3) {
            sammeln(o, "albumIds", id(album), false);
            return o.append(']').toString();
        }
        // Ältere Versionen finden über die Suche nur eigene Fotos, liefern sie dafür mit dem Album
        JSONArray l = new JSONObject(json("GET", "/albums/" + id(album), null)).optJSONArray("assets");
        if (l != null) zeilen(l, o, true, false);
        return o.append(']').toString();
    }

    /** Zeitleiste (feld = null), Papierkorb (weg) oder die Bilder eines Albums oder einer Person seitenweise holen. */
    private void sammeln(StringBuilder o, String feld, String wert, boolean weg) throws IOException, JSONException {
        JSONObject q = new JSONObject();
        if (weg) q.put("withDeleted", true).put("trashedAfter", "1970-01-01T00:00:00.000Z");
        else if (!"albumIds".equals(feld)) q.put("visibility", "timeline");
        if (feld != null) q.put(feld, new JSONArray().put(wert));
        seiten(q, l -> zeilen(l, o, feld != null, weg));
    }

    private interface Seite {
        void nimm(JSONArray l) throws JSONException;
    }

    /** Eine Suche seitenweise abholen. */
    private void seiten(JSONObject grund, Seite ziel) throws IOException, JSONException {
        Object seite = 1;
        String marke = null;
        boolean daten = true;
        for (int runde = 0; runde < 2000; runde++) {
            JSONObject q = new JSONObject(grund.toString()).put("size", 1000);
            if (daten) q.put("withExif", true);
            if (marke != null) q.put("cursor", marke);
            else q.put("page", seite);
            JSONObject a;
            try {
                a = new JSONObject(json("POST", "/search/metadata", q)).getJSONObject("assets");
            } catch (Fehler e) {
                if (e.code != 400 || !daten) throw e;
                // Kennt eine Version den Zusatz nicht, geht es ohne Kamera und Ort weiter
                daten = false;
                continue;
            }
            JSONArray l = a.getJSONArray("items");
            for (int i = 0; i < l.length(); i++) neuste = Math.max(neuste, zeit(l.getJSONObject(i).optString("updatedAt")));
            ziel.nimm(l);
            String n = a.isNull("nextPage") ? "" : a.optString("nextPage", "");
            String m = a.isNull("nextCursor") ? "" : a.optString("nextCursor", "");
            if (!n.isEmpty() && marke == null) seite = Integer.parseInt(n);
            else if (!m.isEmpty()) marke = m;
            else break;
        }
    }

    /** Von Immich erkannte Personen, ohne die ausgeblendeten: [[Kennung, Name, geändert]] */
    String personen() throws IOException, JSONException {
        JSONArray o = new JSONArray();
        for (int seite = 1; seite <= 20; seite++) {
            JSONObject a = new JSONObject(json("GET", "/people?size=500&page=" + seite, null));
            JSONArray l = a.getJSONArray("people");
            for (int i = 0; i < l.length(); i++) {
                JSONObject p = l.getJSONObject(i);
                if (!p.optBoolean("isHidden")) o.put(new JSONArray().put(p.getString("id")).put(p.isNull("name") ? "" : p.optString("name").trim()).put(zeit(p.optString("updatedAt")) / 1000));
            }
            if (!a.optBoolean("hasNextPage") || l.length() == 0) break;
        }
        return o.toString();
    }

    /** Bilder einer Person, gleicher Aufbau wie album(). */
    String personBilder(String person) throws IOException, JSONException {
        StringBuilder o = new StringBuilder("[");
        sammeln(o, "personIds", id(person), false);
        return o.append(']').toString();
    }

    private static JSONObject person(JSONObject u) throws JSONException {
        String n = u.isNull("name") ? "" : u.optString("name").trim();
        return new JSONObject().put("id", u.getString("id")).put("n", n.isEmpty() ? u.optString("email", "?") : n);
    }

    /** Personen mit einem Konto auf diesem Server. */
    String leute() throws IOException, JSONException {
        JSONArray a = new JSONArray(json("GET", "/users", null));
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) o.put(person(a.getJSONObject(i)).put("m", a.getJSONObject(i).optString("email")));
        return o.toString();
    }

    /** Alle Alben, eigene und mit mir geteilte. */
    JSONObject alben() throws IOException, JSONException {
        boolean alt = version() < 3;
        String ich = "";
        try {
            ich = new JSONObject(json("GET", "/users/me", null)).getString("id");
        } catch (Fehler e) {
            if (e.code != 403) throw e;
            // Ohne das Recht user.read lässt es sich unten meist aus den eigenen Alben ablesen
        }
        java.util.Map<String, JSONObject> alle = new java.util.LinkedHashMap<>();
        for (String w : alt ? new String[]{"/albums", "/albums?shared=true"} : new String[]{"/albums"}) {
            JSONArray l = new JSONArray(json("GET", w, null));
            for (int i = 0; i < l.length(); i++) {
                JSONObject a = l.getJSONObject(i);
                alle.putIfAbsent(a.getString("id"), a);
                // Ohne Zusatz listen ältere Versionen nur eigene Alben
                if (alt && ich.isEmpty() && w.equals("/albums")) ich = a.optString("ownerId");
                if (!alt && ich.isEmpty() && a.getJSONArray("albumUsers").length() == 1) ich = a.getJSONArray("albumUsers").getJSONObject(0).getJSONObject("user").getString("id");
            }
        }
        JSONArray o = new JSONArray();
        for (JSONObject a : alle.values()) {
            JSONObject besitzer = a.optJSONObject("owner");
            JSONArray leute = new JSONArray();
            String rolle = "viewer";
            JSONArray l = a.getJSONArray("albumUsers");
            for (int i = 0; i < l.length(); i++) {
                JSONObject u = l.getJSONObject(i);
                String r = u.optString("role");
                if (r.equals("owner")) {
                    besitzer = u.getJSONObject("user");
                    continue;
                }
                JSONObject p = person(u.getJSONObject("user")).put("r", r);
                if (p.getString("id").equals(ich)) rolle = r;
                leute.put(p);
            }
            if (besitzer == null) continue;
            JSONObject b = person(besitzer);
            if (b.getString("id").equals(ich)) rolle = "owner";
            o.put(new JSONObject().put("id", a.getString("id")).put("n", a.optString("albumName")).put("zahl", a.optInt("assetCount"))
                    .put("titel", a.isNull("albumThumbnailAssetId") ? "" : a.optString("albumThumbnailAssetId")).put("neu", a.optString("updatedAt"))
                    .put("besitzer", b.getString("id")).put("bn", b.getString("n")).put("leute", leute).put("rolle", rolle).put("akt", a.optBoolean("isActivityEnabled", true)));
        }
        return new JSONObject().put("ich", ich).put("alben", o);
    }

    /** Eine Änderung an einem Album. Bei Bildern kommt zurück, wie viele neu sind, schon da waren oder nicht erlaubt sind. */
    JSONObject albumTu(JSONObject q) throws IOException, JSONException {
        String was = q.getString("tu");
        JSONObject erg = new JSONObject();
        if (was.equals("neu")) {
            JSONObject a = new JSONObject(json("POST", "/albums", new JSONObject().put("albumName", q.getString("name"))));
            erg.put("id", a.getString("id"));
            if (q.getJSONArray("ids").length() > 0) bilder("PUT", a.getString("id"), q.getJSONArray("ids"), erg);
            return erg;
        }
        String pfad = "/albums/" + id(q.getString("id"));
        switch (was) {
            case "name":
                json("PATCH", pfad, new JSONObject().put("albumName", q.getString("name")));
                break;
            case "aktiv":
                json("PATCH", pfad, new JSONObject().put("isActivityEnabled", q.getBoolean("an")));
                break;
            case "weg":
                json("DELETE", pfad, null);
                break;
            case "rein":
                bilder("PUT", q.getString("id"), q.getJSONArray("ids"), erg);
                break;
            case "raus":
                bilder("DELETE", q.getString("id"), q.getJSONArray("ids"), erg);
                break;
            case "teilen":
                json("PUT", pfad + "/users", new JSONObject().put("albumUsers", new JSONArray().put(new JSONObject().put("userId", id(q.getString("user"))).put("role", rolle(q)))));
                break;
            case "rolle":
                json("PUT", pfad + "/user/" + id(q.getString("user")), new JSONObject().put("role", rolle(q)));
                break;
            case "entteilen":
                json("DELETE", pfad + "/user/" + id(q.getString("user")), null);
                break;
            default:
                throw new IOException("Unbekannte Änderung");
        }
        return erg;
    }

    private static String rolle(JSONObject q) throws JSONException {
        return "editor".equals(q.getString("rolle")) ? "editor" : "viewer";
    }

    private void bilder(String methode, String album, JSONArray ids, JSONObject erg) throws IOException, JSONException {
        int neu = 0;
        int schon = 0;
        int nein = 0;
        for (int von = 0; von < ids.length(); von += 500) {
            JSONArray teil = new JSONArray();
            // Vor jeder Kennung steht in der App ein i
            for (int i = von; i < Math.min(ids.length(), von + 500); i++) teil.put(id(ids.getString(i).substring(1)));
            JSONArray a = new JSONArray(json(methode, "/albums/" + id(album) + "/assets", new JSONObject().put("ids", teil)));
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                if (e.getBoolean("success")) neu++;
                else if (e.optString("error").equals("duplicate")) schon++;
                else nein++;
            }
        }
        erg.put("neu", neu).put("schon", schon).put("nein", nein);
    }

    /** Bildsuche von Immich ("Hund im Schnee"). Gibt nur die Kennungen zurück. */
    String suche(String text) throws IOException, JSONException {
        JSONObject q = new JSONObject().put("query", text).put("size", 100).put("visibility", "timeline");
        JSONArray a = new JSONObject(json("POST", "/search/smart", q)).getJSONObject("assets").getJSONArray("items");
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) o.put(a.getJSONObject(i).getString("id"));
        return o.toString();
    }

    /** Was dieser Server kann. Ist etwas ausgeschaltet, zeigt die App es gar nicht erst an. */
    String koennen() throws IOException, JSONException {
        JSONObject a = new JSONObject(json("GET", "/server/features", null));
        return new JSONObject().put("bild", a.optBoolean("smartSearch")).put("text", a.optBoolean("ocr")).put("doppelt", a.optBoolean("duplicateDetection")).toString();
    }

    /** Bilder, die diesem ähnlich sehen, gleicher Aufbau wie album(). */
    String aehnlich(String bild) throws IOException, JSONException {
        JSONObject q = new JSONObject().put("queryAssetId", id(bild)).put("size", 60).put("visibility", "timeline").put("withExif", true);
        StringBuilder o = new StringBuilder("[");
        zeilen(new JSONObject(json("POST", "/search/smart", q)).getJSONObject("assets").getJSONArray("items"), o, true, false);
        return o.append(']').toString();
    }

    /** Von Immich erkannter Text, von oben nach unten: [[Text, links, oben, unten]], Masse als Anteil des Bilds. */
    String text(String bild) throws IOException, JSONException {
        JSONArray a = new JSONArray(json("GET", "/assets/" + id(bild) + "/ocr", null));
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject z = a.getJSONObject(i);
            o.put(new JSONArray().put(z.getString("text")).put(Math.min(z.getDouble("x1"), z.getDouble("x4"))).put(Math.min(z.getDouble("y1"), z.getDouble("y2"))).put(Math.max(z.getDouble("y3"), z.getDouble("y4"))));
        }
        return o.toString();
    }

    /** Gruppen gleicher oder fast gleicher Bilder: [{id, gut:[Kennungen, die Immich behalten würde], l:[Bilder wie in album()]}] */
    String doppelte() throws IOException, JSONException {
        JSONArray a = new JSONArray(json("GET", "/duplicates", null));
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject g = a.getJSONObject(i);
            StringBuilder l = new StringBuilder("[");
            zeilen(g.getJSONArray("assets"), l, true, false);
            JSONArray gut = new JSONArray();
            JSONArray v = g.optJSONArray("suggestedKeepAssetIds");
            if (v != null) for (int n = 0; n < v.length(); n++) gut.put("i" + v.getString(n));
            o.put(new JSONObject().put("id", g.getString("duplicateId")).put("gut", gut).put("l", new JSONArray(l.append(']').toString())));
        }
        return o.toString();
    }

    /** Diese Gruppe ist nicht doppelt, Immich soll sie nicht mehr vorschlagen. */
    void nichtDoppelt(String gruppe) throws IOException {
        json("DELETE", "/duplicates/" + id(gruppe), null);
    }

    /** Kommentare und «Gefällt mir» eines Albums oder eines Bilds darin: [{id, bild, art, text, zeit, wer, name}] */
    String aktivitaet(String album, String bild) throws IOException, JSONException {
        JSONArray a = new JSONArray(json("GET", "/activities?albumId=" + id(album) + (bild == null ? "" : "&assetId=" + id(bild)), null));
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject z = a.getJSONObject(i);
            JSONObject p = person(z.getJSONObject("user"));
            o.put(new JSONObject().put("id", z.getString("id")).put("bild", z.isNull("assetId") ? "" : "i" + z.getString("assetId")).put("art", z.getString("type"))
                    .put("text", z.isNull("comment") ? "" : z.optString("comment")).put("zeit", zeit(z.optString("createdAt"))).put("wer", p.getString("id")).put("name", p.getString("n")));
        }
        return o.toString();
    }

    /** Kommentieren (text), «Gefällt mir» setzen (ohne text) oder einen Eintrag entfernen (weg). */
    void aktivTu(JSONObject q) throws IOException, JSONException {
        if (q.has("weg")) {
            json("DELETE", "/activities/" + id(q.getString("weg")), null);
            return;
        }
        JSONObject n = new JSONObject().put("albumId", id(q.getString("album"))).put("type", q.has("text") ? "comment" : "like");
        if (q.has("bild")) n.put("assetId", id(q.getString("bild").substring(1)));
        if (q.has("text")) n.put("comment", q.getString("text"));
        json("POST", "/activities", n);
    }

    /** Stapel: [[Kennung, [Bilder, das Hauptbild zuerst]]] */
    String stapel() throws IOException, JSONException {
        JSONArray a = new JSONArray(json("GET", "/stacks", null));
        JSONArray o = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i);
            String haupt = s.getString("primaryAssetId");
            JSONArray l = new JSONArray().put("i" + haupt);
            JSONArray b = s.getJSONArray("assets");
            for (int n = 0; n < b.length(); n++) if (!haupt.equals(b.getJSONObject(n).getString("id"))) l.put("i" + b.getJSONObject(n).getString("id"));
            o.put(new JSONArray().put(s.getString("id")).put(l));
        }
        return o.toString();
    }

    void stapelTu(JSONObject q) throws IOException, JSONException {
        switch (q.getString("tu")) {
            case "neu": {
                List<String> l = new ArrayList<>();
                for (int i = 0; i < q.getJSONArray("ids").length(); i++) l.add(q.getJSONArray("ids").getString(i).substring(1));
                json("POST", "/stacks", new JSONObject().put("assetIds", ids(l).getJSONArray("ids")));
                break;
            }
            case "haupt":
                json(version() < 3 ? "PUT" : "PATCH", "/stacks/" + id(q.getString("id")), new JSONObject().put("primaryAssetId", id(q.getString("bild").substring(1))));
                break;
            case "weg":
                json("DELETE", "/stacks/" + id(q.getString("id")), null);
                break;
            default:
                throw new IOException("Unbekannte Änderung");
        }
    }

    private static void zeilen(JSONArray l, StringBuilder o, boolean album, boolean weg) throws JSONException {
        for (int i = 0; i < l.length(); i++) {
            JSONObject a = l.getJSONObject(i);
            String typ = a.optString("type");
            if (!"IMAGE".equals(typ) && !"VIDEO".equals(typ) || a.optBoolean("isTrashed") != weg) continue;
            // Fehlt nur die Datei einer externen Bibliothek, lässt sich hier nichts zurückholen
            if (weg && a.optBoolean("isOffline")) continue;
            String sicht = a.optString("visibility", "timeline");
            // In Alben und in den Papierkorb gehören auch archivierte Bilder, gesperrte nie
            if (album || weg ? "locked".equals(sicht) || "hidden".equals(sicht) : !"timeline".equals(sicht)) continue;
            long zeit = zeit(a.optString("fileCreatedAt"));
            JSONObject e = a.optJSONObject("exifInfo");
            int w = a.optInt("width", e == null ? 0 : e.optInt("exifImageWidth"));
            int h = a.optInt("height", e == null ? 0 : e.optInt("exifImageHeight"));
            if (o.length() > 1) o.append(',');
            o.append('[').append(JSONObject.quote("i" + a.getString("id"))).append(',').append("VIDEO".equals(typ) ? 1 : 0).append(',')
                    .append(JSONObject.quote(a.optString("originalFileName"))).append(',').append(zeit).append(',').append(w).append(',').append(h)
                    .append(',').append(dauer(a.opt("duration"))).append(',').append(e == null ? 0 : e.optLong("fileSizeInByte"))
                    .append(",\"Immich\",").append(JSONObject.quote(a.optString("originalMimeType"))).append(weg ? ",1," : ",0,").append(zeit(a.optString("updatedAt")) / 1000)
                    .append(',').append(a.optBoolean("isFavorite") ? 1 : 0).append(',').append(JSONObject.quote(a.optString("checksum")));
            if (e != null) {
                for (String f : new String[]{"make", "model", "lensModel"}) o.append(',').append(JSONObject.quote(e.isNull(f) ? "" : e.optString(f)));
                double lat = e.isNull("latitude") ? Double.NaN : e.optDouble("latitude");
                double lon = e.isNull("longitude") ? Double.NaN : e.optDouble("longitude");
                boolean ort = !Double.isNaN(lat) && !Double.isNaN(lon) && (lat != 0 || lon != 0);
                o.append(',').append(ort ? String.valueOf(lat) : "null").append(',').append(ort ? String.valueOf(lon) : "null");
                for (String f : new String[]{"city", "country"}) o.append(',').append(JSONObject.quote(e.isNull(f) ? "" : e.optString(f)));
            } else {
                o.append(",\"\",\"\",\"\",null,null,\"\",\"\"");
            }
            o.append(',').append(JSONObject.quote(album ? a.optString("ownerId") : "")).append(',').append(zeit(a.optString("createdAt")) / 1000).append(']');
        }
    }

    static long zeit(String s) {
        try {
            return java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Version 2 schickt "0:00:05.123", ab Version 3 sind es Millisekunden. */
    static long dauer(Object d) {
        if (d instanceof Number) return ((Number) d).longValue();
        if (!(d instanceof String)) return 0;
        try {
            double s = 0;
            for (String t : ((String) d).split(":")) s = s * 60 + Double.parseDouble(t);
            return Math.round(s * 1000);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String id(String s) throws IOException {
        if (!UUID.matcher(s).matches()) throw new IOException("Ungültige Kennung");
        return s;
    }

    /** Ist der Server nicht erreichbar, kurze Zeit gar nicht erst fragen. Sonst wartet jede Vorschau einzeln auf eine Antwort. */
    private static volatile long wegBis;

    /** Vorschaubild ("thumbnail" oder "preview") oder Gesicht einer Person ("gesicht"), auf dem Handy zwischengespeichert. */
    byte[] vorschau(String id, String groesse, String stand) throws IOException {
        File da = festDatei(id, groesse, Long.parseLong(stand));
        if (da != null) return lesen(da);
        try {
            return vorschauHolen(id, groesse, stand);
        } catch (IOException e) {
            // Auf Immich inzwischen geändert, aber gerade nicht erreichbar: dann die ältere Fassung zeigen
            File[] l = fest == null || e instanceof Fehler ? null : fest.listFiles((d, n) -> n.startsWith(id + "-" + groesse.charAt(0) + "-"));
            if (l == null || l.length == 0) throw e;
            return lesen(l[0]);
        }
    }

    /** Festgehaltene Datei ("thumbnail", "preview" oder "video"), oder null. */
    File festDatei(String id, String groesse, long stand) throws IOException {
        File f = fest == null ? null : new File(fest, id(id) + "-" + groesse.charAt(0) + "-" + stand);
        return f != null && f.length() > 0 ? f : null;
    }

    /** Lädt eine Datei zum Festhalten, falls sie noch fehlt. Gibt ihren Namen zurück. */
    String festhalten(String id, String groesse, long stand) throws IOException {
        String name = id(id) + "-" + groesse.charAt(0) + "-" + stand;
        if (festDatei(id, groesse, stand) != null) return name;
        fest.mkdirs();
        File t = File.createTempFile("neu", null, fest);
        try {
            try (OutputStream o = new FileOutputStream(t)) {
                if (groesse.equals("video")) durchreichen(datei(id, true, null), o);
                else o.write(vorschauHolen(id, groesse, String.valueOf(stand)));
            }
            if (!t.renameTo(new File(fest, name))) throw new IOException("Kein Speicherplatz");
        } finally {
            t.delete();
        }
        return name;
    }

    private static byte[] lesen(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return alles(in);
        }
    }

    private byte[] vorschauHolen(String id, String groesse, String stand) throws IOException {
        File f = ablage(id, groesse, stand);
        if (f.length() > 0) {
            f.setLastModified(System.currentTimeMillis());
            return lesen(f);
        }
        if (System.currentTimeMillis() < wegBis) throw new IOException("Immich ist gerade nicht erreichbar");
        HttpURLConnection c = auf("GET", groesse.equals("gesicht") ? "/people/" + id + "/thumbnail" : "/assets/" + id + "/thumbnail?size=" + groesse);
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        byte[] b;
        try (InputStream in = pruefen(c).getInputStream()) {
            b = alles(in);
        } catch (Fehler e) {
            throw e;
        } catch (IOException e) {
            wegBis = System.currentTimeMillis() + 10000;
            throw e;
        } finally {
            c.disconnect();
        }
        ablage.mkdirs();
        File t = File.createTempFile("neu", null, ablage);
        try (OutputStream o = new FileOutputStream(t)) {
            o.write(b);
        }
        if (!t.renameTo(f)) t.delete();
        return b;
    }

    private File ablage(String id, String groesse, String stand) throws IOException {
        return new File(ablage, id(id) + "-" + groesse.charAt(0) + "-" + Long.parseLong(stand));
    }

    /** Wie vorschau(), aber als Datei. */
    File vorschauDatei(String id, String groesse, String stand) throws IOException {
        File da = festDatei(id, groesse, Long.parseLong(stand));
        if (da != null) return da;
        vorschauHolen(id, groesse, stand);
        File f = ablage(id, groesse, stand);
        if (f.length() == 0) throw new IOException("Der Zwischenspeicher ist voll");
        return f;
    }

    /** Die ersten Bytes der Originaldatei. Damit lässt sich HDR erkennen, ohne alles zu laden. */
    byte[] anfang(String id) throws IOException {
        MiniServer.Antwort a = datei(id, false, "bytes=0-" + (Hdr.ANFANG - 1));
        try (InputStream in = a.daten) {
            return Hdr.anfang(in);
        }
    }

    /** Älteste Vorschaubilder löschen, bis der Zwischenspeicher unter der Grenze liegt. */
    void aufraeumen(long grenze) {
        File[] l = ablage.listFiles();
        if (l == null) return;
        long n = 0;
        for (File f : l) n += f.length();
        if (n <= grenze) return;
        java.util.Arrays.sort(l, java.util.Comparator.comparingLong(File::lastModified));
        for (File f : l) {
            if (n <= grenze * 8 / 10) break;
            long g = f.length();
            if (f.delete()) n -= g;
        }
    }

    /** Originaldatei oder Video durchreichen, Bereiche (Spulen) eingeschlossen. */
    MiniServer.Antwort datei(String id, boolean video, String bereich) throws IOException {
        HttpURLConnection c = auf("GET", "/assets/" + id(id) + (video ? "/video/playback" : "/original"));
        c.setRequestProperty("Accept-Encoding", "identity");
        if (bereich != null) c.setRequestProperty("Range", bereich);
        pruefen(c);
        InputStream in = new FilterInputStream(c.getInputStream()) {
            @Override
            public void close() throws IOException {
                c.disconnect();
                super.close();
            }
        };
        long n = c.getContentLengthLong();
        String typ = c.getContentType() == null ? "application/octet-stream" : c.getContentType();
        if (n < 0) {
            try (InputStream z = in) {
                return MiniServer.Antwort.bytes(typ, alles(z));
            }
        }
        MiniServer.Antwort a = new MiniServer.Antwort(200, typ, in, n);
        if (c.getResponseCode() == 206) a.bereich = c.getHeaderField("Content-Range");
        return a;
    }

    void laden(String id, OutputStream ziel) throws IOException {
        durchreichen(datei(id, false, null), ziel);
    }

    private static void durchreichen(MiniServer.Antwort a, OutputStream ziel) throws IOException {
        long n = 0;
        try (InputStream in = a.daten) {
            byte[] b = new byte[65536];
            for (int r = in.read(b); r >= 0; r = in.read(b)) {
                ziel.write(b, 0, r);
                n += r;
            }
        }
        if (n != a.laenge) throw new IOException("Die Übertragung ist abgebrochen");
    }

    private static JSONObject ids(List<String> l) throws JSONException, IOException {
        JSONArray a = new JSONArray();
        for (String s : l) a.put(id(s));
        return new JSONObject().put("ids", a);
    }

    void papierkorb(List<String> l) throws IOException, JSONException {
        json("DELETE", "/assets", ids(l).put("force", false));
    }

    /** Alben, Herz und Freigaben eines Bilds auf ein anderes übertragen. ganz: auch Stapel und Zusatzdatei, für eine neue Fassung desselben Bilds. */
    void uebertragen(String alt, String neu, boolean ganz) throws IOException, JSONException {
        try {
            json("PUT", "/assets/copy", new JSONObject().put("sourceId", id(alt)).put("targetId", id(neu)).put("stack", ganz).put("sidecar", ganz));
        } catch (Fehler e) {
            if (e.code != 403 && e.code != 404 && e.code != 400) throw e;
            // Ältere Version oder Schlüssel ohne asset.copy: wenigstens die Alben und das Herz
            JSONArray a = new JSONArray(json("GET", "/albums?assetId=" + id(alt), null));
            for (int i = 0; i < a.length(); i++) json("PUT", "/albums/" + id(a.getJSONObject(i).getString("id")) + "/assets", new JSONObject().put("ids", new JSONArray().put(neu)));
            if (new JSONObject(json("GET", "/assets/" + alt, null)).optBoolean("isFavorite")) favorit(java.util.Collections.singletonList(neu), true);
        }
    }

    void zurueckholen(List<String> l) throws IOException, JSONException {
        json("POST", "/trash/restore/assets", ids(l));
    }

    /** Löscht nur, was jetzt noch im Papierkorb liegt. Was inzwischen anderswo zurückgeholt wurde, bleibt. Gibt die gelöschten Kennungen zurück. */
    List<String> endgueltig(List<String> l) throws IOException, JSONException {
        StringBuilder o = new StringBuilder("[");
        sammeln(o, null, null, true);
        JSONArray a = new JSONArray(o.append(']').toString());
        java.util.Set<String> da = new java.util.HashSet<>();
        for (int i = 0; i < a.length(); i++) da.add(a.getJSONArray(i).getString(0).substring(1));
        List<String> weg = new ArrayList<>(l);
        weg.retainAll(da);
        if (!weg.isEmpty()) json("DELETE", "/assets", ids(weg).put("force", true));
        return weg;
    }

    /** Welche dieser Dateien liegen genau so auf dem Server und nicht im Papierkorb? Prüfsummen je Nummer rein, [[Nummer, Kennung]] zurück. */
    JSONArray vorhanden(java.util.Map<String, String> summen) throws IOException, JSONException {
        JSONArray q = new JSONArray();
        for (java.util.Map.Entry<String, String> e : summen.entrySet()) q.put(new JSONObject().put("id", e.getKey()).put("checksum", e.getValue()));
        JSONArray o = new JSONArray();
        if (q.length() == 0) return o;
        JSONArray a = new JSONObject(json("POST", "/assets/bulk-upload-check", new JSONObject().put("assets", q))).getJSONArray("results");
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.getJSONObject(i);
            // Fehlt eine Angabe, gilt das Bild als nicht vorhanden
            if ("duplicate".equals(x.optString("reason")) && !x.isNull("assetId") && !x.optBoolean("isTrashed", true)) {
                o.put(new JSONArray().put(x.getString("id")).put("i" + x.getString("assetId")));
            }
        }
        return o;
    }

    void favorit(List<String> l, boolean an) throws IOException, JSONException {
        json("PUT", "/assets", ids(l).put("isFavorite", an));
    }

    /**
     * Alle Tags mit ihren Bildern: [{v:"Ferien/Meer", a:[Kennungen]}]. Bricht bei jedem Fehler ganz ab, damit nichts als entfernt gilt, was nur fehlt.
     * alt ist die letzte Antwort. Zählt Immich bei einem Tag und seinen Unterebenen je Monat noch gleich viele Bilder (z), gilt sie weiter.
     */
    String tags(JSONArray alt) throws IOException, JSONException {
        java.util.Map<String, JSONObject> war = new java.util.HashMap<>();
        for (int i = 0; i < alt.length(); i++) war.put(alt.getJSONObject(i).getString("id"), alt.getJSONObject(i));
        JSONArray l = new JSONArray(json("GET", "/tags", null));
        java.util.Map<String, String> zahlen = new java.util.TreeMap<>();
        for (int i = 0; i < l.length(); i++) {
            JSONObject t = l.getJSONObject(i);
            String z;
            try {
                z = json("GET", "/timeline/buckets?visibility=timeline&tagId=" + id(t.getString("id")), null);
            } catch (Fehler e) {
                if (e.code == 401) throw e;
                z = "";
            }
            zahlen.put(t.getString("value"), z);
        }
        JSONArray o = new JSONArray();
        for (int i = 0; i < l.length(); i++) {
            JSONObject t = l.getJSONObject(i);
            String wert = t.getString("value");
            StringBuilder zahl = new StringBuilder();
            boolean kennt = true;
            for (java.util.Map.Entry<String, String> z : zahlen.entrySet()) {
                if (!z.getKey().equals(wert) && !z.getKey().startsWith(wert + "/")) continue;
                kennt &= !z.getValue().isEmpty();
                zahl.append(z.getKey()).append(z.getValue());
            }
            JSONObject v = war.get(t.getString("id"));
            if (kennt && v != null && zahl.toString().equals(v.optString("z"))) {
                o.put(v);
                continue;
            }
            JSONArray a = new JSONArray();
            int seite = 1;
            String marke = null;
            for (int runde = 0; ; runde++) {
                if (runde == 2000) throw new IOException("Zu viele Bilder für einen Tag");
                JSONObject q = new JSONObject().put("size", 1000).put("visibility", "timeline").put("tagIds", new JSONArray().put(t.getString("id")));
                if (marke != null) q.put("cursor", marke);
                else q.put("page", seite);
                JSONObject x = new JSONObject(json("POST", "/search/metadata", q)).getJSONObject("assets");
                JSONArray b = x.getJSONArray("items");
                for (int n = 0; n < b.length(); n++) a.put("i" + b.getJSONObject(n).getString("id"));
                String n = x.isNull("nextPage") ? "" : x.optString("nextPage", "");
                String m = x.isNull("nextCursor") ? "" : x.optString("nextCursor", "");
                if (!n.isEmpty() && marke == null) seite = Integer.parseInt(n);
                else if (!m.isEmpty()) marke = m;
                else break;
            }
            o.put(new JSONObject().put("id", t.getString("id")).put("v", wert).put("a", a).put("z", zahl.toString()));
        }
        return o.toString();
    }

    /** Tags einzelner Bilder. Was sich nicht sicher sagen lässt, fehlt in der Antwort. */
    String tagsVon(List<String> l) throws IOException, JSONException {
        JSONObject o = new JSONObject();
        for (String s : l) {
            JSONObject a;
            try {
                a = new JSONObject(json("GET", "/assets/" + id(s), null));
            } catch (Fehler e) {
                if (e.code == 401 || e.code == 403) throw e;
                continue;
            }
            JSONArray t = a.optJSONArray("tags");
            if (t == null || a.optBoolean("isTrashed")) continue;
            JSONArray v = new JSONArray();
            for (int i = 0; i < t.length(); i++) v.put(t.getJSONObject(i).getString("value"));
            o.put("i" + s, v);
        }
        return o.toString();
    }

    /** Ein Tag bei Bildern setzen (und nötigenfalls anlegen) oder entfernen. Gibt zurück, bei welchen es geklappt hat oder schon so war. */
    String tagTu(String wert, List<String> l, boolean an) throws IOException, JSONException {
        JSONArray alle = an ? new JSONArray(json("PUT", "/tags", new JSONObject().put("tags", new JSONArray().put(wert)))) : new JSONArray(json("GET", "/tags", null));
        String tag = null;
        for (int i = 0; i < alle.length(); i++) if (wert.equals(alle.getJSONObject(i).getString("value"))) tag = alle.getJSONObject(i).getString("id");
        JSONArray ok = new JSONArray();
        if (tag == null) {
            if (an) throw new IOException("Immich hat das Stichwort nicht angelegt");
            for (String s : l) ok.put("i" + s);
        } else {
            for (int von = 0; von < l.size(); von += 500) {
                JSONArray a = new JSONArray(json(an ? "PUT" : "DELETE", "/tags/" + id(tag) + "/assets", ids(l.subList(von, Math.min(l.size(), von + 500)))));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject e = a.getJSONObject(i);
                    if (e.getBoolean("success") || e.optString("error").equals(an ? "duplicate" : "not_found")) ok.put("i" + e.getString("id"));
                }
            }
        }
        return new JSONObject().put("ok", ok).toString();
    }

    static String pruefsumme(Oeffner o) throws IOException {
        try (InputStream in = o.oeffne()) {
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            byte[] b = new byte[131072];
            for (int n = in.read(b); n >= 0; n = in.read(b)) d.update(b, 0, n);
            return Base64.getEncoder().encodeToString(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Lädt eine Datei hoch. Kennt Immich sie schon, kommt nur ihre Kennung zurück. */
    String hochladen(String name, String typ, long groesse, long erstellt, long geaendert, String summe, Oeffner o) throws IOException, JSONException {
        String g = "----nacht" + Long.toHexString(System.nanoTime());
        StringBuilder k = new StringBuilder();
        List<String[]> felder = new ArrayList<>();
        if (version() < 3) {
            felder.add(new String[]{"deviceAssetId", name + "-" + groesse});
            felder.add(new String[]{"deviceId", "nacht-galerie"});
        }
        felder.add(new String[]{"fileCreatedAt", Instant.ofEpochMilli(erstellt).toString()});
        felder.add(new String[]{"fileModifiedAt", Instant.ofEpochMilli(geaendert).toString()});
        felder.add(new String[]{"isFavorite", "false"});
        for (String[] f : felder) k.append("--").append(g).append("\r\nContent-Disposition: form-data; name=\"").append(f[0]).append("\"\r\n\r\n").append(f[1].replaceAll("[\r\n]", " ")).append("\r\n");
        k.append("--").append(g).append("\r\nContent-Disposition: form-data; name=\"assetData\"; filename=\"").append(name.replaceAll("[\"\r\n\\\\]", "_"))
                .append("\"\r\nContent-Type: ").append(typ).append("\r\n\r\n");
        byte[] vorn = k.toString().getBytes(StandardCharsets.UTF_8);
        byte[] hinten = ("\r\n--" + g + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection c = auf("POST", "/assets");
        try {
            c.setReadTimeout(300000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + g);
            c.setRequestProperty("x-immich-checksum", summe);
            c.setFixedLengthStreamingMode(vorn.length + groesse + hinten.length);
            try (OutputStream out = c.getOutputStream(); InputStream in = o.oeffne()) {
                out.write(vorn);
                byte[] b = new byte[65536];
                long rest = groesse;
                while (rest > 0) {
                    int n = in.read(b, 0, (int) Math.min(b.length, rest));
                    if (n < 0) throw new IOException("Datei hat sich während des Hochladens geändert");
                    out.write(b, 0, n);
                    rest -= n;
                }
                out.write(hinten);
            } catch (IOException e) {
                // Der Server darf bei bekannten Dateien schon während des Sendens antworten.
                int code;
                try {
                    code = c.getResponseCode();
                } catch (IOException f) {
                    throw e;
                }
                if (code >= 300) pruefen(c);
            }
            pruefen(c);
            try (InputStream in = c.getInputStream()) {
                return new JSONObject(text(in)).getString("id");
            }
        } finally {
            c.disconnect();
        }
    }

    static byte[] alles(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n = in.read(b); n >= 0; n = in.read(b)) o.write(b, 0, n);
        return o.toByteArray();
    }

    static String text(InputStream in) throws IOException {
        return new String(alles(in), StandardCharsets.UTF_8);
    }
}
