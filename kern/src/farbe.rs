//! Farbräume und HDR-Kurven. Gerechnet wird linear, 1.0 = normales Weiss (203 Nits, ITU-R BT.2408).

pub type M3 = [[f32; 3]; 3];

/// Helligkeit von normalem Weiss in Nits.
pub const WEISS: f32 = 203.0;
/// Übliche Spitzenhelligkeit der HDR-Fassung in Nits.
pub const SPITZE: f32 = 1000.0;
/// Mehr schafft auch ein XDR-Display nicht.
pub const SPITZE_MAX: f32 = 1600.0;
/// Hellster HDR-Wert relativ zu normalem Weiss.
pub const SPITZE_REL: f32 = SPITZE / WEISS;

/// Leuchtdichte-Anteile von BT.2020.
pub const Y2020: [f32; 3] = [0.262_700, 0.677_998, 0.059_302];

pub fn mal(m: &M3, v: [f32; 3]) -> [f32; 3] {
    [
        m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
        m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
        m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2],
    ]
}

pub fn mal_m(a: &M3, b: &M3) -> M3 {
    let mut r = [[0.0; 3]; 3];
    for (i, zeile) in r.iter_mut().enumerate() {
        for (j, z) in zeile.iter_mut().enumerate() {
            *z = (0..3).map(|k| a[i][k] * b[k][j]).sum();
        }
    }
    r
}

pub fn umkehren(m: &M3) -> Option<M3> {
    let m: [[f64; 3]; 3] = m.map(|z| z.map(f64::from));
    let d = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0])
        + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0]);
    if d.abs() < 1e-9 || !d.is_finite() {
        return None;
    }
    let mut r = [[0.0f32; 3]; 3];
    for i in 0..3 {
        for j in 0..3 {
            let (a, b, c, e) = ((j + 1) % 3, (j + 2) % 3, (i + 1) % 3, (i + 2) % 3);
            r[i][j] = ((m[a][c] * m[b][e] - m[a][e] * m[b][c]) / d) as f32;
        }
    }
    Some(r)
}

/// Matrix von RGB nach XYZ aus den Grundfarben, Weisspunkt D65.
pub fn rgb_nach_xyz(prim: Grundfarben) -> M3 {
    let w = [0.3127 / 0.3290, 1.0, (1.0 - 0.3127 - 0.3290) / 0.3290];
    let spalten = prim.map(|[x, y]| [x / y, 1.0, (1.0 - x - y) / y]);
    let m: M3 = std::array::from_fn(|i| std::array::from_fn(|j| spalten[j][i]));
    let s = mal(&umkehren(&m).expect("Grundfarben sind unabhängig"), w);
    std::array::from_fn(|i| std::array::from_fn(|j| m[i][j] * s[j]))
}

/// x und y von Rot, Grün und Blau.
pub type Grundfarben = [[f32; 2]; 3];

pub const P2020: Grundfarben = [[0.708, 0.292], [0.170, 0.797], [0.131, 0.046]];
pub const PP3: Grundfarben = [[0.680, 0.320], [0.265, 0.690], [0.150, 0.060]];
pub const PSRGB: Grundfarben = [[0.640, 0.330], [0.300, 0.600], [0.150, 0.060]];

/// Bradford-Anpassung von D65 nach D50, wie im Profilformat (ICC) verlangt.
pub const D50: M3 = [[1.047_886, 0.022_919, -0.050_216], [0.029_582, 0.990_484, -0.017_079], [-0.009_252, 0.015_073, 0.751_678]];

/// Matrix von einem RGB-Raum in einen anderen.
pub fn zwischen(von: Grundfarben, nach: Grundfarben) -> M3 {
    mal_m(&umkehren(&rgb_nach_xyz(nach)).expect("umkehrbar"), &rgb_nach_xyz(von))
}

pub fn y2020(v: [f32; 3]) -> f32 {
    v[0] * Y2020[0] + v[1] * Y2020[1] + v[2] * Y2020[2]
}

/// Lineares BT.2020 nach OKLab (über Kegelsignale, direkt verrechnet).
pub fn nach_oklab(p: [f32; 3]) -> [f32; 3] {
    let [l, m, s] = mal(&LMS, p).map(f32::cbrt);
    [
        0.210_454_26 * l + 0.793_617_8 * m - 0.004_072_047 * s,
        1.977_998_5 * l - 2.428_592_2 * m + 0.450_593_7 * s,
        0.025_904_037 * l + 0.782_771_77 * m - 0.808_675_77 * s,
    ]
}

pub fn von_oklab([l, a, b]: [f32; 3]) -> [f32; 3] {
    let lms = [l + 0.396_337_78 * a + 0.215_803_76 * b, l - 0.105_561_346 * a - 0.063_854_17 * b, l - 0.089_484_18 * a - 1.291_485_5 * b].map(|v| v * v * v);
    mal(&LMS_ZURUECK, lms)
}

/// Björn Ottossons XYZ-nach-LMS, verrechnet mit BT.2020 nach XYZ.
const LMS: M3 = [[0.616_688_4, 0.360_159_1, 0.023_043_3], [0.265_140_2, 0.635_856_5, 0.099_030_23], [0.100_150_65, 0.204_004_32, 0.696_324_7]];
const LMS_ZURUECK: M3 = [[2.140_140_4, -1.246_356, 0.106_431_73], [-0.884_832_45, 2.163_172_7, -0.278_361_6], [-0.048_579_06, -0.454_490_9, 1.502_356_3]];

pub fn srgb_kodieren(x: f32) -> f32 {
    if x <= 0.003_130_8 {
        12.92 * x
    } else {
        1.055 * x.powf(1.0 / 2.4) - 0.055
    }
}

pub fn srgb_dekodieren(x: f32) -> f32 {
    if x <= 0.040_45 {
        x / 12.92
    } else {
        ((x + 0.055) / 1.055).powf(2.4)
    }
}

const HA: f32 = 0.178_832_77;
const HB: f32 = 0.284_668_92;
const HC: f32 = 0.559_910_73;
/// Systemgamma von HLG bei 1000 Nits.
const HG: f32 = 1.2;

/// Displaylicht (1.0 = Weiss) als PQ-Signal 0..1 nach SMPTE ST 2084. Reicht bis 10000 Nits.
pub fn pq_kodieren(x: f32) -> f32 {
    let y = (f64::from(x.max(0.0)) * f64::from(WEISS) / 10_000.0).min(1.0).powf(0.159_301_757_812_5);
    ((0.835_937_5 + 18.851_562_5 * y) / (1.0 + 18.687_5 * y)).powf(78.843_75) as f32
}

/// Displaylicht (1.0 = Weiss, BT.2020) als HLG-Signal 0..1.
pub fn hlg_kodieren(v: [f32; 3]) -> [f32; 3] {
    let n = v.map(|x| (x / SPITZE_REL).clamp(0.0, 1.0));
    let y = y2020(n);
    let g = if y > 0.0 { y.powf((1.0 - HG) / HG) } else { 0.0 };
    n.map(|x| {
        let e = (x * g).clamp(0.0, 1.0);
        if e <= 1.0 / 12.0 {
            (3.0 * e).sqrt()
        } else {
            HA * (12.0 * e - HB).ln() + HC
        }
    })
}

/// HLG-Signal 0..1 zurück in Displaylicht (1.0 = Weiss, BT.2020).
pub fn hlg_dekodieren(s: [f32; 3]) -> [f32; 3] {
    let e = s.map(|x| if x <= 0.5 { x * x / 3.0 } else { (((x - HC) / HA).exp() + HB) / 12.0 });
    let y = y2020(e).max(0.0);
    let g = y.powf(HG - 1.0) * SPITZE_REL;
    e.map(|x| x * g)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn weiss_bleibt_weiss() {
        for (a, b) in [(P2020, PP3), (PP3, PSRGB), (P2020, PSRGB)] {
            let w = mal(&zwischen(a, b), [1.0; 3]);
            assert!(w.iter().all(|x| (x - 1.0).abs() < 1e-4), "{w:?}");
        }
    }

    #[test]
    fn oklab_hin_und_zurueck() {
        let [l, a, b] = nach_oklab([1.0; 3]);
        assert!((l - 1.0).abs() < 2e-3 && a.abs() < 2e-3 && b.abs() < 2e-3, "Weiss muss farblos sein: {l} {a} {b}");
        for v in [[0.2, 0.5, 0.1], [2.0, 0.3, 0.9], [0.01, 0.02, 0.4]] {
            let r = von_oklab(nach_oklab(v));
            assert!((0..3).all(|i| (r[i] - v[i]).abs() < 0.004 * (1.0 + v[i])), "{v:?} {r:?}");
        }
    }

    #[test]
    fn hlg_weiss_liegt_bei_75_prozent() {
        let s = hlg_kodieren([1.0; 3]);
        assert!((s[0] - 0.75).abs() < 0.003, "{s:?}");
        assert!((hlg_kodieren([SPITZE_REL; 3])[0] - 1.0).abs() < 1e-3);
    }

    #[test]
    fn pq_bekannte_werte() {
        // ITU-R BT.2408: 203 Nits liegen bei 58 Prozent, 1000 Nits bei 75 Prozent
        for (nits, soll) in [(203.0, 0.58), (1000.0, 0.7518), (1600.0, 0.8026), (10_000.0, 1.0)] {
            assert!((pq_kodieren(nits / WEISS) - soll).abs() < 0.002, "{nits}: {}", pq_kodieren(nits / WEISS));
        }
    }

    #[test]
    fn hlg_hin_und_zurueck() {
        for v in [[0.0, 0.0, 0.0], [0.01, 0.02, 0.005], [0.5, 0.2, 0.9], [3.0, 1.0, 0.4]] {
            let r = hlg_dekodieren(hlg_kodieren(v));
            for i in 0..3 {
                assert!((r[i] - v[i]).abs() < 0.002 * (1.0 + v[i]), "{v:?} {r:?}");
            }
        }
    }
}
