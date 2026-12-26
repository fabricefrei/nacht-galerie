//! Ultra HDR: ein gewöhnliches JPG, dahinter ein zweites mit der Gainmap. Packen und Lesen.
//!
//! Beschrieben wird die Gainmap doppelt, als XMP von Google/Adobe und nach ISO 21496-1.

use crate::farbe::{self, M3};
use crate::{export, Ergebnis};
use serde::{Deserialize, Serialize};

const XMP: &[u8] = b"http://ns.adobe.com/xap/1.0/\0";
const ISO: &[u8] = b"urn:iso:std:iso:ts:21496:-1\0";
const ICC: &[u8] = b"ICC_PROFILE\0";
const EXIF: &[u8] = b"Exif\0\0";

/// Wie die Gainmap gemeint ist, je Kanal. Mit v = 0..1 aus der Gainmap und linearem SDR:
/// hdr = (sdr + versatz_sdr) * 2^(min + (max - min) * v^(1/gamma)) - versatz_hdr
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Gainangaben {
    pub min: [f32; 3],
    pub max: [f32; 3],
    pub gamma: [f32; 3],
    pub versatz_sdr: [f32; 3],
    pub versatz_hdr: [f32; 3],
    /// Ab so vielen Blendenstufen über Weiss wirkt die Gainmap, bei `kap_max` ganz.
    pub kap_min: f32,
    pub kap_max: f32,
}

impl Gainangaben {
    fn felder(&self) -> [[f32; 3]; 5] {
        [self.min, self.max, self.gamma, self.versatz_sdr, self.versatz_hdr]
    }

    pub fn pruefen(&self) -> Ergebnis<()> {
        let endlich = self.felder().iter().flatten().chain([&self.kap_min, &self.kap_max]).all(|v| v.is_finite() && v.abs() <= 64.0);
        if endlich && self.gamma.iter().all(|g| *g > 0.0) && (0..3).all(|c| self.max[c] >= self.min[c]) && self.kap_min >= 0.0 && self.kap_max > self.kap_min {
            Ok(())
        } else {
            Err("Die Angaben zur Gainmap sind unbrauchbar".into())
        }
    }

    fn gleich_je_kanal(&self) -> bool {
        self.felder().iter().all(|f| f[0] == f[1] && f[1] == f[2])
    }
}

// ---------- Aufbau eines JPG ----------

pub(crate) fn segment(marke: u8, daten: &[u8]) -> Vec<u8> {
    let mut s = vec![0xff, marke];
    s.extend(((daten.len() + 2) as u16).to_be_bytes());
    s.extend(daten);
    s
}

struct Jpg<'a> {
    /// Marke und Inhalt aller Blöcke vor den Bilddaten.
    bloecke: Vec<(u8, &'a [u8])>,
    /// Hier beginnen die Bilddaten mit dem ersten Durchgang (SOS).
    ab: usize,
    /// Erstes Byte nach dem Bild.
    ende: usize,
    masse: (usize, usize),
}

fn zwei(b: &[u8], i: usize) -> Option<usize> {
    Some(usize::from(u16::from_be_bytes(b.get(i..i + 2)?.try_into().ok()?)))
}

/// Zerlegt das JPG am Anfang von `b`. None, wenn dort keins steht oder es unvollständig ist.
fn zerlegen(b: &[u8]) -> Option<Jpg<'_>> {
    if !b.starts_with(&[0xff, 0xd8, 0xff]) {
        return None;
    }
    let (mut p, mut ab, mut masse, mut bloecke) = (2, 0, (0, 0), vec![]);
    loop {
        if *b.get(p)? != 0xff {
            return None;
        }
        while *b.get(p + 1)? == 0xff {
            p += 1;
        }
        let marke = b[p + 1];
        if marke == 0xd9 {
            return (ab > 0).then_some(Jpg { bloecke, ab, ende: p + 2, masse });
        }
        let n = zwei(b, p + 2)?;
        let daten = b.get(p + 4..p + 2 + n)?;
        if matches!(marke, 0xc0..=0xcf) && !matches!(marke, 0xc4 | 0xc8 | 0xcc) {
            masse = (zwei(daten, 3)?, zwei(daten, 1)?);
        }
        if marke == 0xda && ab == 0 {
            ab = p;
        }
        if ab == 0 {
            bloecke.push((marke, daten));
        }
        p += 2 + n;
        if marke == 0xda {
            // Bilddaten: FF00 und FFD0 bis FFD7 gehören dazu, alles andere ist der nächste Block
            while !(*b.get(p)? == 0xff && !matches!(*b.get(p + 1)?, 0 | 0xd0..=0xd7)) {
                p += 1;
            }
        }
    }
}

impl Jpg<'_> {
    fn mit(&self, marke: u8, anfang: &[u8]) -> Option<&[u8]> {
        self.bloecke.iter().find(|(m, d)| *m == marke && d.starts_with(anfang)).map(|(_, d)| &d[anfang.len()..])
    }

    /// Farbprofil, bei grossen Profilen aus mehreren Blöcken zusammengesetzt.
    fn profil(&self) -> Vec<u8> {
        let mut t: Vec<&[u8]> = self.bloecke.iter().filter(|(m, d)| *m == 0xe2 && d.starts_with(ICC) && d.len() > 14).map(|(_, d)| &d[12..]).collect();
        t.sort_by_key(|t| t[0]);
        t.iter().flat_map(|t| &t[2..]).copied().collect()
    }

    /// Das Bild ohne Zusatzdaten, dafür mit `vorn` am Anfang. Die Kennung von Adobe bleibt, sie sagt, wie die Farben gespeichert sind.
    fn neu(&self, b: &[u8], vorn: &[u8]) -> Vec<u8> {
        let mut aus = vec![0xff, 0xd8];
        aus.extend(vorn);
        for (m, d) in &self.bloecke {
            if !matches!(m, 0xe0..=0xef | 0xfe) || *m == 0xee && d.starts_with(b"Adobe") {
                aus.extend(segment(*m, d));
            }
        }
        aus.extend(&b[self.ab..self.ende]);
        aus
    }
}

/// Drehvermerk 1 bis 8 aus den Kameradaten.
fn ausrichtung(exif: Option<&[u8]>) -> u16 {
    let lesen = |t: &[u8]| -> Option<u16> {
        let le = t.starts_with(b"II");
        let u16_an = |i: usize| t.get(i..i + 2).map(|b| [b[0], b[1]]).map(|b| if le { u16::from_le_bytes(b) } else { u16::from_be_bytes(b) });
        let u32_an = |i: usize| t.get(i..i + 4).map(|b| [b[0], b[1], b[2], b[3]]).map(|b| if le { u32::from_le_bytes(b) } else { u32::from_be_bytes(b) });
        let ifd = u32_an(4)? as usize;
        (0..usize::from(u16_an(ifd)?)).map(|i| ifd + 2 + i * 12).find(|p| u16_an(*p) == Some(0x0112)).and_then(|p| u16_an(p + 8))
    };
    exif.and_then(lesen).filter(|o| (1..=8).contains(o)).unwrap_or(1)
}

// ---------- Packen ----------

fn iso_block(g: &Gainangaben) -> Vec<u8> {
    const N: u32 = 1_000_000;
    let mut b = vec![0, 0, 0, 0, 0b1100_0000];
    let mut u = |v: f32| {
        b.extend(((f64::from(v) * f64::from(N)).round() as i32).to_be_bytes());
        b.extend(N.to_be_bytes());
    };
    u(g.kap_min);
    u(g.kap_max);
    for c in 0..3 {
        g.felder().iter().for_each(|f| u(f[c]));
    }
    segment(0xe2, &[ISO, &b].concat())
}

fn xmp_gain(g: &Gainangaben) -> Vec<u8> {
    let namen = ["GainMapMin", "GainMapMax", "Gamma", "OffsetSDR", "OffsetHDR"];
    let (mut kurz, mut lang) = (String::new(), String::new());
    for (n, f) in namen.iter().zip(g.felder()) {
        if f[0] == f[1] && f[1] == f[2] {
            kurz += &format!(" hdrgm:{n}=\"{:.6}\"", f[0]);
        } else {
            lang += &format!("<hdrgm:{n}><rdf:Seq>{}</rdf:Seq></hdrgm:{n}>", f.map(|v| format!("<rdf:li>{v:.6}</rdf:li>")).concat());
        }
    }
    let x = format!(
        "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\"{kurz} hdrgm:HDRCapacityMin=\"{:.6}\" hdrgm:HDRCapacityMax=\"{:.6}\" hdrgm:BaseRenditionIsHDR=\"False\">{lang}</rdf:Description></rdf:RDF></x:xmpmeta>",
        g.kap_min, g.kap_max,
    );
    segment(0xe1, &[XMP, x.as_bytes()].concat())
}

fn xmp_haupt(laenge: usize) -> Vec<u8> {
    let x = format!(
        "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\"><rdf:Description xmlns:Container=\"http://ns.google.com/photos/1.0/container/\" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\" xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\"><Container:Directory><rdf:Seq><rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"Primary\" Item:Mime=\"image/jpeg\"/></rdf:li><rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Semantic=\"GainMap\" Item:Mime=\"image/jpeg\" Item:Length=\"{laenge}\"/></rdf:li></rdf:Seq></Container:Directory></rdf:Description></rdf:RDF></x:xmpmeta>"
    );
    segment(0xe1, &[XMP, x.as_bytes()].concat())
}

/// Verzeichnis für mehrere Bilder in einer JPEG-Datei. Länge ist immer gleich.
fn mpf(haupt: u32, zweites: u32, abstand: u32) -> Vec<u8> {
    let mut b = b"MPF\0MM\0*\0\0\0\x08\0\x03".to_vec();
    b.extend([0xb0, 0x00, 0, 7, 0, 0, 0, 4, b'0', b'1', b'0', b'0']);
    b.extend([0xb0, 0x01, 0, 4, 0, 0, 0, 1, 0, 0, 0, 2]);
    b.extend([0xb0, 0x02, 0, 7, 0, 0, 0, 32, 0, 0, 0, 50]);
    b.extend([0; 4]);
    for (art, n, ab) in [(0x0003_0000u32, haupt, 0u32), (0, zweites, abstand)] {
        b.extend(art.to_be_bytes());
        b.extend(n.to_be_bytes());
        b.extend(ab.to_be_bytes());
        b.extend([0; 4]);
    }
    segment(0xe2, &b)
}


/// Hängt die Gainmap (JPG oder PNG) an ein fertiges JPG. Kameradaten und Farbprofil des JPG bleiben, darum müssen sie
/// vorher drin sein: Wer sie erst danach einsetzt, verschiebt alles, worauf die Verzeichnisse zeigen.
pub fn packe(basis: &[u8], gain: &[u8], angaben: &Gainangaben) -> Ergebnis<Vec<u8>> {
    angaben.pruefen()?;
    let b = zerlegen(basis).ok_or("Das Bild ist kein vollständiges JPG")?;
    let gewandelt;
    let gain = if gain.starts_with(&[0xff, 0xd8]) {
        gain
    } else {
        let g = image::load_from_memory(gain).map_err(|e| format!("Die Gainmap ist nicht lesbar ({e})"))?.to_rgb8();
        gewandelt = export::jpeg(&g, g.width() as usize, g.height() as usize, 88)?;
        &gewandelt
    };
    let g = zerlegen(gain).ok_or("Die Gainmap ist kein vollständiges JPG")?;
    let ((bw, bh), (gw, gh)) = (b.masse, g.masse);
    if bw * bh * gw * gh == 0 || ((gw * bh) as f32 / (gh * bw) as f32 - 1.0).abs() > 0.02 + 1.5 / gw.min(gh) as f32 {
        return Err(format!("Gainmap ({gw}×{gh}) und Bild ({bw}×{bh}) passen nicht zusammen"));
    }

    let zweites = g.neu(gain, &[xmp_gain(angaben), iso_block(angaben)].concat());
    let mut vorn = vec![];
    if let Some(e) = b.mit(0xe1, EXIF) {
        vorn.extend(segment(0xe1, &[EXIF, e].concat()));
    }
    vorn.extend(xmp_haupt(zweites.len()));
    vorn.extend(segment(0xe2, &[ISO, &[0, 0, 0, 0]].concat()));
    b.bloecke.iter().filter(|(m, d)| *m == 0xe2 && d.starts_with(ICC)).for_each(|(m, d)| vorn.extend(segment(*m, d)));
    // Abstände zählen ab dem TIFF-Kopf im MPF-Block (SOI, Blöcke davor, Marke, Länge, "MPF\0")
    let kopf = 2 + vorn.len() + 4 + 4;
    let gesamt = b.neu(basis, &[vorn.as_slice(), &mpf(0, 0, 0)].concat()).len();
    vorn.extend(mpf(gesamt as u32, zweites.len() as u32, (gesamt - kopf) as u32));
    let mut aus = b.neu(basis, &vorn);
    debug_assert_eq!(aus.len(), gesamt);
    aus.extend(zweites);
    Ok(aus)
}

// ---------- Lesen ----------

/// Gainmap aus einer Datei, schon so gedreht wie das Hauptbild am Bildschirm und passend zu sRGB.
pub struct Gainbild {
    pub w: usize,
    pub h: usize,
    pub rgb: Vec<u8>,
    /// Masse des Hauptbilds, richtig herum.
    pub haupt: (usize, usize),
    pub angaben: Gainangaben,
}

/// Angaben nach ISO 21496-1. Der zweite Wert sagt, ob die Gainmap im Farbraum des Hauptbilds gilt.
fn iso_lesen(b: &[u8]) -> Option<(Gainangaben, bool)> {
    // Höchste Fassung, die ein Leser mindestens verstehen muss
    if zwei(b, 0)? != 0 {
        return None;
    }
    let art = *b.get(4)?;
    let mut p = 5;
    let mut zahl = || {
        let v = b.get(p..p + 4)?.try_into().ok().map(i32::from_be_bytes);
        p += 4;
        v
    };
    let nenner = if art & 8 != 0 { Some(zahl()?) } else { None };
    let mut bruch = || {
        let z = zahl()?;
        let n = match nenner { Some(n) => n, None => zahl()? };
        (n != 0).then(|| (f64::from(z) / f64::from(n as u32)) as f32)
    };
    let (kap_min, kap_max) = (bruch()?, bruch()?);
    let mut f = [[0.0f32; 3]; 5];
    let kanaele = if art & 128 != 0 { 3 } else { 1 };
    for c in 0..kanaele {
        for f in &mut f {
            f[c] = bruch()?;
        }
    }
    if kanaele == 1 {
        f = f.map(|f| [f[0]; 3]);
    }
    // Umgekehrte Richtung: Das Hauptbild ist die HDR-Fassung
    if art & 4 != 0 || kap_max <= kap_min {
        return None;
    }
    Some((Gainangaben { min: f[0], max: f[1], gamma: f[2], versatz_sdr: f[3], versatz_hdr: f[4], kap_min, kap_max }, art & 64 != 0))
}

/// Angaben aus dem XMP von Google/Adobe, als Attribut, Element oder Liste mit drei Werten.
fn xmp_lesen(b: &[u8]) -> Option<Gainangaben> {
    let t = std::str::from_utf8(b).ok()?;
    let wert = |n: &str| -> Option<&str> {
        for (vorn, hinten) in [(format!("hdrgm:{n}=\""), "\"".to_string()), (format!("hdrgm:{n}='"), "'".into()), (format!("<hdrgm:{n}>"), format!("</hdrgm:{n}>"))] {
            if let Some(i) = t.find(&vorn) {
                let r = &t[i + vorn.len()..];
                return r.find(&hinten).map(|j| &r[..j]);
            }
        }
        None
    };
    let drei = |n: &str, sonst: Option<f32>| -> Option<[f32; 3]> {
        let Some(w) = wert(n) else { return sonst.map(|v| [v; 3]) };
        let z: Vec<f32> = w.split(['<', '>']).filter_map(|s| s.trim().parse().ok()).collect();
        match z[..] {
            [a] => Some([a; 3]),
            [a, b, c] => Some([a, b, c]),
            _ => None,
        }
    };
    if wert("BaseRenditionIsHDR").is_some_and(|w| w.eq_ignore_ascii_case("true")) {
        return None;
    }
    let max = drei("GainMapMax", None)?;
    Some(Gainangaben {
        min: drei("GainMapMin", Some(0.0))?,
        max,
        gamma: drei("Gamma", Some(1.0))?,
        versatz_sdr: drei("OffsetSDR", Some(1.0 / 64.0))?,
        versatz_hdr: drei("OffsetHDR", Some(1.0 / 64.0))?,
        kap_min: drei("HDRCapacityMin", Some(0.0))?[0],
        kap_max: drei("HDRCapacityMax", Some(max[0].max(max[1]).max(max[2])))?[0],
    })
}

/// Matrix vom Farbraum eines Profils nach sRGB. None, wenn es schon sRGB ist oder das Profil keine einfachen Grundfarben hat.
fn nach_srgb(icc: &[u8]) -> Option<M3> {
    let u32_an = |i: usize| icc.get(i..i + 4).and_then(|b| b.try_into().ok()).map(u32::from_be_bytes);
    let spalte = |name: &[u8]| -> Option<[f32; 3]> {
        let p = (0..u32_an(128)?.min(100) as usize).map(|i| 132 + i * 12).find(|p| icc.get(*p..*p + 4) == Some(name))?;
        let ab = u32_an(p + 4)? as usize;
        let v = |i: usize| u32_an(ab + 8 + i * 4).map(|v| (f64::from(v as i32) / 65536.0) as f32);
        Some([v(0)?, v(1)?, v(2)?])
    };
    let s = [spalte(b"rXYZ")?, spalte(b"gXYZ")?, spalte(b"bXYZ")?];
    let profil: M3 = std::array::from_fn(|i| std::array::from_fn(|j| s[j][i]));
    let srgb = farbe::mal_m(&farbe::D50, &farbe::rgb_nach_xyz(farbe::PSRGB));
    let m = farbe::mal_m(&farbe::umkehren(&srgb)?, &profil);
    let gleich = (0..3).all(|i| (0..3).all(|j| (m[i][j] - if i == j { 1.0 } else { 0.0 }).abs() < 0.02));
    (!gleich).then_some(m)
}

/// Sucht hinter dem Hauptbild nach einer Gainmap. None, wenn keine da ist oder sie sich nicht lesen lässt.
/// Auf die Verzeichnisse in der Datei ist kein Verlass, viele Programme verschieben die Bilder, ohne sie nachzuführen.
pub fn lies(datei: &[u8]) -> Option<Gainbild> {
    let haupt = zerlegen(datei)?;
    let mut p = haupt.ende;
    let mut versuche = 0;
    let (g, roh, (mut angaben, im_haupt)) = loop {
        p += datei.get(p..)?.windows(3).position(|w| w == [0xff, 0xd8, 0xff])?;
        // Echte Fotos haben eine Handvoll Bilder in der Datei. Ohne Grenze liesse sich das Öffnen mit Absicht minutenlang aufhalten.
        versuche += 1;
        if versuche > 50 {
            return None;
        }
        if let Some(g) = zerlegen(&datei[p..]) {
            let roh = &datei[p..p + g.ende];
            let a = g.mit(0xe2, ISO).and_then(iso_lesen).or_else(|| g.mit(0xe1, XMP).and_then(xmp_lesen).map(|a| (a, true)));
            if let Some(a) = a.filter(|a| a.0.pruefen().is_ok()) {
                break (g, roh, a);
            }
            p += g.ende;
        } else {
            p += 3;
        }
    };
    let b = image::load_from_memory_with_format(roh, image::ImageFormat::Jpeg).ok()?.to_rgb8();

    // Je Kanal verschiedene Werte gelten im Farbraum der Datei, die Oberfläche rechnet aber in sRGB
    let bunt = !angaben.gleich_je_kanal() || b.pixels().any(|p| p.0.iter().any(|v| v.abs_diff(p.0[1]) > 3));
    let mut b = b;
    if let Some(m) = bunt.then(|| nach_srgb(&if im_haupt { haupt.profil() } else { g.profil() })).flatten() {
        umrechnen(&mut b, &mut angaben, &m);
    }

    let o = ausrichtung(haupt.mit(0xe1, EXIF));
    let b = export::drehen(b, o);
    let haupt = if o >= 5 { (haupt.masse.1, haupt.masse.0) } else { haupt.masse };
    Some(Gainbild { w: b.width() as usize, h: b.height() as usize, rgb: b.into_raw(), haupt, angaben })
}

/// Gainmap in einen anderen Farbraum bringen. Für graue Bildpunkte genau, für farbige eine gute Näherung,
/// dafür muss das Hauptbild nicht in den Speicher.
fn umrechnen(b: &mut image::RgbImage, a: &mut Gainangaben, m: &M3) {
    let stufen: [[f32; 256]; 3] = std::array::from_fn(|c| {
        std::array::from_fn(|i| 2f32.powf(a.min[c] + (a.max[c] - a.min[c]) * (i as f32 / 255.0).powf(1.0 / a.gamma[c])))
    });
    let unten = a.min.iter().copied().fold(f32::MAX, f32::min).exp2();
    let neu: Vec<[f32; 3]> = b.pixels().map(|p| farbe::mal(m, std::array::from_fn(|c| stufen[c][usize::from(p.0[c])])).map(|v| v.max(unten).log2())).collect();
    let k = export::gain_packen(&neu, b.width() as usize, b.height() as usize);
    b.copy_from_slice(&k.rgb);
    (a.min, a.max, a.gamma) = ([k.min; 3], [k.max; 3], [1.0; 3]);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn jpg(w: usize, h: usize, f: impl Fn(usize, usize) -> [u8; 3]) -> Vec<u8> {
        export::jpeg(&(0..w * h).flat_map(|i| f(i % w, i / w)).collect::<Vec<_>>(), w, h, 95).unwrap()
    }

    fn mit_bloecken(j: &[u8], b: &[Vec<u8>]) -> Vec<u8> {
        zerlegen(j).unwrap().neu(j, &b.concat())
    }

    fn angaben() -> Gainangaben {
        Gainangaben { min: [-0.5; 3], max: [2.0; 3], gamma: [1.0; 3], versatz_sdr: [1.0 / 64.0; 3], versatz_hdr: [1.0 / 64.0; 3], kap_min: 0.0, kap_max: 2.3 }
    }

    fn exif(drehung: u8) -> Vec<u8> {
        segment(0xe1, &[EXIF, b"II*\0\x08\0\0\0\x01\0\x12\x01\x03\0\x01\0\0\0", &[drehung], b"\0\0\0\0\0\0\0"].concat())
    }

    fn nah(a: &Gainangaben, b: &Gainangaben) -> bool {
        a.felder().iter().flatten().zip(b.felder().iter().flatten()).all(|(a, b)| (a - b).abs() < 1e-5) && (a.kap_max - b.kap_max).abs() < 1e-5
    }

    #[test]
    fn packen_und_wieder_lesen() {
        let (b, g) = (jpg(80, 60, |x, y| [x as u8 * 3, y as u8 * 4, 90]), jpg(40, 30, |x, _| [x as u8 * 6; 3]));
        // Alte Zusatzbilder und Verweise des Hauptbilds dürfen nicht mitkommen
        let vorher = [mit_bloecken(&b, &[exif(1), mpf(1, 2, 3), segment(0xe1, &[XMP, b"alt"].concat())]), g.clone()].concat();
        for a in [angaben(), Gainangaben { max: [2.0, 1.5, 1.25], ..angaben() }] {
            let u = packe(&vorher, &g, &a).unwrap();
            let h = zerlegen(&u).unwrap();
            assert_eq!(h.bloecke.iter().filter(|(m, d)| *m == 0xe2 && d.starts_with(b"MPF\0")).count(), 1);
            assert!(!String::from_utf8_lossy(&u).contains("alt"));
            assert!(h.mit(0xe1, EXIF).is_some());
            // Verzeichnis zeigt genau auf das zweite Bild
            let m = u.windows(4).position(|w| w == b"MPF\0").unwrap() + 4;
            let zahl = |i: usize| u32::from_be_bytes(u[i..i + 4].try_into().unwrap()) as usize;
            assert_eq!((zahl(m + 54), m + zahl(m + 74), h.ende + zahl(m + 70)), (h.ende, h.ende, u.len()));
            assert!(String::from_utf8_lossy(&u).contains(&format!("Item:Length=\"{}\"", u.len() - h.ende)));
            // Beide Schreibweisen sagen dasselbe
            let z = zerlegen(&u[h.ende..]).unwrap();
            assert!(nah(&iso_lesen(z.mit(0xe2, ISO).unwrap()).unwrap().0, &a));
            assert!(nah(&xmp_lesen(z.mit(0xe1, XMP).unwrap()).unwrap(), &a));
            let l = lies(&u).unwrap();
            assert_eq!((l.w, l.h, l.haupt, l.rgb.len()), (40, 30, (80, 60), 40 * 30 * 3));
            assert!(nah(&l.angaben, &a));
        }
    }

    #[test]
    fn png_als_gainmap() {
        let mut p = std::io::Cursor::new(vec![]);
        image::RgbaImage::from_fn(40, 30, |x, _| image::Rgba([x as u8 * 6, 100, 50, 255])).write_to(&mut p, image::ImageFormat::Png).unwrap();
        let l = lies(&packe(&jpg(80, 60, |_, _| [90; 3]), p.get_ref(), &angaben()).unwrap()).unwrap();
        for x in 0..40 {
            let v = &l.rgb[(15 * 40 + x) * 3..][..3];
            assert!(v[0].abs_diff(x as u8 * 6) < 6 && v[1].abs_diff(100) < 6 && v[2].abs_diff(50) < 6, "{x}: {v:?}");
        }
    }

    #[test]
    fn gedrehtes_foto() {
        // Hell ist links, nach einer Vierteldrehung im Uhrzeigersinn also oben
        let g = jpg(40, 30, |x, _| [if x < 20 { 250 } else { 5 }; 3]);
        let b = mit_bloecken(&jpg(80, 60, |_, _| [90; 3]), &[exif(6)]);
        let l = lies(&packe(&b, &g, &angaben()).unwrap()).unwrap();
        assert_eq!((l.w, l.h, l.haupt), (30, 40, (60, 80)));
        assert!(l.rgb[(5 * 30 + 15) * 3] > 200 && l.rgb[(35 * 30 + 15) * 3] < 50);
    }

    #[test]
    fn farbige_gainmap_aus_display_p3() {
        let icc = segment(0xe2, &[ICC, b"\x01\x01", &export::icc_p3()].concat());
        let b = mit_bloecken(&jpg(80, 60, |_, _| [120; 3]), &[icc]);
        let a = angaben();
        let wert = |l: &Gainbild, c: usize| 2f32.powf(l.angaben.min[c] + (l.angaben.max[c] - l.angaben.min[c]) * f32::from(l.rgb[(15 * l.w + 20) * 3 + c]) / 255.0);
        // Grau bleibt, wie es ist
        let l = lies(&packe(&b, &jpg(40, 30, |_, _| [150; 3]), &a).unwrap()).unwrap();
        assert!(nah(&l.angaben, &a) && l.rgb[0].abs_diff(150) < 3);
        // Farbig: SDR-Grau mal Gewinn muss in beiden Farbräumen dasselbe Licht sein
        let l = lies(&packe(&b, &jpg(40, 30, |_, _| [220, 150, 140]), &a).unwrap()).unwrap();
        let p3 = [220.0, 150.0, 140.0f32].map(|v| 2f32.powf(-0.5 + 2.5 * v / 255.0));
        let soll = farbe::mal(&farbe::zwischen(farbe::PP3, farbe::PSRGB), p3);
        assert!((0..3).all(|c| (wert(&l, c) / soll[c] - 1.0).abs() < 0.04), "{:?} {soll:?}", [0, 1, 2].map(|c| wert(&l, c)));
    }

    #[test]
    fn unbrauchbares_ergibt_fehler_statt_absturz() {
        let (b, g) = (jpg(80, 60, |_, _| [90; 3]), jpg(40, 30, |_, _| [9; 3]));
        assert!(packe(&b, &jpg(30, 40, |_, _| [9; 3]), &angaben()).is_err(), "falsches Seitenverhältnis");
        assert!(packe(b"kein Bild", &g, &angaben()).is_err());
        assert!(packe(&b, &g, &Gainangaben { kap_max: f32::NAN, ..angaben() }).is_err());
        assert!(lies(&b).is_none() && lies(&[b.clone(), g.clone()].concat()).is_none());
        let u = packe(&b, &g, &angaben()).unwrap();
        for n in (0..u.len()).step_by(7) {
            assert!(lies(&u[..n]).is_none());
        }
        // Beliebig verfälschte Bytes dürfen nichts abstürzen lassen
        let mut z = 88172645463325252u64;
        for _ in 0..400 {
            let mut k = u.clone();
            for _ in 0..4 {
                z ^= z << 13;
                z ^= z >> 7;
                z ^= z << 17;
                let i = z as usize % k.len();
                k[i] = (z >> 40) as u8;
            }
            let _ = lies(&k);
            let _ = packe(&k, &g, &angaben());
        }
    }

    #[test]
    fn iso_mit_gemeinsamem_nenner_und_einem_kanal() {
        let z = |v: &[i32]| v.iter().flat_map(|v| v.to_be_bytes()).collect::<Vec<_>>();
        let b = [vec![0, 0, 0, 0, 0b0100_1000], z(&[100, 0, 200, -50, 200, 100, 2, 3])].concat();
        let (a, im_haupt) = iso_lesen(&b).unwrap();
        assert!(im_haupt);
        assert_eq!((a.min, a.max, a.gamma, a.versatz_sdr, a.versatz_hdr, a.kap_max), ([-0.5; 3], [2.0; 3], [1.0; 3], [0.02; 3], [0.03; 3], 2.0));
        assert!(iso_lesen(&[vec![0, 0, 0, 0, 0b0100_1100], z(&[100, 0, 200, -50, 200, 100, 2, 3])].concat()).is_none(), "Hauptbild ist HDR");
    }
}
