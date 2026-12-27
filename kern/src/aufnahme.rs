//! RAW-Dateien öffnen und in lineares BT.2020-Licht umrechnen.

use crate::entwickeln::{self, Kameralook, Maske};
use crate::rauschen::Rauschen;
use crate::farbe::{self, M3};
use crate::{export, Ergebnis};
use rawler::decoders::RawDecodeParams;
use rawler::imgop::sensor::bayer::ppg::PPGDemosaic;
use rawler::imgop::sensor::xtrans::markesteijn::XTransMarkesteijnDemosaic;
use rawler::imgop::sensor::{Demosaic, SensorType};
use rawler::imgop::xyz::Illuminant;
use rawler::imgop::{Dim2, Point, Rect};
use rawler::pixarray::PixF32;
use rawler::rawimage::{RawImageData, RawPhotometricInterpretation};
use rawler::rawsource::RawSource;
use rayon::prelude::*;
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};

pub const ENDUNGEN: [&str; 11] = ["raf", "arw", "dng", "nef", "cr2", "cr3", "orf", "rw2", "pef", "srw", "nrw"];

pub fn ist_raw(p: &Path) -> bool {
    // Von macOS auf fremden Laufwerken angelegte Beidateien heissen "._DSCF1.RAF" und sind keine Fotos.
    let versteckt = p.file_name().and_then(|n| n.to_str()).is_some_and(|n| n.starts_with('.'));
    !versteckt && p.extension().and_then(|e| e.to_str()).is_some_and(|e| ENDUNGEN.contains(&e.to_lowercase().as_str()))
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Qualitaet {
    /// Ein Bildpunkt je Farbblock des Sensors: reicht zum Bearbeiten, dauert unter einer Sekunde.
    Vorschau,
    /// Volle Auflösung mit Markesteijn (X-Trans) oder PPG (Bayer).
    Voll,
}

#[derive(Clone, Debug, Default)]
pub struct Daten {
    pub hersteller: String,
    pub kamera: String,
    pub objektiv: String,
    /// `JJJJ:MM:TT hh:mm:ss` wie im EXIF.
    pub zeit: Option<String>,
    /// `+01:00`
    pub zeitzone: Option<String>,
    pub belichtungszeit: Option<(u32, u32)>,
    pub blende: Option<(u32, u32)>,
    pub iso: Option<u32>,
    pub brennweite: Option<(u32, u32)>,
}

impl Daten {
    /// Zum Beispiel "1/250 s, f/2, ISO 160, 35 mm"
    pub fn kurz(&self) -> String {
        let q = |(a, b): (u32, u32)| a as f32 / b.max(1) as f32;
        let komma = |v: f32| if (v - v.round()).abs() < 0.05 { format!("{v:.0}") } else { format!("{v:.1}").replace('.', ",") };
        let mut t = vec![];
        if let Some(z) = self.belichtungszeit.map(q).filter(|z| *z > 0.0) {
            t.push(if z < 0.4 { format!("1/{:.0} s", 1.0 / z) } else { format!("{} s", komma(z)) });
        }
        if let Some(b) = self.blende.map(q).filter(|b| *b > 0.0) {
            t.push(format!("f/{}", komma(b)));
        }
        if let Some(i) = self.iso {
            t.push(format!("ISO {i}"));
        }
        if let Some(b) = self.brennweite.map(q).filter(|b| *b > 0.0) {
            t.push(format!("{} mm", komma(b)));
        }
        t.join(", ")
    }
}

pub struct Aufnahme {
    pub pfad: PathBuf,
    pub qualitaet: Qualitaet,
    pub w: usize,
    pub h: usize,
    /// Grösse des fertigen Fotos in voller Auflösung, schon richtig herum gedreht.
    pub voll: (usize, usize),
    /// Lineares BT.2020, Weissabgleich der Kamera angewandt. 1.0 = Sättigung des Grünkanals.
    pub rgb: Vec<[f32; 3]>,
    /// Angleichung in Blendenstufen, damit "Belichtung 0" dem JPG der Kamera entspricht.
    pub grund_ev: f32,
    pub daten: Daten,
    pub(crate) maske: Maske,
    pub(crate) kamera: Kameralook,
    /// Hellster Wert, den der Sensor geliefert hat.
    pub(crate) hoechst: f32,
    pub(crate) rauschen: Rauschen,
}

fn d65(m: &std::collections::HashMap<Illuminant, Vec<f32>>) -> Option<Vec<f32>> {
    [Illuminant::D65, Illuminant::D55, Illuminant::D50, Illuminant::Daylight, Illuminant::Flash, Illuminant::A]
        .iter()
        .find_map(|i| m.get(i).cloned())
}

/// Kamerafarben (mit Weissabgleich) nach linearem BT.2020.
fn kameramatrix(farben: Option<Vec<f32>>) -> M3 {
    let gleich = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
    let Some(m) = farben.filter(|m| m.len() == 9) else { return gleich };
    let xyz_cam: M3 = std::array::from_fn(|i| std::array::from_fn(|j| m[i * 3 + j]));
    let mut cam = farbe::mal_m(&xyz_cam, &farbe::rgb_nach_xyz(farbe::P2020));
    for z in &mut cam {
        let s: f32 = z.iter().sum();
        if s.abs() < 1e-6 {
            return gleich;
        }
        z.iter_mut().for_each(|v| *v /= s);
    }
    farbe::umkehren(&cam).unwrap_or(gleich)
}

/// Ein Bildpunkt je n×n-Block, gemittelt je Farbe. Bei X-Trans enthält jeder 3×3-Block alle drei Farben.
fn blockweise(px: &[f32], w: usize, r: Rect, n: usize, farbe_an: impl Fn(usize, usize) -> usize + Sync) -> (Vec<[f32; 3]>, usize, usize) {
    let (bw, bh) = (r.d.w / n, r.d.h / n);
    let mut aus = vec![[0.0f32; 3]; bw * bh];
    aus.par_chunks_exact_mut(bw.max(1)).enumerate().for_each(|(by, zeile)| {
        for (bx, z) in zeile.iter_mut().enumerate() {
            let (mut s, mut c) = ([0.0f32; 3], [0.0f32; 3]);
            for y in r.p.y + by * n..r.p.y + by * n + n {
                for x in r.p.x + bx * n..r.p.x + bx * n + n {
                    let f = farbe_an(y, x);
                    s[f] += px[y * w + x];
                    c[f] += 1.0;
                }
            }
            *z = std::array::from_fn(|f| s[f] / c[f].max(1.0));
        }
    });
    (aus, bw, bh)
}

/// Ausgebrannte Kanäle aus den beiden anderen schätzen (nach dem Verfahren "inpaint opposed").
/// Ohne das würden Lichter magenta, und HDR hätte dort nichts zu zeigen.
fn lichter_retten(px: &mut [[f32; 3]], w: usize, wb: [f32; 3]) {
    let grenze = wb.map(|v| v * 0.985);
    let gegen = |p: &[f32; 3], c: usize| {
        let (a, b) = (p[(c + 1) % 3].max(0.0).cbrt(), p[(c + 2) % 3].max(0.0).cbrt());
        ((a + b) * 0.5).powi(3)
    };
    const Z: usize = 16;
    let (h, zw) = (px.len() / w, w.div_ceil(Z));
    let zh = h.div_ceil(Z);
    // Felder mit ausgebrannten Bildpunkten, um ein Feld erweitert
    let roh: Vec<bool> = (0..zw * zh)
        .into_par_iter()
        .map(|i| {
            let (zy, zx) = (i / zw, i % zw);
            (zy * Z..((zy + 1) * Z).min(h)).any(|y| px[y * w + zx * Z..y * w + ((zx + 1) * Z).min(w)].iter().any(|p| (0..3).any(|c| p[c] >= grenze[c])))
        })
        .collect();
    if !roh.iter().any(|b| *b) {
        return;
    }
    let nah = |zy: usize, zx: usize| {
        (zy.saturating_sub(1)..(zy + 2).min(zh)).any(|y| (zx.saturating_sub(1)..(zx + 2).min(zw)).any(|x| roh[y * zw + x]))
    };
    let (summe, zahl) = px
        .par_chunks_exact(w)
        .enumerate()
        .map(|(y, zeile)| {
            let (mut s, mut n) = ([0.0f64; 3], [0.0f64; 3]);
            for (x, p) in zeile.iter().enumerate() {
                if !nah(y / Z, x / Z) {
                    continue;
                }
                for c in 0..3 {
                    if p[c] > grenze[c] * 0.25 && (0..3).all(|k| p[k] < grenze[k]) {
                        s[c] += f64::from(p[c] - gegen(p, c));
                        n[c] += 1.0;
                    }
                }
            }
            (s, n)
        })
        .reduce(|| ([0.0; 3], [0.0; 3]), |a, b| (std::array::from_fn(|i| a.0[i] + b.0[i]), std::array::from_fn(|i| a.1[i] + b.1[i])));
    let versatz: [f32; 3] = std::array::from_fn(|c| if zahl[c] > 50.0 { (summe[c] / zahl[c]) as f32 } else { 0.0 });
    px.par_iter_mut().for_each(|p| {
        let alt = *p;
        // Sind alle Kanäle am Anschlag, ist die Farbe unbekannt: dann ohne Farbstich
        let alle = (0..3).all(|c| alt[c] >= grenze[c]);
        for c in 0..3 {
            if alt[c] >= grenze[c] {
                p[c] = alt[c].max(gegen(&alt, c) + if alle { 0.0 } else { versatz[c] });
            }
        }
        if alle {
            let m = p[0].max(p[1]).max(p[2]);
            *p = [m; 3];
        }
    });
}

/// Nach der EXIF-Ausrichtung (1 bis 8) drehen.
fn ausrichten(px: Vec<[f32; 3]>, w: usize, h: usize, o: u16) -> (Vec<[f32; 3]>, usize, usize) {
    if !(2..=8).contains(&o) {
        return (px, w, h);
    }
    let (nw, nh) = if o >= 5 { (h, w) } else { (w, h) };
    let mut aus = vec![[0.0; 3]; w * h];
    aus.par_chunks_exact_mut(nw).enumerate().for_each(|(y, zeile)| {
        for (x, z) in zeile.iter_mut().enumerate() {
            let (sx, sy) = match o {
                2 => (w - 1 - x, y),
                3 => (w - 1 - x, h - 1 - y),
                4 => (x, h - 1 - y),
                5 => (y, x),
                6 => (y, h - 1 - x),
                7 => (w - 1 - y, h - 1 - x),
                _ => (w - 1 - y, x),
            };
            *z = px[sy * w + sx];
        }
    });
    (aus, nw, nh)
}

fn bruch(r: &rawler::formats::tiff::Rational) -> (u32, u32) {
    (r.n, r.d)
}

/// Eingebettetes JPG der Kamera, klein gerechnet, für Miniaturen und den Helligkeitsabgleich.
pub fn kamerabild(pfad: &Path, kante: u32) -> Option<image::RgbImage> {
    angaben_pruefen(pfad).ok()?;
    let pfad = pfad.to_path_buf();
    std::panic::catch_unwind(move || {
        let quelle = RawSource::new(&pfad).ok()?;
        let dec = rawler::get_decoder(&quelle).ok()?;
        let p = RawDecodeParams::default();
        let bild = dec.preview_image(&quelle, &p).ok().flatten().or_else(|| dec.full_image(&quelle, &p).ok().flatten()).or_else(|| dec.thumbnail_image(&quelle, &p).ok().flatten())?;
        let o = dec.raw_metadata(&quelle, &p).ok().and_then(|m| m.exif.orientation).unwrap_or(1);
        let b = bild.thumbnail(kante, kante);
        Some(export::drehen(b.to_rgb8(), o))
    })
    .ok()
    .flatten()
}

/// Unsinnige Angaben in Dateien mit TIFF-Aufbau (DNG, NEF, ARW, CR2 …) erkennen, bevor die RAW-Bibliothek sie liest: Sie legt ungeprüft so viel
/// Speicher an, wie in der Datei steht. Scheitert das, beendet Rust die ganze App, das fängt auch catch_unwind nicht ab.
fn angaben_pruefen(pfad: &Path) -> Ergebnis<()> {
    let mut f = std::fs::File::open(pfad).map_err(|e| format!("Datei nicht lesbar ({e})"))?;
    let mut lesen = |ab: u64, n: usize| -> Option<Vec<u8>> {
        let mut b = vec![0; n];
        f.seek(SeekFrom::Start(ab)).ok()?;
        f.read_exact(&mut b).ok()?;
        Some(b)
    };
    let Some(kopf) = lesen(0, 8) else { return Ok(()) };
    let klein = match &kopf[..2] {
        b"II" => true,
        b"MM" => false,
        _ => return Ok(()),
    };
    let u16_an = |b: &[u8], i: usize| if klein { u16::from_le_bytes([b[i], b[i + 1]]) } else { u16::from_be_bytes([b[i], b[i + 1]]) };
    let u32_an = |b: &[u8], i: usize| {
        let v = [b[i], b[i + 1], b[i + 2], b[i + 3]];
        if klein { u32::from_le_bytes(v) } else { u32::from_be_bytes(v) }
    };
    let mut offen = vec![u32_an(&kopf, 4)];
    let mut gelesen = Vec::new();
    while let Some(ab) = offen.pop() {
        if ab == 0 || gelesen.contains(&ab) || gelesen.len() >= 100 {
            continue;
        }
        gelesen.push(ab);
        let Some(n) = lesen(u64::from(ab), 2).map(|b| usize::from(u16_an(&b, 0))) else { continue };
        let Some(b) = lesen(u64::from(ab) + 2, n * 12) else { continue };
        let mut masse = [1u64; 2];
        for e in b.chunks_exact(12) {
            let (marke, art, anzahl) = (u16_an(e, 0), u16_an(e, 2), u64::from(u32_an(e, 4)));
            let bytes = anzahl * match art { 3 | 8 => 2, 4 | 9 | 11 => 4, 5 | 10 | 12 => 8, _ => 1 };
            let wert = u64::from(if art == 3 { u32::from(u16_an(e, 8)) } else { u32_an(e, 8) });
            if bytes > 256 << 20 {
                return Err("Die Datei ist beschädigt".into());
            }
            if matches!(marke, 256 | 257 | 277 | 322 | 323) && anzahl != 1 {
                return Err("Die Datei ist beschädigt".into());
            }
            match marke {
                256 | 322 => masse[0] = masse[0].max(wert),
                257 | 323 => masse[1] = masse[1].max(wert),
                277 if wert > 16 => return Err("Die Datei ist beschädigt".into()),
                330 if bytes <= 4 => offen.push(wert as u32),
                330 => offen.extend(lesen(wert, bytes.min(400) as usize).iter().flat_map(|l| l.chunks_exact(4).map(|v| u32_an(v, 0)).collect::<Vec<_>>())),
                34665 => offen.push(wert as u32),
                _ => {}
            }
        }
        if masse.iter().any(|m| *m > 100_000) || masse[0] * masse[1] > 500_000_000 {
            return Err("Die Datei ist beschädigt oder das Bild zu gross".into());
        }
        offen.extend(lesen(u64::from(ab) + 2 + n as u64 * 12, 4).map(|b| u32_an(&b, 0)));
    }
    Ok(())
}

/// Grösse des Sensorbilds, ohne die Daten zu entpacken. Daraus lässt sich der Speicherbedarf schätzen.
pub fn groesse(pfad: &Path) -> Ergebnis<(usize, usize)> {
    angaben_pruefen(pfad)?;
    let p = pfad.to_path_buf();
    std::panic::catch_unwind(move || {
        let quelle = RawSource::new(&p).map_err(|e| format!("Datei nicht lesbar ({e})"))?;
        let dec = rawler::get_decoder(&quelle).map_err(|e| format!("Diese Kamera oder dieses Format wird nicht unterstützt ({e})"))?;
        dec.raw_image(&quelle, &RawDecodeParams::default(), true).map(|r| (r.width, r.height)).map_err(|e| format!("RAW-Daten nicht lesbar ({e})"))
    })
    .unwrap_or_else(|_| Err("Die Datei ist beschädigt oder wird nicht unterstützt".into()))
}

impl Aufnahme {
    pub fn oeffnen(pfad: &Path, q: Qualitaet) -> Ergebnis<Aufnahme> {
        let p = pfad.to_path_buf();
        let name = pfad.file_name().unwrap_or_default().to_string_lossy().into_owned();
        angaben_pruefen(pfad).map_err(|e| format!("{name}: {e}"))?;
        // Die RAW-Bibliothek bricht bei manchen kaputten Dateien hart ab. Das darf die App nicht mitreissen.
        std::panic::catch_unwind(move || Self::lesen(&p, q)).unwrap_or_else(|_| Err("Die Datei ist beschädigt oder wird nicht unterstützt".into())).map_err(|e| format!("{name}: {e}"))
    }

    fn lesen(pfad: &Path, q: Qualitaet) -> Ergebnis<Aufnahme> {
        let quelle = RawSource::new(pfad).map_err(|e| format!("Datei nicht lesbar ({e})"))?;
        let dec = rawler::get_decoder(&quelle).map_err(|e| format!("Diese Kamera oder dieses Format wird nicht unterstützt ({e})"))?;
        let par = RawDecodeParams::default();
        let mut roh = dec.raw_image(&quelle, &par, false).map_err(|e| format!("RAW-Daten nicht lesbar ({e})"))?;
        let exif = dec.raw_metadata(&quelle, &par).map(|m| (m.exif, m.lens)).ok();
        roh.apply_scaling().map_err(|e| format!("Schwarzwert fehlt ({e})"))?;

        let mut wb = [roh.wb_coeffs[0], roh.wb_coeffs[1], roh.wb_coeffs[2]];
        if wb.iter().any(|v| !v.is_finite() || *v <= 0.0) {
            wb = [1.0; 3];
        }
        let g = wb[1];
        wb.iter_mut().for_each(|v| *v /= g);

        let (rw, rh) = (roh.width, roh.height);
        let ganz = Rect::new(Point::new(0, 0), Dim2::new(rw, rh));
        let aktiv = roh.active_area.unwrap_or(ganz);
        // Zuschnitt der Kamera, sicherheitshalber auf den Sensor begrenzt
        let z = roh.crop_area.unwrap_or(aktiv);
        let (zx, zy) = (z.p.x.min(rw), z.p.y.min(rh));
        let zuschnitt = Rect::new(Point::new(zx, zy), Dim2::new(z.d.w.min(rw - zx), z.d.h.min(rh - zy)));
        if zuschnitt.d.w < 32 || zuschnitt.d.h < 32 {
            return Err("Das Bild ist leer oder zu klein".into());
        }

        // Herausnehmen statt kopieren, bei 26 Megapixeln spart das 100 MB
        let daten = match std::mem::replace(&mut roh.data, RawImageData::Integer(vec![])) {
            RawImageData::Float(d) => d,
            d => d.as_f32().into_owned(),
        };
        let (mut px, w, h) = match (&roh.photometric, roh.cpp) {
            (RawPhotometricInterpretation::Cfa(c), 1) if c.cfa.is_rgb() => {
                if q == Qualitaet::Vorschau {
                    let n = if c.sensor == SensorType::Xtrans { 3 } else { 2 };
                    blockweise(&daten, rw, zuschnitt, n, |y, x| c.cfa.color_at(y, x).min(2))
                } else {
                    let pix = PixF32::new_with(daten, rw, rh);
                    // Mit Rand entwickeln, damit das Verfahren an den Kanten genug Nachbarn hat
                    let rgb = if c.sensor == SensorType::Xtrans {
                        XTransMarkesteijnDemosaic::new_pass_1().demosaic(&pix, &c.cfa, &c.colors, ganz)
                    } else {
                        PPGDemosaic::new().demosaic(&pix, &c.cfa, &c.colors, ganz)
                    };
                    drop(pix);
                    // An Ort und Stelle zuschneiden, eine Kopie bräuchte nochmals 300 MB
                    let (breit, mut px) = (rgb.width, rgb.into_inner());
                    let Rect { p, d } = zuschnitt;
                    for y in 0..d.h {
                        let ab = (p.y + y) * breit + p.x;
                        px.copy_within(ab..ab + d.w, y * d.w);
                    }
                    px.truncate(d.w * d.h);
                    px.shrink_to_fit();
                    (px, d.w, d.h)
                }
            }
            (_, 3) => {
                let voll: Vec<[f32; 3]> = (zuschnitt.p.y..zuschnitt.p.y + zuschnitt.d.h)
                    .flat_map(|y| {
                        let daten = &daten;
                        (zuschnitt.p.x..zuschnitt.p.x + zuschnitt.d.w).map(move |x| std::array::from_fn(|c| daten[(y * rw + x) * 3 + c]))
                    })
                    .collect();
                (voll, zuschnitt.d.w, zuschnitt.d.h)
            }
            _ => return Err("Diese Sensorart wird noch nicht unterstützt".into()),
        };
        if px.len() != w * h || px.is_empty() {
            return Err("Die Bildgrösse passt nicht zu den Daten".into());
        }

        px.par_iter_mut().for_each(|p| *p = std::array::from_fn(|c| (p[c] * wb[c]).max(0.0)));
        lichter_retten(&mut px, w, wb);
        let m = kameramatrix(d65(&roh.color_matrix));
        px.par_iter_mut().for_each(|p| *p = farbe::mal(&m, *p));

        let (exif, linse) = exif.map_or((None, None), |(e, l)| (Some(e), l));
        let o = exif.as_ref().and_then(|e| e.orientation).unwrap_or_else(|| roh.orientation.to_u16());
        let (px, w, h) = ausrichten(px, w, h, o);
        let voll = if o >= 5 { (zuschnitt.d.h, zuschnitt.d.w) } else { (zuschnitt.d.w, zuschnitt.d.h) };

        let mut d = Daten { hersteller: roh.clean_make.clone(), kamera: roh.clean_model.clone(), ..Default::default() };
        if let Some(e) = &exif {
            d.objektiv = e.lens_model.clone().or_else(|| linse.map(|l| l.lens_model)).unwrap_or_default().trim_matches(['\0', ' ']).to_string();
            d.zeit = e.date_time_original.clone().or_else(|| e.create_date.clone()).map(|z| z.trim_matches(['\0', ' ']).to_string()).filter(|z| z.len() == 19 && !z.starts_with("0000"));
            d.zeitzone = e.offset_time_original.clone().or_else(|| e.offset_time.clone()).map(|z| z.trim_matches(['\0', ' ']).to_string()).filter(|z| z.len() == 6);
            d.belichtungszeit = e.exposure_time.as_ref().map(bruch);
            d.blende = e.fnumber.as_ref().map(bruch);
            d.brennweite = e.focal_length.as_ref().map(bruch);
            d.iso = e.iso_speed_ratings.map(u32::from).filter(|i| *i != 65535).or(e.recommended_exposure_index).or(e.iso_speed);
        }
        let (maske, hoechst) = (Maske::neu(&px, w, h), entwickeln::hoechstwert(&px));
        let rauschen = Rauschen::messen(&px, w, h);
        let mut a = Aufnahme { pfad: pfad.to_path_buf(), qualitaet: q, w, h, voll, rgb: px, grund_ev: 0.0, daten: d, maske, kamera: Kameralook::default(), hoechst, rauschen };
        (a.grund_ev, a.kamera) = entwickeln::angleichen(&a, kamerabild(pfad, 240).as_ref());
        Ok(a)
    }

    /// Für Tests und künftige Quellen: Aufnahme aus fertigem linearem BT.2020-Licht.
    pub fn aus_licht(rgb: Vec<[f32; 3]>, w: usize, h: usize) -> Aufnahme {
        let (maske, hoechst) = (Maske::neu(&rgb, w, h), entwickeln::hoechstwert(&rgb));
        let rauschen = Rauschen::messen(&rgb, w, h);
        Aufnahme { pfad: PathBuf::new(), qualitaet: Qualitaet::Voll, w, h, voll: (w, h), rgb, grund_ev: 0.0, daten: Daten::default(), maske, kamera: Kameralook::default(), hoechst, rauschen }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn raw_endungen() {
        assert!(ist_raw(Path::new("/a/DSCF1.RAF")));
        assert!(!ist_raw(Path::new("/a/._DSCF1.RAF")));
        assert!(!ist_raw(Path::new("/a/DSCF1.JPG")));
    }

    #[test]
    fn kaputte_datei_ergibt_fehler() {
        let d = tempfile::tempdir().unwrap();
        for (n, b) in [("leer.RAF", vec![]), ("kopf.RAF", b"FUJIFILMCCD-RAW 0201".to_vec()), ("muell.RAF", vec![0x5a; 40_000])] {
            let p = d.path().join(n);
            std::fs::write(&p, b).unwrap();
            let e = Aufnahme::oeffnen(&p, Qualitaet::Vorschau).err().expect("muss fehlschlagen");
            assert!(e.starts_with(n), "{e}");
        }
    }

    #[test]
    fn ausgebrannte_lichter_werden_neutral() {
        let wb = [2.0, 1.0, 1.7];
        // Sensor am Anschlag: ohne Rettung wäre das kräftiges Magenta
        let mut px = vec![[2.0, 1.0, 1.7]; 64 * 64];
        lichter_retten(&mut px, 64, wb);
        let p = px[0];
        assert!(p[0] >= 2.0 && (p[0] - p[1]).abs() < 1e-3 && (p[1] - p[2]).abs() < 1e-3, "{p:?}");
    }

    #[test]
    fn ausrichten_dreht_richtig() {
        // 2×1: links A, rechts B. Ausrichtung 6 = im Uhrzeigersinn drehen, A muss oben landen.
        let (a, b) = ([1.0; 3], [2.0; 3]);
        assert_eq!(ausrichten(vec![a, b], 2, 1, 6), (vec![a, b], 1, 2));
        assert_eq!(ausrichten(vec![a, b], 2, 1, 8), (vec![b, a], 1, 2));
        assert_eq!(ausrichten(vec![a, b], 2, 1, 3), (vec![b, a], 2, 1));
    }

    #[test]
    fn aufnahmedaten_kurz() {
        let d = Daten { belichtungszeit: Some((1, 250)), blende: Some((28, 10)), iso: Some(160), brennweite: Some((35, 1)), ..Default::default() };
        assert_eq!(d.kurz(), "1/250 s, f/2,8, ISO 160, 35 mm");
    }

    #[test]
    fn unsinnige_angaben() {
        // Ein Verzeichnis mit einem Eintrag: Marke, Art, Anzahl, Wert
        let datei = |marke: u16, art: u16, anzahl: u32, wert: u32| {
            let mut b = b"II*\0\x08\0\0\0\x01\0".to_vec();
            b.extend([marke.to_le_bytes(), art.to_le_bytes()].concat());
            b.extend([anzahl.to_le_bytes(), wert.to_le_bytes(), [0; 4]].concat());
            let p = std::env::temp_dir().join(format!("nacht-angaben-{}-{marke}-{anzahl}-{wert}.dng", std::process::id()));
            std::fs::write(&p, b).unwrap();
            let r = angaben_pruefen(&p);
            std::fs::remove_file(p).unwrap();
            r.is_ok()
        };
        assert!(datei(257, 4, 1, 6000));
        assert!(!datei(257, 4, 1, 0x7fff_ffff));
        assert!(!datei(256, 4, 195, 640));
        assert!(!datei(279, 4, u32::MAX, 0));
        assert!(datei(330, 4, 1, 8), "zeigt auf sich selbst");
    }
}
