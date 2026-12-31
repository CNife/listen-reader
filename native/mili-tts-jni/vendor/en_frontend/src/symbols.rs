//! Exact `en-l1-1` 52-symbol stress-separated ARPAbet inventory (`PITCH_VALUES = 4`)
//! and 1:1 MFA `english_us_arpa` v3.0.0 conversion helpers.

use serde::{Deserialize, Serialize};

pub const PITCH_VALUES: u8 = 4;
pub const SYMBOL_COUNT: usize = 52;

pub const SYM_PAD: u8 = 0;
pub const SYM_BOS: u8 = 1;
pub const SYM_EOS: u8 = 2;
pub const SYM_SP: u8 = 3;
pub const SYM_UNK: u8 = 4;

pub const SYM_BREAK_1: u8 = 5;
pub const SYM_BREAK_2: u8 = 6;
pub const SYM_COMMA: u8 = 7;
pub const SYM_PERIOD: u8 = 8;
pub const SYM_QUESTION: u8 = 9;
pub const SYM_EXCLAM: u8 = 10;
pub const SYM_DASH: u8 = 11;
pub const SYM_ELLIPSIS: u8 = 12;

pub const CONSONANT_START: u8 = 13;
pub const CONSONANT_END: u8 = 36;
pub const VOWEL_START: u8 = 37;
pub const VOWEL_END: u8 = 51;

pub const STRESS_NONE: u8 = 0;
pub const STRESS_UNSTRESSED: u8 = 1;
pub const STRESS_PRIMARY: u8 = 2;
pub const STRESS_SECONDARY: u8 = 3;

/// Exact 52-symbol `en-l1-1` inventory:
/// - `0..=4`:   5 specials (`<pad>`, `<bos>`, `<eos>`, `<sp>`, `<unk>`) (`stress = 0`)
/// - `5..=12`:  8 punctuation & prosodic breaks (`#1`, `#2`, `,`, `.`, `?`, `!`, `—`, `…`) (`stress = 0`)
/// - `13..=36`: 24 ARPAbet consonants (`stress = 0`)
/// - `37..=51`: 15 ARPAbet vowels (`stress = 1` unstressed / CMU `0`, `2` primary / CMU `1`, `3` secondary / CMU `2`)
pub const SYMBOLS: [&str; SYMBOL_COUNT] = [
    "<pad>", "<bos>", "<eos>", "<sp>", "<unk>",
    "#1", "#2", ",", ".", "?", "!", "—", "…",
    "B", "CH", "D", "DH", "F", "G", "HH", "JH", "K", "L", "M", "N", "NG", "P", "R", "S", "SH",
    "T", "TH", "V", "W", "Y", "Z", "ZH",
    "AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH", "UW",
];

/// Non-phone symbols matching `chibi-tts` `config.rs` (`0..=3` and `5..=12`, excluding `<unk>`).
pub const NOT_PHONES: [&str; 12] = [
    "<pad>", "<bos>", "<eos>", "<sp>",
    "#1", "#2", ",", ".", "?", "!", "—", "…",
];

/// The 15 ARPAbet vowel symbols (`37..=51`).
pub const VOWELS: [&str; 15] = [
    "AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH", "UW",
];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct Phone {
    pub sym_id: u8,
    pub stress: u8,
}

impl Phone {
    pub const fn new(sym_id: u8, stress: u8) -> Self {
        Self { sym_id, stress }
    }

    pub fn to_arpa(self) -> String {
        to_arpa_phone(self.sym_id, self.stress)
    }

    pub fn is_vowel(self) -> bool {
        is_vowel(self.sym_id)
    }

    pub fn is_consonant(self) -> bool {
        is_consonant(self.sym_id)
    }
}

pub fn symbol_id(sym: &str) -> Option<u8> {
    SYMBOLS.iter().position(|&s| s == sym).map(|i| i as u8)
}

pub fn symbol_str(id: u8) -> &'static str {
    SYMBOLS[id as usize]
}

pub fn is_non_phone(id: u8) -> bool {
    id < CONSONANT_START
}

pub fn is_consonant(id: u8) -> bool {
    (CONSONANT_START..=CONSONANT_END).contains(&id)
}

pub fn is_vowel(id: u8) -> bool {
    (VOWEL_START..=VOWEL_END).contains(&id)
}

/// Convert an `en-l1-1` `(sym_id, stress)` pair to MFA `english_us_arpa` v3.0.0 string:
/// e.g. `("AH", 1) -> "AH0"`, `("IY", 2) -> "IY1"`, `("AA", 3) -> "AA2"`, `("B", 0) -> "B"`.
pub fn to_arpa_phone(sym_id: u8, stress: u8) -> String {
    let base = symbol_str(sym_id);
    if is_vowel(sym_id) {
        let cmu_digit = match stress {
            STRESS_UNSTRESSED => '0',
            STRESS_PRIMARY => '1',
            STRESS_SECONDARY => '2',
            _ => '0',
        };
        format!("{base}{cmu_digit}")
    } else {
        base.to_string()
    }
}

/// Parse an MFA `english_us_arpa` / CMUdict phone token (e.g. `"AH0"`, `"IY1"`, `"AA2"`, `"B"`)
/// into a validated `Phone` inside the exact 52-symbol `en-l1-1` inventory.
pub fn parse_arpa_phone(token: &str) -> Option<Phone> {
    let t = token.trim();
    if t.is_empty() {
        return None;
    }
    let bytes = t.as_bytes();
    let last = bytes[bytes.len() - 1];
    if matches!(last, b'0' | b'1' | b'2') {
        let base = &t[..t.len() - 1];
        let id = symbol_id(base)?;
        if !is_vowel(id) {
            return None;
        }
        let stress = (last - b'0') + 1;
        Some(Phone { sym_id: id, stress })
    } else {
        let id = symbol_id(t)?;
        if !is_consonant(id) {
            return None;
        }
        Some(Phone {
            sym_id: id,
            stress: STRESS_NONE,
        })
    }
}

/// Parse a whitespace-separated ARPAbet sequence (e.g. `"DH AH0"` or `"AE1 P AH0 L"`).
pub fn parse_arpa_seq(seq: &str) -> Option<Vec<Phone>> {
    let mut out = Vec::new();
    for tok in seq.split_whitespace() {
        out.push(parse_arpa_phone(tok)?);
    }
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

/// Pack a validated consonant/vowel `Phone` into a compact 1-byte code (`0..=68`).
#[inline]
pub fn pack_phone(p: Phone) -> u8 {
    if is_consonant(p.sym_id) {
        p.sym_id - CONSONANT_START
    } else {
        debug_assert!(is_vowel(p.sym_id));
        debug_assert!((1..=3).contains(&p.stress));
        24 + (p.sym_id - VOWEL_START) * 3 + (p.stress - 1)
    }
}

/// Unpack a compact 1-byte code (`0..=68`) back into a `Phone`.
#[inline]
pub fn unpack_phone(code: u8) -> Phone {
    if code < 24 {
        Phone {
            sym_id: CONSONANT_START + code,
            stress: STRESS_NONE,
        }
    } else {
        let v = code - 24;
        Phone {
            sym_id: VOWEL_START + (v / 3),
            stress: (v % 3) + 1,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    #[test]
    fn exact_52_unique_symbols() {
        assert_eq!(SYMBOLS.len(), 52);
        assert_eq!(PITCH_VALUES, 4);
        let uniq: HashSet<&str> = SYMBOLS.iter().copied().collect();
        assert_eq!(uniq.len(), 52);
        assert_eq!(symbol_id("<pad>"), Some(0));
        assert_eq!(symbol_id("<unk>"), Some(4));
        assert_eq!(symbol_id("#1"), Some(5));
        assert_eq!(symbol_id("…"), Some(12));
        assert_eq!(symbol_id("B"), Some(13));
        assert_eq!(symbol_id("ZH"), Some(36));
        assert_eq!(symbol_id("AA"), Some(37));
        assert_eq!(symbol_id("UW"), Some(51));
        assert_eq!(NOT_PHONES.len(), 12);
        assert!(!NOT_PHONES.contains(&"<unk>"));
        assert_eq!(VOWELS.len(), 15);
    }

    #[test]
    fn arpa_roundtrip_all_69_phones() {
        let mut count = 0usize;
        for id in CONSONANT_START..=CONSONANT_END {
            let s = to_arpa_phone(id, STRESS_NONE);
            let p = parse_arpa_phone(&s).unwrap();
            assert_eq!(p, Phone::new(id, STRESS_NONE));
            assert_eq!(unpack_phone(pack_phone(p)), p);
            count += 1;
        }
        for id in VOWEL_START..=VOWEL_END {
            for stress in 1..=3u8 {
                let s = to_arpa_phone(id, stress);
                let p = parse_arpa_phone(&s).unwrap();
                assert_eq!(p, Phone::new(id, stress));
                assert_eq!(unpack_phone(pack_phone(p)), p);
                count += 1;
            }
        }
        assert_eq!(count, 69);
        assert_eq!(to_arpa_phone(symbol_id("AH").unwrap(), 1), "AH0");
        assert_eq!(to_arpa_phone(symbol_id("IY").unwrap(), 2), "IY1");
        assert_eq!(to_arpa_phone(symbol_id("B").unwrap(), 0), "B");
        assert!(parse_arpa_phone("B1").is_none());
        assert!(parse_arpa_phone("AH").is_none());
    }
}
