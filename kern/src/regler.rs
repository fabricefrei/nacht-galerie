//! Alle Einstellungen eines Fotos. Sie liegen als kleine Datei neben dem RAW, das RAW bleibt unverändert.

use crate::{farbe, Ergebnis};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "lowercase")]
pub enum Look {
    #[default]
    Neutral,
    Kino,
    Kraeftig,
    Weich,
    Herbst,
    Schwarzweiss,
}

/// Was ein Look zusätzlich zu den Reglern tut.
#[derive(Clone, Copy, Debug)]
pub struct LookWerte {
    pub saettigung: f32,
    pub kontrast: f32,
    pub temperatur: f32,
    pub schwarz: f32,
}

impl Look {
    pub const ALLE: [Look; 6] = [Look::Neutral, Look::Kino, Look::Kraeftig, Look::Weich, Look::Herbst, Look::Schwarzweiss];

    pub fn name(self) -> &'static str {
        match self {
            Look::Neutral => "Neutral",
            Look::Kino => "Kino",
            Look::Kraeftig => "Kräftig",
            Look::Weich => "Weich",
            Look::Herbst => "Herbst",
            Look::Schwarzweiss => "Schwarzweiss",
        }
    }

    pub fn werte(self) -> LookWerte {
        let (saettigung, kontrast, temperatur, schwarz) = match self {
            Look::Neutral => (1.0, 0.0, 0.0, 0.0),
            Look::Kino => (0.74, 0.22, -0.10, 0.35),
            Look::Kraeftig => (1.32, 0.22, 0.0, 0.0),
            Look::Weich => (0.90, -0.30, 0.04, 0.30),
            Look::Herbst => (1.08, 0.08, 0.32, 0.10),
            Look::Schwarzweiss => (0.0, 0.28, 0.0, 0.0),
        };
        LookWerte { saettigung, kontrast, temperatur, schwarz }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize, Default)]
pub enum Format {
    #[default]
    Original,
    F1x1,
    F4x5,
    F3x2,
    F16x9,
    F9x16,
}

impl Format {
    pub const ALLE: [Format; 6] = [Format::Original, Format::F1x1, Format::F4x5, Format::F3x2, Format::F16x9, Format::F9x16];

    pub fn name(self) -> &'static str {
        match self {
            Format::Original => "Original",
            Format::F1x1 => "1:1",
            Format::F4x5 => "4:5",
            Format::F3x2 => "3:2",
            Format::F16x9 => "16:9",
            Format::F9x16 => "9:16",
        }
    }

    pub fn verhaeltnis(self) -> Option<f32> {
        match self {
            Format::Original => None,
            Format::F1x1 => Some(1.0),
            Format::F4x5 => Some(0.8),
            Format::F3x2 => Some(1.5),
            Format::F16x9 => Some(16.0 / 9.0),
            Format::F9x16 => Some(9.0 / 16.0),
        }
    }
}

pub const FARBNAMEN: [&str; 8] = ["Rot", "Orange", "Gelb", "Grün", "Türkis", "Blau", "Violett", "Magenta"];

/// Regler von -100 bis 100, Belichtung in Blendenstufen, Neigung in Grad.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct Regler {
    pub belichtung: f32,
    pub lichter: f32,
    pub schatten: f32,
    pub schwarz: f32,
    pub kontrast: f32,
    pub hdr: bool,
    pub hdr_staerke: f32,
    /// Hellste Lichter in Nits, 1000 bis 1600.
    pub spitze: f32,
    pub temperatur: f32,
    pub toenung: f32,
    pub saettigung: f32,
    /// Wie Sättigung, aber blasse Farben stärker als satte.
    pub lebendigkeit: f32,
    /// Wie stark die Farben des Kamera-JPG übernommen werden, 0 bis 100.
    pub kamerafarben: f32,
    /// Je Farbe Farbton, Sättigung, Helligkeit. Reihenfolge siehe `FARBNAMEN`.
    pub farben: [[f32; 3]; 8],
    pub schaerfe: f32,
    /// Nur Farbflecken glätten
    pub rauschen: f32,
    /// Körnung und Farbflecken glätten
    pub entrauschen: f32,
    pub look: Look,
    pub format: Format,
    /// Viertel-Drehungen im Uhrzeigersinn, 0 bis 3.
    pub drehung: u8,
    pub spiegeln: bool,
    pub neigung: f32,
    /// Lage des Ausschnitts, -1 bis 1, 0 = Mitte.
    pub versatz: [f32; 2],
}

impl Default for Regler {
    fn default() -> Self {
        Self {
            belichtung: 0.0,
            lichter: 0.0,
            schatten: 0.0,
            schwarz: 0.0,
            kontrast: 0.0,
            hdr: true,
            hdr_staerke: 100.0,
            spitze: farbe::SPITZE,
            temperatur: 0.0,
            toenung: 0.0,
            saettigung: 0.0,
            lebendigkeit: 0.0,
            kamerafarben: 100.0,
            farben: [[0.0; 3]; 8],
            schaerfe: 25.0,
            rauschen: 0.0,
            entrauschen: 0.0,
            look: Look::Neutral,
            format: Format::Original,
            drehung: 0,
            spiegeln: false,
            neigung: 0.0,
            versatz: [0.0; 2],
        }
    }
}

impl Regler {
    /// Unsinnige Werte (etwa aus einer von Hand geänderten Datei) in den erlaubten Bereich holen.
    pub fn begrenzt(mut self) -> Self {
        let c = |v: &mut f32, a: f32, b: f32, sonst: f32| *v = if v.is_finite() { v.clamp(a, b) } else { sonst };
        c(&mut self.belichtung, -4.0, 4.0, 0.0);
        for v in [
            &mut self.lichter,
            &mut self.schatten,
            &mut self.schwarz,
            &mut self.kontrast,
            &mut self.temperatur,
            &mut self.toenung,
            &mut self.saettigung,
            &mut self.lebendigkeit,
        ] {
            c(v, -100.0, 100.0, 0.0);
        }
        self.farben.iter_mut().flatten().for_each(|v| c(v, -100.0, 100.0, 0.0));
        c(&mut self.kamerafarben, 0.0, 100.0, 100.0);
        c(&mut self.hdr_staerke, 0.0, 100.0, 100.0);
        c(&mut self.spitze, farbe::SPITZE, farbe::SPITZE_MAX, farbe::SPITZE);
        c(&mut self.schaerfe, 0.0, 100.0, 25.0);
        c(&mut self.rauschen, 0.0, 100.0, 0.0);
        c(&mut self.entrauschen, 0.0, 100.0, 0.0);
        c(&mut self.neigung, -15.0, 15.0, 0.0);
        c(&mut self.versatz[0], -1.0, 1.0, 0.0);
        c(&mut self.versatz[1], -1.0, 1.0, 0.0);
        self.drehung %= 4;
        self
    }

    /// Licht, Farbe und Look übernehmen, den eigenen Zuschnitt behalten.
    pub fn mit_look_von(&self, vorlage: &Regler) -> Regler {
        Regler {
            format: self.format,
            drehung: self.drehung,
            spiegeln: self.spiegeln,
            neigung: self.neigung,
            versatz: self.versatz,
            ..vorlage.clone()
        }
    }

    pub fn ist_neutral(&self) -> bool {
        *self == Regler::default()
    }

    /// `DSCF1234.RAF` → `DSCF1234.RAF.nacht.json`
    pub fn datei(raw: &Path) -> PathBuf {
        let mut n = raw.file_name().unwrap_or_default().to_os_string();
        n.push(".nacht.json");
        raw.with_file_name(n)
    }

    pub fn laden(raw: &Path) -> Option<Regler> {
        let t = std::fs::read_to_string(Self::datei(raw)).ok()?;
        serde_json::from_str::<Regler>(&t).ok().map(Regler::begrenzt)
    }

    /// Speichert über eine Zwischendatei, damit bei einem Absturz nichts Halbes liegen bleibt.
    pub fn sichern(&self, raw: &Path) -> Ergebnis<()> {
        let ziel = Self::datei(raw);
        if self.ist_neutral() {
            return match std::fs::remove_file(&ziel) {
                Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(format!("Einstellungen nicht gelöscht: {e}")),
                _ => Ok(()),
            };
        }
        let tmp = ziel.with_extension("json.neu");
        let text = serde_json::to_string_pretty(self).map_err(|e| e.to_string())?;
        std::fs::write(&tmp, text)
            .and_then(|_| std::fs::rename(&tmp, &ziel))
            .map_err(|e| format!("Einstellungen konnten nicht gespeichert werden: {e}"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn speichern_und_laden() {
        let d = tempfile::tempdir().unwrap();
        let raw = d.path().join("DSCF1.RAF");
        let r = Regler { belichtung: 0.7, look: Look::Kino, hdr: false, ..Default::default() };
        r.sichern(&raw).unwrap();
        assert_eq!(Regler::laden(&raw), Some(r));
        Regler::default().sichern(&raw).unwrap();
        assert!(!Regler::datei(&raw).exists());
        Regler::default().sichern(&raw).unwrap();
    }

    #[test]
    fn kaputte_werte_werden_begrenzt() {
        let r: Regler = serde_json::from_str(r#"{"belichtung":99,"drehung":7,"unbekannt":1}"#).unwrap();
        let r = r.begrenzt();
        assert_eq!((r.belichtung, r.drehung, r.hdr), (4.0, 3, true));
    }
}
