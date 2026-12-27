//! Das JSON der Android-App muss der Kern Wert für Wert verstehen.
#[test]
fn json_vom_handy() {
    let t = r#"{"belichtung":0.35,"lichter":-20,"schatten":0,"schwarz":0,"kontrast":0,"hdr":true,"hdrStaerke":100,"spitze":1600,"temperatur":0,"toenung":0,"saettigung":0,"lebendigkeit":40,"kamerafarben":100,"farben":[[0,0,0],[0,0,0],[0,0,0],[0,30,0],[0,0,0],[0,0,0],[0,0,0],[0,0,0]],"schaerfe":25,"rauschen":0,"entrauschen":50,"look":"kraeftig","format":"F4x5","drehung":1,"spiegeln":true,"neigung":1.5,"versatz":[0.2,-0.4]}"#;
    let r: nacht_kern::Regler = serde_json::from_str(t).unwrap();
    assert_eq!(r.spitze, 1600.0);
    assert_eq!((r.lebendigkeit, r.farben[3][1], r.drehung, r.versatz), (40.0, 30.0, 1, [0.2, -0.4]));
    assert_eq!((format!("{:?}", r.look), format!("{:?}", r.format)), ("Kraeftig".into(), "F4x5".into()));
    // Gleiche Namen in beide Richtungen
    let (a, b): (serde_json::Value, serde_json::Value) = (serde_json::from_str(t).unwrap(), serde_json::to_value(&r).unwrap());
    let namen = |v: &serde_json::Value| { let mut n: Vec<String> = v.as_object().unwrap().keys().cloned().collect(); n.sort(); n };
    assert_eq!(namen(&a), namen(&b));
}
