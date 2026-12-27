//! Die eigentliche Entwicklung: Zuschnitt, Licht, Farbe, danach getrennte Schultern für SDR und HDR.

use crate::aufnahme::{Aufnahme, Qualitaet};
use crate::farbe::{self, y2020, Grundfarben, M3, WEISS};
use crate::regler::Regler;
use rayon::prelude::*;

/// Mittleres Grau, Bezugspunkt für Kontrast, Schatten und Lichter.
const GRAU: f32 = 0.18;
/// Grundkontrast, damit "0" nicht flau wirkt wie ein rohes RAW.
const GRUNDKONTRAST: f32 = 1.13;

/// So viele Blendenstufen gewinnen die hellsten Lichter in HDR.
const LEUCHTEN: f32 = 1.5;

/// Kantentreue Helligkeitskarte (schneller Guided Filter). Schatten und Lichter wirken über sie
/// auf Flächen statt auf einzelne Bildpunkte, so bleibt die feine Zeichnung erhalten.
pub(crate) struct Maske {
    w: usize,
    h: usize,
    a: Vec<f32>,
    b: Vec<f32>,
}

fn lg(y: f32) -> f32 {
    (y.max(2e-5) / GRAU).log2()
}

/// Mittelwert über ein Quadrat mit Radius r, getrennt nach Zeilen und Spalten.
fn kasten(v: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    let zeilen = |v: &[f32], w: usize| -> Vec<f32> {
        let mut o = vec![0.0; v.len()];
        o.par_chunks_exact_mut(w).zip(v.par_chunks_exact(w)).for_each(|(o, z)| {
            let mut s = vec![0.0f64; w + 1];
            for x in 0..w {
                s[x + 1] = s[x] + f64::from(z[x]);
            }
            for (x, o) in o.iter_mut().enumerate() {
                let (a, b) = (x.saturating_sub(r), (x + r + 1).min(w));
                *o = ((s[b] - s[a]) / (b - a) as f64) as f32;
            }
        });
        o
    };
    let drehen = |v: &[f32], w: usize, h: usize| -> Vec<f32> {
        let mut o = vec![0.0; v.len()];
        o.par_chunks_exact_mut(h).enumerate().for_each(|(x, o)| o.iter_mut().enumerate().for_each(|(y, o)| *o = v[y * w + x]));
        o
    };
    let t = drehen(&zeilen(v, w), w, h);
    drehen(&zeilen(&t, h), h, w)
}

impl Maske {
    pub(crate) fn neu(px: &[[f32; 3]], w: usize, h: usize) -> Maske {
        let n = (w.max(h) / 500).max(1);
        let (mw, mh) = (w.div_ceil(n), h.div_ceil(n));
        let mut l = vec![0.0f32; mw * mh];
        l.par_chunks_exact_mut(mw).enumerate().for_each(|(y, z)| {
            for (x, z) in z.iter_mut().enumerate() {
                let (mut s, mut c) = (0.0, 0.0);
                for yy in y * n..((y + 1) * n).min(h) {
                    for p in &px[yy * w + x * n..yy * w + ((x + 1) * n).min(w)] {
                        s += y2020(*p);
                        c += 1.0;
                    }
                }
                *z = lg(s / c);
            }
        });
        let r = (mw.max(mh) / 40).max(2);
        let m = kasten(&l, mw, mh, r);
        let q = kasten(&l.iter().map(|v| v * v).collect::<Vec<_>>(), mw, mh, r);
        let a: Vec<f32> = m.iter().zip(&q).map(|(m, q)| { let v = (q - m * m).max(0.0); v / (v + 0.7) }).collect();
        let b: Vec<f32> = m.iter().zip(&a).map(|(m, a)| m * (1.0 - a)).collect();
        Maske { a: kasten(&a, mw, mh, r), b: kasten(&b, mw, mh, r), w: mw, h: mh }
    }

    /// Geglättete Helligkeit an der Stelle u, v (0..1) für einen Bildpunkt mit Helligkeit `l`.
    fn an(&self, u: f32, v: f32, l: f32) -> f32 {
        let (x, y) = ((u * self.w as f32 - 0.5).clamp(0.0, (self.w - 1) as f32), (v * self.h as f32 - 0.5).clamp(0.0, (self.h - 1) as f32));
        let (x0, y0) = (x as usize, y as usize);
        let (x1, y1, fx, fy) = ((x0 + 1).min(self.w - 1), (y0 + 1).min(self.h - 1), x.fract(), y.fract());
        let p = |t: &[f32]| {
            let o = t[y0 * self.w + x0] * (1.0 - fx) + t[y0 * self.w + x1] * fx;
            let u = t[y1 * self.w + x0] * (1.0 - fx) + t[y1 * self.w + x1] * fx;
            o * (1.0 - fy) + u * fy
        };
        p(&self.a) * l + p(&self.b)
    }
}

pub struct Histogramm {
    /// 50 Felder von -7 bis +3 Blendenstufen um normales Weiss, Summe 1. Ab Feld 35 beginnt HDR.
    pub felder: [f32; 50],
    /// Hellste Stelle in Nits (ohne die obersten 0,02 % Ausreisser).
    pub spitze: f32,
    /// Anteil der Bildpunkte heller als normales Weiss, 0..1.
    pub ueber_weiss: f32,
    /// Feine Zählung, damit sich Streifen eines Bilds zusammenzählen lassen.
    pub(crate) zahl: [u32; 400],
}

pub struct Entwicklung {
    pub w: usize,
    pub h: usize,
    /// Linear, 0..1, Display P3 oder der verlangte Farbraum
    pub sdr: Vec<[f32; 3]>,
    /// Linear, BT.2020, 1.0 = Weiss, bis `spitze`. Fehlt, wenn HDR aus ist.
    pub hdr: Option<Vec<[f32; 3]>>,
    /// Hellster möglicher Wert, bezogen auf Weiss.
    pub spitze: f32,
    pub histogramm: Histogramm,
}

/// Zuschnitt und Drehung: rechnet Ausgabepunkte in Quellpunkte um.
struct Geometrie {
    w: usize,
    h: usize,
    schritt: f32,
    mitte: (f32, f32),
    sincos: (f32, f32),
    gedreht: (f32, f32),
    drehung: u8,
    spiegeln: bool,
    genau: bool,
    /// Erster Bildpunkt, falls nur ein Teil gerechnet wird.
    ab: (usize, usize),
}

impl Geometrie {
    fn neu(sw: usize, sh: usize, r: &Regler, kante: usize) -> Geometrie {
        let (rw, rh) = if r.drehung % 2 == 1 { (sh as f32, sw as f32) } else { (sw as f32, sh as f32) };
        let ar = r.format.verhaeltnis().unwrap_or(rw / rh);
        let (mut cw, mut ch) = (rw.min(rh * ar), rh.min(rw / ar));
        let t = r.neigung.to_radians();
        let (s, c) = (t.sin(), t.cos());
        let huelle = |cw: f32, ch: f32| (cw * c + ch * s.abs(), cw * s.abs() + ch * c);
        let (bw, bh) = huelle(cw, ch);
        let f = (rw / bw).min(rh / bh).min(1.0);
        cw *= f;
        ch *= f;
        let (bw, bh) = huelle(cw, ch);
        let mitte = (rw / 2.0 + r.versatz[0] * (rw - bw).max(0.0) / 2.0, rh / 2.0 + r.versatz[1] * (rh - bh).max(0.0) / 2.0);
        let schritt = (cw.max(ch) / kante as f32).max(1.0);
        let (w, h) = (((cw / schritt).floor() as usize).max(1), ((ch / schritt).floor() as usize).max(1));
        let mut g = Geometrie { w, h, schritt, mitte, sincos: (s, c), gedreht: (rw, rh), drehung: r.drehung, spiegeln: r.spiegeln, genau: schritt == 1.0 && t == 0.0, ab: (0, 0) };
        if g.genau {
            // Auf ganze Bildpunkte legen, dann bleibt jeder Punkt unverändert scharf
            let ecke = |m: f32, n: usize| (m - n as f32 / 2.0).round() + n as f32 / 2.0;
            g.mitte = (ecke(mitte.0, w), ecke(mitte.1, h));
        }
        g
    }

    /// Mittelpunkt des Ausgabepunkts in Quellkoordinaten (Bildpunktmitte = ganze Zahl + 0,5).
    fn quelle(&self, x: usize, y: usize) -> (f32, f32) {
        let (x, y) = (x + self.ab.0, y + self.ab.1);
        let (dx, dy) = ((x as f32 + 0.5 - self.w as f32 / 2.0) * self.schritt, (y as f32 + 0.5 - self.h as f32 / 2.0) * self.schritt);
        let (s, c) = self.sincos;
        let (px, py) = (dx * c + dy * s + self.mitte.0, -dx * s + dy * c + self.mitte.1);
        let (rw, rh) = self.gedreht;
        let (sx, sy, sw) = match self.drehung % 4 {
            0 => (px, py, rw),
            1 => (py, rw - px, rh),
            2 => (rw - px, rh - py, rw),
            _ => (rh - py, px, rh),
        };
        (if self.spiegeln { sw - sx } else { sx }, sy)
    }
}

fn holen(px: &[[f32; 3]], w: usize, h: usize, x: f32, y: f32, genau: bool, schritt: f32) -> [f32; 3] {
    let an = |x: isize, y: isize| px[y.clamp(0, h as isize - 1) as usize * w + x.clamp(0, w as isize - 1) as usize];
    if genau {
        return an(x.floor() as isize, y.floor() as isize);
    }
    if schritt > 1.5 {
        // Verkleinern: Mittelwert über die abgedeckte Fläche
        let r = schritt / 2.0;
        let (x0, x1) = ((x - r).round() as isize, (x + r).round() as isize);
        let (y0, y1) = ((y - r).round() as isize, (y + r).round() as isize);
        let (mut s, mut n) = ([0.0f32; 3], 0.0);
        for yy in y0..y1.max(y0 + 1) {
            for xx in x0..x1.max(x0 + 1) {
                let p = an(xx, yy);
                (0..3).for_each(|c| s[c] += p[c]);
                n += 1.0;
            }
        }
        return s.map(|v| v / n);
    }
    // Catmull-Rom hält gedrehte Bilder scharf. Begrenzt auf die Nachbarn, damit keine Säume entstehen.
    let (fx, fy) = (x - 0.5, y - 0.5);
    let (ix, iy) = (fx.floor(), fy.floor());
    let k = |t: f32| [t * (-0.5 + t * (1.0 - 0.5 * t)), 1.0 + t * t * (1.5 * t - 2.5), t * (0.5 + t * (2.0 - 1.5 * t)), t * t * (0.5 * t - 0.5)];
    let (kx, ky) = (k(fx - ix), k(fy - iy));
    let (mut s, mut lo, mut hi) = ([0.0f32; 3], [f32::MAX; 3], [f32::MIN; 3]);
    for (j, wy) in ky.iter().enumerate() {
        for (i, wx) in kx.iter().enumerate() {
            let p = an(ix as isize + i as isize - 1, iy as isize + j as isize - 1);
            for c in 0..3 {
                s[c] += p[c] * wx * wy;
                if (1..3).contains(&i) && (1..3).contains(&j) {
                    lo[c] = lo[c].min(p[c]);
                    hi[c] = hi[c].max(p[c]);
                }
            }
        }
    }
    std::array::from_fn(|c| s[c].clamp(lo[c], hi[c]))
}

fn weich(a: f32, b: f32, x: f32) -> f32 {
    let t = ((x - a) / (b - a)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Bis `knie` unverändert, darüber weich auslaufend bis `spitze`.
fn schulter(x: f32, knie: f32, spitze: f32) -> f32 {
    if x <= knie {
        x
    } else {
        let r = (spitze - knie).max(1e-3);
        knie + r * (1.0 - (-(x - knie) / r).exp())
    }
}

/// Schulter für HDR: `max` landet genau auf `spitze`, und bis dorthin bleibt jede Stufe unterscheidbar.
/// Passt alles unter die Spitze, bleibt das Bild unverändert.
fn hdr_schulter(x: f32, knie: f32, spitze: f32, max: f32) -> f32 {
    if x <= knie || max <= spitze {
        return x.min(spitze);
    }
    let r = (spitze - knie).max(1e-3);
    let a = (max - knie) / r - 1.0;
    let t = (x - knie) / (max - knie);
    (knie + r * t * (1.0 + a) / (1.0 + a * t)).min(spitze)
}

/// Ein HDR-Bildpunkt für einen Bildschirm, der gerade nur `spielraum`-mal heller als Weiss werden kann.
/// Bis Weiss bleibt alles gleich, darüber wird eingepasst statt abgeschnitten.
pub fn fuer_bildschirm(p: [f32; 3], spielraum: f32, spitze: f32) -> [f32; 3] {
    let m = p[0].max(p[1]).max(p[2]);
    if spitze <= spielraum || m <= 0.0 {
        return p;
    }
    let knie = (spielraum * 0.6).min(1.0);
    let f = hdr_schulter(m, knie, spielraum, spitze) / m;
    p.map(|v| v * f)
}

/// Mischung aus "je Kanal" (Lichter bleichen natürlich aus) und "nach Helligkeit" (Farbton bleibt).
fn tonen(p: [f32; 3], spitze: f32, s: impl Fn(f32) -> f32) -> [f32; 3] {
    let y = y2020(p).max(1e-6);
    let f = s(y) / y;
    std::array::from_fn(|c| (0.6 * s(p[c]) + 0.4 * p[c] * f).clamp(0.0, spitze))
}

/// Farben, die in P3 nicht vorkommen, zur Helligkeit hin einziehen statt hart abzuschneiden.
pub fn einpassen(p: [f32; 3], y: f32, max: f32) -> [f32; 3] {
    let lo = p[0].min(p[1]).min(p[2]);
    if lo >= 0.0 {
        return p.map(|v| v.min(max));
    }
    let k = if y > 0.0 { y / (y - lo) } else { 0.0 };
    p.map(|v| (y + (v - y) * k).clamp(0.0, max))
}

struct Ton {
    kanal: [f32; 3],
    ev: f32,
    schatten: f32,
    lichter: f32,
    kontrast: f32,
    schwarz: f32,
    saettigung: f32,
    spitze: f32,
    /// Tonkurve der Kamera, sonst der feste Grundkontrast
    kurve: Option<Vec<f32>>,
    matrix: M3,
    mischer: Option<Mischer>,
    leuchten: f32,
    /// HDR-Stärke 0..1
    staerke: f32,
    /// So viele Blendenstufen gewinnen die hellsten Lichter
    stufen: f32,
    /// Hellste Stelle der Aufnahme nach Belichtung und Kurve, vor der HDR-Schulter.
    max: f32,
}

impl Ton {
    fn neu(r: &Regler, grund_ev: f32, kamera: &Kameralook, hoechst: f32) -> Ton {
        let l = r.look.werte();
        let (te, ti) = (r.temperatur / 100.0 + l.temperatur, r.toenung / 100.0);
        let mut kanal = [2f32.powf(te * 0.55), 2f32.powf(-ti * 0.35), 2f32.powf(-te * 0.7)];
        let y = y2020(kanal);
        kanal.iter_mut().for_each(|k| *k /= y);
        let ko = r.kontrast / 100.0 + l.kontrast;
        let mut t = Ton {
            max: 0.0,
            kanal,
            ev: r.belichtung + grund_ev,
            schatten: r.schatten / 100.0 * 1.8,
            lichter: r.lichter / 100.0 * 1.8,
            kontrast: if kamera.kurve.is_some() { 1.0 } else { GRUNDKONTRAST } * (1.0 + if ko > 0.0 { 0.5 } else { 0.35 } * ko),
            schwarz: r.schwarz / 100.0 + l.schwarz,
            saettigung: l.saettigung * (1.0 + r.saettigung / 100.0),
            spitze: if r.hdr { 1.0 + (r.spitze / WEISS - 1.0) * r.hdr_staerke / 100.0 } else { 1.0 },
            staerke: if r.hdr { r.hdr_staerke / 100.0 } else { 0.0 },
            // Mehr Platz nach oben bekommen nur die hellsten Lichter
            stufen: LEUCHTEN + (r.spitze / farbe::SPITZE).log2(),
            kurve: kamera.kurve.clone(),
            matrix: {
                let t = r.kamerafarben / 100.0;
                std::array::from_fn(|i| std::array::from_fn(|j| kamera.farbe[i][j] * t + if i == j { 1.0 - t } else { 0.0 }))
            },
            mischer: Mischer::neu(r),
            // Besteht das halbe Foto aus Weiss, soll es nicht blenden
            leuchten: 1.0 - weich(0.12, 0.55, kamera.weiss),
        };
        // Ohne den Regler "Lichter", sonst würde sich seine Wirkung selbst aufheben
        let (li, sch) = (std::mem::take(&mut t.lichter), std::mem::take(&mut t.schatten));
        let y = y2020(t.szene([hoechst; 3], lg(hoechst)));
        t.max = y * t.leuchtfaktor(y);
        (t.lichter, t.schatten) = (li, sch);
        t
    }

    /// Szene nach Szene: alles ausser der Schulter. `flaeche` ist die geglättete Helligkeit (ohne Belichtung).
    fn szene(&self, p: [f32; 3], flaeche: f32) -> [f32; 3] {
        let m = flaeche + self.ev;
        let mut g = self.ev;
        if self.schatten != 0.0 {
            g += self.schatten * weich(-0.3, -4.0, m) * (1.0 - 0.7 * weich(-7.0, -11.0, m));
        }
        if self.lichter != 0.0 {
            g += self.lichter * weich(0.2, 3.2, m);
        }
        let f = 2f32.powf(g);
        let p: [f32; 3] = std::array::from_fn(|c| p[c] * self.kanal[c] * f);
        let vorher = y2020(p).max(0.0);
        let mut p = einpassen(farbe::mal(&self.matrix, p), vorher, f32::MAX);
        // Kontrast um mittleres Grau. Nach oben schwächer, das übernimmt die Schulter.
        let y = y2020(p).max(2e-5);
        let l = lg(y);
        let k = if l < 0.0 { self.kontrast } else { 1.0 + (self.kontrast - 1.0) * (1.0 - 0.5 * weich(0.0, 4.0, l)) };
        let l = l * k;
        let ziel = GRAU * 2f32.powf(l + self.kurve.as_ref().map_or(0.0, |k| kurve_an(k, l)));
        // Schwarzpunkt: negativ zieht ab, positiv hebt mattes Schwarz an
        let ziel = if self.schwarz < 0.0 {
            let o = -self.schwarz * 0.02;
            ((ziel * ziel) / (ziel + o)).max(0.0)
        } else {
            ziel
        };
        let f = ziel / y;
        let heben = if self.schwarz > 0.0 { self.schwarz * 0.02 * (-ziel * 6.0).exp() } else { 0.0 };
        p.iter_mut().for_each(|v| *v = *v * f + heben);
        if self.saettigung != 1.0 {
            let y = y2020(p);
            p = p.map(|v| y + (v - y) * self.saettigung);
        }
        if let Some(m) = &self.mischer {
            p = m.anwenden(p);
        }
        // Werte unter null entstehen bei sehr satten Farben und Rauschen
        let y = y2020(p).max(0.0);
        einpassen(p, y, f32::MAX)
    }

    fn sdr(&self, p: [f32; 3]) -> [f32; 3] {
        tonen(p, 1.0, |x| schulter(x, 0.32, 1.0))
    }

    fn hdr(&self, p: [f32; 3]) -> [f32; 3] {
        // Knie wandert mit der Stärke, bei 0 % ist HDR gleich SDR
        let t = self.staerke;
        // Das JPG staucht Lichter zusammen. Hier bekommen sie ihren Abstand zu den Mitten zurück.
        if t <= 0.0 {
            return self.sdr(p);
        }
        let f = self.leuchtfaktor(y2020(p));
        let knie = 0.32 + 0.48 * t;
        tonen(p.map(|v| v * f), self.spitze, |x| hdr_schulter(x, knie, self.spitze, self.max))
    }

    fn leuchtfaktor(&self, y: f32) -> f32 {
        let t = self.staerke;
        2f32.powf(self.stufen * self.leuchten * (1.0 + 0.5 * self.lichter / 1.8) * t * weich(-1.2, 1.3, y.max(1e-6).log2()))
    }
}

/// Was die Kamera aus dem RAW gemacht hat, gemessen am eingebetteten JPG.
#[derive(Clone, Debug)]
pub(crate) struct Kameralook {
    /// Zuschlag in Blendenstufen je Szenenhelligkeit, Stützstellen siehe `K_VON`.
    pub kurve: Option<Vec<f32>>,
    /// Farbmatrix in linearem BT.2020, Grau bleibt Grau.
    pub farbe: M3,
    /// Anteil fast weisser Fläche im JPG, 0..1.
    pub weiss: f32,
}

impl Default for Kameralook {
    fn default() -> Self {
        Kameralook { kurve: None, farbe: [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]], weiss: 0.0 }
    }
}

const K_VON: f32 = -11.0;
const K_SCHRITT: f32 = 0.25;
const K_ZAHL: usize = 73;

fn kurve_an(k: &[f32], l: f32) -> f32 {
    let t = ((l - K_VON) / K_SCHRITT).clamp(0.0, (k.len() - 1) as f32);
    let i = (t as usize).min(k.len() - 2);
    k[i] + (k[i + 1] - k[i]) * (t - i as f32)
}

/// Lebendigkeit und die Regler für einzelne Farben, gerechnet in OKLCh.
struct Mischer {
    lebendig: f32,
    baender: Option<[[f32; 3]; 8]>,
}

/// Farbwinkel der acht Bänder in OKLCh, in Grad: Rot, Orange, Gelb, Grün, Türkis, Blau, Violett, Magenta.
const WINKEL: [f32; 8] = [25.0, 58.0, 100.0, 140.0, 195.0, 255.0, 300.0, 345.0];

impl Mischer {
    fn neu(r: &Regler) -> Option<Mischer> {
        let b = r.farben.iter().flatten().any(|v| *v != 0.0).then(|| r.farben.map(|b| b.map(|v| v / 100.0)));
        (r.lebendigkeit != 0.0 || b.is_some()).then_some(Mischer { lebendig: r.lebendigkeit / 100.0, baender: b })
    }

    fn anwenden(&self, p: [f32; 3]) -> [f32; 3] {
        let [l, a, b] = farbe::nach_oklab(p.map(|v| v.max(0.0)));
        let c = (a * a + b * b).sqrt();
        if l < 1e-4 || c < 1e-5 {
            return p;
        }
        let mut h = b.atan2(a).to_degrees().rem_euclid(360.0);
        // Buntheit relativ zur Helligkeit, damit helle HDR-Farben gleich behandelt werden
        let bunt = c / l;
        let mut f = 1.0;
        if self.lebendig != 0.0 {
            // Blasse Farben stark, satte kaum. Hauttöne halb.
            let haut = 1.0 - 0.5 * (1.0 - ((h - 55.0).abs() / 30.0).min(1.0));
            let v = self.lebendig * (1.0 - 0.85 * weich(0.06, 0.30, bunt)) * if self.lebendig > 0.0 { haut } else { 1.0 };
            f *= if v > 0.0 { 1.0 + 1.1 * v } else { 1.0 + 0.9 * v };
        }
        let mut hell = 0.0;
        if let Some(t) = &self.baender {
            // Zwischen den beiden nächsten Bändern überblenden
            let i = (0..8).rev().find(|i| h >= WINKEL[*i]).unwrap_or(7);
            let j = (i + 1) % 8;
            let breite = (WINKEL[j] - WINKEL[i]).rem_euclid(360.0);
            let x = weich(0.0, 1.0, (h - WINKEL[i]).rem_euclid(360.0) / breite);
            let v: [f32; 3] = std::array::from_fn(|k| t[i][k] * (1.0 - x) + t[j][k] * x);
            // Graues hat keine verlässliche Farbe
            let sicher = weich(0.01, 0.05, bunt);
            h += v[0] * 35.0 * sicher;
            f *= 1.0 + v[1] * sicher;
            hell = v[2] * 1.2 * sicher * weich(0.02, 0.16, bunt);
        }
        let (s, k) = h.to_radians().sin_cos();
        let y = y2020(p).max(0.0);
        let q = farbe::von_oklab([l, c * f * k, c * f * s]);
        // Helligkeit bleibt, ausser der Helligkeitsregler der Farbe will es anders
        let g = y / y2020(q).max(1e-6) * 2f32.powf(hell);
        q.map(|v| v * g)
    }
}

/// Schärfen in der logarithmischen Helligkeit, begrenzt gegen Säume.
fn schaerfen(px: &mut [[f32; 3]], w: usize, h: usize, staerke: f32) {
    let l: Vec<f32> = px.par_iter().map(|p| (y2020(*p).max(0.0) + 0.002).log2()).collect();
    px.par_chunks_exact_mut(w).enumerate().for_each(|(y, zeile)| {
        let (o, u) = (y.saturating_sub(1) * w, (y + 1).min(h - 1) * w);
        let m = y * w;
        for (x, p) in zeile.iter_mut().enumerate() {
            let (a, b) = (x.saturating_sub(1), (x + 1).min(w - 1));
            let glatt = (l[o + a] + l[o + b] + l[u + a] + l[u + b] + 2.0 * (l[o + x] + l[u + x] + l[m + a] + l[m + b]) + 4.0 * l[m + x]) / 16.0;
            let f = 2f32.powf(((l[m + x] - glatt) * staerke).clamp(-0.4, 0.4));
            p.iter_mut().for_each(|v| *v *= f);
        }
    });
}

/// Alle Regler anwenden. `kante` begrenzt die längere Seite der Ausgabe.
pub fn entwickle(a: &Aufnahme, r: &Regler, kante: usize) -> Entwicklung {
    entwickle_teil(a, r, kante, [0.0, 0.0, 1.0, 1.0])
}

/// Grösse des fertigen Fotos in voller Auflösung, nach Zuschnitt und Drehung.
pub fn ausgabemasse(a: &Aufnahme, r: &Regler) -> (usize, usize) {
    let g = Geometrie::neu(a.voll.0, a.voll.1, &r.clone().begrenzt(), usize::MAX);
    (g.w, g.h)
}

/// Wie `entwickle`, aber nur das Feld [links, oben, rechts, unten] (0..1) der Ausgabe.
/// Damit lässt sich beim Hineinzoomen der sichtbare Teil scharf rechnen, ohne das ganze Foto.
pub fn entwickle_teil(a: &Aufnahme, r: &Regler, kante: usize, feld: [f32; 4]) -> Entwicklung {
    entwickle_punkte(a, r, kante, in_punkten(a, r, kante, feld), farbe::PP3)
}

/// Feld (0..1) in Bildpunkten der Ausgabe: [links, oben, Breite, Höhe].
pub(crate) fn in_punkten(a: &Aufnahme, r: &Regler, kante: usize, feld: [f32; 4]) -> [usize; 4] {
    let g = Geometrie::neu(a.w, a.h, &r.clone().begrenzt(), kante.max(1));
    let stelle = |t: f32, n: usize| ((t.clamp(0.0, 1.0) * n as f32).round() as usize).min(n);
    let (x0, y0) = (stelle(feld[0], g.w).min(g.w - 1), stelle(feld[1], g.h).min(g.h - 1));
    [x0, y0, stelle(feld[2], g.w).saturating_sub(x0).max(1), stelle(feld[3], g.h).saturating_sub(y0).max(1)]
}

/// Rechnet genau diese Bildpunkte, das SDR-Bild im Farbraum `raum`.
pub(crate) fn entwickle_punkte(a: &Aufnahme, r: &Regler, kante: usize, [x0, y0, w, h]: [usize; 4], raum: Grundfarben) -> Entwicklung {
    let r = r.clone().begrenzt();
    let mut g = Geometrie::neu(a.w, a.h, &r, kante.max(1));
    g.ab = (x0, y0);
    let mut px = vec![[0.0f32; 3]; w * h];
    px.par_chunks_exact_mut(w).enumerate().for_each(|(y, z)| {
        for (x, z) in z.iter_mut().enumerate() {
            let (sx, sy) = g.quelle(x, y);
            *z = holen(&a.rgb, a.w, a.h, sx, sy, g.genau, g.schritt);
        }
    });
    if r.rauschen > 0.0 || r.entrauschen > 0.0 {
        px = crate::rauschen::entrauschen(&px, w, h, &a.rauschen, g.schritt, r.entrauschen / 100.0, r.rauschen.max(r.entrauschen) / 100.0);
    }
    if r.schaerfe > 0.0 && w > 2 && h > 2 {
        // In der verkleinerten Vorschau wirkt dieselbe Einstellung sonst zu stark
        let f = if a.qualitaet == Qualitaet::Voll && g.schritt < 1.5 { 2.6 } else { 0.9 };
        schaerfen(&mut px, w, h, r.schaerfe / 100.0 * f);
    }

    let ton = Ton::neu(&r, a.grund_ev, &a.kamera, a.hoechst);
    let matrix = farbe::zwischen(farbe::P2020, raum);
    let mut sdr = vec![[0.0f32; 3]; w * h];
    let zeilen = |(y, (px, sdr)): (usize, (&mut [[f32; 3]], &mut [[f32; 3]]))| {
        for x in 0..w {
            let (sx, sy) = g.quelle(x, y);
            let p = px[x];
            let fl = a.maske.an(sx / a.w as f32, sy / a.h as f32, lg(y2020(p)));
            let s = ton.szene(p, fl);
            let t = ton.sdr(s);
            sdr[x] = einpassen(farbe::mal(&matrix, t), y2020(t), 1.0);
            px[x] = if r.hdr { ton.hdr(s) } else { t };
        }
    };
    px.par_chunks_exact_mut(w).zip(sdr.par_chunks_exact_mut(w)).enumerate().map(|(i, (a, b))| (i, (a, b))).for_each(zeilen);
    let histogramm = histogramm(zaehlen(&px));
    Entwicklung { w, h, sdr, hdr: r.hdr.then_some(px), spitze: if r.hdr { r.spitze / WEISS } else { 1.0 }, histogramm }
}

/// Feine Zählung in Achtelstufen eines Felds, genügt für Spitze und Anzeige.
fn zaehlen(px: &[[f32; 3]]) -> [u32; 400] {
    px
        .par_chunks(16_384)
        .map(|t| {
            let mut f = [0u32; 400];
            for p in t {
                let i = ((y2020(*p).max(1e-6).log2() + 7.0) * 40.0).clamp(0.0, 399.0) as usize;
                f[i] += 1;
            }
            f
        })
        .reduce(|| [0; 400], |a, b| std::array::from_fn(|i| a[i] + b[i]))
}

pub(crate) fn histogramm(fein: [u32; 400]) -> Histogramm {
    let n = fein.iter().sum::<u32>().max(1) as f32;
    let felder: [f32; 50] = std::array::from_fn(|i| fein[i * 8..i * 8 + 8].iter().sum::<u32>() as f32 / n);
    let ueber = fein[281..].iter().sum::<u32>() as f32 / n;
    let mut rest = (n * 0.0002) as u32;
    let mut top = 0;
    for i in (0..400).rev() {
        if fein[i] > rest {
            top = i;
            break;
        }
        rest -= fein[i];
    }
    Histogramm { felder, spitze: WEISS * 2f32.powf((top as f32 + 0.5) / 40.0 - 7.0), ueber_weiss: ueber, zahl: fein }
}

/// Hellste Stelle, auf Viertelstufen gerundet, damit Vorschau und Export gleich aussehen.
pub(crate) fn hoechstwert(px: &[[f32; 3]]) -> f32 {
    let m = px.par_iter().map(|p| y2020(*p)).reduce(|| 0.01, f32::max);
    2f32.powf((m.log2() * 4.0).ceil() / 4.0).min(3.0)
}

/// Umkehrung der SDR-Schulter: Welcher Szenenwert ergibt diese Helligkeit im JPG?
fn schulter_zurueck(y: f32, knie: f32) -> f32 {
    if y <= knie {
        y
    } else {
        knie - (1.0 - knie) * (1.0 - (y - knie) / (1.0 - knie)).max(1e-4).ln()
    }
}

/// Belichtung, Tonkurve und Farben so bestimmen, dass "alles auf 0" dem JPG der Kamera entspricht.
/// Was im JPG schon weiss ist, bleibt offen: Dort beginnt HDR.
pub(crate) fn angleichen(a: &Aufnahme, jpg: Option<&image::RgbImage>) -> (f32, Kameralook) {
    let kante = jpg.map_or(160, |b| b.width().max(b.height()) as usize);
    let g = Geometrie::neu(a.w, a.h, &Regler::default(), kante);
    let szene: Vec<[f32; 3]> = (0..g.w * g.h)
        .into_par_iter()
        .map(|i| {
            let (x, y) = g.quelle(i % g.w, i / g.w);
            holen(&a.rgb, a.w, a.h, x, y, g.genau, g.schritt)
        })
        .collect();
    // Farben des JPG in linearem BT.2020, Bildpunkt für Bildpunkt an derselben Stelle
    let nach = farbe::zwischen(farbe::PSRGB, farbe::P2020);
    let ziel: Option<Vec<[f32; 3]>> = jpg.filter(|b| b.width() > 8 && b.height() > 8 && ((b.width() as f32 / b.height() as f32) / (g.w as f32 / g.h as f32) - 1.0).abs() < 0.03).map(|b| {
        (0..g.w * g.h)
            .map(|i| {
                let (x, y) = ((i % g.w) as u32 * b.width() / g.w as u32, (i / g.w) as u32 * b.height() / g.h as u32);
                farbe::mal(&nach, b.get_pixel(x, y).0.map(|c| farbe::srgb_dekodieren(f32::from(c) / 255.0)))
            })
            .collect()
    });
    let median = |v: &[f32]| {
        let mut v = v.to_vec();
        v.sort_by(f32::total_cmp);
        v[v.len() / 2]
    };
    let ls: Vec<f32> = szene.iter().map(|p| lg(y2020(*p))).collect();
    let Some(ziel) = ziel else {
        // Ohne JPG: mittlere Helligkeit wie bei einem normalen Foto
        return ((-0.35 - median(&ls)).clamp(-2.0, 5.0), Kameralook::default());
    };
    let lz: Vec<f32> = ziel.iter().map(|p| lg(schulter_zurueck(y2020(*p).clamp(0.0, 0.97), 0.32))).collect();
    let ev = (median(&lz) - median(&ls)).clamp(-3.0, 6.0);
    let weiss = ziel.iter().filter(|p| y2020(**p) > 0.8).count() as f32 / ziel.len().max(1) as f32;
    let mut look = Kameralook { weiss, ..Default::default() };
    // Kurve und Farbe beeinflussen sich, zwei Runden genügen
    for _ in 0..2 {
        let mut s: Vec<f32> = szene.iter().map(|p| lg(y2020(farbe::mal(&look.farbe, *p)) * 2f32.powf(ev))).collect();
        look.kurve = kurve_messen(&mut s, &ziel);
        if let Some(m) = farbe_messen(&szene, &ziel, ev, &look) {
            look.farbe = m;
        }
    }
    (ev, look)
}

/// Gleiche Rangfolge der Helligkeiten: Der soundsovielte Wert der Szene gehört zum soundsovielten im JPG.
fn kurve_messen(s: &mut [f32], ziel: &[[f32; 3]]) -> Option<Vec<f32>> {
    let mut z: Vec<f32> = ziel.iter().map(|p| y2020(*p)).collect();
    s.sort_by(f32::total_cmp);
    z.sort_by(f32::total_cmp);
    let n = s.len();
    let (mut summe, mut zahl) = (vec![0.0f32; K_ZAHL], vec![0.0f32; K_ZAHL]);
    for i in 0..n {
        // Ganz schwarz und ausgebrannt sagt nichts über die Kurve
        if z[i] > 0.0015 && z[i] < 0.90 {
            let k = ((s[i] - K_VON) / K_SCHRITT).round();
            if (0.0..K_ZAHL as f32).contains(&k) {
                summe[k as usize] += lg(schulter_zurueck(z[i], 0.32)) - s[i];
                zahl[k as usize] += 1.0;
            }
        }
    }
    let genug = (n as f32 * 0.002).max(4.0);
    let da: Vec<usize> = (0..K_ZAHL).filter(|k| zahl[*k] >= genug).collect();
    if da.len() < 6 {
        return None;
    }
    let mut d = vec![0.0f32; K_ZAHL];
    for (k, d) in d.iter_mut().enumerate() {
        let wert = |k: usize| (summe[k] / zahl[k]).clamp(-3.0, 2.0);
        let nach = da.iter().position(|x| *x >= k);
        *d = match nach {
            Some(0) => wert(da[0]),
            None => wert(da[da.len() - 1]),
            Some(j) => {
                let (a, b) = (da[j - 1], da[j]);
                wert(a) + (wert(b) - wert(a)) * (k - a) as f32 / (b - a) as f32
            }
        };
    }
    // Glätten, dann die Steigung begrenzen, damit nichts umkippt oder abreisst
    for _ in 0..4 {
        let v = d.clone();
        for k in 1..K_ZAHL - 1 {
            d[k] = (v[k - 1] + 2.0 * v[k] + v[k + 1]) / 4.0;
        }
    }
    let mitte = da[da.len() / 2];
    let (lo, hi) = (-0.65 * K_SCHRITT, 1.2 * K_SCHRITT);
    for k in mitte + 1..K_ZAHL {
        d[k] = d[k].clamp(d[k - 1] + lo, d[k - 1] + hi);
    }
    for k in (0..mitte).rev() {
        d[k] = d[k].clamp(d[k + 1] - hi, d[k + 1] - lo);
    }
    Some(d)
}

/// Farbmatrix, die unsere Farben auf die der Kamera zieht (kleinste Quadrate, Ausreisser zählen weniger).
fn farbe_messen(szene: &[[f32; 3]], ziel: &[[f32; 3]], ev: f32, look: &Kameralook) -> Option<M3> {
    let eins = Kameralook { farbe: Kameralook::default().farbe, ..look.clone() };
    let t = Ton::neu(&Regler { kamerafarben: 100.0, ..Default::default() }, ev, &eins, 1.0);
    let paare: Vec<([f32; 3], [f32; 3], f32)> = szene
        .iter()
        .zip(ziel)
        .filter_map(|(s, z)| {
            let yz = y2020(*z);
            if !(0.008..0.62).contains(&yz) {
                return None;
            }
            let s = t.sdr(t.szene(*s, lg(y2020(*s))));
            let ys = y2020(s);
            // Passt die Helligkeit nicht, liegt hier eine Kante und die Stellen gehören nicht zusammen
            if ys < 0.004 || !(0.55..1.8).contains(&(ys / yz)) {
                return None;
            }
            Some((s.map(|v| v / ys), z.map(|v| v / yz), yz.sqrt()))
        })
        .collect();
    let bunt: f32 = paare.iter().map(|p| p.1.iter().fold(0.0f32, |m, v| m.max((v - 1.0).abs()))).sum::<f32>() / paare.len().max(1) as f32;
    // Schwarzweiss-Filmsimulation: Farbe behalten, der Look Schwarzweiss ist dafür da
    if paare.len() < 300 || bunt < 0.02 {
        return None;
    }
    let mut m = vorgabe();
    for _ in 0..5 {
        // Unbekannt sind die Abweichungen von Grau: Spalte c wirkt auf (s_c - 1), so bleibt Grau erhalten
        let (mut n, mut rechts) = ([[0.0f64; 3]; 3], [[0.0f64; 3]; 3]);
        for (s, z, g) in &paare {
            let q = farbe::mal(&m, *s);
            let f: f32 = (0..3).map(|c| (q[c] - z[c]).powi(2)).sum::<f32>().sqrt();
            let w = f64::from(g / (0.08 + f));
            for i in 0..3 {
                for j in 0..3 {
                    n[i][j] += w * f64::from((s[i] - 1.0) * (s[j] - 1.0));
                    rechts[j][i] += w * f64::from((s[i] - 1.0) * (z[j] - 1.0));
                }
            }
        }
        // Zieht zur Vorgabe, wo das Foto eine Farbe gar nicht enthält
        let zug = paare.len() as f64 * 0.012;
        let v = vorgabe();
        for i in 0..3 {
            n[i][i] += zug;
            for j in 0..3 {
                rechts[j][i] += zug * f64::from(v[j][i]);
            }
        }
        let inv = farbe::umkehren(&n.map(|z| z.map(|v| (v / paare.len() as f64) as f32)))?;
        for j in 0..3 {
            let r: [f32; 3] = std::array::from_fn(|i| (rechts[j][i] / paare.len() as f64) as f32);
            m[j] = std::array::from_fn(|i| (0..3).map(|k| inv[i][k] * r[k]).sum());
        }
        // Grau exakt erhalten: Zeilensumme 1
        for (j, z) in m.iter_mut().enumerate() {
            let s: f32 = z.iter().sum();
            z[j] += 1.0 - s;
        }
    }
    m.iter().flatten().all(|v| v.is_finite() && v.abs() < 3.0).then_some(m)
}

/// Mittlere Farbwiedergabe von Fuji, falls ein Foto zu wenig Farben zum Messen hat.
fn vorgabe() -> M3 {
    let s = 1.2;
    std::array::from_fn(|i| std::array::from_fn(|j| farbe::Y2020[j] * (1.0 - s) + if i == j { s } else { 0.0 }))
}

/// Vorschlag für Belichtung, Lichter, Schatten und Schwarz. Zuschnitt und Farbe bleiben.
pub fn automatisch(a: &Aufnahme, r: &Regler) -> Regler {
    let schritt = (a.rgb.len() / 40_000).max(1);
    let mut l: Vec<f32> = a.rgb.iter().step_by(schritt).map(|p| lg(y2020(*p)) + a.grund_ev).collect();
    l.sort_by(f32::total_cmp);
    let q = |t: f32| l[((l.len() - 1) as f32 * t) as usize];
    let (dunkel, mitte, hell) = (q(0.05), q(0.5), q(0.99));
    let ev = ((-0.6 - mitte) * 0.45).clamp(-1.2, 1.2);
    let rund = |v: f32, s: f32| (v / s).round() * s + 0.0;
    Regler {
        belichtung: rund(ev, 0.05),
        schatten: rund(((-4.2 - (dunkel + ev)) * 14.0).clamp(0.0, 45.0), 1.0),
        // Mit HDR dürfen Lichter leuchten, ohne HDR müssen sie stärker gebändigt werden
        lichter: rund(-((hell + ev - if r.hdr { 3.6 } else { 2.2 }) * 22.0).clamp(0.0, 60.0), 1.0),
        schwarz: rund(-((dunkel + ev + 4.6) * 14.0).clamp(0.0, 35.0), 1.0),
        kontrast: 0.0,
        ..r.clone()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::farbe::SPITZE_REL;
    use crate::regler::Format;

    fn verlauf(w: usize, h: usize) -> Aufnahme {
        // Links dunkel, rechts 16-mal heller als Weiss
        let px = (0..w * h).map(|i| [2f32.powf((i % w) as f32 / w as f32 * 14.0 - 10.0); 3]).collect();
        Aufnahme::aus_licht(px, w, h)
    }

    #[test]
    fn grau_bleibt_grau_und_steigt() {
        let a = verlauf(700, 40);
        let e = entwickle(&a, &Regler { schaerfe: 0.0, ..Default::default() }, 9999);
        let hdr = e.hdr.as_ref().unwrap();
        for bild in [&e.sdr, hdr] {
            let z = &bild[700 * 20..700 * 21];
            for p in z {
                assert!((p[0] - p[1]).abs() < 2e-3 * (1.0 + p[1]) && (p[1] - p[2]).abs() < 2e-3 * (1.0 + p[1]), "Farbstich {p:?}");
            }
            assert!(z.windows(2).all(|q| q[1][1] >= q[0][1] - 1e-5), "Helligkeit muss steigen");
        }
        assert!(e.sdr.iter().flatten().all(|v| (0.0..=1.0).contains(v)));
        assert!(hdr.iter().flatten().all(|v| (0.0..=SPITZE_REL + 1e-3).contains(v)));
        assert!(e.histogramm.spitze > 900.0, "{}", e.histogramm.spitze);
    }

    #[test]
    fn mitten_sind_in_sdr_und_hdr_gleich() {
        let a = verlauf(700, 40);
        let e = entwickle(&a, &Regler::default(), 9999);
        let hdr = e.hdr.unwrap();
        for (s, h) in e.sdr.iter().zip(&hdr).filter(|(s, _)| s[1] < 0.3) {
            assert!((s[1] - h[1]).abs() < 0.01, "{s:?} {h:?}");
        }
    }

    #[test]
    fn lichter_brennen_vor_1000_nits_nicht_aus() {
        // Sechs Blendenstufen über Mittelgrau: Jede Achtelstufe muss sich in HDR noch unterscheiden
        let (w, h) = (640, 8);
        let px: Vec<[f32; 3]> = (0..w * h).map(|i| [0.02 * 2f32.powf((i % w) as f32 / w as f32 * 6.0); 3]).collect();
        let mut a = Aufnahme::aus_licht(px, w, h);
        for ev in [2.0, 3.5, 5.0] {
            a.grund_ev = ev;
            let z = entwickle(&a, &Regler { schaerfe: 0.0, ..Default::default() }, 9999).hdr.unwrap();
            let mut vor = 0.0;
            for x in (400..w).step_by(14) {
                let y = y2020(z[w * 4 + x]);
                assert!(y > vor * 1.002, "ev {ev}, Spalte {x}: {vor} dann {y}");
                vor = y;
            }
            assert!(vor <= SPITZE_REL);
        }
    }

    #[test]
    fn mit_1600_nits_leuchten_nur_die_lichter_mehr() {
        let mut a = verlauf(640, 40);
        a.grund_ev = 1.0;
        let z = |s: f32| entwickle(&a, &Regler { schaerfe: 0.0, spitze: s, ..Default::default() }, 9999);
        let (tausend, mehr) = (z(1000.0), z(1600.0));
        assert_eq!(tausend.sdr, mehr.sdr, "die normale Fassung bleibt gleich");
        let (t, m) = (tausend.hdr.unwrap(), mehr.hdr.unwrap());
        let zeile = 640 * 20;
        let (mut vor, mut max) = (0.0, 0.0f32);
        for x in 0..640 {
            let (t, m) = (y2020(t[zeile + x]), y2020(m[zeile + x]));
            assert!(m >= t * 0.999 && m >= vor * 0.9999, "{x}: {t} {m}");
            if t < 0.4 {
                assert!((m / t - 1.0).abs() < 0.01, "Mitten bleiben: {t} {m}");
            }
            (vor, max) = (m, max.max(m));
        }
        assert!(max * WEISS > 1500.0 && max * WEISS <= 1601.0, "{}", max * WEISS);
        assert!(mehr.histogramm.spitze > 1450.0);
    }

    #[test]
    fn lebendigkeit_und_farbmischer() {
        let a = Aufnahme::aus_licht(vec![[0.15, 0.17, 0.22]; 900], 30, 30);
        let bunt = |r: Regler| { let p = entwickle(&a, &r, 99).sdr[450]; (p[2] - p[0]) / p[1] };
        let n = bunt(Regler::default());
        assert!(bunt(Regler { lebendigkeit: 80.0, ..Default::default() }) > n * 1.3);
        assert!(bunt(Regler { lebendigkeit: -80.0, ..Default::default() }) < n * 0.6);
        let mut blau = Regler::default();
        blau.farben[5][1] = -100.0;
        assert!(bunt(blau) < n * 0.5);
        let mut rot = Regler::default();
        rot.farben[0][1] = -100.0;
        assert!((bunt(rot) - n).abs() < 0.01, "Rot darf Blau nicht ändern");
        let grau = Aufnahme::aus_licht(vec![[0.2; 3]; 900], 30, 30);
        let p = entwickle(&grau, &Regler { lebendigkeit: 100.0, farben: [[100.0; 3]; 8], ..Default::default() }, 99).sdr[450];
        assert!((p[0] - p[2]).abs() < 3e-3, "Grau bleibt grau {p:?}");
    }

    #[test]
    fn hdr_aus_und_staerke_null() {
        let a = verlauf(400, 30);
        let aus = entwickle(&a, &Regler { hdr: false, ..Default::default() }, 9999);
        assert!(aus.hdr.is_none() && aus.histogramm.ueber_weiss == 0.0 && aus.histogramm.spitze <= 205.0);
        let null = entwickle(&a, &Regler { hdr_staerke: 0.0, ..Default::default() }, 9999);
        assert!(null.hdr.unwrap().iter().flatten().all(|v| *v <= 1.0 + 1e-4));
    }

    #[test]
    fn regler_wirken_in_die_richtige_richtung() {
        let a = verlauf(400, 60);
        let y = |r: Regler, x: usize| y2020(entwickle(&a, &r, 9999).hdr.unwrap()[400 * 30 + x]);
        let n = Regler::default();
        assert!(y(Regler { belichtung: 1.0, ..n.clone() }, 150) > y(n.clone(), 150) * 1.5);
        assert!(y(Regler { schatten: 80.0, ..n.clone() }, 120) > y(n.clone(), 120) * 1.4);
        assert!((y(Regler { schatten: 80.0, ..n.clone() }, 380) / y(n.clone(), 380) - 1.0).abs() < 0.05);
        assert!(y(Regler { lichter: -80.0, ..n.clone() }, 370) < y(n.clone(), 370) * 0.86);
        assert!((y(Regler { lichter: -80.0, ..n.clone() }, 120) / y(n.clone(), 120) - 1.0).abs() < 0.05);
        assert!(y(Regler { schwarz: 80.0, ..n.clone() }, 5) > y(n.clone(), 5));
        assert!(y(Regler { schwarz: -80.0, ..n.clone() }, 90) < y(n, 90));
    }

    #[test]
    fn temperatur_und_saettigung() {
        let a = Aufnahme::aus_licht(vec![[0.2, 0.15, 0.1]; 900], 30, 30);
        let p = |r: Regler| entwickle(&a, &r, 99).sdr[450];
        let n = p(Regler::default());
        let warm = p(Regler { temperatur: 60.0, ..Default::default() });
        assert!(warm[0] / warm[2] > n[0] / n[2] * 1.2);
        let sw = p(Regler { look: crate::regler::Look::Schwarzweiss, ..Default::default() });
        assert!((sw[0] - sw[1]).abs() < 1e-3 && (sw[1] - sw[2]).abs() < 1e-3);
    }

    #[test]
    fn zuschnitt_masse_und_lage() {
        let (w, h) = (60, 40);
        // Rot = Spalte, Grün = Zeile: damit lässt sich jeder Punkt wiederfinden
        let px = (0..w * h).map(|i| [(i % w) as f32, (i / w) as f32, 0.0]).collect();
        let a = Aufnahme::aus_licht(px, w, h);
        let g = |r: &Regler| {
            let g = Geometrie::neu(w, h, r, 9999);
            let q = |x, y| { let (sx, sy) = g.quelle(x, y); let p = holen(&a.rgb, w, h, sx, sy, g.genau, g.schritt); (p[0], p[1]) };
            (g.w, g.h, q(0, 0), q(g.w - 1, g.h - 1))
        };
        let n = Regler::default();
        assert_eq!(g(&n), (60, 40, (0.0, 0.0), (59.0, 39.0)));
        assert_eq!(g(&Regler { drehung: 1, ..n.clone() }), (40, 60, (0.0, 39.0), (59.0, 0.0)));
        assert_eq!(g(&Regler { drehung: 2, ..n.clone() }), (60, 40, (59.0, 39.0), (0.0, 0.0)));
        assert_eq!(g(&Regler { drehung: 3, ..n.clone() }), (40, 60, (59.0, 0.0), (0.0, 39.0)));
        assert_eq!(g(&Regler { spiegeln: true, ..n.clone() }), (60, 40, (59.0, 0.0), (0.0, 39.0)));
        assert_eq!(g(&Regler { format: Format::F1x1, ..n.clone() }), (40, 40, (10.0, 0.0), (49.0, 39.0)));
        assert_eq!(g(&Regler { format: Format::F1x1, versatz: [-1.0, 0.0], ..n.clone() }), (40, 40, (0.0, 0.0), (39.0, 39.0)));
        // Geneigt darf kein Punkt ausserhalb des Bildes liegen
        for t in [-15.0, -3.0, 0.7, 12.0] {
            let r = Regler { neigung: t, versatz: [1.0, -1.0], ..n.clone() };
            let g = Geometrie::neu(w, h, &r, 9999);
            for (x, y) in [(0, 0), (g.w - 1, 0), (0, g.h - 1), (g.w - 1, g.h - 1)] {
                let (sx, sy) = g.quelle(x, y);
                assert!((0.0..=w as f32).contains(&sx) && (0.0..=h as f32).contains(&sy), "{t}: {sx} {sy}");
            }
        }
    }

    #[test]
    fn teil_stimmt_mit_dem_ganzen_ueberein() {
        let a = verlauf(600, 300);
        let r = Regler { schaerfe: 0.0, format: Format::F1x1, neigung: 2.0, ..Default::default() };
        let ganz = entwickle(&a, &r, 200);
        let t = entwickle_teil(&a, &r, 200, [0.25, 0.5, 0.75, 1.0]);
        let (x0, y0) = ((ganz.w as f32 * 0.25).round() as usize, (ganz.h as f32 * 0.5).round() as usize);
        for y in 0..t.h {
            for x in 0..t.w {
                assert_eq!(t.sdr[y * t.w + x], ganz.sdr[(y + y0) * ganz.w + x + x0]);
            }
        }
        assert!(t.w * 2 >= ganz.w - 2 && t.h * 2 >= ganz.h - 2);
    }

    #[test]
    fn verkleinern_haelt_die_kante_ein() {
        let e = entwickle(&verlauf(700, 300), &Regler::default(), 200);
        assert_eq!((e.w, e.h), (200, 85));
    }
}
