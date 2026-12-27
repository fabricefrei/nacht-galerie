//! Bytes für die Oberfläche der App: "NKP1", Länge des Kopfs, JSON-Kopf, SDR-Bild und Gainmap, beide RGBA mit 8 Bit.

use crate::aufnahme::Aufnahme;
use crate::entwickeln::{self, entwickle_punkte, histogramm, in_punkten};
use crate::export::{gain_packen, gainwerte};
use crate::farbe;
use crate::regler::Regler;
use crate::ultrahdr::{Gainangaben, Gainbild};
use rayon::prelude::*;
use serde_json::{json, Value};

/// So viele Bildpunkte rechnet `bild` höchstens auf einmal. Das ganze Foto in Fliesskommazahlen wäre sonst ein Gigabyte.
const AUF_EINMAL: usize = 4_000_000;
/// So weit schaut das Entrauschen über einen Streifen hinaus, das Schärfen nur einen Punkt.
const RAND: usize = 72;

fn paket(mut kopf: Value, gain: Option<(usize, usize, &Gainangaben)>, bilder: usize) -> Vec<u8> {
    let (gw, gh) = gain.map_or((0, 0), |g| (g.0, g.1));
    kopf["gw"] = json!(gw);
    kopf["gh"] = json!(gh);
    kopf["gain"] = json!(gain.map(|g| g.2));
    let mut t = kopf.to_string();
    t.extend(std::iter::repeat_n(' ', t.len().next_multiple_of(8) - t.len()));
    let mut aus = Vec::with_capacity(8 + t.len() + bilder + gw * gh * 4);
    aus.extend(b"NKP1");
    aus.extend((t.len() as u32).to_le_bytes());
    aus.extend(t.as_bytes());
    aus
}

fn rgba(aus: &mut Vec<u8>, rgb: &[u8]) {
    rgb.chunks_exact(3).for_each(|p| aus.extend([p[0], p[1], p[2], 255]));
}

/// Entwickelt den Ausschnitt in sRGB samt Gainmap.
pub fn bild(a: &Aufnahme, r: &Regler, kante: usize, feld: [f32; 4]) -> Vec<u8> {
    streifenweise(a, r, kante, feld, AUF_EINMAL)
}

fn streifenweise(a: &Aufnahme, r: &Regler, kante: usize, feld: [f32; 4], auf_einmal: usize) -> Vec<u8> {
    let [x0, y0, w, h] = in_punkten(a, r, kante, feld);
    let ganz_unten = in_punkten(a, r, kante, [0.0, 0.0, 1.0, 1.0])[3];
    // Gerade Höhe, damit die halb so grosse Gainmap aufgeht
    let hoehe = (auf_einmal / w).max(RAND) / 2 * 2;
    let rand = if r.entrauschen > 0.0 || r.rauschen > 0.0 { RAND } else { 1 };
    let tab: Vec<u8> = (0..=4095).map(|i| (farbe::srgb_kodieren((i as f32 / 4095.0).powi(2)) * 255.0).round() as u8).collect();
    let mut sdr = vec![255u8; w * h * 4];
    let (mut gain, mut zahl, mut spitze) = (vec![], [0u32; 400], 1.0);
    for (i, ziel) in sdr.chunks_mut(hoehe * w * 4).enumerate() {
        let n = ziel.len() / (w * 4);
        let oben = y0 + i * hoehe;
        // Ein ganzes Bild am Stück braucht keinen Rand, ein Ausschnitt verhält sich dann wie bisher
        let (von, bis) = if n == h { (oben, oben + n) } else { (oben.saturating_sub(rand), (oben + n + rand).min(ganz_unten)) };
        let e = entwickle_punkte(a, r, kante, [x0, von, w, bis - von], farbe::PSRGB);
        let teil = (oben - von) * w..(oben - von + n) * w;
        ziel.par_chunks_exact_mut(4).zip(&e.sdr[teil.clone()]).with_min_len(4096).for_each(|(z, p)| {
            for c in 0..3 {
                z[c] = tab[(p[c].clamp(0.0, 1.0).sqrt() * 4095.0) as usize];
            }
        });
        spitze = e.spitze;
        // Der schmale Rand zählt doppelt, das ändert an der Anzeige nichts
        e.histogramm.zahl.iter().zip(&mut zahl).for_each(|(n, z)| *z += n);
        if let Some(hdr) = &e.hdr {
            gain.extend(gainwerte(&e.sdr[teil.clone()], &hdr[teil], w, n, spitze, farbe::PSRGB));
        }
    }
    let hist = histogramm(zahl);
    let ganz = entwickeln::ausgabemasse(a, r);
    let kopf = json!({"w": w, "h": h, "ganz": [ganz.0, ganz.1], "histogramm": hist.felder.as_slice(), "spitze": hist.spitze, "ueberWeiss": hist.ueber_weiss});
    if gain.is_empty() {
        let mut aus = paket(kopf, None, sdr.len());
        aus.extend(sdr);
        return aus;
    }
    let k = gain_packen(&gain, w.div_ceil(2), h.div_ceil(2));
    drop(gain);
    let mut aus = paket(kopf, Some((k.w, k.h, &k.angaben(spitze))), sdr.len());
    aus.extend(sdr);
    rgba(&mut aus, &k.rgb);
    aus
}

/// Gainmap eines fertigen HDR-Fotos, ohne SDR-Bild.
pub fn gain(g: &Gainbild) -> Vec<u8> {
    let kopf = json!({"w": 0, "h": 0, "ganz": [g.haupt.0, g.haupt.1]});
    let mut aus = paket(kopf, Some((g.w, g.h, &g.angaben)), 0);
    rgba(&mut aus, &g.rgb);
    aus
}

#[cfg(test)]
mod tests {
    use super::*;

    fn aufnahme() -> Aufnahme {
        let px = (0..300 * 400).map(|i| { let v = 2f32.powf((i % 300) as f32 / 30.0 - 7.0); if i / 300 / 40 % 2 == 0 { [v; 3] } else { [v, v * 0.6, v * 0.3] } }).collect();
        Aufnahme::aus_licht(px, 300, 400)
    }

    fn lesen(p: &[u8]) -> (Value, &[u8], &[u8]) {
        assert_eq!(&p[..4], b"NKP1");
        let n = u32::from_le_bytes(p[4..8].try_into().unwrap()) as usize;
        assert_eq!(n % 8, 0);
        let k: Value = serde_json::from_slice(&p[8..8 + n]).unwrap();
        let z = |s: &str| k[s].as_u64().unwrap() as usize;
        let (a, b) = p[8 + n..].split_at(z("w") * z("h") * 4);
        assert_eq!(b.len(), z("gw") * z("gh") * 4);
        (k, a, b)
    }

    /// Das grosse Bild entsteht in Streifen. Man darf keine Nähte sehen.
    #[test]
    fn streifen_ergeben_das_ganze() {
        let a = aufnahme();
        for r in [Regler::default(), Regler { schaerfe: 100.0, entrauschen: 60.0, ..Default::default() }, Regler { hdr: false, ..Default::default() }] {
            let (ganz, streifen) = (bild(&a, &r, usize::MAX, [0.0, 0.0, 1.0, 1.0]), streifenweise(&a, &r, usize::MAX, [0.0, 0.0, 1.0, 1.0], 300 * 90));
            let ((k, s1, g1), (l, s2, g2)) = (lesen(&ganz), lesen(&streifen));
            assert_eq!((k["w"].as_u64(), k["h"].as_u64(), k["gw"] == l["gw"]), (Some(300), Some(400), true));
            assert_eq!(k["gain"].is_null(), !r.hdr);
            let ab = |a: &[u8], b: &[u8]| a.iter().zip(b).map(|(a, b)| a.abs_diff(*b)).max().unwrap_or(0);
            assert!(ab(s1, s2) <= 1 && ab(g1, g2) <= 1, "{} {}", ab(s1, s2), ab(g1, g2));
        }
    }

    /// Ein Foto muss in sRGB dieselbe Farbe haben wie in Display P3, und mit der Gainmap dasselbe HDR ergeben.
    #[test]
    fn srgb_ist_dieselbe_farbe() {
        let a = aufnahme();
        let r = Regler { schaerfe: 0.0, ..Default::default() };
        let p = bild(&a, &r, usize::MAX, [0.0, 0.0, 1.0, 1.0]);
        let (k, sdr, gain) = lesen(&p);
        let e = crate::entwickle(&a, &r, usize::MAX);
        let (nach, hdr_nach) = (farbe::zwischen(farbe::PP3, farbe::PSRGB), farbe::zwischen(farbe::P2020, farbe::PSRGB));
        let g: Gainangaben = serde_json::from_value(k["gain"].clone()).unwrap();
        let mut geprueft = 0;
        for y in [20, 60, 380] {
            for x in (0..300).step_by(7) {
                let i = y * 300 + x;
                let soll = farbe::mal(&nach, e.sdr[i]);
                let hdr = farbe::mal(&hdr_nach, e.hdr.as_ref().unwrap()[i]);
                if soll.iter().chain(&hdr).any(|v| *v < 0.0) || soll.iter().any(|v| *v > 1.0) {
                    continue; // ausserhalb von sRGB, dort wird bewusst eingepasst
                }
                geprueft += 1;
                for c in 0..3 {
                    let ist = sdr[i * 4 + c];
                    assert!((f32::from(ist) - farbe::srgb_kodieren(soll[c]) * 255.0).abs() < 1.6, "{x},{y}: {ist} {soll:?}");
                    let v = f32::from(gain[(y / 2 * 150 + x / 2) * 4 + c]) / 255.0;
                    let h = (farbe::srgb_dekodieren(f32::from(ist) / 255.0) + g.versatz_sdr[c]) * 2f32.powf(g.min[c] + (g.max[c] - g.min[c]) * v) - g.versatz_hdr[c];
                    assert!((h - hdr[c]).abs() < 0.06 * hdr[c] + 0.004, "{x},{y}: {h} statt {}", hdr[c]);
                }
            }
        }
        assert!(geprueft > 80, "{geprueft}");
    }
}
