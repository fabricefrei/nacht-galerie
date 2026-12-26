package app.nacht.galerie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

import java.util.concurrent.Executor;

/**
 * Liegt unter der Oberfläche und zeichnet das HDR-Foto. Die Oberfläche macht dafür an dieser Stelle ein Loch
 * und meldet laufend, wo das Foto gerade liegt. Gesten und Knöpfe bleiben dadurch, wie sie sind.
 */
final class HdrFlaeche extends View {
    private final Executor arbeiter;
    private final Paint stift = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Matrix umkehr = new Matrix();
    private final RectF ganz = new RectF();
    private final Rect teilOrt = new Rect();
    private HdrBild foto;
    /** Feste Stelle statt eingepasst, für das Bild aus dem Editor. */
    private RectF ort;
    private Bitmap teil;
    private float x;
    private float y;
    private float zoom = 1;
    private volatile int auftrag;
    private final Runnable schaerfen = this::schaerfen;

    HdrFlaeche(Context k, Executor arbeiter) {
        super(k);
        this.arbeiter = arbeiter;
        setVisibility(INVISIBLE);
    }

    /** Neues Foto, oder dasselbe aus einer grösseren Datei: Dann bleibt die Lage. */
    void setze(HdrBild f, boolean gleicheLage) {
        HdrBild alt = foto;
        foto = f;
        teilWeg();
        if (!gleicheLage) {
            x = y = 0;
            zoom = 1;
        }
        if (alt != null && alt != f) arbeiter.execute(alt::schliessen);
        invalidate();
        bald();
    }

    /** Bild genau an diese Stelle legen, in Bildschirmpunkten. */
    void setze(HdrBild f, RectF ort) {
        this.ort = ort;
        setze(f, true);
    }

    void ort(RectF ort) {
        if (ort.equals(this.ort)) return;
        this.ort = ort;
        invalidate();
    }

    /** Verschiebung in Bildschirmpunkten von der Mitte aus, Zoom 1 = ganzes Foto. */
    void lage(float x, float y, float zoom) {
        if (this.x == x && this.y == y && this.zoom == zoom) return;
        this.x = x;
        this.y = y;
        this.zoom = zoom;
        invalidate();
        bald();
    }

    private void teilWeg() {
        auftrag++;
        teil = null;
    }

    private void bald() {
        removeCallbacks(schaerfen);
        if (foto != null) postDelayed(schaerfen, 160);
    }

    private float massstab() {
        float w = foto.quer() ? foto.hoehe : foto.breite;
        float h = foto.quer() ? foto.breite : foto.hoehe;
        return Math.min(getWidth() / w, getHeight() / h) * zoom;
    }

    private Matrix rechne() {
        matrix.reset();
        if (ort != null) {
            ganz.set(0, 0, foto.breite, foto.hoehe);
            matrix.setRectToRect(ganz, ort, Matrix.ScaleToFit.FILL);
            return matrix;
        }
        foto.aufrichten(matrix);
        float s = massstab();
        float w = (foto.quer() ? foto.hoehe : foto.breite) * s;
        float h = (foto.quer() ? foto.breite : foto.hoehe) * s;
        matrix.postScale(s, s);
        matrix.postTranslate((getWidth() - w) / 2 + x, (getHeight() - h) / 2 + y);
        return matrix;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (foto == null || getWidth() == 0) return;
        c.save();
        c.concat(rechne());
        ganz.set(0, 0, foto.breite, foto.hoehe);
        c.drawBitmap(foto.bild, null, ganz, stift);
        if (teil != null) c.drawBitmap(teil, null, teilOrt, stift);
        c.restore();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        bald();
    }

    /** Steht das Foto still und ist es vergrössert, den sichtbaren Teil in voller Auflösung nachladen. */
    private void schaerfen() {
        HdrBild f = foto;
        if (f == null || getWidth() == 0 || getVisibility() != VISIBLE) return;
        if (zoom < 1.05f) {
            if (teil != null) {
                teilWeg();
                invalidate();
            }
            return;
        }
        float s = massstab();
        float da = (float) f.bild.getWidth() / f.breite;
        if (da >= s * .95f || da >= .99f || !rechne().invert(umkehr)) return;
        RectF r = new RectF(0, 0, getWidth(), getHeight());
        umkehr.mapRect(r);
        Rect z = new Rect(Math.max(0, (int) r.left - 32), Math.max(0, (int) r.top - 32), Math.min(f.breite, (int) r.right + 32), Math.min(f.hoehe, (int) r.bottom + 32));
        if (z.width() < 8 || z.height() < 8 || teil != null && teilOrt.contains(z) && teilOrt.width() <= z.width() * 2) return;
        int st = 1;
        while (st * 2 <= 1 / s || (long) z.width() * z.height() / st / st > 14_000_000L) st *= 2;
        if (1f / st <= da) return;
        int stufe = st;
        int nr = ++auftrag;
        arbeiter.execute(() -> {
            if (nr != auftrag) return;
            Bitmap b = f.ausschnitt(z, stufe);
            if (b != null) post(() -> {
                if (nr != auftrag || foto != f) return;
                teil = b;
                teilOrt.set(z);
                invalidate();
            });
        });
    }
}
