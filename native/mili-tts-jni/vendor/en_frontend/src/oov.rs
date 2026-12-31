//! Two-stage OOV English G2P (zero `<unk>`):
//! - Stage 1: Productive English morphological stemmer with phonological voicing assimilation
//!   and compound splitting.
//! - Stage 1.5: Optional `NeuralOovG2p` trait hook (for M1 tiny neural OOV GGUF).
//! - Stage 2: Clean Elovitz/NRL rule-based English letter-to-sound fallback.

use crate::homograph::ResolutionSource;
use crate::lexicon::CmuLexicon;
use crate::overrides;
use crate::symbols::{
    is_vowel, parse_arpa_seq, symbol_id, Phone, STRESS_NONE, STRESS_PRIMARY, STRESS_SECONDARY,
    STRESS_UNSTRESSED,
};

/// Optional neural OOV grapheme-to-phoneme hook (plugs in between Stage 1 and Stage 2 in M1).
pub trait NeuralOovG2p {
    fn predict(&self, word: &str) -> Option<Vec<Phone>>;
}

fn sym(s: &str) -> u8 {
    symbol_id(s).expect("valid ARPAbet symbol")
}

/// Append voicing-assimilated `-s` / `-es` / `'s` suffix to an existing phoneme sequence:
/// - After sibilant (`S, Z, SH, ZH, CH, JH`) -> `IH0 Z`
/// - After voiceless non-sibilant (`P, T, K, F, TH`) -> `S`
/// - Otherwise (voiced consonant or vowel) -> `Z`
pub fn append_s_suffix(phones: &mut Vec<Phone>) {
    let Some(last) = phones.last().copied() else {
        phones.push(Phone::new(sym("S"), STRESS_NONE));
        return;
    };
    let s = last.sym_id;
    if s == sym("S")
        || s == sym("Z")
        || s == sym("SH")
        || s == sym("ZH")
        || s == sym("CH")
        || s == sym("JH")
    {
        phones.push(Phone::new(sym("IH"), STRESS_UNSTRESSED));
        phones.push(Phone::new(sym("Z"), STRESS_NONE));
    } else if s == sym("P") || s == sym("T") || s == sym("K") || s == sym("F") || s == sym("TH") {
        phones.push(Phone::new(sym("S"), STRESS_NONE));
    } else {
        phones.push(Phone::new(sym("Z"), STRESS_NONE));
    }
}

/// Append voicing-assimilated `-ed` suffix to an existing phoneme sequence:
/// - After alveolar stop (`T, D`) -> `IH0 D`
/// - After voiceless non-alveolar (`P, K, F, S, SH, CH, TH`) -> `T`
/// - Otherwise (voiced consonant or vowel) -> `D`
pub fn append_ed_suffix(phones: &mut Vec<Phone>) {
    let Some(last) = phones.last().copied() else {
        phones.push(Phone::new(sym("D"), STRESS_NONE));
        return;
    };
    let s = last.sym_id;
    if s == sym("T") || s == sym("D") {
        phones.push(Phone::new(sym("IH"), STRESS_UNSTRESSED));
        phones.push(Phone::new(sym("D"), STRESS_NONE));
    } else if s == sym("P")
        || s == sym("K")
        || s == sym("F")
        || s == sym("S")
        || s == sym("SH")
        || s == sym("CH")
        || s == sym("TH")
    {
        phones.push(Phone::new(sym("T"), STRESS_NONE));
    } else {
        phones.push(Phone::new(sym("D"), STRESS_NONE));
    }
}

fn lookup_base(word: &str, lex: &CmuLexicon) -> Option<Vec<Phone>> {
    overrides::lookup_override(word).or_else(|| lex.lookup(word))
}

fn demote_primary_to_secondary(phones: &mut [Phone]) {
    for p in phones.iter_mut() {
        if p.stress == STRESS_PRIMARY {
            p.stress = STRESS_SECONDARY;
        }
    }
}

fn has_primary_stress(phones: &[Phone]) -> bool {
    phones.iter().any(|p| p.stress == STRESS_PRIMARY)
}

/// Generate candidate base stems for a stripped suffix using English orthographic rules.
fn candidate_stems(stem: &str, allow_e_restore: bool, allow_i_to_y: bool) -> Vec<String> {
    let mut cands = Vec::with_capacity(4);
    cands.push(stem.to_string());
    // Doubled final consonant: `stopp` -> `stop`, `runn` -> `run`, `bigg` -> `big`
    let b = stem.as_bytes();
    if b.len() >= 3 && b[b.len() - 1] == b[b.len() - 2] && b[b.len() - 1].is_ascii_alphabetic() {
        cands.push(stem[..stem.len() - 1].to_string());
    }
    // Dropped silent `e`: `mak` -> `make`, `bak` -> `bake`, `nic` -> `nice`
    if allow_e_restore && stem.len() >= 2 && !stem.ends_with('e') {
        cands.push(format!("{stem}e"));
    }
    // `y -> i` alternation: `happi` -> `happy`, `tri` -> `try`, `busi` -> `busy`
    if allow_i_to_y && stem.ends_with('i') && stem.len() >= 2 {
        cands.push(format!("{}y", &stem[..stem.len() - 1]));
    }
    cands
}

fn try_suffix(word: &str, lex: &CmuLexicon, depth: u8) -> Option<Vec<Phone>> {
    // Possessive `'s` / `s'`
    if let Some(stem) = word.strip_suffix("'s") {
        if stem.len() >= 2 {
            if let Some(mut phones) = lookup_base(stem, lex).or_else(|| {
                if depth == 0 {
                    try_morph_inner(stem, lex, 1)
                } else {
                    None
                }
            }) {
                append_s_suffix(&mut phones);
                return Some(phones);
            }
        }
    }
    if let Some(stem) = word.strip_suffix('\'') {
        if stem.len() >= 2 {
            if let Some(phones) = lookup_base(stem, lex).or_else(|| {
                if depth == 0 {
                    try_morph_inner(stem, lex, 1)
                } else {
                    None
                }
            }) {
                return Some(phones);
            }
        }
    }

    // `-ies` -> `y` + voicing `-s` (e.g. `cities`, `retries`)
    if let Some(stem) = word.strip_suffix("ies") {
        if stem.len() >= 2 {
            let y_stem = format!("{stem}y");
            if let Some(mut phones) = lookup_base(&y_stem, lex) {
                append_s_suffix(&mut phones);
                return Some(phones);
            }
        }
    }

    // `-es` (after sibilants/o/etc., or stem ending in `e`)
    if let Some(stem) = word.strip_suffix("es") {
        if stem.len() >= 2 {
            for cand in [stem.to_string(), format!("{stem}e")] {
                if let Some(mut phones) = lookup_base(&cand, lex) {
                    append_s_suffix(&mut phones);
                    return Some(phones);
                }
            }
        }
    }

    // `-s`
    if let Some(stem) = word.strip_suffix('s') {
        if stem.len() >= 2 && !stem.ends_with('s') {
            if let Some(mut phones) = lookup_base(stem, lex).or_else(|| {
                if depth == 0 {
                    try_morph_inner(stem, lex, 1)
                } else {
                    None
                }
            }) {
                append_s_suffix(&mut phones);
                return Some(phones);
            }
        }
    }

    // `-ed`
    if let Some(stem) = word.strip_suffix("ed") {
        if stem.len() >= 2 {
            for cand in candidate_stems(stem, true, true) {
                if let Some(mut phones) = lookup_base(&cand, lex).or_else(|| {
                    if depth < 2 {
                        try_suffix(&cand, lex, depth + 1)
                    } else {
                        None
                    }
                }) {
                    append_ed_suffix(&mut phones);
                    return Some(phones);
                }
            }
        }
    }

    // Regular derivational / inflectional suffixes: `(suffix, arpa, restore_e, i_to_y, stress_shift)`
    const SUFFIXES: &[(&str, &str, bool, bool, bool)] = &[
        ("ation", "EY1 SH AH0 N", true, false, true),
        ("ition", "IH1 SH AH0 N", true, false, true),
        ("tion", "SH AH0 N", true, false, false),
        ("ing", "IH0 NG", true, false, false),
        ("ness", "N AH0 S", false, true, false),
        ("ment", "M AH0 N T", true, true, false),
        ("less", "L AH0 S", false, true, false),
        ("able", "AH0 B AH0 L", true, true, false),
        ("ible", "AH0 B AH0 L", true, false, false),
        ("ship", "SH IH2 P", false, false, false),
        ("hood", "HH UH2 D", false, true, false),
        ("wards", "W ER0 D Z", false, false, false),
        ("ward", "W ER0 D", false, false, false),
        ("like", "L AY2 K", false, false, false),
        ("wise", "W AY2 Z", false, false, false),
        ("proof", "P R UW2 F", false, false, false),
        ("ware", "W EH2 R", false, false, false),
        ("ful", "F AH0 L", false, true, false),
        ("est", "IH0 S T", true, true, false),
        ("ish", "IH0 SH", true, false, false),
        ("ist", "IH0 S T", true, false, false),
        ("ize", "AY2 Z", true, false, false),
        ("ise", "AY2 Z", true, false, false),
        ("ity", "IH0 T IY0", true, false, false),
        ("ify", "AH0 F AY2", true, false, false),
        ("ly", "L IY0", false, true, false),
        ("er", "ER0", true, true, false),
    ];

    for &(suf, arpa, allow_e, allow_y, shift_stress) in SUFFIXES {
        if let Some(stem) = word.strip_suffix(suf) {
            if stem.len() < 3 {
                continue;
            }
            for cand in candidate_stems(stem, allow_e, allow_y) {
                if let Some(mut phones) = lookup_base(&cand, lex).or_else(|| {
                    if depth < 2 && matches!(suf, "ing" | "er" | "ly" | "ness" | "ation") {
                        try_suffix(&cand, lex, depth + 1)
                    } else {
                        None
                    }
                }) {
                    let suf_phones = parse_arpa_seq(arpa).expect("valid suffix arpa");
                    if shift_stress {
                        demote_primary_to_secondary(&mut phones);
                    }
                    phones.extend(suf_phones);
                    return Some(phones);
                }
            }
        }
    }

    None
}

const PREFIXES: &[(&str, &str)] = &[
    ("counter", "K AW2 N T ER0"),
    ("electro", "IH0 L EH2 K T R OW0"),
    ("pseudo", "S UW2 D OW0"),
    ("thermo", "TH ER2 M OW0"),
    ("super", "S UW2 P ER0"),
    ("inter", "IH2 N T ER0"),
    ("multi", "M AH2 L T IY0"),
    ("under", "AH2 N D ER0"),
    ("micro", "M AY2 K R OW0"),
    ("macro", "M AE2 K R OW0"),
    ("hyper", "HH AY2 P ER0"),
    ("ultra", "AH2 L T R AH0"),
    ("cyber", "S AY2 B ER0"),
    ("proto", "P R OW2 T OW0"),
    ("trans", "T R AE2 N Z"),
    ("extra", "EH2 K S T R AH0"),
    ("infra", "IH2 N F R AH0"),
    ("intra", "IH2 N T R AH0"),
    ("hydro", "HH AY2 D R OW0"),
    ("neuro", "N UH2 R OW0"),
    ("retro", "R EH2 T R OW0"),
    ("over", "OW2 V ER0"),
    ("anti", "AE2 N T IY0"),
    ("auto", "AO2 T OW0"),
    ("post", "P OW2 S T"),
    ("meta", "M EH2 T AH0"),
    ("mega", "M EH2 G AH0"),
    ("mini", "M IH2 N IY0"),
    ("semi", "S EH2 M IY0"),
    ("tele", "T EH2 L AH0"),
    ("mono", "M AA2 N OW0"),
    ("poly", "P AA2 L IY0"),
    ("para", "P EH2 R AH0"),
    ("omni", "AA2 M N IY0"),
    ("aero", "EH2 R OW0"),
    ("euro", "Y UH2 R OW0"),
    ("pre", "P R IY2"),
    ("non", "N AA2 N"),
    ("sub", "S AH2 B"),
    ("out", "AW2 T"),
    ("mis", "M IH2 S"),
    ("dis", "D IH2 S"),
    ("neo", "N IY2 OW0"),
    ("tri", "T R AY2"),
    ("geo", "JH IY2 OW0"),
    ("bio", "B AY2 OW0"),
    ("eco", "IY2 K OW0"),
    ("un", "AH2 N"),
    ("re", "R IY2"),
    ("co", "K OW2"),
    ("de", "D IY2"),
    ("bi", "B AY2"),
];

fn try_prefix(word: &str, lex: &CmuLexicon, depth: u8) -> Option<Vec<Phone>> {
    for &(pref, arpa) in PREFIXES {
        if let Some(rest) = word.strip_prefix(pref) {
            if rest.len() < 3 {
                continue;
            }
            let stem_phones = lookup_base(rest, lex).or_else(|| {
                if depth == 0 {
                    try_suffix(rest, lex, 1)
                } else {
                    None
                }
            });
            if let Some(stem_phones) = stem_phones {
                let mut out = parse_arpa_seq(arpa).expect("valid prefix arpa");
                out.extend(stem_phones);
                return Some(out);
            }
        }
    }
    None
}

/// Split novel two-word English compounds (e.g. `codebase`, `deepfake`, `darkmode`, `openclaw`)
/// when both halves (>= 3 chars) exist in CMUdict or overrides.
fn try_compound(word: &str, lex: &CmuLexicon) -> Option<Vec<Phone>> {
    if word.len() < 6 || !word.bytes().all(|b| b.is_ascii_alphabetic()) {
        return None;
    }
    // Prefer longer left halves first (fewer accidental short-word splits).
    for split in (3..=word.len() - 3).rev() {
        let left = &word[..split];
        let right = &word[split..];
        if let (Some(mut lp), Some(mut rp)) = (lookup_base(left, lex), lookup_base(right, lex)) {
            demote_primary_to_secondary(&mut rp);
            lp.extend(rp);
            return Some(lp);
        }
    }
    None
}

fn try_morph_inner(word: &str, lex: &CmuLexicon, depth: u8) -> Option<Vec<Phone>> {
    try_suffix(word, lex, depth)
        .or_else(|| try_prefix(word, lex, depth))
        .or_else(|| {
            if depth == 0 {
                try_compound(word, lex)
            } else {
                None
            }
        })
}

/// Stage 1: Productive English morphological stemmer.
pub fn resolve_morph(word: &str, lex: &CmuLexicon) -> Option<Vec<Phone>> {
    let lower = word.to_ascii_lowercase();
    try_morph_inner(&lower, lex, 0)
}

fn is_letter_vowel(b: u8) -> bool {
    matches!(b, b'a' | b'e' | b'i' | b'o' | b'u')
}

fn is_letter_vowel_or_y(b: u8) -> bool {
    matches!(b, b'a' | b'e' | b'i' | b'o' | b'u' | b'y')
}

fn push_arpa(out: &mut Vec<Phone>, arpa: &str) {
    if let Some(ps) = parse_arpa_seq(arpa) {
        out.extend(ps);
    }
}

/// Stage 2: Clean Elovitz/NRL-inspired pure-Rust rule-based English letter-to-sound fallback.
/// Always produces a non-empty `Vec<Phone>` (zero `<unk>`) with primary stress assigned to a vowel.
pub fn nrl_letter_to_sound(word: &str) -> Vec<Phone> {
    let clean: String = word
        .chars()
        .filter(|c| c.is_ascii_alphabetic())
        .map(|c| c.to_ascii_lowercase())
        .collect();
    if clean.is_empty() {
        let spelled = overrides::spell_acronym_phones(word);
        if !spelled.is_empty() {
            return spelled;
        }
        return parse_arpa_seq("AH0").unwrap();
    }

    let bytes = clean.as_bytes();
    let n = bytes.len();
    let mut out: Vec<Phone> = Vec::with_capacity(n + 2);
    let mut i = 0usize;

    while i < n {
        let rest = &clean[i..];
        let prev = if i > 0 { Some(bytes[i - 1]) } else { None };
        let at_start = i == 0;

        // Multi-letter suffixes & clusters (ordered longest-first)
        if rest.starts_with("tion") {
            push_arpa(&mut out, "SH AH0 N");
            i += 4;
            continue;
        }
        if rest.starts_with("sion") {
            if prev.is_some_and(is_letter_vowel) {
                push_arpa(&mut out, "ZH AH0 N");
            } else {
                push_arpa(&mut out, "SH AH0 N");
            }
            i += 4;
            continue;
        }
        if rest.starts_with("eigh") {
            push_arpa(&mut out, "EY0");
            i += 4;
            continue;
        }
        if rest.starts_with("ough") {
            if i + 4 == n {
                push_arpa(&mut out, "OW0");
            } else {
                push_arpa(&mut out, "AO0");
            }
            i += 4;
            continue;
        }
        if rest.starts_with("ious") || rest.starts_with("eous") {
            push_arpa(&mut out, "IY0 AH0 S");
            i += 4;
            continue;
        }
        if rest.starts_with("igh") {
            push_arpa(&mut out, "AY0");
            i += 3;
            continue;
        }
        if rest.starts_with("tch") {
            push_arpa(&mut out, "CH");
            i += 3;
            continue;
        }
        if rest.starts_with("dge") {
            push_arpa(&mut out, "JH");
            i += 3;
            continue;
        }
        if rest.starts_with("sch") {
            push_arpa(&mut out, "S K");
            i += 3;
            continue;
        }
        if rest.starts_with("chr") {
            push_arpa(&mut out, "K R");
            i += 3;
            continue;
        }
        if rest.starts_with("que") && i + 3 == n {
            push_arpa(&mut out, "K");
            i += 3;
            continue;
        }
        if rest.starts_with("ous") && i + 3 == n {
            push_arpa(&mut out, "AH0 S");
            i += 3;
            continue;
        }
        if rest.starts_with("ing") && i + 3 == n && n > 4 {
            push_arpa(&mut out, "IH0 NG");
            i += 3;
            continue;
        }

        // Digraph consonants
        if rest.starts_with("ch") {
            push_arpa(&mut out, "CH");
            i += 2;
            continue;
        }
        if rest.starts_with("sh") {
            push_arpa(&mut out, "SH");
            i += 2;
            continue;
        }
        if rest.starts_with("th") {
            if at_start && (rest == "the" || rest == "this" || rest == "that" || rest == "they") {
                push_arpa(&mut out, "DH");
            } else {
                push_arpa(&mut out, "TH");
            }
            i += 2;
            continue;
        }
        if rest.starts_with("ph") {
            push_arpa(&mut out, "F");
            i += 2;
            continue;
        }
        if rest.starts_with("wh") {
            push_arpa(&mut out, "W");
            i += 2;
            continue;
        }
        if rest.starts_with("gh") {
            if at_start {
                push_arpa(&mut out, "G");
            }
            // Otherwise silent in NRL default (e.g. light, night, caught)
            i += 2;
            continue;
        }
        if at_start && rest.starts_with("kn") {
            push_arpa(&mut out, "N");
            i += 2;
            continue;
        }
        if at_start && rest.starts_with("wr") {
            push_arpa(&mut out, "R");
            i += 2;
            continue;
        }
        if at_start && rest.starts_with("ps") {
            push_arpa(&mut out, "S");
            i += 2;
            continue;
        }
        if rest.starts_with("gn") && (at_start || i + 2 == n) {
            push_arpa(&mut out, "N");
            i += 2;
            continue;
        }
        if rest.starts_with("mb") && i + 2 == n {
            push_arpa(&mut out, "M");
            i += 2;
            continue;
        }
        if rest.starts_with("ng") {
            push_arpa(&mut out, "NG");
            i += 2;
            continue;
        }
        if rest.starts_with("nk") {
            push_arpa(&mut out, "NG K");
            i += 2;
            continue;
        }
        if rest.starts_with("qu") {
            push_arpa(&mut out, "K W");
            i += 2;
            continue;
        }
        if rest.starts_with("ck") {
            push_arpa(&mut out, "K");
            i += 2;
            continue;
        }

        // Vowel digraphs & r-controlled vowels
        if rest.starts_with("ee") {
            push_arpa(&mut out, "IY0");
            i += 2;
            continue;
        }
        if rest.starts_with("ea") {
            push_arpa(&mut out, "IY0");
            i += 2;
            continue;
        }
        if rest.starts_with("oo") {
            if bytes.get(i + 2).copied() == Some(b'k') {
                push_arpa(&mut out, "UH0");
            } else {
                push_arpa(&mut out, "UW0");
            }
            i += 2;
            continue;
        }
        if rest.starts_with("ou") || rest.starts_with("ow") {
            if rest.starts_with("ow") && i + 2 == n && n > 3 {
                push_arpa(&mut out, "OW0");
            } else {
                push_arpa(&mut out, "AW0");
            }
            i += 2;
            continue;
        }
        if rest.starts_with("oi") || rest.starts_with("oy") {
            push_arpa(&mut out, "OY0");
            i += 2;
            continue;
        }
        if rest.starts_with("ai") || rest.starts_with("ay") {
            push_arpa(&mut out, "EY0");
            i += 2;
            continue;
        }
        if rest.starts_with("au") || rest.starts_with("aw") {
            push_arpa(&mut out, "AO0");
            i += 2;
            continue;
        }
        if rest.starts_with("ei") || rest.starts_with("ey") {
            push_arpa(&mut out, "EY0");
            i += 2;
            continue;
        }
        if rest.starts_with("ie") {
            if i + 2 == n && n <= 4 {
                push_arpa(&mut out, "AY0");
            } else {
                push_arpa(&mut out, "IY0");
            }
            i += 2;
            continue;
        }
        if rest.starts_with("eu") || rest.starts_with("ew") {
            push_arpa(&mut out, "UW0");
            i += 2;
            continue;
        }
        if rest.starts_with("oa") || rest.starts_with("oe") {
            push_arpa(&mut out, "OW0");
            i += 2;
            continue;
        }
        if rest.starts_with("ui") {
            push_arpa(&mut out, "UW0");
            i += 2;
            continue;
        }
        if rest.starts_with("ar") && !bytes.get(i + 2).copied().is_some_and(is_letter_vowel) {
            push_arpa(&mut out, "AA0 R");
            i += 2;
            continue;
        }
        if rest.starts_with("or") && !bytes.get(i + 2).copied().is_some_and(is_letter_vowel) {
            push_arpa(&mut out, "AO0 R");
            i += 2;
            continue;
        }
        if (rest.starts_with("er") || rest.starts_with("ir") || rest.starts_with("ur"))
            && !bytes.get(i + 2).copied().is_some_and(is_letter_vowel)
        {
            push_arpa(&mut out, "ER0");
            i += 2;
            continue;
        }

        // Collapse doubled consonants (`bb`, `dd`, `ff`, `gg`, `ll`, `mm`, `nn`, `pp`, `rr`, `ss`, `tt`, `zz`)
        if i + 1 < n && bytes[i] == bytes[i + 1] && !is_letter_vowel(bytes[i]) && bytes[i] != b'c' {
            i += 1;
            continue;
        }

        // Magic-e check: V + single consonant + final 'e'
        let has_magic_e = i + 2 < n
            && !is_letter_vowel_or_y(bytes[i + 1])
            && bytes[i + 2] == b'e'
            && i + 3 == n;

        match bytes[i] {
            b'a' => {
                if has_magic_e {
                    push_arpa(&mut out, "EY0");
                } else if bytes.get(i + 1) == Some(&b'l')
                    && bytes.get(i + 2).is_some_and(|c| !is_letter_vowel(*c))
                {
                    push_arpa(&mut out, "AO0");
                } else {
                    push_arpa(&mut out, "AE0");
                }
            }
            b'e' => {
                // Silent final `e` (when word already has another vowel)
                if i + 1 == n && n > 2 && out.iter().any(|p| is_vowel(p.sym_id)) {
                    // Exception: consonant + `le` -> syllabic `AH0 L` handled at `l`
                } else if has_magic_e {
                    push_arpa(&mut out, "IY0");
                } else {
                    push_arpa(&mut out, "EH0");
                }
            }
            b'i' => {
                if has_magic_e {
                    push_arpa(&mut out, "AY0");
                } else {
                    push_arpa(&mut out, "IH0");
                }
            }
            b'o' => {
                if has_magic_e || i + 1 == n {
                    push_arpa(&mut out, "OW0");
                } else {
                    push_arpa(&mut out, "AA0");
                }
            }
            b'u' => {
                if has_magic_e {
                    push_arpa(&mut out, "UW0");
                } else {
                    push_arpa(&mut out, "AH0");
                }
            }
            b'y' => {
                if at_start {
                    push_arpa(&mut out, "Y");
                } else if i + 1 == n {
                    if n <= 3 && !out.iter().any(|p| is_vowel(p.sym_id)) {
                        push_arpa(&mut out, "AY0");
                    } else {
                        push_arpa(&mut out, "IY0");
                    }
                } else {
                    push_arpa(&mut out, "IH0");
                }
            }
            b'b' => push_arpa(&mut out, "B"),
            b'c' => {
                if matches!(bytes.get(i + 1), Some(b'e' | b'i' | b'y')) {
                    push_arpa(&mut out, "S");
                } else {
                    push_arpa(&mut out, "K");
                }
            }
            b'd' => push_arpa(&mut out, "D"),
            b'f' => push_arpa(&mut out, "F"),
            b'g' => {
                if matches!(bytes.get(i + 1), Some(b'e' | b'i' | b'y')) && !at_start {
                    push_arpa(&mut out, "JH");
                } else {
                    push_arpa(&mut out, "G");
                }
            }
            b'h' => {
                // Silent `h` at end of word (`ah`, `oh`, `sarah`)
                if i + 1 < n {
                    push_arpa(&mut out, "HH");
                }
            }
            b'j' => push_arpa(&mut out, "JH"),
            b'k' => push_arpa(&mut out, "K"),
            b'l' => {
                // Final consonant + `le` -> `AH0 L` (e.g. `table`, `frobble`)
                if i + 2 == n
                    && bytes[i + 1] == b'e'
                    && prev.is_some_and(|c| !is_letter_vowel(c))
                {
                    push_arpa(&mut out, "AH0 L");
                    i += 2;
                    continue;
                }
                push_arpa(&mut out, "L");
            }
            b'm' => push_arpa(&mut out, "M"),
            b'n' => push_arpa(&mut out, "N"),
            b'p' => push_arpa(&mut out, "P"),
            b'q' => push_arpa(&mut out, "K"),
            b'r' => push_arpa(&mut out, "R"),
            b's' => {
                if i + 1 == n && prev.is_some_and(|c| is_letter_vowel(c) || matches!(c, b'b' | b'd' | b'g' | b'l' | b'm' | b'n' | b'r' | b'v')) {
                    push_arpa(&mut out, "Z");
                } else {
                    push_arpa(&mut out, "S");
                }
            }
            b't' => push_arpa(&mut out, "T"),
            b'v' => push_arpa(&mut out, "V"),
            b'w' => push_arpa(&mut out, "W"),
            b'x' => {
                if at_start {
                    push_arpa(&mut out, "Z");
                } else {
                    push_arpa(&mut out, "K S");
                }
            }
            b'z' => push_arpa(&mut out, "Z"),
            _ => {}
        }
        i += 1;
    }

    if out.is_empty() {
        out = overrides::spell_acronym_phones(&clean);
    }

    // Assign primary stress to the first vowel if none was assigned yet.
    if !has_primary_stress(&out) {
        if let Some(first_v) = out.iter_mut().find(|p| is_vowel(p.sym_id)) {
            first_v.stress = STRESS_PRIMARY;
        }
    }

    out
}

/// Full OOV resolution pipeline:
/// 1. Stage 1: Morphological stemmer (prefix/suffix/possessive/compound with voicing assimilation)
/// 2. Stage 1.5: Optional `NeuralOovG2p` hook
/// 3. Stage 2: Pure-Rust NRL letter-to-sound fallback (guaranteed non-empty, 0 `<unk>`)
pub fn resolve_oov(
    word: &str,
    lexicon: &CmuLexicon,
    neural_oov: Option<&dyn NeuralOovG2p>,
) -> (Vec<Phone>, ResolutionSource) {
    if let Some(phones) = resolve_morph(word, lexicon) {
        if !phones.is_empty() {
            return (phones, ResolutionSource::OovMorph);
        }
    }
    if let Some(neural) = neural_oov {
        if let Some(phones) = neural.predict(word) {
            if !phones.is_empty() {
                return (phones, ResolutionSource::NeuralYomi);
            }
        }
    }
    (nrl_letter_to_sound(word), ResolutionSource::OovRule)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn arpa(ps: &[Phone]) -> Vec<String> {
        ps.iter().map(|p| p.to_arpa()).collect()
    }

    #[test]
    fn voicing_assimilation_rules() {
        let mut cat = parse_arpa_seq("K AE1 T").unwrap();
        append_s_suffix(&mut cat);
        assert_eq!(arpa(&cat), vec!["K", "AE1", "T", "S"]);

        let mut dog = parse_arpa_seq("D AO1 G").unwrap();
        append_s_suffix(&mut dog);
        assert_eq!(arpa(&dog), vec!["D", "AO1", "G", "Z"]);

        let mut watch = parse_arpa_seq("W AA1 CH").unwrap();
        append_s_suffix(&mut watch);
        assert_eq!(arpa(&watch), vec!["W", "AA1", "CH", "IH0", "Z"]);

        let mut walk = parse_arpa_seq("W AO1 K").unwrap();
        append_ed_suffix(&mut walk);
        assert_eq!(arpa(&walk), vec!["W", "AO1", "K", "T"]);

        let mut play = parse_arpa_seq("P L EY1").unwrap();
        append_ed_suffix(&mut play);
        assert_eq!(arpa(&play), vec!["P", "L", "EY1", "D"]);

        let mut want = parse_arpa_seq("W AA1 N T").unwrap();
        append_ed_suffix(&mut want);
        assert_eq!(arpa(&want), vec!["W", "AA1", "N", "T", "IH0", "D"]);
    }

    #[test]
    fn morph_and_nrl_never_empty() {
        let lex = CmuLexicon::load_embedded();
        let (p1, src1) = resolve_oov("kubernetes's", &lex, None);
        assert_eq!(src1, ResolutionSource::OovMorph);
        assert_eq!(p1.last().unwrap().to_arpa(), "Z");

        let (p2, src2) = resolve_oov("unquantized", &lex, None);
        assert_eq!(src2, ResolutionSource::OovMorph);
        assert!(!p2.is_empty());

        let (p3, src3) = resolve_oov("zorbification", &lex, None);
        assert_eq!(src3, ResolutionSource::OovRule);
        assert!(p3.iter().any(|p| p.stress == STRESS_PRIMARY));
    }
}
