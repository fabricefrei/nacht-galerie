//! Fertige Fotos schreiben: Ultra HDR JPEG (SDR-Bild plus Gainmap) und PNG mit 16 Bit.

use crate::aufnahme::{Aufnahme, Daten};
use crate::entwickeln::{einpassen, Entwicklung};
use crate::farbe::{self, y2020, Grundfarben, SPITZE_REL, WEISS};
use crate::ultrahdr::{self, segment, Gainangaben};
use crate::Ergebnis;
use jpeg_encoder::{ColorType, Encoder, SamplingFactor};
use rayon::prelude::*;
use std::path::{Path, PathBuf};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Dateiart {
    Jpeg,
    Png,
}

/// Verschiebung in der Gainmap-Formel, verhindert Rauschen in den Tiefen.
pub const VERSATZ: f32 = 1.0 / 64.0;

// ---------- EXIF ----------

/// Kleiner TIFF-Block mit den Aufnahmedaten. Immich sortiert danach.
pub fn exif(d: &Daten) -> Vec<u8> {
    enum W {
        Text(String),
        Kurz(u16),
        Bruch(u32, u32),
        Roh(Vec<u8>),
    }
    fn ifd(tags: &[(u16, W)], start: usize, zeiger: Option<(u16, u32)>) -> Vec<u8> {
        let mut alle: Vec<(u16, u16, u32, Vec<u8>)> = tags
            .iter()
            .map(|(t, w)| match w {
                W::Text(s) => {
                    let mut b = s.as_bytes().to_vec();
                    b.push(0);
                    (*t, 2, b.len() as u32, b)
                }
                W::Kurz(v) => (*t, 3, 1, v.to_be_bytes().to_vec()),
                W::Bruch(a, b) => (*t, 5, 1, [a.to_be_bytes(), b.to_be_bytes()].concat()),
                W::Roh(b) => (*t, 7, b.len() as u32, b.clone()),
            })
            .collect();
        if let Some((t, v)) = zeiger {
            alle.push((t, 4, 1, v.to_be_bytes().to_vec()));
        }
        alle.sort_by_key(|e| e.0);
        let mut kopf = (alle.len() as u16).to_be_bytes().to_vec();
        let mut daten = vec![];
        let daten_ab = start + 2 + alle.len() * 12 + 4;
        for (t, art, n, mut b) in alle {
            kopf.extend(t.to_be_bytes());
            kopf.extend(art.to_be_bytes());
            kopf.extend(n.to_be_bytes());
            if b.len() <= 4 {
                b.resize(4, 0);
                kopf.extend(b);
            } else {
                kopf.extend(((daten_ab + daten.len()) as u32).to_be_bytes());
                if b.len() % 2 == 1 {
                    b.push(0);
                }
                daten.extend(b);
            }
        }
        kopf.extend([0; 4]);
        kopf.extend(daten);
        kopf
    }
    // EXIF-Text ist ASCII
    let ascii = |s: &str| s.chars().filter(|c| c.is_ascii() && !c.is_control()).collect::<String>();
    let mut haupt = vec![(0x0112, W::Kurz(1)), (0x0131, W::Text("Nacht Studio".into()))];
    if !d.hersteller.is_empty() {
        haupt.push((0x010f, W::Text(ascii(&d.hersteller))));
    }
    if !d.kamera.is_empty() {
        haupt.push((0x0110, W::Text(ascii(&d.kamera))));
    }
    let mut e = vec![(0x9000, W::Roh(b"0232".to_vec()))];
    if let Some(z) = &d.zeit {
        haupt.push((0x0132, W::Text(ascii(z))));
        e.push((0x9003, W::Text(ascii(z))));
        e.push((0x9004, W::Text(ascii(z))));
    }
    if let Some(z) = &d.zeitzone {
        e.push((0x9010, W::Text(ascii(z))));
        e.push((0x9011, W::Text(ascii(z))));
        e.push((0x9012, W::Text(ascii(z))));
    }
    for (t, v) in [(0x829a, d.belichtungszeit), (0x829d, d.blende), (0x920a, d.brennweite)] {
        if let Some((a, b)) = v.filter(|v| v.1 > 0) {
            e.push((t, W::Bruch(a, b)));
        }
    }
    if let Some(i) = d.iso {
        e.push((0x8827, W::Kurz(i.min(65535) as u16)));
    }
    if !d.objektiv.is_empty() {
        e.push((0xa434, W::Text(ascii(&d.objektiv))));
    }
    // Der Zeiger auf den EXIF-Teil verändert die Länge nicht, daher zwei Durchgänge
    let laenge = ifd(&haupt, 8, Some((0x8769, 0))).len();
    let mut aus = b"MM\0*\0\0\0\x08".to_vec();
    aus.extend(ifd(&haupt, 8, Some((0x8769, (8 + laenge) as u32))));
    aus.extend(ifd(&e, 8 + laenge, None));
    aus
}

// ---------- Farbprofil ----------

/// Display-P3-Profil (ICC v4) aus den Grundfarben berechnet.
pub fn icc_p3() -> Vec<u8> {
    let s15 = |v: f32| ((f64::from(v) * 65536.0).round() as i32).to_be_bytes();
    let xyz = |v: [f32; 3]| [b"XYZ \0\0\0\0".to_vec(), v.iter().flat_map(|v| s15(*v)).collect()].concat();
    let text = |t: &str| {
        let u: Vec<u8> = t.encode_utf16().flat_map(u16::to_be_bytes).collect();
        [b"mluc\0\0\0\0\0\0\0\x01\0\0\0\x0cenUS".to_vec(), (u.len() as u32).to_be_bytes().to_vec(), 28u32.to_be_bytes().to_vec(), u].concat()
    };
    let chad = farbe::D50;
    let m = farbe::mal_m(&chad, &farbe::rgb_nach_xyz(farbe::PP3));
    let spalte = |j: usize| xyz([m[0][j], m[1][j], m[2][j]]);
    let kurve = [b"para\0\0\0\0\0\x03\0\0".to_vec(), [2.4, 1.0 / 1.055, 0.055 / 1.055, 1.0 / 12.92, 0.04045].iter().flat_map(|v| s15(*v)).collect()].concat();
    let sf = [b"sf32\0\0\0\0".to_vec(), chad.iter().flatten().flat_map(|v| s15(*v)).collect()].concat();
    let tags: [(&[u8; 4], Vec<u8>); 10] = [
        (b"desc", text("Display P3")),
        (b"cprt", text("Public Domain")),
        (b"wtpt", xyz([0.9642, 1.0, 0.8249])),
        (b"rXYZ", spalte(0)),
        (b"gXYZ", spalte(1)),
        (b"bXYZ", spalte(2)),
        (b"rTRC", kurve.clone()),
        (b"gTRC", kurve.clone()),
        (b"bTRC", kurve),
        (b"chad", sf),
    ];
    let mut tabelle = (tags.len() as u32).to_be_bytes().to_vec();
    let mut daten: Vec<u8> = vec![];
    let ab = 128 + 4 + tags.len() * 12;
    for (n, mut b) in tags {
        tabelle.extend(*n);
        tabelle.extend(((ab + daten.len()) as u32).to_be_bytes());
        tabelle.extend((b.len() as u32).to_be_bytes());
        b.resize(b.len().div_ceil(4) * 4, 0);
        daten.extend(b);
    }
    let mut kopf = vec![0u8; 128];
    kopf[..4].copy_from_slice(&((ab + daten.len()) as u32).to_be_bytes());
    kopf[8..12].copy_from_slice(&[4, 0x40, 0, 0]);
    kopf[12..24].copy_from_slice(b"mntrRGB XYZ ");
    kopf[24..36].copy_from_slice(&[7, 0xEA, 0, 12, 0, 25, 0, 0, 0, 0, 0, 0]);
    kopf[36..40].copy_from_slice(b"acsp");
    for (i, v) in [0.9642, 1.0, 0.8249].iter().enumerate() {
        kopf[68 + i * 4..72 + i * 4].copy_from_slice(&s15(*v));
    }
    [kopf, tabelle, daten].concat()
}

// ---------- JPEG ----------

pub(crate) fn jpeg(rgb: &[u8], w: usize, h: usize, guete: u8) -> Ergebnis<Vec<u8>> {
    let (bw, bh) = (u16::try_from(w), u16::try_from(h));
    let (Ok(bw), Ok(bh)) = (bw, bh) else { return Err("Das Bild ist zu gross für JPEG".into()) };
    let mut aus = Vec::with_capacity(w * h / 2);
    let mut e = Encoder::new(&mut aus, guete);
    e.set_sampling_factor(SamplingFactor::F_1_1);
    e.set_optimized_huffman_tables(true);
    e.encode(rgb, bw, bh, ColorType::Rgb).map_err(|e| format!("JPEG konnte nicht erzeugt werden: {e}"))?;
    Ok(aus)
}

/// Nach der EXIF-Ausrichtung (1 bis 8) drehen.
pub(crate) fn drehen(b: image::RgbImage, o: u16) -> image::RgbImage {
    use image::imageops::{flip_horizontal, flip_vertical, rotate180, rotate270, rotate90};
    match o {
        2 => flip_horizontal(&b),
        3 => rotate180(&b),
        4 => flip_vertical(&b),
        5 => flip_horizontal(&rotate90(&b)),
        6 => rotate90(&b),
        7 => flip_horizontal(&rotate270(&b)),
        8 => rotate270(&b),
        _ => b,
    }
}

/// Eigene Blöcke direkt hinter den Dateianfang setzen, den JFIF-Block des Encoders weglassen.
fn einsetzen(jpg: &[u8], bloecke: &[Vec<u8>]) -> Vec<u8> {
    let rest = if jpg[2..4] == [0xff, 0xe0] { 4 + u16::from_be_bytes([jpg[4], jpg[5]]) as usize } else { 2 };
    let mut aus = vec![0xff, 0xd8];
    bloecke.iter().for_each(|b| aus.extend(b));
    aus.extend(&jpg[rest..]);
    aus
}

/// Gainmap als Bildpunkte: halbe Auflösung, RGB, 0 bis 255 zwischen `min` und `max` Blendenstufen.
pub struct Gainkarte {
    pub w: usize,
    pub h: usize,
    pub rgb: Vec<u8>,
    pub min: f32,
    pub max: f32,
}

impl Gainkarte {
    /// Angaben, mit denen ein Bildschirm die Gainmap anwendet. `spitze` bezogen auf Weiss.
    pub fn angaben(&self, spitze: f32) -> Gainangaben {
        Gainangaben {
            min: [self.min; 3],
            max: [self.max; 3],
            gamma: [1.0; 3],
            versatz_sdr: [VERSATZ; 3],
            versatz_hdr: [VERSATZ; 3],
            kap_min: 0.0,
            kap_max: spitze.log2(),
        }
    }
}

/// Verhältnis HDR zu SDR in Blendenstufen, halbe Auflösung, je Farbkanal. `raum`: Grundfarben von `sdr`.
/// Die Gainmap gilt immer im Farbraum des SDR-Bilds, darum muss beides zusammenpassen.
pub fn gainkarte(sdr: &[[f32; 3]], hdr: &[[f32; 3]], w: usize, h: usize, spitze: f32, raum: Grundfarben) -> Gainkarte {
    gain_packen(&gainwerte(sdr, hdr, w, h, spitze, raum), w.div_ceil(2), h.div_ceil(2))
}

pub(crate) fn gainwerte(sdr: &[[f32; 3]], hdr: &[[f32; 3]], w: usize, h: usize, spitze: f32, raum: Grundfarben) -> Vec<[f32; 3]> {
    let matrix = farbe::zwischen(farbe::P2020, raum);
    let (gw, gh) = (w.div_ceil(2), h.div_ceil(2));
    let mut g = vec![[0.0f32; 3]; gw * gh];
    g.par_chunks_exact_mut(gw).enumerate().for_each(|(y, z)| {
        for (x, z) in z.iter_mut().enumerate() {
            let (mut s, mut d, mut n) = ([0.0f32; 3], [0.0f32; 3], 0.0);
            for yy in y * 2..(y * 2 + 2).min(h) {
                for xx in x * 2..(x * 2 + 2).min(w) {
                    let i = yy * w + xx;
                    let q = einpassen(farbe::mal(&matrix, hdr[i]), y2020(hdr[i]), spitze);
                    for c in 0..3 {
                        s[c] += sdr[i][c];
                        d[c] += q[c];
                    }
                    n += 1.0;
                }
            }
            *z = std::array::from_fn(|c| ((d[c] / n + VERSATZ) / (s[c] / n + VERSATZ)).log2());
        }
    });
    g
}

pub(crate) fn gain_packen(g: &[[f32; 3]], w: usize, h: usize) -> Gainkarte {
    // Ein gemeinsamer Bereich für alle Kanäle: die einfache Schreibweise verstehen auch ältere Leser
    let (min, max) = g
        .par_iter()
        .map(|p| (p[0].min(p[1]).min(p[2]), p[0].max(p[1]).max(p[2])))
        .reduce(|| (0.0f32, 0.0f32), |a, b| (a.0.min(b.0), a.1.max(b.1)));
    // Ohne Spielraum würde durch null geteilt
    let max = max.max(min + 0.01);
    let bytes: Vec<u8> = g.par_iter().flat_map_iter(|p| (0..3).map(move |c| ((p[c] - min) / (max - min) * 255.0).round().clamp(0.0, 255.0) as u8)).collect();
    Gainkarte { w, h, rgb: bytes, min, max }
}

pub fn als_jpeg(e: &Entwicklung, d: &Daten, guete: u8) -> Ergebnis<Vec<u8>> {
    let bytes: Vec<u8> = e.sdr.par_iter().flat_map_iter(|p| p.map(|v| (farbe::srgb_kodieren(v) * 255.0).round() as u8)).collect();
    let basis = jpeg(&bytes, e.w, e.h, guete)?;
    drop(bytes);
    let ex = segment(0xe1, &[b"Exif\0\0".as_slice(), &exif(d)].concat());
    let icc = segment(0xe2, &[b"ICC_PROFILE\0\x01\x01".as_slice(), &icc_p3()].concat());
    let basis = einsetzen(&basis, &[ex, icc]);
    let Some(hdr) = &e.hdr else { return Ok(basis) };
    let g = gainkarte(&e.sdr, hdr, e.w, e.h, e.spitze, farbe::PP3);
    ultrahdr::packe(&basis, &jpeg(&g.rgb, g.w, g.h, 88)?, &g.angaben(e.spitze))
}

// ---------- PNG ----------

fn chunk(name: &[u8; 4], daten: &[u8]) -> Vec<u8> {
    let mut c = (daten.len() as u32).to_be_bytes().to_vec();
    c.extend(name);
    c.extend(daten);
    c.extend(crc32fast::hash(&c[4..]).to_be_bytes());
    c
}

/// HDR in BT.2020 mit 16 Bit: bis 1000 Nits als HLG, wie aus DaVinci Resolve. HLG endet dort, darüber deshalb PQ.
/// Ohne HDR: Display P3.
pub fn als_png(e: &Entwicklung, d: &Daten) -> Ergebnis<Vec<u8>> {
    let u16be = |v: f32| ((v * 65535.0).round() as u16).to_be_bytes();
    let pq = e.hdr.is_some() && e.spitze > SPITZE_REL * 1.001;
    let (px, kennung): (Vec<u8>, [u8; 4]) = match &e.hdr {
        Some(hdr) if pq => {
            // Tabelle über die Wurzel, die Kurve selbst ist zu teuer für jeden Bildpunkt
            let tab: Vec<f32> = (0..=65_535).map(|i| farbe::pq_kodieren((i as f32 / 65_535.0).powi(2) * e.spitze)).collect();
            let an = |v: f32| {
                let t = (v / e.spitze).clamp(0.0, 1.0).sqrt() * 65_535.0;
                let i = (t as usize).min(65_534);
                tab[i] + (tab[i + 1] - tab[i]) * (t - i as f32)
            };
            (hdr.par_iter().flat_map_iter(|p| p.map(an).into_iter().flat_map(u16be)).collect(), [9, 16, 0, 1])
        }
        Some(hdr) => (hdr.par_iter().flat_map_iter(|p| farbe::hlg_kodieren(*p).into_iter().flat_map(u16be)).collect(), [9, 18, 0, 1]),
        None => (e.sdr.par_iter().flat_map_iter(|p| p.map(farbe::srgb_kodieren).into_iter().flat_map(u16be)).collect(), [12, 13, 0, 1]),
    };
    let mut roh = Vec::with_capacity(px.len() / 2);
    let f = |e: png::EncodingError| format!("PNG konnte nicht erzeugt werden: {e}");
    let mut enc = png::Encoder::new(&mut roh, e.w as u32, e.h as u32);
    enc.set_color(png::ColorType::Rgb);
    enc.set_depth(png::BitDepth::Sixteen);
    enc.set_compression(png::Compression::Fast);
    let mut s = enc.write_header().map_err(f)?;
    s.write_image_data(&px).map_err(f)?;
    s.finish().map_err(f)?;
    // Farbkennung und Aufnahmedaten gehören zwischen Kopf (33 Byte) und Bilddaten
    let mut aus = Vec::with_capacity(roh.len() + 1024);
    aus.extend(&roh[..33]);
    aus.extend(chunk(b"cICP", &kennung));
    if pq {
        // Hellste Stelle und mittlere Helligkeit, danach richten sich Anzeigen
        let mittel = e.hdr.iter().flatten().map(|p| f64::from(p[0].max(p[1]).max(p[2]))).sum::<f64>() / (e.w * e.h).max(1) as f64;
        let nits = |v: f32| ((v * WEISS * 10_000.0).round() as u32).to_be_bytes();
        aus.extend(chunk(b"cLLI", &[nits(e.spitze), nits(mittel as f32)].concat()));
    }
    aus.extend(chunk(b"eXIf", &exif(d)));
    aus.extend(&roh[33..]);
    Ok(aus)
}

// ---------- Dateien ----------

/// Freier Name wie `DSCF1234_HDR.jpg`. Vorhandenes wird nie überschrieben.
pub fn zielname(ordner: &Path, raw: &Path, art: Dateiart, hdr: bool) -> PathBuf {
    let stamm = raw.file_stem().unwrap_or_default().to_string_lossy();
    let zusatz = if hdr { "_HDR" } else { "_Nacht" };
    let end = if art == Dateiart::Jpeg { "jpg" } else { "png" };
    (1..)
        .map(|n| ordner.join(if n == 1 { format!("{stamm}{zusatz}.{end}") } else { format!("{stamm}{zusatz}-{n}.{end}") }))
        .find(|p| !p.exists())
        .expect("es gibt immer einen freien Namen")
}

pub fn schreiben(a: &Aufnahme, e: &Entwicklung, art: Dateiart, ordner: &Path) -> Ergebnis<PathBuf> {
    std::fs::create_dir_all(ordner).map_err(|f| format!("Ordner konnte nicht angelegt werden: {f}"))?;
    let daten = match art {
        Dateiart::Jpeg => als_jpeg(e, &a.daten, 94)?,
        Dateiart::Png => als_png(e, &a.daten)?,
    };
    let ziel = zielname(ordner, &a.pfad, art, e.hdr.is_some());
    let tmp = ziel.with_extension("teil");
    std::fs::write(&tmp, daten).and_then(|_| std::fs::rename(&tmp, &ziel)).map_err(|f| {
        let _ = std::fs::remove_file(&tmp);
        format!("Datei konnte nicht gespeichert werden: {f}")
    })?;
    Ok(ziel)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{entwickle, Regler};

    fn foto(hdr: bool) -> (Aufnahme, Entwicklung) {
        let px = (0..96 * 65).map(|i| { let v = 2f32.powf((i % 96) as f32 / 10.0 - 6.0); [v, v * 0.7, v * 0.4] }).collect();
        let mut a = Aufnahme::aus_licht(px, 96, 65);
        a.daten.zeit = Some("2026:12:24 14:03:22".into());
        a.daten.kamera = "X-T4".into();
        a.pfad = "DSCF1.RAF".into();
        let e = entwickle(&a, &Regler { hdr, ..Default::default() }, 999);
        (a, e)
    }

    fn u32_an(b: &[u8], i: usize) -> usize {
        u32::from_be_bytes(b[i..i + 4].try_into().unwrap()) as usize
    }

    #[test]
    fn ultra_hdr_aufbau() {
        let (a, e) = foto(true);
        let j = als_jpeg(&e, &a.daten, 94).unwrap();
        // Das Verzeichnis muss genau auf das zweite JPEG zeigen
        let m = j.windows(4).position(|w| w == b"MPF\0").unwrap() + 4;
        let eintraege = m + 50;
        assert_eq!(u32_an(&j, m + 8 + 2 + 24 + 8), 50);
        let (gross, klein, ab) = (u32_an(&j, eintraege + 4), u32_an(&j, eintraege + 20), u32_an(&j, eintraege + 24));
        assert_eq!(m + ab, gross);
        assert_eq!(&j[gross..gross + 3], &[0xff, 0xd8, 0xff]);
        assert_eq!(gross + klein, j.len());
        assert_eq!(&j[gross - 2..gross], &[0xff, 0xd9]);
        let text = String::from_utf8_lossy(&j);
        assert!(text.contains(&format!("Item:Length=\"{klein}\"")));
        // Beide Teile sind für sich gültige JPEGs
        let (p, g) = (image::load_from_memory(&j[..gross]).unwrap(), image::load_from_memory(&j[gross..]).unwrap());
        assert_eq!((p.width(), p.height(), g.width(), g.height()), (96, 65, 48, 33));
    }

    #[test]
    fn gainmap_ergibt_wieder_hdr() {
        let (_, e) = foto(true);
        let hdr = e.hdr.as_ref().unwrap();
        let g = gainkarte(&e.sdr, hdr, e.w, e.h, e.spitze, farbe::PP3);
        let b = image::load_from_memory(&jpeg(&g.rgb, g.w, g.h, 88).unwrap()).unwrap().to_rgb8();
        let p3 = farbe::zwischen(farbe::P2020, farbe::PP3);
        for x in (2..44).step_by(3) {
            let i = 20 * 96 + x * 2;
            let soll = einpassen(farbe::mal(&p3, hdr[i]), y2020(hdr[i]), SPITZE_REL);
            let v = b.get_pixel(x as u32, 10).0;
            for c in 0..3 {
                let gain = f32::from(v[c]) / 255.0 * (g.max - g.min) + g.min;
                let ist = (e.sdr[i][c] + VERSATZ) * 2f32.powf(gain) - VERSATZ;
                assert!((ist - soll[c]).abs() < 0.08 * (soll[c] + 0.05), "{x}/{c}: {ist} statt {}", soll[c]);
            }
        }
    }

    #[test]
    fn png_kennung_und_tiefe() {
        for (hdr, kennung) in [(true, [9u8, 18, 0, 1]), (false, [12, 13, 0, 1])] {
            let (a, e) = foto(hdr);
            let p = als_png(&e, &a.daten).unwrap();
            assert_eq!(&p[37..41], b"cICP");
            assert_eq!(&p[41..45], &kennung);
            let mut r = png::Decoder::new(std::io::Cursor::new(&p)).read_info().unwrap();
            let mut b = vec![0; r.output_buffer_size().unwrap()];
            let i = r.next_frame(&mut b).unwrap();
            assert_eq!((i.width, i.height, i.bit_depth), (96, 65, png::BitDepth::Sixteen));
            if hdr {
                let k = 20 * 96 + 60;
                let s: [f32; 3] = std::array::from_fn(|c| f32::from(u16::from_be_bytes([b[k * 6 + c * 2], b[k * 6 + c * 2 + 1]])) / 65535.0);
                let v = farbe::hlg_dekodieren(s);
                let soll = e.hdr.as_ref().unwrap()[k];
                assert!((0..3).all(|c| (v[c] - soll[c]).abs() < 0.003 * (1.0 + soll[c])), "{v:?} {soll:?}");
            }
        }
    }

    #[test]
    fn nichts_wird_ueberschrieben() {
        let d = tempfile::tempdir().unwrap();
        let (a, e) = foto(true);
        let eins = schreiben(&a, &e, Dateiart::Jpeg, d.path()).unwrap();
        let zwei = schreiben(&a, &e, Dateiart::Jpeg, d.path()).unwrap();
        assert_eq!(eins.file_name().unwrap(), "DSCF1_HDR.jpg");
        assert_eq!(zwei.file_name().unwrap(), "DSCF1_HDR-2.jpg");
        assert_eq!(std::fs::read_dir(d.path()).unwrap().count(), 2);
    }
}
