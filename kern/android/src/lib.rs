//! Brücke zwischen `Kern.java` und dem Rechenkern.
//!
//! Java bekommt Zeiger als `long` und gibt sie genau einmal zurück (`zu`, `frei`). Dass kein Zeiger nach dem
//! Schliessen oder gleichzeitig benutzt wird, stellt Java mit einer Sperre sicher.
//! Fehler und abgefangene Abstürze kommen dort als `Kern.Fehler` mit deutschem Text an.

use jni::objects::{JByteArray, JClass, JFloatArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jstring};
use jni::JNIEnv;
use nacht_kern::{aufnahme, entwickeln, paket, ultrahdr, Aufnahme, Qualitaet, Regler};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;

/// Führt `f` aus und macht aus Fehlern eine Ausnahme in Java.
fn schutz<T>(env: &mut JNIEnv, sonst: T, f: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    let r = catch_unwind(AssertUnwindSafe(|| f(env))).unwrap_or_else(|_| Err("Bei der Berechnung ist etwas schiefgegangen".into()));
    match r {
        Ok(v) => v,
        Err(t) => {
            if !env.exception_check().unwrap_or(true) {
                let _ = env.throw_new("app/nacht/galerie/Kern$Fehler", t);
            }
            sonst
        }
    }
}

fn text(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s).map(Into::into).map_err(|e| e.to_string())
}

fn regler(env: &mut JNIEnv, s: &JString) -> Result<Regler, String> {
    serde_json::from_str::<Regler>(&text(env, s)?).map(Regler::begrenzt).map_err(|e| format!("Einstellungen nicht lesbar ({e})"))
}

/// # Safety
/// `h` muss aus `auf` stammen und darf noch nicht geschlossen sein.
unsafe fn aufnahme<'a>(h: jlong) -> Result<&'a Aufnahme, String> {
    (h as *const Aufnahme).as_ref().ok_or_else(|| "Die Aufnahme ist nicht mehr geöffnet".to_string())
}

fn zeiger<T>(v: T) -> jlong {
    Box::into_raw(Box::new(v)) as jlong
}

/// [Breite, Höhe] des RAW-Bilds, ohne es zu entwickeln.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_groesse(mut env: JNIEnv, _: JClass, pfad: JString) -> jintArray {
    schutz(&mut env, std::ptr::null_mut(), |env| {
        let p = text(env, &pfad)?;
        let (w, h) = aufnahme::groesse(Path::new(&p))?;
        let a = env.new_int_array(2).map_err(|e| e.to_string())?;
        env.set_int_array_region(&a, 0, &[w as jint, h as jint]).map_err(|e| e.to_string())?;
        Ok(a.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_auf(mut env: JNIEnv, _: JClass, pfad: JString, voll: jboolean) -> jlong {
    schutz(&mut env, 0, |env| {
        let p = text(env, &pfad)?;
        // Der Name davor hilft nicht, oft ist es eine Kopie im Zwischenspeicher
        let a = Aufnahme::oeffnen(Path::new(&p), if voll != 0 { Qualitaet::Voll } else { Qualitaet::Vorschau });
        a.map(zeiger).map_err(|e| e.split_once(": ").map_or(e.clone(), |t| t.1.to_string()))
    })
}

#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_zu(_: JNIEnv, _: JClass, h: jlong) {
    if h != 0 {
        // SAFETY: Java ruft das je Aufnahme genau einmal auf
        drop(unsafe { Box::from_raw(h as *mut Aufnahme) });
    }
}

/// Alles, was die Oberfläche nach dem Öffnen wissen will, als JSON.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_daten(mut env: JNIEnv, _: JClass, h: jlong) -> jstring {
    schutz(&mut env, std::ptr::null_mut(), |env| {
        // SAFETY: siehe `aufnahme`
        let a = unsafe { aufnahme(h)? };
        let d = &a.daten;
        let grund = Regler::default();
        let j = serde_json::json!({
            "w": a.voll.0, "h_": a.voll.1, "voll": a.qualitaet == Qualitaet::Voll, "kante": a.w.max(a.h),
            "auto": entwickeln::automatisch(a, &grund), "standard": grund,
            "daten": {"breite": a.voll.0, "hoehe": a.voll.1, "kamera": format!("{} {}", d.hersteller, d.kamera).trim(), "objektiv": d.objektiv, "zeit": d.zeit, "kurz": d.kurz()},
        });
        env.new_string(j.to_string()).map(|s| s.into_raw()).map_err(|e| e.to_string())
    })
}

/// Entwickelt einen Ausschnitt und gibt den Zeiger auf das fertige Paket zurück.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_rechne(mut env: JNIEnv, _: JClass, h: jlong, r: JString, kante: jint, feld: JFloatArray) -> jlong {
    schutz(&mut env, 0, |env| {
        let r = regler(env, &r)?;
        let mut f = [0.0f32; 4];
        env.get_float_array_region(&feld, 0, &mut f).map_err(|e| e.to_string())?;
        // SAFETY: siehe `aufnahme`
        let a = unsafe { aufnahme(h)? };
        Ok(zeiger(paket::bild(a, &r, if kante <= 0 { usize::MAX } else { kante as usize }, f)))
    })
}

/// Gainmap eines HDR-Fotos als Paket. 0, wenn keine da ist.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_gain(mut env: JNIEnv, _: JClass, pfad: JString) -> jlong {
    schutz(&mut env, 0, |env| {
        let b = std::fs::read(text(env, &pfad)?).map_err(|e| format!("Datei nicht lesbar ({e})"))?;
        Ok(ultrahdr::lies(&b).map_or(0, |g| zeiger(paket::gain(&g))))
    })
}

#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_laenge(_: JNIEnv, _: JClass, p: jlong) -> jlong {
    // SAFETY: Zeiger aus `rechne` oder `gain`, noch nicht freigegeben
    unsafe { (p as *const Vec<u8>).as_ref() }.map_or(0, |v| v.len() as jlong)
}

/// Kopiert `n` Bytes des Pakets ab `ab` nach `ziel`, dort ab `o`.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_lies(mut env: JNIEnv, _: JClass, p: jlong, ab: jlong, ziel: JByteArray, o: jint, n: jint) {
    schutz(&mut env, (), |env| {
        // SAFETY: Zeiger aus `rechne` oder `gain`, noch nicht freigegeben
        let v = unsafe { (p as *const Vec<u8>).as_ref() }.ok_or("Kein Bild")?;
        let teil = v.get(ab as usize..ab as usize + n as usize).ok_or("Bereich ausserhalb des Bilds")?;
        // SAFETY: i8 und u8 haben denselben Aufbau
        let teil = unsafe { std::slice::from_raw_parts(teil.as_ptr().cast::<i8>(), teil.len()) };
        env.set_byte_array_region(&ziel, o, teil).map_err(|e| e.to_string())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_frei(_: JNIEnv, _: JClass, p: jlong) {
    if p != 0 {
        // SAFETY: Java ruft das je Paket genau einmal auf
        drop(unsafe { Box::from_raw(p as *mut Vec<u8>) });
    }
}

/// Packt das JPG `bild` und die Gainmap zu einem Ultra-HDR-Foto und schreibt es nach `ziel`.
#[no_mangle]
pub extern "system" fn Java_app_nacht_galerie_Kern_packe(mut env: JNIEnv, _: JClass, bild: JString, gain: JByteArray, angaben: JString, ziel: JString) {
    schutz(&mut env, (), |env| {
        let a = serde_json::from_str(&text(env, &angaben)?).map_err(|e| format!("Angaben zur Gainmap nicht lesbar ({e})"))?;
        let g = env.convert_byte_array(&gain).map_err(|e| e.to_string())?;
        let b = std::fs::read(text(env, &bild)?).map_err(|e| format!("Datei nicht lesbar ({e})"))?;
        std::fs::write(text(env, &ziel)?, ultrahdr::packe(&b, &g, &a)?).map_err(|e| format!("Das Foto konnte nicht gespeichert werden ({e})"))
    })
}
