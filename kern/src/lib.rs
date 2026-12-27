//! Bildkern von Nacht Studio, ohne Oberfläche.
//!
//! Ablauf: `aufnahme` öffnet das RAW und liefert lineares BT.2020-Licht,
//! `entwickeln` wendet die Regler an und berechnet die SDR- und die HDR-Fassung,
//! `ultrahdr` packt ein fertiges JPG mit einer Gainmap zusammen und liest sie wieder heraus,
//! `paket` macht aus allem Bytes für die Oberfläche der App, `export` schreibt fertige Dateien.

pub mod aufnahme;
pub mod entwickeln;
pub mod export;
pub mod farbe;
pub mod paket;
mod rauschen;
pub mod regler;
pub mod ultrahdr;

pub use aufnahme::{Aufnahme, Qualitaet};
pub use entwickeln::{entwickle, Entwicklung, Histogramm};
pub use regler::Regler;

/// Fehler mit einem Text, der so in der Oberfläche stehen kann.
pub type Ergebnis<T> = Result<T, String>;
