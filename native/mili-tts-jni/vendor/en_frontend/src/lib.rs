//! Pure-Rust American English TTS frontend (`en-l1-1`, 52 symbols, 4 stress/pitch values).

pub mod homograph;
pub mod lexicon;
pub mod oov;
pub mod overrides;
pub mod splitter;
pub mod symbols;
pub mod tn;
pub mod weak_forms;

use serde::{Deserialize, Serialize};

use crate::homograph::{disambiguate_homograph, NeuralYomiEn, ResolutionSource, WordContext};
use crate::lexicon::CmuLexicon;
use crate::oov::{resolve_oov, NeuralOovG2p};
use crate::symbols::{
    symbol_id as lookup_symbol_id, symbol_str, to_arpa_phone, SYM_BOS, SYM_BREAK_1, SYM_BREAK_2,
    SYM_COMMA, SYM_DASH, SYM_ELLIPSIS, SYM_EOS, SYM_EXCLAM, SYM_PERIOD, SYM_QUESTION,
};
use crate::tn::{NormItem, PunctKind};
use crate::weak_forms::{apply_weak_forms, ResolvedItem, ResolvedWord};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct TextSpan {
    pub char_start: usize,
    pub char_end: usize,
    pub utf16_start: usize,
    pub utf16_end: usize,
}

impl TextSpan {
    pub fn offset(self, char_offset: usize, utf16_offset: usize) -> Self {
        Self {
            char_start: self.char_start + char_offset,
            char_end: self.char_end + char_offset,
            utf16_start: self.utf16_start + utf16_offset,
            utf16_end: self.utf16_end + utf16_offset,
        }
    }

    pub fn merge(self, other: Self) -> Self {
        Self {
            char_start: self.char_start.min(other.char_start),
            char_end: self.char_end.max(other.char_end),
            utf16_start: self.utf16_start.min(other.utf16_start),
            utf16_end: self.utf16_end.max(other.utf16_end),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TimedSegment {
    pub char_start: usize,
    pub char_end: usize,
    pub utf16_start: usize,
    pub utf16_end: usize,
    pub start_ms: u32,
    pub end_ms: u32,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FrontendOutput {
    pub symbols: Vec<String>,
    pub stress: Vec<u8>,
    pub arpa: Vec<String>,
    pub oov_words: Vec<String>,
    #[serde(default)]
    pub spans: Vec<Option<TextSpan>>,
}

impl FrontendOutput {
    pub fn empty() -> Self {
        Self {
            symbols: Vec::new(),
            stress: Vec::new(),
            arpa: Vec::new(),
            oov_words: Vec::new(),
            spans: Vec::new(),
        }
    }

    pub fn offset_spans(&mut self, char_offset: usize, utf16_offset: usize) {
        offset_spans(&mut self.spans, char_offset, utf16_offset);
    }
}

pub fn offset_spans(spans: &mut [Option<TextSpan>], char_offset: usize, utf16_offset: usize) {
    for span in spans.iter_mut().flatten() {
        *span = span.offset(char_offset, utf16_offset);
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WordResolution {
    pub surface: String,
    pub lookup: String,
    pub arpa: Vec<String>,
    pub source: ResolutionSource,
    pub is_override: bool,
    pub span: TextSpan,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FrontendDetailed {
    pub output: FrontendOutput,
    pub words: Vec<WordResolution>,
}

#[derive(Debug, Default, Clone, Serialize, Deserialize)]
pub struct AuditStats {
    pub prompts: usize,
    pub total_words: usize,
    pub unk_count: usize,
    pub lexicon_hits: usize,
    pub override_hits: usize,
    pub fixed_span_hits: usize,
    pub context_rule_hits: usize,
    pub oov_morph_hits: usize,
    pub oov_rule_hits: usize,
    pub neural_yomi_hits: usize,
    pub lexicon_hit_rate: f64,
    pub override_hit_rate: f64,
    pub oov_morph_rate: f64,
    pub oov_rule_rate: f64,
}

impl AuditStats {
    pub fn record(&mut self, detailed: &FrontendDetailed) {
        self.prompts += 1;
        for sym in &detailed.output.symbols {
            if sym == "<unk>" {
                self.unk_count += 1;
            }
        }
        for w in &detailed.words {
            self.total_words += 1;
            if w.is_override {
                self.override_hits += 1;
            } else {
                match w.source {
                    ResolutionSource::LexiconPrimary => self.lexicon_hits += 1,
                    ResolutionSource::ContextRule => self.context_rule_hits += 1,
                    ResolutionSource::FixedSpan => self.fixed_span_hits += 1,
                    ResolutionSource::OovMorph => self.oov_morph_hits += 1,
                    ResolutionSource::OovRule => self.oov_rule_hits += 1,
                    ResolutionSource::NeuralYomi => self.neural_yomi_hits += 1,
                }
            }
        }
        self.recompute_rates();
    }

    pub fn recompute_rates(&mut self) {
        let denom = self.total_words.max(1) as f64;
        self.lexicon_hit_rate = (self.lexicon_hits as f64) / denom;
        self.override_hit_rate = (self.override_hits as f64) / denom;
        self.oov_morph_rate = (self.oov_morph_hits as f64) / denom;
        self.oov_rule_rate = (self.oov_rule_hits as f64) / denom;
    }
}

struct TextIndex {
    byte_offsets: Vec<usize>,
    utf16_offsets: Vec<usize>,
}

impl TextIndex {
    fn new(text: &str) -> Self {
        let mut byte_offsets = Vec::with_capacity(text.len() + 1);
        let mut utf16_offsets = Vec::with_capacity(text.len() + 1);
        let mut utf16_acc = 0usize;
        for (byte_idx, ch) in text.char_indices() {
            byte_offsets.push(byte_idx);
            utf16_offsets.push(utf16_acc);
            utf16_acc += ch.len_utf16();
        }
        byte_offsets.push(text.len());
        utf16_offsets.push(utf16_acc);
        Self {
            byte_offsets,
            utf16_offsets,
        }
    }

    fn total_chars(&self) -> usize {
        self.byte_offsets.len() - 1
    }

    fn validate_and_slice<'a>(&self, text: &'a str, span: TextSpan) -> Result<&'a str, String> {
        if span.char_start > span.char_end || span.utf16_start > span.utf16_end {
            return Err(format!(
                "invalid reversed TextSpan: char {}..{}, utf16 {}..{}",
                span.char_start, span.char_end, span.utf16_start, span.utf16_end
            ));
        }
        if span.char_end > self.total_chars() {
            return Err(format!(
                "TextSpan char_end {} exceeds text char length {}",
                span.char_end,
                self.total_chars()
            ));
        }
        let expected_u16_start = self.utf16_offsets[span.char_start];
        let expected_u16_end = self.utf16_offsets[span.char_end];
        if span.utf16_start != expected_u16_start || span.utf16_end != expected_u16_end {
            return Err(format!(
                "TextSpan utf16 {}..{} does not match char {}..{} (expected utf16 {}..{})",
                span.utf16_start,
                span.utf16_end,
                span.char_start,
                span.char_end,
                expected_u16_start,
                expected_u16_end
            ));
        }
        let b_start = self.byte_offsets[span.char_start];
        let b_end = self.byte_offsets[span.char_end];
        Ok(&text[b_start..b_end])
    }
}

fn frames_to_ms(frame: u64, sample_rate: u32, hop_samples: usize) -> Result<u32, String> {
    let sr = sample_rate as u128;
    let num = (frame as u128)
        .checked_mul(hop_samples as u128)
        .and_then(|v| v.checked_mul(1000))
        .and_then(|v| v.checked_add(sr / 2))
        .ok_or_else(|| "frame timestamp arithmetic overflow".to_string())?;
    let ms = num / sr;
    u32::try_from(ms).map_err(|_| format!("timestamp {ms} ms exceeds u32::MAX"))
}

fn align_durations_inner(
    original_text: &str,
    index: &TextIndex,
    symbol_spans: &[Option<TextSpan>],
    durations: &[usize],
    sample_rate: u32,
    hop_samples: usize,
    frame_offset: u64,
    out: &mut Vec<TimedSegment>,
) -> Result<u64, String> {
    if symbol_spans.len() != durations.len() {
        return Err(format!(
            "symbol_spans length ({}) != durations length ({})",
            symbol_spans.len(),
            durations.len()
        ));
    }

    let mut cur_frame = frame_offset;
    let mut pending: Option<(TextSpan, u64, u64)> = None;

    let flush = |p: (TextSpan, u64, u64), out: &mut Vec<TimedSegment>| -> Result<(), String> {
        let (span, start_frame, end_frame) = p;
        let text = index.validate_and_slice(original_text, span)?.to_string();
        let start_ms = frames_to_ms(start_frame, sample_rate, hop_samples)?;
        let end_ms = frames_to_ms(end_frame, sample_rate, hop_samples)?;
        out.push(TimedSegment {
            char_start: span.char_start,
            char_end: span.char_end,
            utf16_start: span.utf16_start,
            utf16_end: span.utf16_end,
            start_ms,
            end_ms,
            text,
        });
        Ok(())
    };

    for (span_opt, &dur) in symbol_spans.iter().zip(durations.iter()) {
        let sym_start = cur_frame;
        let sym_end = cur_frame
            .checked_add(dur as u64)
            .ok_or_else(|| "cumulative frame count overflow".to_string())?;
        cur_frame = sym_end;

        if let Some(span) = *span_opt {
            if let Some((p_span, _p_start, p_end)) = pending.as_mut() {
                if *p_span == span {
                    *p_end = sym_end;
                } else {
                    let prev = pending.take().unwrap();
                    flush(prev, out)?;
                    pending = Some((span, sym_start, sym_end));
                }
            } else {
                pending = Some((span, sym_start, sym_end));
            }
        }
    }

    if let Some(prev) = pending {
        flush(prev, out)?;
    }

    Ok(cur_frame)
}

/// Align per-symbol frame durations to original-input `TimedSegment`s with half-up integer ms rounding.
pub fn align_durations(
    original_text: &str,
    symbol_spans: &[Option<TextSpan>],
    durations: &[usize],
    sample_rate: u32,
    hop_samples: usize,
) -> Result<Vec<TimedSegment>, String> {
    if sample_rate == 0 {
        return Err("sample_rate must be > 0".to_string());
    }
    if hop_samples == 0 {
        return Err("hop_samples must be > 0".to_string());
    }
    let index = TextIndex::new(original_text);
    let mut out = Vec::new();
    align_durations_inner(
        original_text,
        &index,
        symbol_spans,
        durations,
        sample_rate,
        hop_samples,
        0,
        &mut out,
    )?;
    Ok(out)
}

/// Align multiple sentences against `original_text`, accumulating cumulative frame offsets with zero drift.
pub fn align_sentence_durations(
    original_text: &str,
    sentences: &[(&[Option<TextSpan>], &[usize])],
    sample_rate: u32,
    hop_samples: usize,
) -> Result<Vec<TimedSegment>, String> {
    if sample_rate == 0 {
        return Err("sample_rate must be > 0".to_string());
    }
    if hop_samples == 0 {
        return Err("hop_samples must be > 0".to_string());
    }
    let index = TextIndex::new(original_text);
    let mut out = Vec::new();
    let mut frame_offset = 0u64;
    for &(symbol_spans, durations) in sentences {
        frame_offset = align_durations_inner(
            original_text,
            &index,
            symbol_spans,
            durations,
            sample_rate,
            hop_samples,
            frame_offset,
            &mut out,
        )?;
    }
    Ok(out)
}

pub struct EnFrontend {
    lexicon: CmuLexicon,
}

impl Default for EnFrontend {
    fn default() -> Self {
        Self::new()
    }
}

impl EnFrontend {
    pub fn new() -> Self {
        Self {
            lexicon: CmuLexicon::load_embedded(),
        }
    }

    pub fn lexicon(&self) -> &CmuLexicon {
        &self.lexicon
    }

    pub fn symbol_id(&self, sym: &str) -> Option<u8> {
        lookup_symbol_id(sym)
    }

    pub fn split_sentences(&self, text: &str, max_chars: usize) -> Vec<String> {
        splitter::split_sentences(text, max_chars)
    }

    pub fn split_sentences_with_spans(
        &self,
        text: &str,
        max_chars: usize,
    ) -> Vec<splitter::SentenceSlice> {
        splitter::split_sentences_with_spans(text, max_chars)
    }

    /// Run full American English TN -> homograph/lexicon/override/OOV G2P -> phoneme-aware weak forms -> `en-l1-1`.
    pub fn frontend(&self, text: &str) -> FrontendOutput {
        self.frontend_detailed(text).output
    }

    pub fn to_en_l1(&self, text: &str) -> FrontendOutput {
        self.frontend(text)
    }

    pub fn frontend_detailed(&self, text: &str) -> FrontendDetailed {
        self.frontend_with_hooks(text, None, None)
    }

    pub fn frontend_with_hooks(
        &self,
        text: &str,
        neural_yomi: Option<&dyn NeuralYomiEn>,
        neural_oov: Option<&dyn NeuralOovG2p>,
    ) -> FrontendDetailed {
        let norm_items = tn::normalize(text, &self.lexicon);

        let mut word_indices: Vec<usize> = Vec::new();
        let mut words_lower: Vec<&str> = Vec::new();
        for (idx, it) in norm_items.iter().enumerate() {
            if let NormItem::Word { lookup, .. } = it {
                word_indices.push(idx);
                words_lower.push(lookup.as_str());
            }
        }
        if words_lower.is_empty() {
            return FrontendDetailed {
                output: FrontendOutput::empty(),
                words: Vec::new(),
            };
        }

        let neural_preds = neural_yomi.map(|y| y.disambiguate(&words_lower));

        let mut resolved: Vec<ResolvedItem> = Vec::with_capacity(norm_items.len());
        let mut word_pos = 0usize;

        for (item_idx, item) in norm_items.iter().enumerate() {
            match item {
                NormItem::Punct { kind, span } => {
                    resolved.push(ResolvedItem::Punct {
                        kind: *kind,
                        span: *span,
                    });
                }
                NormItem::Word {
                    surface,
                    lookup,
                    is_all_caps,
                    fixed_phones,
                    span,
                } => {
                    let prev_is_punct = item_idx > 0
                        && matches!(norm_items[item_idx - 1], NormItem::Punct { .. });
                    let next_is_punct = item_idx + 1 < norm_items.len()
                        && matches!(norm_items[item_idx + 1], NormItem::Punct { .. });

                    let (phones, source, is_override) = if let Some(fp) = fixed_phones {
                        (fp.clone(), ResolutionSource::FixedSpan, false)
                    } else if let Some(np) = neural_preds
                        .as_ref()
                        .and_then(|v| v.get(word_pos))
                        .and_then(|o| o.as_ref())
                        .filter(|p| !p.is_empty())
                    {
                        (np.clone(), ResolutionSource::NeuralYomi, false)
                    } else {
                        let ctx = WordContext {
                            surface: surface.as_str(),
                            lower: lookup.as_str(),
                            idx: word_pos,
                            words_lower: &words_lower,
                            prev_is_punct,
                            next_is_punct,
                        };
                        if let Some(hp) = disambiguate_homograph(&ctx) {
                            (hp, ResolutionSource::ContextRule, false)
                        } else if let Some(op) = overrides::lookup_override(lookup) {
                            (op, ResolutionSource::LexiconPrimary, true)
                        } else if let Some(lp) = self.lexicon.lookup(lookup) {
                            (lp, ResolutionSource::LexiconPrimary, false)
                        } else {
                            let (oov_p, oov_src) = resolve_oov(lookup, &self.lexicon, neural_oov);
                            (oov_p, oov_src, false)
                        }
                    };

                    word_pos += 1;
                    resolved.push(ResolvedItem::Word(ResolvedWord {
                        surface: surface.clone(),
                        lookup: lookup.clone(),
                        is_all_caps: *is_all_caps,
                        phones,
                        source,
                        is_override,
                        span: *span,
                    }));
                }
            }
        }

        apply_weak_forms(&mut resolved);

        let mut symbols: Vec<String> = Vec::new();
        let mut stress: Vec<u8> = Vec::new();
        let mut arpa: Vec<String> = Vec::new();
        let mut oov_words: Vec<String> = Vec::new();
        let mut spans: Vec<Option<TextSpan>> = Vec::new();
        let mut word_resolutions: Vec<WordResolution> = Vec::with_capacity(words_lower.len());

        symbols.push(symbol_str(SYM_BOS).to_string());
        stress.push(0);
        spans.push(None);

        let mut prev_was_word = false;
        let mut prev_was_punct = false;

        for item in &resolved {
            match item {
                ResolvedItem::Punct { kind, span } => {
                    if !prev_was_word && !prev_was_punct {
                        continue;
                    }
                    let sym_id = match kind {
                        PunctKind::Comma => SYM_COMMA,
                        PunctKind::Period => SYM_PERIOD,
                        PunctKind::Question => SYM_QUESTION,
                        PunctKind::Exclam => SYM_EXCLAM,
                        PunctKind::Dash => SYM_DASH,
                        PunctKind::Ellipsis => SYM_ELLIPSIS,
                        PunctKind::Pause => SYM_BREAK_2,
                    };
                    if !matches!(kind, PunctKind::Pause) {
                        while symbols.last().map(|s| s.as_str()) == Some(symbol_str(SYM_BREAK_1))
                            || symbols.last().map(|s| s.as_str()) == Some(symbol_str(SYM_BREAK_2))
                        {
                            symbols.pop();
                            stress.pop();
                            spans.pop();
                        }
                    } else if prev_was_punct {
                        continue;
                    }
                    let span_opt = if matches!(kind, PunctKind::Pause) {
                        None
                    } else {
                        Some(*span)
                    };
                    if symbols.last().map(|s| s.as_str()) != Some(symbol_str(sym_id)) {
                        symbols.push(symbol_str(sym_id).to_string());
                        stress.push(0);
                        spans.push(span_opt);
                    } else if let (Some(Some(last_span)), Some(cur_span)) =
                        (spans.last_mut(), span_opt)
                    {
                        *last_span = last_span.merge(cur_span);
                    }
                    prev_was_word = false;
                    prev_was_punct = true;
                }
                ResolvedItem::Word(w) => {
                    if w.phones.is_empty() {
                        continue;
                    }
                    if matches!(w.source, ResolutionSource::OovMorph | ResolutionSource::OovRule) {
                        oov_words.push(w.surface.clone());
                    }
                    let mut w_arpa = Vec::with_capacity(w.phones.len());
                    for p in &w.phones {
                        symbols.push(symbol_str(p.sym_id).to_string());
                        stress.push(p.stress);
                        let a = to_arpa_phone(p.sym_id, p.stress);
                        arpa.push(a.clone());
                        w_arpa.push(a);
                        spans.push(Some(w.span));
                    }
                    word_resolutions.push(WordResolution {
                        surface: w.surface.clone(),
                        lookup: w.lookup.clone(),
                        arpa: w_arpa,
                        source: w.source,
                        is_override: w.is_override,
                        span: w.span,
                    });
                    prev_was_word = true;
                    prev_was_punct = false;
                }
            }
        }

        while symbols.last().map(|s| s.as_str()) == Some(symbol_str(SYM_BREAK_2))
            || symbols.last().map(|s| s.as_str()) == Some(symbol_str(SYM_BREAK_1))
        {
            symbols.pop();
            stress.pop();
            spans.pop();
        }

        symbols.push(symbol_str(SYM_EOS).to_string());
        stress.push(0);
        spans.push(None);

        debug_assert_eq!(symbols.len(), stress.len());
        debug_assert_eq!(symbols.len(), spans.len());

        FrontendDetailed {
            output: FrontendOutput {
                symbols,
                stress,
                arpa,
                oov_words,
                spans,
            },
            words: word_resolutions,
        }
    }

    pub fn frontend_sentences(&self, text: &str, max_chars: usize) -> Vec<FrontendOutput> {
        let sents = splitter::split_sentences_with_spans(text, max_chars);
        let mut out = Vec::with_capacity(sents.len());
        for s in sents {
            let mut fo = self.frontend(&s.text);
            if !fo.symbols.is_empty() {
                fo.offset_spans(s.span.char_start, s.span.utf16_start);
                out.push(fo);
            }
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn colon_emits_ellipsis_symbol_while_semicolon_stays_comma_and_time_untouched() {
        let fe = EnFrontend::new();
        let out = fe.frontend("Note: first; second.");
        let puncts: Vec<&str> = out
            .symbols
            .iter()
            .map(String::as_str)
            .filter(|s| matches!(*s, "…" | "#2" | "," | "."))
            .collect();
        assert_eq!(puncts, vec!["…", ",", "."]);
        assert_eq!(symbols::symbol_id("…"), Some(12));
        assert_eq!(symbols::symbol_id("#2"), Some(6));
        assert_eq!(symbols::symbol_id(","), Some(7));

        let time_out = fe.frontend("Meet at 12:30 today.");
        assert!(!time_out.symbols.iter().any(|s| s == "…"));
    }
}
