//! Entrauschen: Das Bild wird in feine bis grobe Zeichnung zerlegt (à-trous-Wavelets). Was in einer Stufe
//! nicht deutlich über dem gemessenen Rauschen liegt, wird gedämpft. Kanten und Muster liegen darüber und bleiben.
//!
//! Gerechnet wird mit der Wurzel des Lichts, dort ist das Rauschen in hellen und dunklen Stellen etwa gleich stark.

use crate::farbe::y2020;
use rayon::prelude::*;

const STUFEN: usize = 5;
const MESSSTUFEN: usize = 7;
/// So weit reicht die gröbste Stufe samt Umgebung.
const RAND: usize = 2 * ((1 << STUFEN) - 1) + 8;
/// Verschiebung vor der Wurzel, etwa das Grundrauschen des Sensors.
const DUNKEL: f32 = 0.0006;

fn wurzel(v: f32) -> f32 {
    // Unter null geradlinig weiter, sonst würden dunkle Stellen beim Mitteln heller oder farbig
    if v >= 0.0 { (v + DUNKEL).sqrt() } else { DUNKEL.sqrt() + v / (2.0 * DUNKEL.sqrt()) }
}

fn zurueck(u: f32) -> f32 {
    let d = DUNKEL.sqrt();
    if u >= d { u * u - DUNKEL } else { (u - d) * 2.0 * d }
}

/// Rauschstärke je Feinheitsstufe, gemessen an den glattesten Stellen des Fotos: Helligkeit, Rot-, Blaudifferenz.
#[derive(Clone, Debug, Default)]
pub(crate) struct Rauschen([[f32; MESSSTUFEN]; 3]);

/// Eine Glättung mit dem B3-Spline, Punktabstand `s`.
fn glaetten(ein: &[f32], aus: &mut [f32], hilf: &mut [f32], w: usize, h: usize, s: usize) {
    let sp = |i: isize, n: usize| {
        // An den Rändern spiegeln
        let n = n as isize;
        let i = if i < 0 { -i } else if i >= n { 2 * n - 2 - i } else { i };
        i.clamp(0, n - 1) as usize
    };
    for y in 0..h {
        let z: [&[f32]; 5] = std::array::from_fn(|k| {
            let q = sp(y as isize + (k as isize - 2) * s as isize, h) * w;
            &ein[q..q + w]
        });
        for (x, o) in hilf[y * w..(y + 1) * w].iter_mut().enumerate() {
            *o = (z[0][x] + z[4][x]) * 0.0625 + (z[1][x] + z[3][x]) * 0.25 + z[2][x] * 0.375;
        }
    }
    for (z, o) in hilf.chunks_exact(w).zip(aus.chunks_exact_mut(w)) {
        let rand = (2 * s).min(w);
        let eins = |x: usize| {
            let p = |k: isize| z[sp(x as isize + k * s as isize, w)];
            (p(-2) + p(2)) * 0.0625 + (p(-1) + p(1)) * 0.25 + z[x] * 0.375
        };
        (0..rand).chain(w.saturating_sub(rand).max(rand)..w).for_each(|x| o[x] = eins(x));
        if w > 4 * s {
            let n = w - 4 * s;
            let (a, b, c, d, e) = (&z[..n], &z[s..s + n], &z[2 * s..2 * s + n], &z[3 * s..3 * s + n], &z[4 * s..]);
            for (i, o) in o[2 * s..2 * s + n].iter_mut().enumerate() {
                *o = (a[i] + e[i]) * 0.0625 + (b[i] + d[i]) * 0.25 + c[i] * 0.375;
            }
        }
    }
}

fn ebenen(px: &[[f32; 3]]) -> [Vec<f32>; 3] {
    let mut e = [vec![0.0; px.len()], vec![0.0; px.len()], vec![0.0; px.len()]];
    for (i, p) in px.iter().enumerate() {
        let y = wurzel(y2020(*p));
        e[0][i] = y;
        e[1][i] = wurzel(p[0]) - y;
        e[2][i] = wurzel(p[2]) - y;
    }
    e
}

impl Rauschen {
    pub(crate) fn messen(px: &[[f32; 3]], w: usize, h: usize) -> Rauschen {
        const K: usize = 256;
        const B: usize = 16;
        if w < 64 || h < 64 {
            return Rauschen::default();
        }
        // Über das Foto verteilte Proben genügen
        let (kw, kh) = (K.min(w), K.min(h));
        let (nx, ny) = ((w / kw).clamp(1, 8), (h / kh).clamp(1, 6));
        let felder: Vec<Vec<[[f32; MESSSTUFEN]; 3]>> = (0..nx * ny)
            .into_par_iter()
            .map(|i| {
                let ort = |k: usize, n: usize, frei: usize| if n > 1 { frei * k / (n - 1) } else { frei / 2 };
                let (x0, y0) = (ort(i % nx, nx, w - kw), ort(i / nx, ny, h - kh));
                let teil: Vec<[f32; 3]> = (0..kh).flat_map(|y| px[(y0 + y) * w + x0..][..kw].iter().copied()).collect();
                let e = ebenen(&teil);
                let (bw, bh) = (kw / B, kh / B);
                let mut aus = vec![[[0.0f32; MESSSTUFEN]; 3]; bw * bh];
                let (mut b, mut hilf) = (vec![0.0; teil.len()], vec![0.0; teil.len()]);
                for (c, e) in e.into_iter().enumerate() {
                    let mut a = e;
                    for s in 0..MESSSTUFEN {
                        glaetten(&a, &mut b, &mut hilf, kw, kh, 1 << s);
                        for y in 0..bh * B {
                            for x in 0..bw * B {
                                let d = a[y * kw + x] - b[y * kw + x];
                                aus[y / B * bw + x / B][c][s] += d * d / (B * B) as f32;
                            }
                        }
                        std::mem::swap(&mut a, &mut b);
                    }
                }
                // Fast Schwarzes und Ausgebranntes rauscht nicht wie der Rest
                (0..bw * bh)
                    .filter(|i| {
                        let hell = (0..B).map(|k| y2020(teil[(i / bw * B + k) * kw + i % bw * B + k])).sum::<f32>() / B as f32;
                        (0.002..0.7).contains(&hell)
                    })
                    .map(|i| aus[i])
                    .collect()
            })
            .collect();
        let felder: Vec<_> = felder.into_iter().flatten().collect();
        if felder.len() < 24 {
            return Rauschen::default();
        }
        // Die glattesten Felder. Grobe Stufen streuen je Feld stärker, das gleicht der Faktor aus.
        const AUSGLEICH: [f32; MESSSTUFEN] = [1.08, 1.12, 1.25, 1.55, 2.0, 2.6, 3.4];
        Rauschen(std::array::from_fn(|c| {
            std::array::from_fn(|s| {
                let mut v: Vec<f32> = felder.iter().map(|f| f[c][s]).collect();
                let k = v.len() / 12;
                *v.select_nth_unstable_by(k, f32::total_cmp).1 * AUSGLEICH[s]
            })
        }))
    }

    /// Rauschleistung der Stufe, wenn vorher um `schritt` verkleinert wurde.
    fn an(&self, c: usize, stufe: usize, schritt: f32) -> f32 {
        let t = (stufe as f32 + schritt.max(1.0).log2()).min((MESSSTUFEN - 1) as f32);
        let i = (t as usize).min(MESSSTUFEN - 2);
        let (a, b) = (self.0[c][i].max(1e-12), self.0[c][i + 1].max(1e-12));
        a * (b / a).powf(t - i as f32)
    }
}

/// `hell` und `farbe` von 0 bis 1. Bei 0,5 ist das meiste weg, ohne dass das Foto glattgebügelt wirkt.
pub(crate) fn entrauschen(px: &[[f32; 3]], w: usize, h: usize, m: &Rauschen, schritt: f32, hell: f32, farbe: f32) -> Vec<[f32; 3]> {
    const STREIFEN: usize = 192;
    let mut aus = vec![[0.0f32; 3]; px.len()];
    aus.par_chunks_mut(w * STREIFEN).enumerate().for_each(|(i, ziel)| {
        let von = i * STREIFEN;
        let n = ziel.len() / w;
        let (a, b) = (von.saturating_sub(RAND), (von + n + RAND).min(h));
        let teil = &px[a * w..b * w];
        let th = b - a;
        let mut e = ebenen(teil);
        let leer = || vec![0.0f32; teil.len()];
        let (mut glatt, mut hilf, mut kraft, mut kraft2) = (leer(), leer(), leer(), leer());
        for (c, e) in e.iter_mut().enumerate() {
            let (t2, boden) = if c == 0 { (4.0 * hell, 0.06) } else { (9.0 * farbe, 0.0) };
            if t2 <= 0.0 {
                continue;
            }
            let mut summe = leer();
            for s in 0..STUFEN {
                glaetten(e, &mut glatt, &mut hilf, w, th, 1 << s);
                let grenze = t2 * m.an(c, s, schritt);
                for ((k, e), g) in kraft.iter_mut().zip(e.iter()).zip(&glatt) {
                    *k = (e - g) * (e - g);
                }
                // Umgebung mitentscheiden lassen, einzelne Ausreisser sind kein Detail
                glaetten(&kraft, &mut kraft2, &mut hilf, w, th, 1 << s.min(2));
                for ((((o, k), e), g), selbst) in summe.iter_mut().zip(&kraft2).zip(e.iter()).zip(&glatt).zip(&kraft) {
                    // Ein einzelner Punkt ohne Zeichnung ringsum ist Rauschen, ausser er sticht weit heraus wie ein Funkeln
                    let k = if *selbst < 60.0 * grenze { k.min((k - 0.1406 * selbst).max(0.0) * 1.7) } else { *k };
                    let f = ((k - grenze) / (k + 1e-12)).max(boden);
                    *o += (e - g) * f;
                }
                std::mem::swap(e, &mut glatt);
            }
            e.iter_mut().zip(&summe).for_each(|(e, s)| *e += s);
        }
        let ab = (von - a) * w;
        for (k, z) in ziel.iter_mut().enumerate() {
            let k = k + ab;
            let (y, r, b) = (e[0][k], zurueck(e[0][k] + e[1][k]), zurueck(e[0][k] + e[2][k]));
            // Grün folgt aus der Helligkeit
            let nur = |c: usize| y2020(std::array::from_fn(|i| if i == c { 1.0 } else { 0.0 }));
            let g = (zurueck(y) - r * nur(0) - b * nur(2)) / nur(1);
            *z = [r, g, b];
        }
    });
    aus
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Zufall ohne Paket, annähernd normalverteilt.
    fn zufall() -> impl FnMut() -> f32 {
        let mut z = 88172645463325252u64;
        move || {
            (0..12).map(|_| { z ^= z << 13; z ^= z >> 7; z ^= z << 17; (z >> 40) as f32 / (1u64 << 24) as f32 }).sum::<f32>() - 6.0
        }
    }

    /// Glatter Verlauf links, feines Streifenmuster und harte Kante rechts.
    fn szene(w: usize, h: usize) -> Vec<[f32; 3]> {
        (0..w * h).map(|i| {
            let (x, y) = (i % w, i / w);
            if x < w / 2 { let v = 0.05 + 0.25 * y as f32 / h as f32; [v, v * 0.8, v * 0.6] } else { let v = if x / 3 % 2 == 0 { 0.25 } else { 0.10 }; [v; 3] }
        }).collect()
    }

    fn fehler(a: &[[f32; 3]], b: &[[f32; 3]], w: usize, x: std::ops::Range<usize>) -> f32 {
        let v: Vec<f32> = (0..a.len()).filter(|i| x.contains(&(i % w))).map(|i| (0..3).map(|c| (a[i][c] - b[i][c]).powi(2)).sum::<f32>()).collect();
        (v.iter().sum::<f32>() / v.len() as f32).sqrt()
    }

    #[test]
    fn rauschen_weg_zeichnung_bleibt() {
        let (w, h) = (640, 480);
        let rein = szene(w, h);
        let mut z = zufall();
        let laut: Vec<_> = rein.iter().map(|p| p.map(|v| v + z() * (v * 0.0008 + 1e-5).sqrt())).collect();
        let m = Rauschen::messen(&laut, w, h);
        let neu = entrauschen(&laut, w, h, &m, 1.0, 0.5, 0.5);
        let (g0, g1) = (fehler(&laut, &rein, w, 40..280), fehler(&neu, &rein, w, 40..280));
        let (d0, d1) = (fehler(&laut, &rein, w, 360..600), fehler(&neu, &rein, w, 360..600));
        eprintln!("glatt {g0:.4} -> {g1:.4}, Muster {d0:.4} -> {d1:.4}, {m:?}");
        assert!(g1 < g0 * 0.3 && d1 < d0 * 0.85);
        // Mittelwert darf nicht wandern
        let mitte = |v: &[[f32; 3]]| v.iter().map(|p| p[0] as f64).sum::<f64>() / v.len() as f64;
        assert!((mitte(&neu) / mitte(&rein) - 1.0).abs() < 0.01);
    }

    #[test]
    fn sauberes_bleibt_und_hin_und_zurueck() {
        let (w, h) = (640, 480);
        let rein = szene(w, h);
        let m = Rauschen::messen(&rein, w, h);
        assert!(fehler(&entrauschen(&rein, w, h, &m, 1.0, 1.0, 1.0), &rein, w, 0..w) < 0.003);
        let bunt = vec![[-0.01, 0.2, 1.8], [0.0; 3], [2.5, 0.1, -0.05]];
        for (a, b) in bunt.iter().zip(entrauschen(&bunt, 3, 1, &m, 1.0, 0.0, 0.0)) {
            assert!((0..3).all(|c| (a[c] - b[c]).abs() < 2e-3), "{a:?} {b:?}");
        }
    }
}
