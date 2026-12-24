package app.nacht.galerie;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Metadata;
import androidx.media3.common.VideoFrameProcessingException;
import androidx.media3.common.util.GlProgram;
import androidx.media3.common.util.GlUtil;
import androidx.media3.common.util.Size;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.container.Mp4LocationData;
import androidx.media3.container.Mp4OrientationData;
import androidx.media3.container.Mp4TimestampData;
import androidx.media3.effect.BaseGlShaderProgram;
import androidx.media3.effect.DefaultVideoFrameProcessor;
import androidx.media3.effect.GlEffect;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.InAppMp4Muxer;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/** Rechnet Schnitt und Farben eines Videos in eine neue MP4-Datei. Es läuft immer nur ein Auftrag. */
@UnstableApi
final class Video {
    static final class Abgebrochen extends IOException {
        Abgebrochen() {
            super("abgebrochen");
        }
    }

    private static final Handler HAUPT = new Handler(Looper.getMainLooper());
    private static Transformer laeuft;
    private static CompletableFuture<Void> warten;
    private static volatile boolean abgebrochen;

    private Video() {
    }

    /** Vor jedem neuen Auftrag: Ein früherer Abbruch gilt nicht mehr. */
    static void bereit() {
        abgebrochen = false;
    }

    /** von und bis in Millisekunden, bis = 0 heisst bis zum Ende. farbe = Helligkeit, Kontrast, Sättigung, Wärme als Faktoren, oder null. */
    static void rechnen(Context k, Uri quelle, File ziel, long von, long bis, float[] farbe, long zeit) throws IOException {
        int rate = 0;
        float[] ort = null;
        try (MediaMetadataRetriever m = new MediaMetadataRetriever()) {
            m.setDataSource(k, quelle);
            String b = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (b != null) rate = Integer.parseInt(b);
            ort = ort(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION));
        } catch (RuntimeException e) {
            // Dann mit den Vorgaben von Android rechnen
        }
        if (ort == null) ort = loci(k, quelle);
        MediaItem.ClippingConfiguration.Builder s = new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(von);
        if (bis > 0) s.setEndPositionMs(bis);
        EditedMediaItem.Builder e = new EditedMediaItem.Builder(new MediaItem.Builder().setUri(quelle).setClippingConfiguration(s.build()).build());
        if (farbe != null) e.setEffects(new Effects(Collections.emptyList(), List.<Effect>of(new Farbe(farbe))));
        // Die Vorschau zeigt HDR schon umgerechnet. Mit Farben entsteht darum auch ein normales Video, ein reiner Schnitt behält HDR.
        Composition c = new Composition.Builder(new EditedMediaItemSequence.Builder(e.build()).build())
                .setHdrMode(farbe == null ? Composition.HDR_MODE_KEEP_HDR : Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build();
        DefaultEncoderFactory.Builder codec = new DefaultEncoderFactory.Builder(k);
        // Gleich viele Daten je Sekunde wie das Original, damit die Qualität bleibt
        if (rate > 0) codec.setRequestedVideoEncoderSettings(new VideoEncoderSettings.Builder().setBitrate(Math.max(rate, 1_000_000)).build());
        float[] wo = ort;
        laufen(() -> new Transformer.Builder(k)
                .setEncoderFactory(codec.build())
                .setVideoFrameProcessorFactory(new DefaultVideoFrameProcessor.Factory.Builder().setSdrWorkingColorSpace(DefaultVideoFrameProcessor.WORKING_COLOR_SPACE_ORIGINAL).build())
                .setMuxerFactory(new InAppMp4Muxer.Factory(d -> angaben(d, zeit, wo))), c, ziel);
    }

    /** Dasselbe Video ohne Ort, Kamera und Aufnahmezeit. Bild und Ton werden nur umgepackt, nicht neu gerechnet. */
    static void ohneAngaben(Context k, Uri quelle, File ziel) throws IOException {
        Composition c = new Composition.Builder(new EditedMediaItemSequence.Builder(new EditedMediaItem.Builder(MediaItem.fromUri(quelle)).build()).build()).build();
        laufen(() -> new Transformer.Builder(k).setMuxerFactory(new InAppMp4Muxer.Factory(d -> d.removeIf(x -> !(x instanceof Mp4OrientationData)))), c, ziel);
    }

    /** Führt einen Auftrag auf dem Hauptfaden aus und wartet, bis er fertig ist. */
    private static void laufen(java.util.function.Supplier<Transformer.Builder> bauer, Composition c, File ziel) throws IOException {
        CompletableFuture<Void> f = new CompletableFuture<>();
        HAUPT.post(() -> {
            if (abgebrochen) {
                // Schon abgebrochen, während das Original noch von Immich kam
                f.completeExceptionally(new Abgebrochen());
                return;
            }
            try {
                Transformer t = bauer.get().addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition x, ExportResult r) {
                        laeuft = null;
                        f.complete(null);
                    }

                    @Override
                    public void onError(Composition x, ExportResult r, ExportException e) {
                        laeuft = null;
                        f.completeExceptionally(e);
                    }
                }).build();
                laeuft = t;
                warten = f;
                t.start(c, ziel.getAbsolutePath());
            } catch (RuntimeException x) {
                laeuft = null;
                f.completeExceptionally(x);
            }
        });
        try {
            f.get();
        } catch (InterruptedException x) {
            abbrechen();
            throw new Abgebrochen();
        } catch (ExecutionException x) {
            ziel.delete();
            if (x.getCause() instanceof IOException) throw (IOException) x.getCause();
            android.util.Log.w("NachtGalerie", "Video", x.getCause());
            throw new IOException("Dieses Video lässt sich auf dem Handy nicht umrechnen");
        }
    }

    /** Aufnahmezeit und Ort des Originals in die neue Datei. Ohne das gälte der Zeitpunkt des Sicherns. */
    private static void angaben(java.util.Set<Metadata.Entry> d, long zeit, float[] ort) {
        d.removeIf(x -> x instanceof Mp4TimestampData);
        long s = Mp4TimestampData.unixTimeToMp4TimeSeconds(zeit);
        d.add(new Mp4TimestampData(s, s));
        if (ort != null && d.stream().noneMatch(x -> x instanceof Mp4LocationData)) d.add(new Mp4LocationData(ort[0], ort[1]));
    }

    /** "+47.3700+008.5400/" nach Breite und Länge */
    static float[] ort(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([+-][0-9.]+)([+-][0-9.]+).*").matcher(s == null ? "" : s);
        return m.matches() ? new float[]{Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2))} : null;
    }

    /** Manche Kameras speichern den Ort nur nach 3GPP im Feld «loci», das Android nicht liest: moov, udta, loci suchen. */
    static float[] loci(Context k, Uri quelle) {
        try (android.os.ParcelFileDescriptor d = k.getContentResolver().openFileDescriptor(quelle, "r");
             java.nio.channels.FileChannel c = new java.io.FileInputStream(d.getFileDescriptor()).getChannel()) {
            long[] moov = feld(c, 0, c.size(), "moov");
            long[] udta = moov == null ? null : feld(c, moov[0], moov[1], "udta");
            long[] l = udta == null ? null : feld(c, udta[0], udta[1], "loci");
            if (l == null) return null;
            java.nio.ByteBuffer b = lies(c, l[0], (int) Math.min(l[1] - l[0], 2000));
            // Version und Sprache, dann ein Name mit Nullzeichen am Ende (UTF-8, oder UTF-16 mit Kennung), die Art, Länge, Breite
            int p = 6;
            if ((b.get(p) & 0xff) >= 0xfe) {
                while (b.getShort(p) != 0) p += 2;
                p += 2;
            } else {
                while (b.get(p) != 0) p++;
                p++;
            }
            float lon = b.getInt(p + 1) / 65536f, lat = b.getInt(p + 5) / 65536f;
            return Math.abs(lat) > 90 || Math.abs(lon) > 180 || lat == 0 && lon == 0 ? null : new float[]{lat, lon};
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Anfang und Ende des Inhalts eines MP4-Feldes, oder null. */
    static long[] feld(java.nio.channels.FileChannel c, long von, long bis, String name) throws IOException {
        while (von + 8 <= bis) {
            java.nio.ByteBuffer b = lies(c, von, 16);
            long n = b.getInt(0) & 0xffffffffL;
            int kopf = 8;
            if (n == 1) {
                n = b.getLong(8);
                kopf = 16;
            } else if (n == 0) n = bis - von;
            if (n < kopf) return null;
            if (new String(b.array(), 4, 4, java.nio.charset.StandardCharsets.ISO_8859_1).equals(name)) return new long[]{von + kopf, Math.min(bis, von + n)};
            von += n;
        }
        return null;
    }

    private static java.nio.ByteBuffer lies(java.nio.channels.FileChannel c, long von, int n) throws IOException {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(n);
        while (b.hasRemaining() && c.read(b, von + b.position()) > 0) ;
        return b;
    }

    static boolean abgebrochen() {
        return abgebrochen;
    }

    static void abbrechen() {
        abgebrochen = true;
        HAUPT.post(() -> {
            if (laeuft == null) return;
            laeuft.cancel();
            laeuft = null;
            warten.completeExceptionally(new Abgebrochen());
        });
    }

    /** Fortschritt in Prozent, -1 solange unbekannt. */
    static int stand() {
        CompletableFuture<Integer> f = new CompletableFuture<>();
        HAUPT.post(() -> {
            ProgressHolder p = new ProgressHolder();
            f.complete(laeuft != null && laeuft.getProgress(p) == Transformer.PROGRESS_STATE_AVAILABLE ? p.progress : -1);
        });
        try {
            return f.get();
        } catch (InterruptedException | ExecutionException e) {
            return -1;
        }
    }

    /** Rechnet genau wie die CSS-Filter der Vorschau: brightness, contrast, saturate, sepia, nach jedem Schritt auf 0 bis 1 begrenzt. */
    private static final class Farbe implements GlEffect {
        private final float[] w;

        Farbe(float[] w) {
            this.w = w;
        }

        @Override
        public BaseGlShaderProgram toGlShaderProgram(Context k, boolean hdr) throws VideoFrameProcessingException {
            return new Programm(w, hdr);
        }
    }

    private static final class Programm extends BaseGlShaderProgram {
        private static final String ECKEN = "attribute vec4 aPos;varying vec2 vT;void main(){gl_Position=aPos;vT=aPos.xy*0.5+0.5;}";
        private static final String FARBEN = "precision highp float;varying vec2 vT;uniform sampler2D uTex;uniform float uB,uC,uS,uW;"
                + "void main(){vec4 t=texture2D(uTex,vT);vec3 c=clamp(t.rgb*uB,0.0,1.0);c=clamp((c-0.5)*uC+0.5,0.0,1.0);"
                + "c=clamp(mix(vec3(dot(c,vec3(0.213,0.715,0.072))),c,uS),0.0,1.0);"
                + "vec3 s=vec3(dot(c,vec3(0.393,0.769,0.189)),dot(c,vec3(0.349,0.686,0.168)),dot(c,vec3(0.272,0.534,0.131)));"
                + "gl_FragColor=vec4(clamp(mix(c,s,uW),0.0,1.0),t.a);}";
        private final GlProgram p;

        Programm(float[] w, boolean hdr) throws VideoFrameProcessingException {
            super(hdr, 1);
            try {
                p = new GlProgram(ECKEN, FARBEN);
                p.setBufferAttribute("aPos", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE);
                String[] n = {"uB", "uC", "uS", "uW"};
                for (int i = 0; i < 4; i++) p.setFloatUniform(n[i], w[i]);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
        }

        @Override
        public Size configure(int breite, int hoehe) {
            return new Size(breite, hoehe);
        }

        @Override
        public void drawFrame(int textur, long zeit) throws VideoFrameProcessingException {
            try {
                p.use();
                p.setSamplerTexIdUniform("uTex", textur, 0);
                p.bindAttributesAndUniforms();
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e, zeit);
            }
        }

        @Override
        public void release() throws VideoFrameProcessingException {
            super.release();
            try {
                p.delete();
            } catch (GlUtil.GlException e) {
                throw new VideoFrameProcessingException(e);
            }
        }
    }
}
