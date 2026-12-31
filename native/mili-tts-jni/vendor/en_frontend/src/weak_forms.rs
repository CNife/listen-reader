//! Context-aware English weak-form reduction and phoneme-based `the` allomorphy.
//!
//! Runs AFTER all words have resolved their ARPAbet phonemes so that prevocalic vs
//! preconsonantal rules (`the apple`, `the hour`, `the honest`, `the MBA` vs
//! `the book`, `the university`, `the one`) inspect the next word's actual FIRST PHONEME
//! rather than orthography.

use crate::homograph::ResolutionSource;
use crate::symbols::{is_vowel, parse_arpa_seq, Phone};
use crate::tn::PunctKind;
use crate::TextSpan;

#[derive(Debug, Clone)]
pub struct ResolvedWord {
    pub surface: String,
    pub lookup: String,
    pub is_all_caps: bool,
    pub phones: Vec<Phone>,
    pub source: ResolutionSource,
    pub is_override: bool,
    pub span: TextSpan,
}

#[derive(Debug, Clone)]
pub enum ResolvedItem {
    Word(ResolvedWord),
    Punct { kind: PunctKind, span: TextSpan },
}

fn strong_form(lower: &str) -> Option<&'static str> {
    match lower {
        "the" => Some("DH IY1"),
        "a" => Some("EY1"),
        "an" => Some("AE1 N"),
        "to" => Some("T UW1"),
        "for" => Some("F AO1 R"),
        "of" => Some("AH1 V"),
        "and" => Some("AE1 N D"),
        "can" => Some("K AE1 N"),
        "could" => Some("K UH1 D"),
        "have" => Some("HH AE1 V"),
        "has" => Some("HH AE1 Z"),
        "had" => Some("HH AE1 D"),
        "was" => Some("W AA1 Z"),
        "were" => Some("W ER1"),
        "that" => Some("DH AE1 T"),
        "from" => Some("F R AH1 M"),
        "at" => Some("AE1 T"),
        "as" => Some("AE1 Z"),
        "but" => Some("B AH1 T"),
        "or" => Some("AO1 R"),
        "than" => Some("DH AE1 N"),
        _ => None,
    }
}

fn weak_form(lower: &str, next_starts_vowel: bool) -> Option<&'static str> {
    match lower {
        "the" => Some(if next_starts_vowel { "DH IY0" } else { "DH AH0" }),
        "a" => Some("AH0"),
        "an" => Some("AH0 N"),
        "to" => Some(if next_starts_vowel { "T UW0" } else { "T AH0" }),
        "for" => Some("F ER0"),
        "of" => Some("AH0 V"),
        "and" => Some("AH0 N D"),
        "can" => Some("K AH0 N"),
        "could" => Some("K AH0 D"),
        "have" => Some("HH AH0 V"),
        "has" => Some("HH AH0 Z"),
        "had" => Some("HH AH0 D"),
        "was" => Some("W AH0 Z"),
        "were" => Some("W ER0"),
        "that" => Some("DH AH0 T"),
        "from" => Some("F R AH0 M"),
        "at" => Some("AE0 T"),
        "as" => Some("AE0 Z"),
        "but" => Some("B AH0 T"),
        "or" => Some("ER0"),
        "than" => Some("DH AH0 N"),
        _ => None,
    }
}

/// Apply phoneme-aware `the` switching and non-clause-final / non-ALL-CAPS function-word weak forms.
pub fn apply_weak_forms(items: &mut [ResolvedItem]) {
    let n = items.len();
    for i in 0..n {
        let (lookup, is_all_caps, source) = match &items[i] {
            ResolvedItem::Word(w) => (w.lookup.clone(), w.is_all_caps, w.source),
            ResolvedItem::Punct { .. } => continue,
        };

        if source == ResolutionSource::FixedSpan {
            continue;
        }
        if strong_form(&lookup).is_none() {
            continue;
        }

        let (next_word_first_vowel, next_word_lookup) = match items.get(i + 1) {
            Some(ResolvedItem::Word(nw)) if !nw.phones.is_empty() => {
                (Some(is_vowel(nw.phones[0].sym_id)), Some(nw.lookup.as_str()))
            }
            _ => (None, None),
        };

        let is_clause_final = next_word_first_vowel.is_none();

        let is_demonstrative_that = lookup == "that"
            && matches!(
                next_word_lookup,
                Some(
                    "is" | "was"
                        | "were"
                        | "can"
                        | "could"
                        | "will"
                        | "would"
                        | "should"
                        | "has"
                        | "had"
                        | "looks"
                        | "seems"
                        | "sounds"
                        | "makes"
                        | "means"
                )
            );

        let target_arpa = if is_all_caps || is_clause_final || is_demonstrative_that {
            strong_form(&lookup)
        } else {
            weak_form(&lookup, next_word_first_vowel.unwrap_or(false))
        };

        if let Some(arpa) = target_arpa {
            if let Some(phones) = parse_arpa_seq(arpa) {
                if let ResolvedItem::Word(w) = &mut items[i] {
                    w.phones = phones;
                }
            }
        }
    }
}
