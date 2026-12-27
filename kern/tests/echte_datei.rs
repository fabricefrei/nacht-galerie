//! Läuft mit einer RAW-Datei aus der Umgebung: NACHT_TEST_RAW=/pfad/DSCF1.RAF cargo test --release -- --nocapture
use nacht_kern::{entwickeln, entwickle, export, Aufnahme, Qualitaet, Regler};
use std::time::Instant;

#[test]
fn oeffnen_entwickeln_exportieren() {
    let Some(p) = std::env::var_os("NACHT_TEST_RAW").map(std::path::PathBuf::from) else { return };
    let ziel = std::env::var_os("NACHT_TEST_ZIEL").map(std::path::PathBuf::from).unwrap_or_else(std::env::temp_dir);
    let t = Instant::now();
    let v = Aufnahme::oeffnen(&p, Qualitaet::Vorschau).unwrap();
    println!("Vorschau {}×{} in {:?}, Grundhelligkeit {:.2} EV, {} {}, {}", v.w, v.h, t.elapsed(), v.grund_ev, v.daten.hersteller, v.daten.kamera, v.daten.kurz());
    let t = Instant::now();
    let e = entwickle(&v, &Regler::default(), 1600);
    println!("Entwickelt {}×{} in {:?}, Spitze {:.0} Nits, {:.1} % über Weiss", e.w, e.h, t.elapsed(), e.histogramm.spitze, e.histogramm.ueber_weiss * 100.0);
    println!("Automatik: {:?}", entwickeln::automatisch(&v, &Regler::default()));
    drop((e, v));
    let t = Instant::now();
    let a = Aufnahme::oeffnen(&p, Qualitaet::Voll).unwrap();
    println!("Voll {}×{} in {:?}, {:.2} EV", a.w, a.h, t.elapsed(), a.grund_ev);
    assert_eq!((a.w, a.h), a.voll);
    let t = Instant::now();
    let e = entwickle(&a, &Regler::default(), usize::MAX);
    println!("Entwickelt in {:?}", t.elapsed());
    for art in [export::Dateiart::Jpeg, export::Dateiart::Png] {
        let t = Instant::now();
        let d = export::schreiben(&a, &e, art, &ziel).unwrap();
        println!("{} {} MB in {:?}", d.display(), std::fs::metadata(&d).unwrap().len() / 1_000_000, t.elapsed());
    }
    drop(e);
    let e = entwickle(&a, &Regler { hdr: false, ..Default::default() }, 1200);
    export::schreiben(&a, &e, export::Dateiart::Jpeg, &ziel).unwrap();
    export::schreiben(&a, &e, export::Dateiart::Png, &ziel).unwrap();
}
