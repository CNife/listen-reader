//! Mandarin Grapheme-to-Phoneme (G2P) with `jieba-rs` segmentation/POS tagging,
//! packed `phrase-pinyin-data` longest-match resolution, POS-aware polyphone/particle
//! disambiguation, and curated lexical erhua detection.

use jieba_rs::Jieba;

use crate::erhua;
use crate::lexicon::Lexicon;
use crate::polyphone_words::{Core, PolyphoneWords};
use crate::symbols::{parse_pinyin, ParsedSyllable, SYM_ER};
use crate::tn::{NormSpan, PunctKind};
use crate::TextSpan;

/// Provenance of a token's pre-sandhi reading before optional neural disambiguation.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ResolutionSource {
    /// Default single-character dictionary reading (not matched by phrase, known-default, context, or fixed-span rules).
    SingleCharFallback,
    /// Multi-character dictionary word whose every char takes its single-char default reading.
    KnownDefaultPhrase,
    /// Multi-character phrase match from the embedded phrase lexicon.
    LexiconPhrase,
    /// Structural, POS, or curated erhua disambiguation rule in `g2p`.
    ContextRule,
    /// Fixed normalized span (digits, dates, telephone `yao1`, pre-phonemized English).
    FixedSpan,
}

#[derive(Debug, Clone)]
pub struct CharToken {
    pub ch: char,
    pub syl: ParsedSyllable,
    /// Original pre-sandhi lexical tone (used by `一` sandhi on neutral-tone words like `一个`).
    pub lexical_tone: u8,
    /// True for digits/dates/phones/ordinals/compound inner `一` exempt from tone sandhi.
    pub no_sandhi: bool,
    /// True iff this `儿` is a lexical erhua suffix (emits `("er", 5)` in zh-l1-1 and `"r5"` in CPP).
    pub is_erhua: bool,
    /// Provenance of the current reading before optional neural disambiguation.
    pub source: ResolutionSource,
    /// The words around the character settle the reading (`polyphone_words.txt`); the model does not change it.
    pub settled: bool,
    /// Original char index when aligning back to a raw sentence (used by `predict_char_pinyin_cpp`).
    pub char_pos: usize,
    /// Original-input span covering the source text that produced this token.
    pub span: Option<TextSpan>,
}

impl CharToken {
    #[inline]
    pub fn is_locked_phrase(&self) -> bool {
        matches!(
            self.source,
            ResolutionSource::LexiconPhrase | ResolutionSource::FixedSpan
        )
    }
}

#[derive(Debug, Clone)]
pub struct WordUnit {
    pub surface: String,
    pub pos: String,
    pub tokens: Vec<CharToken>,
    pub is_pre_phonemized: bool,
}

#[derive(Debug, Clone)]
pub enum ClauseItem {
    Word(WordUnit),
    Punct(PunctKind, TextSpan),
}

fn default_syllable(ch: char, lexicon: &Lexicon) -> Option<ParsedSyllable> {
    lexicon.lookup_char(ch).map(|e| e.to_parsed())
}

fn is_hanzi_char(ch: char) -> bool {
    let cp = ch as u32;
    (0x4E00..=0x9FFF).contains(&cp)
        || (0x3400..=0x4DBF).contains(&cp)
        || (0x20000..=0x2FA1F).contains(&cp)
        || cp == 0x3007
}

fn make_erhua_syllable() -> ParsedSyllable {
    ParsedSyllable {
        initial: None,
        final_id: SYM_ER,
        tone: 5,
        base_pinyin: "er".to_string(),
    }
}

/// Apply phrase lexicon overrides + POS-aware disambiguation + curated erhua to a `Vec<WordUnit>`
/// produced from a single contiguous text run.
fn resolve_hanzi_words(words: &mut [WordUnit], jieba: &Jieba, lexicon: &Lexicon) {
    let num_words = words.len();
    if num_words == 0 {
        return;
    }

    // 1. Cross-word phrase matching strictly on jieba word boundaries (combining 2..=4 adjacent words, max 8 chars).
    // This recovers multi-word phrases that jieba splits (e.g. `一行|人`, `一行|字`, `数|不清`, `丢三|落四`, `一点|儿`).
    let mut wi = 0usize;
    while wi < num_words {
        let mut matched_span = 0usize;
        let max_k = 4.min(num_words - wi);
        for k in (2..=max_k).rev() {
            let total_chars: usize = words[wi..wi + k].iter().map(|w| w.tokens.len()).sum();
            if total_chars > 8 || total_chars < 2 {
                continue;
            }
            if words[wi..wi + k].iter().any(|w| {
                w.is_pre_phonemized
                    || w.tokens.is_empty()
                    || w.tokens
                        .iter()
                        .all(|t| t.source == ResolutionSource::FixedSpan)
            }) {
                continue;
            }
            let combined: String = words[wi..wi + k]
                .iter()
                .map(|w| w.surface.as_str())
                .collect();
            if let Some(entries) = lexicon.lookup_phrase(&combined) {
                if entries.len() == total_chars {
                    let mut ei = 0usize;
                    for w in &mut words[wi..wi + k] {
                        // `买|了|不` is no `了不`: a function word keeps its own reading.
                        let function_word = w.tokens.len() == 1
                            && matches!(w.pos.as_str(), "uj" | "ul" | "uz" | "p" | "c" | "d" | "y");
                        for tok in &mut w.tokens {
                            let parsed = entries[ei].to_parsed();
                            if tok.source == ResolutionSource::FixedSpan
                                || (function_word && tok.ch != '儿' && tok.syl != parsed)
                            {
                                ei += 1;
                                continue;
                            }
                            tok.is_erhua = tok.ch == '儿'
                                && parsed.tone == 5
                                && parsed.final_id == SYM_ER;
                            tok.lexical_tone = parsed.tone;
                            tok.syl = parsed;
                            tok.source = ResolutionSource::LexiconPhrase;
                            ei += 1;
                        }
                    }
                    matched_span = k;
                    break;
                }
            }
        }
        if matched_span > 0 {
            wi += matched_span;
        } else {
            wi += 1;
        }
    }

    // 2. Intra-word exact phrase match and sub-phrase longest match for multi-char words
    for w in words.iter_mut() {
        if w.is_pre_phonemized || w.tokens.len() < 2 {
            continue;
        }
        if w.tokens.iter().all(|t| t.is_locked_phrase()) {
            continue;
        }
        if let Some(entries) = lexicon.lookup_phrase(&w.surface) {
            if entries.len() == w.tokens.len() {
                for (tok, entry) in w.tokens.iter_mut().zip(entries.into_iter()) {
                    let parsed = entry.to_parsed();
                    tok.is_erhua = tok.ch == '儿'
                        && parsed.tone == 5
                        && parsed.final_id == SYM_ER;
                    tok.lexical_tone = parsed.tone;
                    tok.syl = parsed;
                    tok.source = ResolutionSource::LexiconPhrase;
                }
                continue;
            }
        }
        if lexicon.is_known_default(&w.surface) {
            for tok in &mut w.tokens {
                if tok.source == ResolutionSource::SingleCharFallback {
                    tok.source = ResolutionSource::KnownDefaultPhrase;
                }
            }
            continue;
        }
        // Longest sub-phrase match inside words of length >= 3 (e.g. `地藏寺`, `银行卡`)
        let tlen = w.tokens.len();
        if tlen >= 3 {
            let chars: Vec<char> = w.tokens.iter().map(|t| t.ch).collect();
            let mut ci = 0usize;
            while ci < tlen {
                if w.tokens[ci].is_locked_phrase() {
                    ci += 1;
                    continue;
                }
                let max_sub = (tlen - ci).min(lexicon.max_phrase_chars).min(6);
                let mut found = 0usize;
                for sub_len in (2..=max_sub).rev() {
                    if sub_len == tlen {
                        continue;
                    }
                    if w.tokens[ci..ci + sub_len].iter().any(|t| t.is_locked_phrase()) {
                        continue;
                    }
                    let sub: String = chars[ci..ci + sub_len].iter().collect();
                    if let Some(entries) = lexicon.lookup_phrase(&sub) {
                        if entries.len() == sub_len {
                            for k in 0..sub_len {
                                let parsed = entries[k].to_parsed();
                                w.tokens[ci + k].is_erhua = w.tokens[ci + k].ch == '儿'
                                    && parsed.tone == 5
                                    && parsed.final_id == SYM_ER;
                                w.tokens[ci + k].lexical_tone = parsed.tone;
                                w.tokens[ci + k].syl = parsed;
                                w.tokens[ci + k].source = ResolutionSource::LexiconPhrase;
                            }
                            found = sub_len;
                            break;
                        }
                    }
                }
                ci += if found > 0 { found } else { 1 };
            }
        }
    }

    // 3. General Mandarin POS-aware polyphone & particle disambiguation
    //    (only touches tokens NOT locked by a lexical phrase match).
    apply_pos_polyphone_rules(words, jieba);

    // `A一A` verb reduplication consistency (`数一数`, `量一量`, `切一切`),
    // guarded against locked phrases (`数量一量`) and `一X一X` repetition (`那一个一个`).
    {
        let mut flat_pos: Vec<(usize, usize, char)> = Vec::new();
        for (wi, w) in words.iter().enumerate() {
            if w.is_pre_phonemized {
                continue;
            }
            for (ti, tok) in w.tokens.iter().enumerate() {
                flat_pos.push((wi, ti, tok.ch));
            }
        }
        for k in 1..flat_pos.len().saturating_sub(1) {
            if flat_pos[k].2 == '一' && flat_pos[k - 1].2 == flat_pos[k + 1].2 {
                if k >= 2 && flat_pos[k - 2].2 == '一' {
                    continue;
                }
                let (w0, t0, ch) = flat_pos[k - 1];
                let (w1, t1, _) = flat_pos[k];
                let (w2, t2, _) = flat_pos[k + 1];
                // Reject cross-word coincidences where either `A` is part of a larger word (e.g. `数量 | 一 | 量`).
                if t0 != 0 || t2 + 1 != words[w2].tokens.len() {
                    continue;
                }
                let l0 = words[w0].tokens[t0].is_locked_phrase();
                let l1 = words[w1].tokens[t1].is_locked_phrase();
                let l2 = words[w2].tokens[t2].is_locked_phrase();
                // Skip if either `A` is locked to an external adjacent phrase rather than `A一`/`一A`/`A一A`.
                if (l0 || l2) && !l1 {
                    continue;
                }
                let verb_override = match ch {
                    '数' => Some("shu3"),
                    '量' => Some("liang2"),
                    '切' => Some("qie1"),
                    '划' => Some("hua2"),
                    '弹' => Some("tan2"),
                    '背' => Some("bei1"),
                    '盛' => Some("cheng2"),
                    '调' => Some("tiao2"),
                    _ => None,
                };
                if let Some(py) = verb_override {
                    set_pinyin(&mut words[w0].tokens[t0], py);
                    set_pinyin(&mut words[w2].tokens[t2], py);
                } else if !(l0 && l2) {
                    let syl0 = words[w0].tokens[t0].syl.clone();
                    let lex0 = words[w0].tokens[t0].lexical_tone;
                    words[w2].tokens[t2].syl = syl0;
                    words[w2].tokens[t2].lexical_tone = lex0;
                    words[w2].tokens[t2].source = ResolutionSource::ContextRule;
                }
            }
        }
    }

    let mut flat_chars: Vec<char> = Vec::new();
    let mut flat_map: Vec<(usize, usize)> = Vec::new();
    for (w_idx, w) in words.iter().enumerate() {
        if w.is_pre_phonemized {
            continue;
        }
        for (t_idx, tok) in w.tokens.iter().enumerate() {
            flat_chars.push(tok.ch);
            flat_map.push((w_idx, t_idx));
        }
    }
    for (fi, &ch) in flat_chars.iter().enumerate() {
        if ch != '儿' {
            continue;
        }
        let (w_idx, t_idx) = flat_map[fi];
        let is_dict_word_initial_er = t_idx == 0
            && words[w_idx].tokens.len() >= 2
            && jieba.has_word(&words[w_idx].surface);
        if is_dict_word_initial_er || erhua::is_non_erhua_at(&flat_chars, fi) {
            let tok = &mut words[w_idx].tokens[t_idx];
            tok.is_erhua = false;
            if tok.syl.tone == 5 || tok.syl.final_id != SYM_ER {
                if let Some(er2) = parse_pinyin("er2") {
                    tok.syl = er2;
                    tok.lexical_tone = 2;
                }
            }
            tok.source = ResolutionSource::FixedSpan;
        } else if !matches!(words[w_idx].pos.as_str(), "ns" | "nt")
            && (erhua::is_erhua_at(&flat_chars, fi)
                || (!words[w_idx].tokens[t_idx].is_locked_phrase()
                    && erhua::is_productive_erhua_at(
                        &flat_chars,
                        fi,
                        is_dict_word_initial_er,
                        &words[w_idx].pos,
                    )))
        {
            let tok = &mut words[w_idx].tokens[t_idx];
            tok.is_erhua = true;
            tok.syl = make_erhua_syllable();
            tok.lexical_tone = 5;
            tok.source = ResolutionSource::ContextRule;
        }
    }

    apply_industry_and_redup_xing(&flat_chars, &flat_map, words, jieba);
    apply_zhe_context_rules(&flat_chars, &flat_map, words);
    apply_dan_context_rules(&flat_chars, &flat_map, words);
    apply_kong_rules(words);
    apply_polyphone_words(&flat_chars, &flat_map, words, jieba, lexicon);

    for (fi, &(w_idx, t_idx)) in flat_map.iter().enumerate() {
        if let Some(py) = counted_xing(&flat_chars, fi, jieba) {
            let tok = &mut words[w_idx].tokens[t_idx];
            set_pinyin(tok, py);
            tok.source = ResolutionSource::FixedSpan;
        }
    }
}

/// `polyphone_words.txt`, kept from matching across the words the segmenter found: `上当` is not in
/// `马上|当面`. Only words the dictionary knows count, the segmenter also makes up `里种`.
fn apply_polyphone_words(
    chars: &[char],
    flat_map: &[(usize, usize)],
    words: &mut [WordUnit],
    jieba: &Jieba,
    lexicon: &Lexicon,
) {
    let table = PolyphoneWords::get();
    // Word limits and whether the dictionary knows the word. A made-up word (`慎重考虑`) is cut again into known ones.
    let mut extents: Vec<(usize, usize, bool)> = Vec::with_capacity(chars.len());
    let mut add = |len: usize, known: bool| {
        let start = extents.len();
        extents.extend(std::iter::repeat_n((start, start + len, known), len));
    };
    let mut rest = chars;
    for word in words.iter() {
        let (own, after) = rest.split_at(word.tokens.len());
        rest = after;
        let text: String = own.iter().collect();
        if jieba.has_word(&text) || own.len() < 3 {
            add(own.len(), jieba.has_word(&text));
        } else {
            for piece in jieba.cut(&text, false) {
                add(piece.word.chars().count(), jieba.has_word(piece.word));
            }
        }
    }
    for (at, &(w_idx, t_idx)) in flat_map.iter().enumerate() {
        if words[w_idx].tokens[t_idx].source == ResolutionSource::FixedSpan {
            continue;
        }
        let extent = |i: usize| (extents[i].0, extents[i].1);
        let known = |i: usize| extents[i].2;
        let accept = |core: Core, guess: bool| {
            let own = extent(at);
            let contains_core = own.0 <= core.start && core.end <= own.1;
            if own != (core.start, core.end) && (own.0 < core.start || core.end < own.1) && known(at) {
                // `动画片儿` holds `片儿`, but `慎重考虑` holds no `重考`. The dictionary's reading of the
                // longer word goes first.
                let word = |a: usize, b: usize| jieba.has_word(&chars[a..b].iter().collect::<String>());
                let across = own.0 < core.start
                    && core.end < own.1
                    && word(core.start - 1, core.start + 1)
                    && word(core.end - 1, core.end + 1);
                return contains_core
                    && !across
                    && (guess || core.end - core.start > 1)
                    && !lexicon.is_known_phrase(&chars[own.0..own.1].iter().collect::<String>());
            }
            let cuts_start = core.start_fixed && extent(core.start).0 < core.start && known(core.start);
            let mut cuts_end = core.end_fixed && extent(core.end - 1).1 > core.end && known(core.end - 1);
            let glued_to_trailing_suffix = cuts_end
                && !cuts_start
                && core.end - core.start >= 2
                && !(extent(core.start) == (core.start, core.start + 1)
                    && "着了过的地得".contains(chars[core.start]))
                && {
                    let tail_ext = extent(core.end - 1);
                    tail_ext.0 + 1 == core.end
                        && tail_ext.1 == core.end + 1
                        && "上下里中内外前后边旁的了着过儿们".contains(chars[core.end])
                }
                && {
                    let core_str: String = chars[core.start..core.end].iter().collect();
                    jieba.has_word(&core_str) || lexicon.has_phrase(&core_str)
                };
            if glued_to_trailing_suffix {
                cuts_end = false;
            }
            !cuts_start && !cuts_end
        };
        if let Some(reading) = table.reading(chars, at, accept) {
            let tok = &mut words[w_idx].tokens[t_idx];
            if reading.guess && tok.source != ResolutionSource::SingleCharFallback {
                continue;
            }
            if !matches!(
                tok.source,
                ResolutionSource::LexiconPhrase | ResolutionSource::KnownDefaultPhrase
            ) || tok.syl != reading.syl
            {
                tok.source = ResolutionSource::ContextRule;
            }
            tok.lexical_tone = reading.syl.tone;
            tok.syl = reading.syl.clone();
            if !reading.guess {
                tok.settled = true;
            }
        }
    }
}

const XING_VERB_PREFIXES: &str = "执进推实举发运通出步飞航流盛并先强自另随同游巡潜远送践履奉施";
const DIAN_ZHE_ASPECT_FOLLOWERS: &str = "头名数菜指脚";
const DAN_VERB_FOLLOWERS: &str = "心忧任当保负待搁惊责承着起";
const DAN_VERB_PREFIXES: &str = "承负分共";

fn is_counted_people_party(prev1: char, after: &[char]) -> bool {
    let next1 = after.first().copied().unwrap_or('\0');
    prev1 == '一' && (next1 == '人' || (is_number_char(next1) && after.get(1) == Some(&'人')))
}

fn starts_xing_word(chars: &[char], at: usize, jieba: &Jieba) -> bool {
    let after = &chars[at + 1..];
    let next = after.first().copied().unwrap_or('\0');
    if "动为程李政使走驶踪径贿骗凶医善礼军囊装销刺窃权省宫者人".contains(next) {
        return true;
    }
    if matches!(
        after.get(..2),
        Some(['不', '通' | '行']) | Some(['得', '通']) | Some(['车', '道'])
    ) {
        return true;
    }
    let word = |n: usize| {
        after.len() >= n && jieba.has_word(&chars[at..=at + n].iter().collect::<String>())
    };
    !matches!(
        next,
        '\0' | '行' | '业' | '当' | '家' | '话' | '规' | '情' | '列' | '距' | '首' | '尾' | '内'
            | '里' | '中' | '间' | '长' | '员' | '市' | '货' | '头' | '会' | '礼'
    ) && (word(1) || word(2))
}

fn apply_industry_and_redup_xing(
    chars: &[char],
    flat_map: &[(usize, usize)],
    words: &mut [WordUnit],
    jieba: &Jieba,
) {
    let n = chars.len();
    for fi in 0..n {
        if chars[fi] != '行' {
            continue;
        }
        let (w_idx, t_idx) = flat_map[fi];
        if words[w_idx].tokens[t_idx].is_locked_phrase() {
            continue;
        }
        let prev1 = if fi >= 1 { chars[fi - 1] } else { '\0' };
        let prev2 = if fi >= 2 { chars[fi - 2] } else { '\0' };
        let after = &chars[fi + 1..];
        let next1 = after.first().copied().unwrap_or('\0');

        if is_counted_people_party(prev1, after) || starts_xing_word(chars, fi, jieba) {
            continue;
        }

        let trade_verb_prev1 = "干做入转改隔跨各本外内".contains(prev1);
        let trade_verb_num = matches!(prev1, '一' | '这' | '那' | '哪')
            && "干做入转改隔跨爱精懂".contains(prev2);
        let trade_dem_pred = matches!(prev1, '这' | '那' | '哪')
            && next1 != '\0'
            && !"吗吧啊呢么了".contains(next1)
            && (matches!(
                next1,
                '里' | '内' | '中' | '的' | '很' | '太' | '真' | '挺' | '最' | '都' | '也'
                    | '就' | '好' | '难' | '赚' | '挣' | '吃' | '火' | '卷' | '水' | '门'
            ) || matches!(
                after.get(..2),
                Some(['不', '好' | '容' | '赚' | '挣' | '太' | '算' | '简' | '轻'])
            ));

        if trade_verb_prev1 || trade_verb_num || trade_dem_pred {
            set_pinyin(&mut words[w_idx].tokens[t_idx], "hang2");
            continue;
        }

        if prev1 == '一' && prev2 == '行' && fi >= 5 && chars[fi - 3] == '行' && chars[fi - 4] == '一' {
            set_pinyin(&mut words[w_idx].tokens[t_idx], "hang2");
        }
    }

    for fi in 0..n.saturating_sub(1) {
        if chars[fi] != '行' || chars[fi + 1] != '行' {
            continue;
        }
        let (w0, t0) = flat_map[fi];
        let (w1, t1) = flat_map[fi + 1];
        if words[w0].tokens[t0].is_locked_phrase() || words[w1].tokens[t1].is_locked_phrase() {
            continue;
        }
        let prev1 = if fi >= 1 { chars[fi - 1] } else { '\0' };
        let prev2 = if fi >= 2 { chars[fi - 2] } else { '\0' };
        let next2 = chars.get(fi + 2).copied().unwrap_or('\0');

        if XING_VERB_PREFIXES.contains(prev1) {
            continue;
        }
        if prev1 == '一' && "干做入转改隔跨爱".contains(prev2) {
            continue;
        }
        if next2 == '好' || next2 == '行' || starts_xing_word(chars, fi + 1, jieba) {
            continue;
        }
        let redup_trade_or_line = "出都有皆各尽全能会是字诗词句泪树柳白代文数".contains(next2)
            || (prev1 == '一' && next2 == '的');
        if redup_trade_or_line {
            set_pinyin(&mut words[w0].tokens[t0], "hang2");
            set_pinyin(&mut words[w1].tokens[t1], "hang2");
        }
    }
}

fn apply_zhe_context_rules(
    chars: &[char],
    flat_map: &[(usize, usize)],
    words: &mut [WordUnit],
) {
    let n = chars.len();
    for fi in 1..n {
        if chars[fi] != '着' {
            continue;
        }
        let prev = chars[fi - 1];
        let next = chars.get(fi + 1).copied().unwrap_or('\0');
        let (w_idx, t_idx) = flat_map[fi];
        match prev {
            '引' if next == '火' => set_pinyin(&mut words[w_idx].tokens[t_idx], "zhao2"),
            '蒙' if next == '\0'
                || (next == '了' && chars.get(fi + 2).copied().unwrap_or('\0') == '\0') =>
            {
                let (pw, pt) = flat_map[fi - 1];
                set_pinyin(&mut words[pw].tokens[pt], "meng1");
                set_pinyin(&mut words[w_idx].tokens[t_idx], "zhao2");
            }
            '熏' if next == '了' || next == '\0' => {
                set_pinyin(&mut words[w_idx].tokens[t_idx], "zhao2");
            }
            '点' if DIAN_ZHE_ASPECT_FOLLOWERS.contains(next) => {
                set_pinyin(&mut words[w_idx].tokens[t_idx], "zhe5");
            }
            _ => {}
        }
    }
}

fn apply_dan_context_rules(
    chars: &[char],
    flat_map: &[(usize, usize)],
    words: &mut [WordUnit],
) {
    let n = chars.len();
    for fi in 0..n {
        if chars[fi] != '担' {
            continue;
        }
        let (w_idx, t_idx) = flat_map[fi];
        if words[w_idx].tokens[t_idx].is_locked_phrase() {
            continue;
        }
        let prev1 = if fi >= 1 { chars[fi - 1] } else { '\0' };
        let prev2 = if fi >= 2 { chars[fi - 2] } else { '\0' };
        let next1 = chars.get(fi + 1).copied().unwrap_or('\0');

        if DAN_VERB_FOLLOWERS.contains(next1) || DAN_VERB_PREFIXES.contains(prev1) {
            continue;
        }

        let is_erhua_load = next1 == '儿';
        let is_classifier_load = "一二两三四五六七八九十百千万几半整满这那每".contains(prev1);
        let is_direct_verb_obj = "挑扛歇放卸压顶接换卖买称装重轻空".contains(prev1);
        let is_aspect_verb_obj =
            "着了下去起稳好".contains(prev1) && "挑扛歇放卸压顶接换".contains(prev2);

        if is_erhua_load || is_classifier_load || is_direct_verb_obj || is_aspect_verb_obj {
            set_pinyin(&mut words[w_idx].tokens[t_idx], "dan4");
        }
    }
}

fn is_kong1_right_char(ch: char) -> bool {
    "气间调中军手前想虚洞谈话壳心降袭运战域姐港难管乘投旷灵寂荡翻转集腔仓城穴口欢腹瓶碗杯车箱盒".contains(ch)
}

fn is_kong1_left_char(ch: char) -> bool {
    "天航太真高低夜星晴领防升凌悬架镂掏清卖做买凭横长碧半上下虚时落扑看扫洗放排净全".contains(ch)
}

/// Word-boundary-safe disambiguation for `空` (`kong4` free-time/gap compounds vs `kong1` air/space/empty
/// compounds). Marks unambiguous dictionary compounds as `FixedSpan` so noisy neural predictions cannot
/// flip intact `有空`/`得空`/`空余`/`空档` to `kong1` or flip `没空气`/`空地导弹` to `kong4`.
fn apply_kong_rules(words: &mut [WordUnit]) {
    if !words
        .iter()
        .any(|w| !w.is_pre_phonemized && w.surface.contains('空'))
    {
        return;
    }

    let n = words.len();
    let meta: Vec<(String, String)> = words
        .iter()
        .map(|w| (w.surface.clone(), w.pos.clone()))
        .collect();

    for i in 0..n {
        if words[i].is_pre_phonemized || !meta[i].0.contains('空') {
            continue;
        }
        let surf = meta[i].0.as_str();
        let prev = if i > 0 { meta[i - 1].0.as_str() } else { "" };
        let prev2 = if i > 1 { meta[i - 2].0.as_str() } else { "" };
        let next = if i + 1 < n { meta[i + 1].0.as_str() } else { "" };
        let next_pos = if i + 1 < n { meta[i + 1].1.as_str() } else { "" };
        let wlen = words[i].tokens.len();
        let next_allows_kong4 = next.is_empty()
            || matches!(
                next,
                "儿" | "吗" | "呢" | "了" | "吧" | "啊" | "嘛" | "去" | "来" | "一起" | "再"
                    | "就" | "的话"
            )
            || matches!(next_pos, "v" | "vn" | "d" | "y" | "c");

        for t_idx in 0..wlen {
            if words[i].tokens[t_idx].ch != '空' {
                continue;
            }
            if words[i].tokens[t_idx].no_sandhi
                || words[i].tokens[t_idx].source == ResolutionSource::FixedSpan
            {
                continue;
            }

            let resolved: Option<&'static str> = if wlen >= 2 {
                let prev_in_word = if t_idx > 0 {
                    Some(words[i].tokens[t_idx - 1].ch)
                } else {
                    None
                };
                let next_in_word = words[i].tokens.get(t_idx + 1).map(|t| t.ch);

                let is_air_ground_kongdi = (surf == "空地"
                    && matches!(
                        next,
                        "导弹" | "一体" | "协同" | "作战" | "联合" | "通信" | "雷达" | "射击"
                            | "攻击" | "制导" | "武器"
                    ))
                    || (surf.starts_with("空地") && surf != "空地" && surf != "空地儿");

                let is_tengkong_soar = (surf == "腾空"
                    && next
                        .chars()
                        .next()
                        .is_some_and(|c| matches!(c, '而' | '跃' | '飞' | '升')))
                    || matches!(surf, "腾空而起" | "腾空跃起");

                let is_kongkong = matches!(surf, "空空" | "两手空空" | "空空如也" | "空空荡荡");

                if is_air_ground_kongdi || is_tengkong_soar || is_kongkong {
                    Some("kong1")
                } else if matches!(
                    surf,
                    "有空"
                        | "没空"
                        | "抽空"
                        | "得空"
                        | "填空"
                        | "留空"
                        | "补空"
                        | "趁空"
                        | "偷空"
                        | "拨空"
                        | "借空"
                        | "挤空"
                        | "没有空"
                        | "哪有空"
                        | "哪儿有空"
                        | "有空儿"
                        | "没空儿"
                        | "抽空儿"
                        | "得空儿"
                        | "空儿"
                        | "抽空来"
                        | "有空来"
                        | "抽空去"
                        | "有空去"
                        | "空闲"
                        | "空余"
                        | "空缺"
                        | "空隙"
                        | "空档"
                        | "空当"
                        | "空档儿"
                        | "空当儿"
                        | "空位"
                        | "空位子"
                        | "空白"
                        | "空白处"
                        | "空房"
                        | "空房间"
                        | "空格"
                        | "空格键"
                        | "空额"
                        | "空名额"
                        | "空子"
                        | "钻空子"
                        | "找空子"
                        | "空地"
                        | "空地儿"
                ) || (next_allows_kong4
                    && (matches!(
                        surf,
                        "抽个空" | "留个空" | "填个空" | "腾个空" | "补个空" | "找个空"
                    ) || (surf == "个空"
                        && matches!(
                            prev,
                            "抽" | "留" | "填" | "腾" | "补" | "找" | "有" | "没" | "没有"
                                | "有没有"
                        ))))
                    || (surf == "空管"
                        && matches!(prev, "有" | "没" | "没有" | "有没有" | "哪有")
                        && ((prev == "有" && matches!(prev2, "哪" | "哪儿" | "哪里" | "谁"))
                            || matches!(
                                next,
                                "这些" | "那些" | "这事" | "那事" | "闲事" | "别人" | "你" | "他"
                                    | "她" | "他们" | "我们" | "咱们"
                            )))
                    || (matches!(surf, "空来" | "空去")
                        && matches!(
                            prev,
                            "抽" | "留" | "填" | "腾" | "抽个" | "留个" | "填个" | "腾个"
                                | "有" | "没" | "没有" | "有没有" | "个"
                        ))
                {
                    Some("kong4")
                } else if next_in_word.is_some_and(is_kong1_right_char)
                    || prev_in_word.is_some_and(is_kong1_left_char)
                {
                    Some("kong1")
                } else {
                    None
                }
            } else {
                // Standalone 1-char word `空`: guard against split `kong1` compounds and noun modifiers on the right.
                let next_starts_kong1 = next
                    .chars()
                    .next()
                    .is_some_and(|c| is_kong1_right_char(c) || matches!(c, '肚' | '着'));
                if next_starts_kong1 || !next_allows_kong4 {
                    None
                } else {
                    let prev_glued_v_ge = matches!(
                        prev,
                        "填个" | "留个" | "抽个" | "腾个" | "补个" | "找个" | "没个" | "有个"
                            | "抽不出" | "腾不出" | "挤不出" | "找不出"
                    );
                    let prev_split_v_ge = matches!(prev, "个" | "一个")
                        && matches!(
                            prev2,
                            "有" | "没" | "没有" | "有没有" | "抽" | "得" | "填" | "留" | "补"
                                | "腾" | "找" | "抽出" | "腾出" | "留出" | "挤出" | "拨出"
                        );
                    let prev_direct_v = matches!(
                        prev,
                        "有没有" | "没有" | "哪有" | "哪儿有" | "有" | "没" | "抽" | "得" | "填"
                            | "留" | "补" | "腾" | "趁" | "偷" | "拨" | "借" | "挤"
                    );
                    if prev_glued_v_ge || prev_split_v_ge || prev_direct_v {
                        Some("kong4")
                    } else {
                        None
                    }
                }
            };

            if let Some(py) = resolved {
                let tok = &mut words[i].tokens[t_idx];
                set_pinyin(tok, py);
                tok.source = ResolutionSource::FixedSpan;
            }
        }
    }
}

fn is_number_char(c: char) -> bool {
    "一二两三四五六七八九十百千几数余多".contains(c)
}

/// Reading of `行` at `at` where the characters around it settle it: `一行人` / `一行五人` (xing2),
/// `第一行` / `两行` / `每行` / `一行字` (hang2). `None` leaves it to the other rules and the model.
fn counted_xing(chars: &[char], at: usize, jieba: &Jieba) -> Option<&'static str> {
    if chars[at] != '行' || at == 0 {
        return None;
    }
    let after = &chars[at + 1..];
    let next = after.first().copied().unwrap_or('\0');
    let number = after.iter().take_while(|&&c| is_number_char(c)).count();
    let counted = after.get(number).copied().unwrap_or('\0');
    let before = if at >= 2 { chars[at - 2] } else { '\0' };
    let line = "队列字诗词句泪树柳雁".contains(next)
        || matches!(
            after.get(..2),
            Some(['代', '码'] | ['文', '字' | '本'] | ['数', '据'] | ['眼' | '热' | '清', '泪'] | ['白', '鹭'] | ['大', '雁'])
                | Some(['小' | '大' | '白' | '黑' | '红', '字'] | ['小', '诗'] | ['脚', '印'] | ['足', '迹'])
        )
        || (after.len() >= 2
            && "长短大小新旧高矮粗细整直斜横竖密稀宽窄齐乱黑白红蓝绿黄青金银鲜清热冷孤双".contains(next)
            && "队列字树柳泪脚足灯房屋车兵马雁鹤诗词句文书码数花草竹松柏杨椅桌楼".contains(after[1]))
        || (after.len() >= 4
            && after[2] == '的'
            && "队列字树柳人泪脚足灯房屋车兵马雁花草竹松柏".contains(after[3]));
    let row_verb_before = at >= 3
        && "排站列写空隔换占多少删加留画印".contains(chars[at - 3])
        && "了成着过好出下起".contains(before);
    if chars[at - 1] == '一' && (counted == '人' || (number > 0 && matches!(counted, '名' | '位'))) {
        return Some("xing2");
    }
    if matches!(after.get(..2), Some(['不' | '得', '通'])) {
        return Some("xing2");
    }
    // `这一行动`, `十二行省`, `这一行不通`: `行` begins a word of its own. Asked of the dictionary, because the
    // segmenter also makes up `行写`. The characters listed follow a line far more often than they form that word.
    if !line && !"前内尾间空时同数点会包将至相".contains(next) {
        let word = |n: usize| after.len() >= n && jieba.has_word(&chars[at..=at + n].iter().collect::<String>());
        if word(1) || word(2) {
            return None;
        }
    }
    match chars[at - 1] {
        '一' if line || row_verb_before || "第后上下前同每这那哪另换空".contains(before) => Some("hang2"),
        // `周三行吗`, the `五行` of the elements and `每行一步` are not lines.
        '五' if line || before == '第' || is_number_char(before) => Some("hang2"),
        '五' => Some("xing2"),
        '二' | '三' | '四' | '六' if "周期拜初".contains(before) => Some("xing2"),
        '两' | '几' => Some("hang2"),
        // `选二行了`, `十行吗`: may be "will do".
        '二' | '三' | '四' | '六' | '七' | '八' | '九' | '十' if line || !"吗不得吧呢么啊了".contains(next) => Some("hang2"),
        '每' if !(number > 0 && "步里公米".contains(counted)) => Some("hang2"),
        _ => None,
    }
}

fn set_pinyin(tok: &mut CharToken, py: &str) {
    if let Some(parsed) = parse_pinyin(py) {
        tok.lexical_tone = parsed.tone;
        tok.syl = parsed;
        tok.source = ResolutionSource::ContextRule;
    }
}

fn is_numeral_or_det(surface: &str, pos: &str) -> bool {
    if matches!(pos, "m" | "mq") {
        return true;
    }
    matches!(
        surface,
        "一" | "二"
            | "两"
            | "三"
            | "四"
            | "五"
            | "六"
            | "七"
            | "八"
            | "九"
            | "十"
            | "几"
            | "这"
            | "那"
            | "每"
            | "半"
            | "多"
            | "数"
            | "多少"
            | "百"
            | "千"
            | "万"
    )
}

fn is_line_row_noun(surface: &str) -> bool {
    let first = surface.chars().next().unwrap_or('\0');
    matches!(
        first,
        '字' | '诗' | '词' | '句' | '文' | '书' | '泪' | '树' | '柳' | '雁' | '白' | '代' | '数' | '表' | '列' | '话' | '小' | '大' | '红' | '黑' | '墨'
    ) || matches!(surface, "代码" | "文字" | "数据" | "数字" | "表格" | "列表" | "眼泪" | "热泪" | "白鹭" | "大雁" | "杨柳")
}

fn is_bei_carry_next(next_surface: &str) -> bool {
    matches!(
        next_surface,
        "着" | "起" | "起来" | "上" | "下" | "下来" | "回" | "回来" | "回去" | "走" | "进"
            | "出" | "过" | "过去" | "过来" | "动" | "不动" | "得动" | "包" | "书包" | "水杯"
            | "水壶" | "背包" | "行李" | "行囊" | "包袱" | "东西" | "孩子" | "娃" | "小孩"
            | "宝宝" | "老人" | "锅" | "黑锅" | "枪" | "剑" | "琴" | "柴" | "筐" | "篓"
            | "袋" | "箱" | "债" | "重担"
    ) || next_surface.ends_with('包')
        || next_surface.ends_with('杯')
        || next_surface.ends_with('壶')
        || next_surface.ends_with('筐')
        || next_surface.ends_with('篓')
        || next_surface.ends_with('箱')
        || next_surface.ends_with('袋')
}

fn listed(list: &str, word: &str) -> bool {
    list.split_whitespace().any(|w| w == word)
}

/// `相似地，`, `安静地、`: the words before a clause-final `地` make an adverb. `干旱地`, `一片安静地` do not.
fn ends_adverb(before: &[(String, String)]) -> bool {
    const ADVERBS: &str = "相似 类似 相反 相对 相应 同样 奇怪 安静 如此";
    const LAND: &str = "干旱 潮湿 肥沃 贫瘠 开阔 空旷 平坦 低洼 偏远 贫困 宜居";
    let Some((word, pos)) = before.last() else {
        return false;
    };
    let attributive = before.len() > 1 && matches!(before[before.len() - 2].1.as_str(), "m" | "q" | "u" | "uj");
    let adverbial = matches!(pos.as_str(), "a" | "ad" | "an" | "d" | "z" | "i" | "l" | "b" | "o");
    word.chars().count() > 1 && !listed(LAND, word) && (listed(ADVERBS, word) || adverbial && !attributive)
}

/// `摘 | 得 | 金牌`: a verb of getting whose `得` is no particle. `赢得很漂亮` is the exception.
fn is_getting(verb: &str, next: &str) -> bool {
    "拼摘征占夺赢取获购揽博搏觅谋求寻争斩赚换捞深愿喜".contains(verb)
        && !next.starts_with(['很', '太', '更', '不', '这', '那', '比', '非', '挺', '真', '多', '面', '盆', '过', '起', '到', '上', '出'])
}

/// Characters whose reading as a surname (百家姓) is not their usual one.
fn surname_reading(ch: char) -> Option<&'static str> {
    Some(match ch {
        '曾' => "zeng1",
        '单' => "shan4",
        '解' => "xie4",
        '仇' => "qiu2",
        '查' => "zha1",
        '区' => "ou1",
        '朴' => "piao2",
        '任' => "ren2",
        '盖' => "ge3",
        '葛' => "ge3",
        '纪' => "ji3",
        '宁' => "ning4",
        '缪' => "miao4",
        '肖' => "xiao1",
        '翟' => "zhai2",
        '覃' => "qin2",
        '隗' => "wei3",
        _ => return None,
    })
}

fn apply_name_readings(word: &mut WordUnit, jieba: &Jieba, next_pos: &str) {
    const SURNAMES: &str = "王李张刘陈杨赵黄周吴徐孙胡朱高林何郭马罗梁宋郑谢韩唐冯于董萧程曹袁邓许傅沈曾彭吕苏卢蒋蔡贾丁魏薛叶阎余潘杜戴夏钟汪田\
        任姜范方石姚谭廖邹熊金陆郝孔白崔康毛邱秦江史顾侯邵孟龙万段雷钱汤尹黎易常武乔贺赖龚文柳仇葛朴缪覃";
    const CENG_ADV_SECOND: &str = "经在是有被任于以与为对向用获称说做去来到见问想写把让使因将由从跟同和出进上下带找打发当教演唱拍画读看听买卖借送给试效名亲大屡多次再又更复连未不没";
    let len = word.tokens.len();
    let tagged = word.pos == "nr";
    if !tagged && (word.pos != "x" || jieba.has_word(&word.surface))
        || word.tokens[0].is_locked_phrase()
        || word.tokens[0].source == ResolutionSource::KnownDefaultPhrase
    {
        return;
    }
    let first = word.tokens[0].ch;
    let ceng_adverb_word = first == '曾' && len >= 2 && CENG_ADV_SECOND.contains(word.tokens[1].ch);
    let len_ok = (2..=3).contains(&len)
        || (len == 4
            && first == '曾'
            && !jieba.has_word(&word.surface)
            && "则也都就还却又已称说在向对将把被与和为的了".contains(word.tokens[3].ch));
    if len_ok && !ceng_adverb_word && (tagged || "曾葛仇朴缪覃".contains(first)) {
        if let Some(py) = surname_reading(first) {
            set_pinyin(&mut word.tokens[0], py);
        }
    }
    const COMPOUND_SURNAMES: &[&str] = &[
        "司马", "欧阳", "上官", "诸葛", "皇甫", "东方", "令狐", "慕容", "公孙", "司徒", "司空",
        "宇文", "长孙", "夏侯", "太史", "端木", "轩辕", "独孤", "南宫", "西门", "百里",
    ];
    let has_compound_surname = len == 3
        && COMPOUND_SURNAMES
            .iter()
            .any(|cs| word.surface.starts_with(cs));
    if !(2..=3).contains(&len) || (!SURNAMES.contains(first) && !has_compound_surname) {
        return;
    }
    let followed_by_predicate = matches!(next_pos, "v" | "vn" | "vd" | "vq" | "p" | "d");
    for (at, tok) in word.tokens.iter_mut().enumerate().skip(1) {
        let py = match tok.ch {
            '少' if len == 3 && at == 1 => "shao4",
            '冠' if len == 3 => "guan4",
            '子' if len == 3 && (at == 1 || tagged) => "zi3",
            '覃' => "tan2",
            '曾' if !(len == 2 && at == 1 && followed_by_predicate) => "zeng1",
            _ => continue,
        };
        if !tok.is_locked_phrase() {
            set_pinyin(tok, py);
        }
    }
}

/// `为` before a noun phrase: a preposition when that phrase leads up to a verb (`为她做饭`) and a verb of its own
/// when nothing follows (`为一座城市`) or when it completes another verb (`提升为少校`).
fn wei_is_preposition(
    before: Option<&(String, String)>,
    before_is_clause_start: bool,
    after: &[(String, String)],
) -> bool {
    /// Verbs that a phrase with `为` may follow. After any other verb `为` is its complement (`提升为`).
    const BEFORE_PREPOSITION: &str = "愿意 决定 开始 继续 努力 能 能够 会 要 想 可以 可 应该 必须 打算 准备 来 去 负责 专门 \
        致力 致力于 希望 在 有 请 让 使 需要 不能 不会 不要 敢 肯 得 乐意 喜欢 忙 忙着 用来 用于 没有 值得 不惜 试图 持续 坚持 争取 \
        愿 计划 拟 旨在 特地 特意 同意 拒绝 承诺 答应 感谢 设法 帮忙 不愿 甘愿 值 曾 忙于 赶来 有望 联手 联合 携手 共同 一起";
    /// What `为` says something about: `原因为…`, `最低为…`.
    const NAMES_A_VALUE: &str = "分别 均 各 多 即 皆 亦 应 则 实 乃 颇 甚 尤 最 极 广 深 同 最低 最高 最大 最小 最多 最少 主要 仅 约 原因 幅度 目的 目标 业务 现金流 \
        资产 净资产 时间 地点 价格 名称 对象 内容 主题 方式 温度 面积 人口 长度 高度 宽度 全长 前身 全称 简称 期限 比例 标准 单位 \
        总部 颜色 特点 特征 性质 结果 身份 职业 图片 图 字 号 名 本名 原名 别名 曾用名 译名 英文名 中文名 拉丁名 学名 首都 治所 县治 州治 郡治 府治 代表 作者 人数 总数 数量 重量 顺序 处 所在地 收入 平均价格 \
        所属 归属 隶属 现址 原址 旧址 地址 位置 坐标 海拔 流域 支流 干流 源头 河口 时区 地形 植被 土壤 \
        月台 站台 车站 线路 方向 入口 出口 主体 部分 型号 编号 代码 状态 级别 等级 类别 类型 结构 形式 模式 品种 规格 材质 口味 风格";
    /// Done for somebody, also inside a modifier: `为他做的事`.
    const FOR_SOMEBODY: &str = "做 做出 作出 作 提供 带来 贡献 准备 设计 制作 服务 写 打造 建造 创造 赢得 争取 迎来 庆生 效力 买 送 加油 \
        付出 牺牲 担忧 担心 感到 骄傲 高兴 辩护 代言 配音 拍摄 定制 举办 解决 筹集 奠定 树立 争光 注入 增添 带 带去 埋单 买单 操心 祈祷 \
        欢呼 鼓掌 喝彩 伴奏 治病 看病 治疗 奋斗 保驾护航 送行 把关 着想 考虑 浪费 贡献力量 保留 开辟 指明 获得 送上 奉上 祈福 送去 保驾 说话 撑腰";
    /// The last character of a verb that takes `为` as its complement, when the segmenter glued it to more.
    const TAKES_WEI: &str = "设定改变列称判分划标译选评封换缩减扩增视作转成名展演化归拆融凝折现示明解括结纳简原建造铸塑誉命诊鉴认算计任举拜授立升晋贬降尊奉号谥推";
    const NOUN_SUFFIXES_MIS_TAGGED_V: &str = "科属种门纲目员者馆院校厂店局署司省市县区镇乡村岛山河湖海湾港街桥塔寺庙宫殿城堡园林站网报刊社州府郡朝代";
    let is_verb = |w: &(String, String)| {
        matches!(w.1.as_str(), "v" | "vd" | "vg" | "vq")
            && !matches!(w.0.as_str(), "选手" | "属下" | "成员" | "代表" | "委员" | "角色" | "作品" | "产品")
            && !(w.0.chars().count() >= 2
                && w.0.ends_with(|c| NOUN_SUFFIXES_MIS_TAGGED_V.contains(c)))
    };
    let Some(first) = after.first() else { return false };
    let for_somebody = after.iter().skip(1).take(8).any(|w| listed(FOR_SOMEBODY, &w.0));
    let for_somebody_direct = after
        .iter()
        .enumerate()
        .skip(1)
        .take(8)
        .take_while(|(_, w)| w.0 != "为")
        .any(|(k, w)| {
            listed(FOR_SOMEBODY, &w.0)
                && !after.get(k + 1).is_some_and(|x| x.0 == "的" || x.0 == "之")
        });
    if let Some(before) = before {
        if before.0 == "是" {
            if !before_is_clause_start {
                return true;
            }
            let has_prep_cue = matches!(first.0.as_str(), "了" | "什么" | "何" | "啥" | "其")
                || for_somebody
                || is_verb(first)
                || matches!(first.1.as_str(), "vn" | "r")
                || after.iter().any(|w| w.0.starts_with('而'))
                || after.iter().skip(1).any(is_verb);
            return has_prep_cue;
        }
        if before.0 == "只" && first.0 != "负" && !matches!(first.1.as_str(), "m" | "mq") {
            return true;
        }
        if listed(NAMES_A_VALUE, &before.0)
            || matches!(
                before.0.as_str(),
                "委任" | "任命" | "聘任" | "选任" | "推举" | "选举" | "提名" | "追封" | "加封"
                    | "追授" | "册封" | "晋升" | "升任" | "改任" | "调任" | "出任" | "担任"
                    | "改名" | "命名" | "定名" | "更名"
            )
            || ((is_verb(before)
                || (matches!(before.1.as_str(), "x" | "vn")
                    && !for_somebody_direct
                    && !after.iter().any(|w| w.0.starts_with('而'))))
                && before.0.ends_with(|c| TAKES_WEI.contains(c)))
        {
            return false;
        }
    }
    if !for_somebody && before.is_some_and(|w| is_verb(w) && !listed(BEFORE_PREPOSITION, &w.0)) {
        return false;
    }
    if first.0 == "负" {
        return false;
    }
    let is_taxonomy_copula = after
        .iter()
        .take(4)
        .any(|w| w.0.ends_with(['科', '目', '纲', '门']) && w.0.chars().count() >= 2)
        && after.iter().take(6).any(|w| w.0 == "属" || w.0.ends_with('属'));
    if is_taxonomy_copula {
        return false;
    }
    // `为之奋斗` does it for something, `为之动容` is moved by it.
    if first.0 == "之" {
        const FOR_IT: &str = "奋斗 努力 坚持 付出 献身 牺牲 骄傲 自豪 服务 效力 拼搏 战斗 奔走 准备";
        return after.iter().skip(1).any(|w| listed(FOR_IT, &w.0));
    }
    if after.iter().any(|w| w.0.starts_with('而')) || for_somebody {
        return true;
    }
    if first.0 == "其"
        && after
            .iter()
            .skip(1)
            .any(|w| is_verb(w) || matches!(w.1.as_str(), "i" | "l" | "vn"))
    {
        return true;
    }
    // `为|我织|了` glues the verb to the pronoun.
    let glued = first.1 == "x"
        && first.0.starts_with(['我', '你', '您', '他', '她', '它', '谁'])
        && first.0.trim_end_matches('们').chars().count() > 1;
    let person = matches!(
        first.0.trim_end_matches('们'),
        "我" | "你" | "您" | "他" | "她" | "它" | "咱" | "谁" | "自己" | "大家" | "别人"
    );
    if glued || person && after.len() > 1 && !matches!(after[1].0.as_str(), "的" | "之" | "所") {
        return true;
    }
    let first_is_verb = is_verb(first) || matches!(first.1.as_str(), "d" | "ad") && after.get(1).is_some_and(is_verb);
    let for_someone = before.is_some_and(|w| matches!(w.1.as_str(), "r" | "nr"));
    if for_someone && after.len() > 1 && after.last().is_some_and(|w| w.1 == "vn") {
        return true;
    }
    if after.len() == 1 && !first_is_verb {
        return false;
    }
    // `为纪念这一盛会` at the start of a clause
    if before.is_none() && first.1 == "vn" && after.len() > 2 {
        return true;
    }
    // `为庆祝国庆` states a purpose.
    if first_is_verb && after.len() > 1 && (before.is_none() || !after.iter().any(|w| w.0 == "的" || w.0 == "之")) {
        return true;
    }
    after.iter().enumerate().skip(1).any(|(k, w)| {
        // A verb inside a modifier (`两军交战的地方`) does not count.
        is_verb(w) && !after[k + 1..].iter().take(4).any(|x| x.0 == "的" || x.0 == "之")
    })
}

/// Pure Mandarin grammar / POS disambiguation rules for common polyphones and structural particles.
fn apply_pos_polyphone_rules(words: &mut [WordUnit], jieba: &Jieba) {
    let n = words.len();
    let meta: Vec<(String, String)> = words
        .iter()
        .map(|w| (w.surface.clone(), w.pos.clone()))
        .collect();

    for i in 0..n {
        if words[i].is_pre_phonemized || words[i].tokens.is_empty() {
            continue;
        }
        let pos = meta[i].1.as_str();
        let prev_surface = if i > 0 { meta[i - 1].0.as_str() } else { "" };
        let prev_pos = if i > 0 { meta[i - 1].1.as_str() } else { "" };
        let next_surface = if i + 1 < n { meta[i + 1].0.as_str() } else { "" };
        let next_pos = if i + 1 < n { meta[i + 1].1.as_str() } else { "" };

        if words[i].tokens.len() == 1 {
            let tok = &mut words[i].tokens[0];
            if tok.is_locked_phrase() {
                continue;
            }
            if pos == "nr" {
                if let Some(py) = surname_reading(tok.ch) {
                    set_pinyin(tok, py);
                    continue;
                }
            }
            match tok.ch {
                '地' => {
                    // `宁波等地亦有`, `交战地在长江`, `住宅地块儿`, `注册地将转至` have the noun, which the tagger also marks `uv`.
                    const PLACE_NOUN_PREFIXES: &str = "注册 分布 发源 原产 出产 生产 制造 种植 养殖 栖息 居住 聚居 集散 交战 事发 案发 出发 目的 落脚 根据 殖民 所在 登记 户籍 出身 出生 生长 取景 拍摄 举办 承办 主办 办公 营业 经营 施工 试验 发射 着陆 停靠 中转 集合 集结 驻扎 安葬 埋葬 发掘 出土 发现 住宅 商业 工业 农业 建设";
                    let is_noun = matches!(prev_pos, "ns" | "nt" | "u")
                        || listed(PLACE_NOUN_PREFIXES, prev_surface)
                        || next_surface.is_empty() && !ends_adverb(&meta[..i])
                        || next_surface == "在" && !matches!(prev_pos, "a" | "ad" | "d" | "z" | "i" | "l")
                        || matches!(next_surface, "亦" | "有" | "为" | "是" | "也" | "的" | "和" | "与" | "及" | "之" | "由")
                        || next_surface.starts_with("铁路")
                        || next_surface.starts_with("块")
                        || next_surface.starts_with("检署")
                        || matches!(next_surface, "王" | "块" | "价" | "市" | "陷" | "段" | "皮" | "形" | "质" | "貌" | "主" | "产" | "基" | "堑")
                        || prev_surface.ends_with(['此', '价'])
                        || prev_surface.chars().count() == 1 && "拿买卖置征占圈贴供批租种扫拖落就绝空堕坠倒扑伏跪席坐卧躺踏踩离入出到赴抵".contains(prev_surface);
                    let tail: Vec<char> = prev_surface.chars().rev().take(2).collect();
                    let doubled = tail.len() == 2 && tail[0] == tail[1] && (prev_surface.chars().count() > 2 || !is_noun);
                    let abab_yi = i >= 2
                        && prev_surface.starts_with('一')
                        && meta[i - 2].0 == prev_surface
                        && prev_surface.chars().count() == 2;
                    if doubled || abab_yi || pos == "uv" && !is_noun
                        || (matches!(prev_pos, "a" | "ad" | "d" | "z" | "i" | "l" | "b" | "o")
                            && matches!(next_pos, "v" | "vn" | "vg" | "a" | "d" | "p" | "m")
                            && !is_noun)
                        || next_surface.is_empty() && ends_adverb(&meta[..i])
                    {
                        set_pinyin(tok, "de5");
                    } else if next_surface.is_empty() || is_noun {
                        set_pinyin(tok, "di4");
                    }
                }
                '得' => {
                    let is_modal_context = (i == 0
                        || matches!(
                            prev_pos,
                            "r" | "n" | "nr" | "ns" | "nt" | "nz" | "t" | "d" | "c"
                        ))
                        && matches!(
                            next_surface,
                            "赶紧"
                                | "马上"
                                | "立刻"
                                | "先"
                                | "快"
                                | "快点"
                                | "重新"
                                | "好好"
                                | "多"
                                | "早点"
                                | "抓紧"
                                | "亲自"
                                | "自己"
                                | "去"
                                | "来"
                                | "等"
                                | "看"
                                | "看看"
                                | "想"
                                | "想想"
                                | "说"
                                | "做"
                                | "走"
                                | "跑"
                                | "买"
                                | "学"
                                | "写"
                                | "找"
                                | "问"
                                | "用"
                                | "吃"
                                | "喝"
                                | "睡"
                                | "穿"
                                | "带"
                                | "算"
                                | "花"
                                | "要"
                                | "把"
                                | "给"
                                | "让"
                                | "靠"
                        ) || next_surface.starts_with("好好")
                            || next_surface.starts_with("赶紧")
                            || next_surface.starts_with("马上")
                            || next_surface.starts_with("快点")
                            || next_surface.starts_with("早点");
                    let after_subject = i == 0
                        || matches!(prev_pos, "r" | "t")
                        || (matches!(prev_pos, "nr" | "nrt") && matches!(next_pos, "v" | "p"))
                        || matches!(
                            prev_surface,
                            "还" | "也" | "就" | "都" | "只" | "总" | "又" | "可" | "必" | "非" | "那就" | "真的" | "必须" | "势必" | "依旧"
                                | "仍" | "仍然" | "至少" | "不过" | "迟早" | "早晚" | "起码" | "还是" | "恐怕" | "肯定" | "一定" | "最好" | "自然" | "怎么也"
                        );
                    let must = after_subject
                        && matches!(next_pos, "v" | "p" | "vn" | "vd" | "vq" | "d" | "l" | "r" | "z")
                        && !matches!(next_surface, "很" | "太" | "更" | "最" | "真" | "非常" | "多" | "不" | "其" | "之" | "此" | "彼");
                    if matches!(next_surface, "其" | "之") && (i == 0 || !matches!(prev_pos, "v" | "a")) {
                        set_pinyin(tok, "de2");
                    } else if is_modal_context || must {
                        set_pinyin(tok, "dei3");
                    } else if matches!(prev_surface, "再" | "又" | "各" | "共" | "曾" | "已" | "仅" | "独" | "先" | "连" | "终") && matches!(next_pos, "m" | "n")
                        || prev_pos == "n" && next_pos == "n" && prev_surface.chars().count() > 1
                        || (prev_surface.chars().count() == 1 && is_getting(prev_surface, next_surface))
                    {
                        // `再得一分`, `女方得零头`, `购 | 得`: to get
                        set_pinyin(tok, "de2");
                    } else if next_surface == "了" {
                        // `V + 得 + 了` potential complement (`跑得了`, `吃得了`, `忘得了`) keeps `de5`;
                        // otherwise `得了` (`得了脑瘤`, `得了冠军`, `得了感冒`) is verb `de2` + `le5`.
                        let is_v_de_liao = matches!(prev_pos, "v" | "vn" | "vg" | "a")
                            && !matches!(
                                prev_surface,
                                "是" | "有" | "会" | "能" | "要" | "可以" | "可能" | "应该" | "必须"
                            );
                        if is_v_de_liao {
                            set_pinyin(tok, "de5");
                        }
                    } else if pos == "ud"
                        || (matches!(prev_pos, "v" | "vn" | "vg" | "a" | "d")
                            && matches!(next_pos, "a" | "ad" | "d" | "v" | "z" | "r" | "m" | "b")
                            && !matches!(next_surface, "到" | "失" | "分" | "奖" | "主" | "力" | "意" | "体" | "当" | "罪" | "益" | "胜" | "手" | "名" | "利"))
                    {
                        set_pinyin(tok, "de5");
                    }
                }
                '过' => {
                    // `过了一年`, `回去过春节`: the verb itself, not the ending of another verb.
                    let is_verb = !matches!(prev_pos, "v" | "vn" | "vg" | "a" | "ad" | "vq" | "l" | "i")
                        && (i == 0 || matches!(prev_pos, "d" | "t" | "r" | "p" | "c" | "ns" | "nz"))
                        || matches!(
                            next_surface,
                            "春节" | "新年" | "年" | "夜" | "生日" | "节" | "马路" | "日子" | "圣诞节" | "圣诞" | "中秋" | "周末" | "头"
                        );
                    // `逃过追杀`, `快过预期`, `产量过一万`: past something, not in the past.
                    let beyond = prev_surface.chars().count() == 1 && "逃躲闯熬挺瞒骗错快多大小高强胜赛冲穿越跨掠绕闪翻渡涉驶飘走缓辗碾".contains(prev_surface)
                        || (prev_pos == "n"
                            && next_pos == "m"
                            && meta[i + 1..].iter().take(2).any(|w| w.1 == "m" && w.0.contains(['百', '千', '万', '亿', '半'])))
                        // `在河边上过一个黄昏`
                        || (matches!(prev_surface, "上" | "里" | "中" | "边" | "下") && i > 1 && matches!(meta[i - 2].1.as_str(), "s" | "ns" | "f"))
                        // `贵过面包`
                        || (prev_pos == "a" && matches!(next_pos, "n" | "r"))
                        || (next_surface.is_empty()
                            && (prev_surface == "一"
                                || (!matches!(prev_pos, "v" | "vn" | "vg" | "a")
                                    && prev_surface.ends_with([
                                        '车', '风', '雨', '马', '舟', '船', '帆', '雁', '鸟',
                                        '云', '水', '浪', '电', '光', '影', '声',
                                    ]))));
                    if is_verb || beyond {
                        set_pinyin(tok, "guo4");
                    } else if matches!(pos, "ug" | "u" | "ul")
                        || (matches!(prev_pos, "v" | "vn" | "vg" | "a")
                            && !matches!(next_surface, "去" | "来" | "年" | "程" | "度" | "分" | "头" | "关" | "节" | "渡" | "滤"))
                    {
                        set_pinyin(tok, "guo5");
                    }
                }
                '行' => {
                    if next_surface == "人" || next_surface.starts_with('人') {
                        set_pinyin(tok, "xing2");
                    } else if pos == "q"
                        || (is_numeral_or_det(prev_surface, prev_pos) && is_line_row_noun(next_surface))
                    {
                        set_pinyin(tok, "hang2");
                    }
                }
                '长' => {
                    if matches!(pos, "a" | "ad" | "an" | "d") {
                        set_pinyin(tok, "chang2");
                    } else if matches!(pos, "v" | "n" | "nr") {
                        set_pinyin(tok, "zhang3");
                    }
                }
                '重' => {
                    if pos == "d" {
                        set_pinyin(tok, "chong2");
                    }
                }
                '还' => {
                    if pos == "v" {
                        set_pinyin(tok, "huan2");
                    }
                }
                '为' => {
                    let is_cheng_x_wei = !matches!(next_surface, "了" | "什么" | "何" | "啥")
                        && (i.saturating_sub(5)..i).any(|k| {
                            let s = meta[k].0.as_str();
                            matches!(s, "称" | "称呼" | "视" | "奉" | "尊" | "誉" | "封" | "以")
                                || s.ends_with('称')
                        });
                    if is_cheng_x_wei || matches!(pos, "v" | "vn") {
                        set_pinyin(tok, "wei2");
                    } else if pos == "p" {
                        set_pinyin(
                            tok,
                            if wei_is_preposition(
                                i.checked_sub(1).map(|k| &meta[k]),
                                i == 1,
                                &meta[i + 1..],
                            ) {
                                "wei4"
                            } else {
                                "wei2"
                            },
                        );
                    }
                }
                '只' => {
                    if pos == "q" || is_numeral_or_det(prev_surface, prev_pos) {
                        set_pinyin(tok, "zhi1");
                    }
                }
                '种' => {
                    if pos == "v" {
                        set_pinyin(tok, "zhong4");
                    }
                }
                '数' => {
                    if pos == "v" {
                        set_pinyin(tok, "shu3");
                    }
                }
                '教' => {
                    if pos == "v" {
                        set_pinyin(tok, "jiao1");
                    }
                }
                '处' => {
                    if pos == "v" {
                        set_pinyin(tok, "chu3");
                    }
                }
                '中' => {
                    if pos == "v" {
                        set_pinyin(tok, "zhong4");
                    }
                }
                '似' => {
                    if next_surface != "的" {
                        set_pinyin(tok, "si4");
                    }
                }
                '干' => {
                    if pos == "a" {
                        set_pinyin(tok, "gan1");
                    }
                }
                '弹' => {
                    if pos == "v" {
                        set_pinyin(tok, "tan2");
                    }
                }
                '量' => {
                    if pos == "v" {
                        set_pinyin(tok, "liang2");
                    }
                }
                '切' => {
                    if pos == "v" {
                        set_pinyin(tok, "qie1");
                    }
                }
                '乐' => {
                    if matches!(next_surface, "器" | "队" | "团" | "曲" | "谱" | "章" | "声" | "手" | "师") {
                        set_pinyin(tok, "yue4");
                    }
                }
                '发' => {
                    if matches!(prev_surface, "头" | "白" | "黑" | "长" | "短" | "卷" | "秀" | "金" | "理" | "剪" | "染" | "烫") {
                        set_pinyin(tok, "fa4");
                    }
                }
                '都' => {
                    if matches!(pos, "n" | "ns") && matches!(prev_surface, "首" | "古" | "国" | "建" | "迁" | "定" | "帝" | "京" | "大") {
                        set_pinyin(tok, "du1");
                    }
                }
                '间' => {
                    if pos == "q" || pos == "f" {
                        set_pinyin(tok, "jian1");
                    }
                }
                '背' => {
                    if is_bei_carry_next(next_surface)
                        && !matches!(prev_surface, "后" | "手" | "脚" | "脊" | "违")
                    {
                        set_pinyin(tok, "bei1");
                    }
                }
                '觉' => {
                    if prev_surface == "睡" {
                        set_pinyin(tok, "jiao4");
                    }
                }
                '差' => {
                    if pos == "a" || matches!(next_surface, "不多" | "一点" | "一点儿" | "点" | "点儿" | "远") {
                        set_pinyin(tok, "cha4");
                    }
                }
                '好' => {
                    if matches!(pos, "a" | "d") {
                        set_pinyin(tok, "hao3");
                    }
                }
                '看' => {
                    if pos == "v" {
                        set_pinyin(tok, "kan4");
                    }
                }
                '朝' => {
                    if matches!(pos, "p" | "v") {
                        set_pinyin(tok, "chao2");
                    }
                }
                '将' => {
                    if matches!(pos, "d" | "p") {
                        set_pinyin(tok, "jiang1");
                    }
                }
                '当' => {
                    if matches!(pos, "p" | "t") {
                        set_pinyin(tok, "dang1");
                    }
                }
                '应' => {
                    if pos == "v" && matches!(next_surface, "该" | "当" | "运") {
                        set_pinyin(tok, "ying1");
                    }
                }
                '系' => {
                    if matches!(next_surface, "鞋带" | "领带" | "扣子" | "安全带" | "上" | "好" | "紧") {
                        set_pinyin(tok, "ji4");
                    }
                }
                '载' => {
                    if is_numeral_or_det(prev_surface, prev_pos) && prev_surface != "一" {
                        set_pinyin(tok, "zai3");
                    }
                }
                '正' => {
                    if next_surface == "月" {
                        set_pinyin(tok, "zheng1");
                    }
                }
                '盛' => {
                    if pos == "v" && matches!(next_surface, "饭" | "汤" | "水" | "满" | "一碗" | "出来") {
                        set_pinyin(tok, "cheng2");
                    }
                }
                '结' => {
                    if pos == "v" && matches!(next_surface, "果子" | "穗" | "籽" | "瓜") {
                        set_pinyin(tok, "jie1");
                    }
                }
                '调' => {
                    if pos == "v" && matches!(next_surface, "味" | "料" | "色" | "匀" | "好" | "高" | "低" | "大" | "小") {
                        set_pinyin(tok, "tiao2");
                    }
                }
                '少' => {
                    if matches!(pos, "a" | "d") {
                        set_pinyin(tok, "shao3");
                    }
                }
                '划' => {
                    if pos == "v" && matches!(next_surface, "船" | "水" | "桨" | "破" | "伤" | "开" | "过") {
                        set_pinyin(tok, "hua2");
                    }
                }
                '吗' | '呢' | '吧' | '啊' | '啦' | '嘛' | '呀' | '哩' => {
                    if tok.ch == '啦'
                        && (prev_surface.ends_with('啦') || next_surface.starts_with('啦'))
                    {
                        set_pinyin(tok, "la1");
                    } else if pos == "y" || i + 1 == n {
                        tok.syl.tone = 5;
                        tok.lexical_tone = 5;
                        tok.source = ResolutionSource::ContextRule;
                    }
                }
                '哦' => {
                    if i > 0 && (pos == "y" || i + 1 == n) {
                        tok.syl.tone = 5;
                        tok.lexical_tone = 5;
                        tok.source = ResolutionSource::ContextRule;
                    }
                }
                '曾' => {
                    let next_is_surname_cue = (next_pos == "nr" && next_surface.chars().count() >= 2)
                        || next_surface.starts_with(['某', '氏', '家'])
                        || matches!(
                            next_surface,
                            "先生" | "女士" | "小姐" | "老师" | "医生" | "经理" | "校长" | "教授"
                                | "师傅" | "主任" | "局长" | "部长" | "书记" | "院长" | "主席" | "将军"
                        );
                    if next_is_surname_cue
                        || (pos == "nr" && !matches!(next_pos, "v" | "p" | "d" | "vn" | "vd" | "vq"))
                    {
                        set_pinyin(tok, "zeng1");
                    } else if pos == "d" || matches!(next_pos, "v" | "p" | "d" | "vn" | "vd" | "vq") {
                        set_pinyin(tok, "ceng2");
                    }
                }
                '卷' => {
                    if pos == "q"
                        || pos == "n"
                        || is_numeral_or_det(prev_surface, prev_pos)
                        || is_numeral_or_det(next_surface, next_pos)
                    {
                        set_pinyin(tok, "juan4");
                    }
                }
                _ => {}
            }
        } else {
            apply_name_readings(&mut words[i], jieba, next_pos);
            // Multi-char words NOT fully covered by phrase lexicon: handle common suffix/prefix patterns
            // e.g. `一行` followed by `人` vs `字` when jieba glued `一行` together
            if words[i].surface == "一行" {
                if next_surface.starts_with('人') {
                    set_pinyin(&mut words[i].tokens[1], "xing2");
                } else if is_line_row_noun(next_surface) {
                    set_pinyin(&mut words[i].tokens[1], "hang2");
                }
            }
            if words[i].surface == "背上" && !words[i].tokens[0].is_locked_phrase() {
                let locative_prev = matches!(
                    prev_surface,
                    "在" | "从" | "往" | "向" | "趴" | "骑" | "躺" | "靠" | "后" | "手" | "脚"
                        | "脊" | "马" | "牛" | "椅" | "刀" | "鱼" | "龟" | "山" | "屋" | "的"
                );
                let takes_obj = next_surface == "了"
                    || matches!(next_pos, "n" | "nr" | "nz" | "m" | "mq" | "q" | "r");
                if !locative_prev && takes_obj {
                    set_pinyin(&mut words[i].tokens[0], "bei1");
                }
            }
            if words[i].surface == "还给" && i + 2 < n {
                let has_return_cue = matches!(
                    prev_surface,
                    "把" | "要" | "没" | "没有" | "别" | "得" | "记得" | "应该" | "必须" | "准备" | "打算"
                ) || (i.saturating_sub(4)..i).any(|k| meta[k].0 == "把");
                let next_is_recipient =
                    matches!(next_pos, "n" | "nr" | "ns" | "nt" | "nz" | "r" | "ng");
                let has_following_verb = (i + 2..n.min(i + 6))
                    .any(|k| matches!(meta[k].1.as_str(), "v" | "vn" | "vd" | "vg"));
                if !has_return_cue && next_is_recipient && has_following_verb {
                    set_pinyin(&mut words[i].tokens[0], "hai2");
                }
            }
            // Check unlocked `地`/`得`/`过`/`了`/`着` at end of a multi-char non-locked word
            // (e.g. `去过`, `看过`, `吃过`, `慢慢地` when jieba glues them into one word!)
            let wlen = words[i].tokens.len();
            let last_tok = &words[i].tokens[wlen - 1];
            if !last_tok.is_locked_phrase() {
                match last_tok.ch {
                    '地' => {
                        // Reduplicated AA地 / AABB地 adverbial (e.g., `慢慢地`, `悄悄地`, `高高兴兴地`)
                        let chars: Vec<char> = words[i].tokens.iter().map(|t| t.ch).collect();
                        let is_redup = (wlen == 3 && chars[0] == chars[1])
                            || (wlen == 5 && chars[0] == chars[1] && chars[2] == chars[3]);
                        if is_redup || matches!(pos, "d" | "ad" | "z" | "uv") {
                            set_pinyin(&mut words[i].tokens[wlen - 1], "de5");
                        }
                    }
                    '过' => {
                        // Verb + aspectual `过` glued by jieba (`去过`, `读过`), not a compound of its own (`经过`, `穿过`).
                        let verb = words[i].tokens[wlen - 2].ch;
                        if (wlen == 2 || !jieba.has_word(&words[i].surface))
                            && !matches!(pos, "n" | "nr" | "ns" | "t" | "f")
                            && !"经超通透不错度渡难好罪改功略跳闪掠绕穿越跨迈漫胜莫再刚年放路翻挤流划横转掉递接逃躲赛熬挨挺混滤传抹擦伸爬滑扫飘拂驶涉游淌太又已便就先也还只都我你他她它人而日议记大小过逾闯骗瞒避让挡高盖压后地冲走缓回辗碾侧扭贵低长短重轻厚远早晚一车风雨马舟船帆雁鸟云水浪电光影声"
                                .contains(verb)
                        {
                            set_pinyin(&mut words[i].tokens[wlen - 1], "guo5");
                        }
                    }
                    '卷' => {
                        // Ordinal/numeral volume suffix glued by jieba (e.g. `第一卷`, `第四卷`, `上卷`, `下卷`, `全卷`)
                        let prev_ch = words[i].tokens[wlen - 2].ch;
                        if matches!(
                            prev_ch,
                            '一' | '二' | '三' | '四' | '五' | '六' | '七' | '八' | '九' | '十' | '上' | '中' | '下' | '全' | '首' | '末' | '前' | '后' | '本' | '该' | '此' | '每' | '各' | '多' | '数'
                        ) {
                            set_pinyin(&mut words[i].tokens[wlen - 1], "juan4");
                        }
                    }
                    '只' => {
                        // Classifier `只` glued to a numeral/determiner by jieba (`六只`, `三只`, `两只`, `十只`, `每只`, `这只`, `多少只`)
                        let prev_ch = words[i].tokens[wlen - 2].ch;
                        if matches!(pos, "m" | "mq" | "q")
                            || matches!(
                                prev_ch,
                                '一' | '二' | '两' | '三' | '四' | '五' | '六' | '七' | '八' | '九'
                                    | '十' | '百' | '千' | '万' | '亿' | '几' | '多' | '每' | '这'
                                    | '那' | '半' | '数' | '单' | '双' | '另' | '某' | '哪' | '各'
                                    | '整' | '满'
                            )
                            || words[i].surface.ends_with("多少只")
                        {
                            set_pinyin(&mut words[i].tokens[wlen - 1], "zhi1");
                        }
                    }
                    '背' => {
                        // Carry verb `背` glued to the preceding subject by jieba HMM (e.g. `小明背 | 书包`)
                        let prev_ch = words[i].tokens[wlen - 2].ch;
                        if is_bei_carry_next(next_surface)
                            && !matches!(
                                prev_ch,
                                '后' | '手' | '脚' | '脊' | '违' | '驼' | '椅' | '刀' | '马' | '牛'
                                    | '山' | '屋'
                            )
                        {
                            set_pinyin(&mut words[i].tokens[wlen - 1], "bei1");
                        }
                    }
                    _ => {}
                }
            }
            if words[i].tokens[0].ch == '地'
                && !words[i].tokens[0].is_locked_phrase()
                && (!jieba.has_word(&words[i].surface) || matches!(words[i].surface.as_str(), "地被" | "地走了"))
                && (matches!(prev_pos, "a" | "ad" | "d" | "z" | "i" | "l" | "b" | "t" | "o")
                    || {
                        let pc: Vec<char> = prev_surface.chars().collect();
                        pc.len() >= 2 && pc[pc.len() - 1] == pc[pc.len() - 2]
                    }
                    || (matches!(prev_pos, "n" | "v")
                        && prev_surface.chars().count() > 1
                        && "去来想看说做请问笑走跑吃喝玩读写听买打站坐睡哭爱等找拿放聊用冲给帮把向对为被在跟和从".contains(words[i].tokens[1].ch)))
            {
                set_pinyin(&mut words[i].tokens[0], "de5");
            }
            let is_kewei_bingwei = matches!(words[i].surface.as_str(), "可为" | "并为");
            if (pos == "x" || is_kewei_bingwei)
                && words[i].tokens[wlen - 1].ch == '为'
                && (!words[i].tokens[wlen - 1].is_locked_phrase() || is_kewei_bingwei)
            {
                let stem = words[i].surface.trim_end_matches('为').to_string();
                let to_verb = wei_is_preposition(
                    Some(&(stem, "x".to_string())),
                    i == 0,
                    &meta[i + 1..],
                );
                if !is_kewei_bingwei || to_verb {
                    set_pinyin(&mut words[i].tokens[wlen - 1], if to_verb { "wei4" } else { "wei2" });
                }
            }
            // `为博 | 汉南先生`
            if pos == "x" && words[i].tokens[0].ch == '为' && !words[i].tokens[0].is_locked_phrase() {
                let mut after = vec![(words[i].surface.trim_start_matches('为').to_string(), "x".to_string())];
                after.extend_from_slice(&meta[i + 1..]);
                let to_verb = wei_is_preposition(
                    i.checked_sub(1).map(|k| &meta[k]),
                    i == 1,
                    &after,
                );
                set_pinyin(&mut words[i].tokens[0], if to_verb { "wei4" } else { "wei2" });
            }
            // `打得 | 很好`, `我得 | 走了` glued by the segmenter
            if words[i].tokens[wlen - 1].ch == '得'
                && !words[i].tokens[wlen - 1].is_locked_phrase()
                && (!matches!(pos, "nr" | "nrt" | "ns" | "nz" | "nt") || words[i].surface == "美得")
                && !next_surface.is_empty()
            {
                let before = words[i].tokens[wlen - 2].ch;
                let reading = if "我你他她它们谁还也就都只总必".contains(before) {
                    if matches!(next_pos, "v" | "p" | "vn" | "d" | "l") { "dei3" } else { "de2" }
                } else if "不可所难自已曾应尽习录".contains(before) || is_getting(&before.to_string(), next_surface)
                    || next_pos == "uj"
                    || (next_pos == "m" && !next_surface.starts_with(['多', '一', '十']))
                {
                    "de2"
                } else {
                    "de5"
                };
                set_pinyin(&mut words[i].tokens[wlen - 1], reading);
            }
            // Also check `卷` followed by numeral inside a multi-char word (e.g. `卷一`, `卷四`)
            if words[i].tokens[0].ch == '卷' && !words[i].tokens[0].is_locked_phrase() {
                let next_ch = words[i].tokens[1].ch;
                if matches!(
                    next_ch,
                    '一' | '二' | '三' | '四' | '五' | '六' | '七' | '八' | '九' | '十' | '上' | '中' | '下' | '首' | '末'
                ) {
                    set_pinyin(&mut words[i].tokens[0], "juan4");
                }
            }
            // Classifier `只` glued to following noun after a numeral/quantifier (e.g. `多少 | 只羊`)
            if words[i].tokens[0].ch == '只'
                && !words[i].tokens[0].is_locked_phrase()
                && !matches!(pos, "c" | "d" | "v" | "p" | "r")
                && is_numeral_or_det(prev_surface, prev_pos)
            {
                set_pinyin(&mut words[i].tokens[0], "zhi1");
            }
            // Non-final `啦` in reduplication/compounds (e.g. `啦啦操`, `啦啦队`) is full `la1`, not modal `la5`
            for k in 0..wlen {
                if words[i].tokens[k].ch == '啦'
                    && !words[i].tokens[k].is_locked_phrase()
                    && (k + 1 < wlen || (k > 0 && words[i].tokens[k - 1].ch == '啦'))
                {
                    set_pinyin(&mut words[i].tokens[k], "la1");
                }
            }
            // Also check 3-char `V得C` where `得` is middle char (e.g., `跑得快`, `写得好`, `看得见`)
            if words[i].surface == "不得了" && !words[i].tokens[2].is_locked_phrase() {
                set_pinyin(&mut words[i].tokens[2], "liao3");
            } else if wlen == 3
                && words[i].tokens[1].ch == '得'
                && words[i].tokens[0].ch != '不'
                && !words[i].tokens[1].is_locked_phrase()
                && !matches!(
                    words[i].surface.as_str(),
                    "舍不得" | "巴不得" | "怪不得" | "了不得" | "恨不得" | "不得不" | "不得了"
                )
            {
                set_pinyin(&mut words[i].tokens[1], "de5");
            }
        }
    }
}

/// Convert normalized `NormSpan`s into `Vec<ClauseItem>` ready for clause-scoped sandhi.
pub fn g2p_spans(spans: &[NormSpan], jieba: &Jieba, lexicon: &Lexicon) -> Vec<ClauseItem> {
    let mut items: Vec<ClauseItem> = Vec::new();
    let mut char_cursor = 0usize;
    let mut run_words: Vec<WordUnit> = Vec::new();

    let flush_run = |run_words: &mut Vec<WordUnit>, items: &mut Vec<ClauseItem>| {
        if !run_words.is_empty() {
            resolve_hanzi_words(run_words, jieba, lexicon);
            for w in run_words.drain(..) {
                items.push(ClauseItem::Word(w));
            }
        }
    };

    for span in spans {
        match span {
            NormSpan::Punct { kind, span } => {
                flush_run(&mut run_words, &mut items);
                items.push(ClauseItem::Punct(*kind, *span));
            }
            NormSpan::PrePhonemized {
                surface,
                syllables,
                span,
            } => {
                flush_run(&mut run_words, &mut items);
                let tokens: Vec<CharToken> = syllables
                    .iter()
                    .map(|syl| CharToken {
                        ch: '\0',
                        syl: syl.clone(),
                        lexical_tone: syl.tone,
                        no_sandhi: true,
                        is_erhua: false,
                        source: ResolutionSource::FixedSpan,
                        settled: false,
                        char_pos: char_cursor,
                        span: Some(*span),
                    })
                    .collect();
                char_cursor += surface.chars().count();
                items.push(ClauseItem::Word(WordUnit {
                    surface: surface.clone(),
                    pos: "eng".to_string(),
                    tokens,
                    is_pre_phonemized: true,
                }));
            }
            NormSpan::FixedHanzi {
                text,
                no_sandhi,
                yao_for_one,
                span,
            } => {
                let mut tokens = Vec::new();
                let mut surface = String::with_capacity(text.len());
                for ch in text.chars() {
                    let syl = if *yao_for_one && ch == '一' {
                        parse_pinyin("yao1").unwrap()
                    } else if let Some(s) = default_syllable(ch, lexicon) {
                        s
                    } else {
                        char_cursor += 1;
                        continue;
                    };
                    surface.push(ch);
                    tokens.push(CharToken {
                        ch,
                        lexical_tone: syl.tone,
                        syl,
                        no_sandhi: *no_sandhi,
                        is_erhua: false,
                        source: ResolutionSource::FixedSpan,
                        settled: false,
                        char_pos: char_cursor,
                        span: Some(*span),
                    });
                    char_cursor += 1;
                }
                if !tokens.is_empty() {
                    run_words.push(WordUnit {
                        surface,
                        pos: "m".to_string(),
                        tokens,
                        is_pre_phonemized: false,
                    });
                }
            }
            NormSpan::Text { text, char_spans } => {
                let tags = jieba.tag(text, true);
                let mut local_char_idx = 0usize;
                for t in tags {
                    if t.word.starts_with('》') {
                        mark_book_title_zhuan(&mut run_words);
                    }
                    let mut tokens = Vec::new();
                    let mut surface = String::with_capacity(t.word.len());
                    for ch in t.word.chars() {
                        let tok_span = char_spans.get(local_char_idx).copied();
                        local_char_idx += 1;
                        if let Some(syl) = default_syllable(ch, lexicon) {
                            surface.push(ch);
                            tokens.push(CharToken {
                                ch,
                                lexical_tone: syl.tone,
                                syl,
                                no_sandhi: false,
                                is_erhua: false,
                                source: ResolutionSource::SingleCharFallback,
                                settled: false,
                                char_pos: char_cursor,
                                span: tok_span,
                            });
                        }
                        char_cursor += 1;
                    }
                    if !tokens.is_empty() {
                        run_words.push(WordUnit {
                            surface,
                            pos: t.tag.to_string(),
                            tokens,
                            is_pre_phonemized: false,
                        });
                    }
                }
            }
        }
    }
    flush_run(&mut run_words, &mut items);

    items
}

fn mark_book_title_zhuan(run_words: &mut [WordUnit]) {
    const CHUAN2_BEFORE: &str = "宣流遗家祖相谣失秘真心口薪师电飞驿快急误妄讹单亲言手";
    let total_chars: usize = run_words.iter().map(|w| w.tokens.len()).sum();
    if total_chars < 2 {
        return;
    }
    let Some(last_w) = run_words.last() else {
        return;
    };
    let Some(last_tok) = last_w.tokens.last() else {
        return;
    };
    if last_tok.ch != '传' {
        return;
    }
    let prev_ch = if last_w.tokens.len() >= 2 {
        last_w.tokens[last_w.tokens.len() - 2].ch
    } else if run_words.len() >= 2 {
        run_words[run_words.len() - 2]
            .tokens
            .last()
            .map(|t| t.ch)
            .unwrap_or('\0')
    } else {
        '\0'
    };
    if CHUAN2_BEFORE.contains(prev_ch) {
        return;
    }
    if let Some(tok) = run_words.last_mut().and_then(|w| w.tokens.last_mut()) {
        set_pinyin(tok, "zhuan4");
        tok.source = ResolutionSource::FixedSpan;
        tok.settled = true;
    }
}

fn ascii_digits_to_virtual_numeral(digits: &str, lexicon: &Lexicon) -> WordUnit {
    let digit_char = |b: u8| match b {
        b'1' => '一',
        b'2' => '二',
        b'3' => '三',
        b'4' => '四',
        b'5' => '五',
        b'6' => '六',
        b'7' => '七',
        b'8' => '八',
        b'9' => '九',
        _ => '十',
    };
    let bytes = digits.as_bytes();
    let chars: Vec<char> = if bytes.len() == 1 {
        vec![digit_char(bytes[0])]
    } else if bytes.last() == Some(&b'0') {
        vec!['十']
    } else {
        vec!['十', digit_char(*bytes.last().unwrap())]
    };
    let surface: String = chars.iter().collect();
    let tokens = chars
        .into_iter()
        .map(|ch| {
            let syl = default_syllable(ch, lexicon).unwrap_or_else(|| parse_pinyin("shi2").unwrap());
            CharToken {
                ch,
                lexical_tone: syl.tone,
                syl,
                no_sandhi: true,
                is_erhua: false,
                source: ResolutionSource::FixedSpan,
                settled: false,
                char_pos: usize::MAX,
                span: None,
            }
        })
        .collect();
    WordUnit {
        surface,
        pos: "m".to_string(),
        tokens,
        is_pre_phonemized: false,
    }
}

/// Predict the pre-sandhi lexical CPP pinyin for the character at `char_idx` in `clean_sent`.
/// Uses the exact same jieba + lexicon + POS + erhua G2P pipeline while preserving 1:1 char indices.
pub fn predict_char_cpp(
    clean_sent: &str,
    char_idx: usize,
    jieba: &Jieba,
    lexicon: &Lexicon,
) -> String {
    let tags = jieba.tag(clean_sent, true);
    let mut words: Vec<WordUnit> = Vec::new();
    let mut cur_char = 0usize;

    let mut run_words: Vec<WordUnit> = Vec::new();

    for t in tags {
        let w_chars: Vec<char> = t.word.chars().collect();
        let all_hanzi = !w_chars.is_empty() && w_chars.iter().all(|&c| is_hanzi_char(c));
        let all_ascii_digits = !w_chars.is_empty() && w_chars.iter().all(|c| c.is_ascii_digit());
        if all_hanzi {
            let mut tokens = Vec::with_capacity(w_chars.len());
            for &ch in &w_chars {
                let syl = default_syllable(ch, lexicon)
                    .unwrap_or_else(|| parse_pinyin("e5").unwrap());
                tokens.push(CharToken {
                    ch,
                    lexical_tone: syl.tone,
                    syl,
                    no_sandhi: false,
                    is_erhua: false,
                    source: ResolutionSource::SingleCharFallback,
                    settled: false,
                    char_pos: cur_char,
                    span: None,
                });
                cur_char += 1;
            }
            run_words.push(WordUnit {
                surface: t.word.to_string(),
                pos: t.tag.to_string(),
                tokens,
                is_pre_phonemized: false,
            });
        } else if all_ascii_digits {
            run_words.push(ascii_digits_to_virtual_numeral(t.word, lexicon));
            cur_char += w_chars.len();
        } else {
            if t.word.starts_with('》') {
                mark_book_title_zhuan(&mut run_words);
            }
            if !run_words.is_empty() {
                resolve_hanzi_words(&mut run_words, jieba, lexicon);
                words.append(&mut run_words);
            }
            // Still track any isolated Hanzi mixed into a non-Hanzi token
            for &ch in &w_chars {
                if is_hanzi_char(ch) {
                    if let Some(syl) = default_syllable(ch, lexicon) {
                        words.push(WordUnit {
                            surface: ch.to_string(),
                            pos: t.tag.to_string(),
                            tokens: vec![CharToken {
                                ch,
                                lexical_tone: syl.tone,
                                syl,
                                no_sandhi: false,
                                is_erhua: false,
                                source: ResolutionSource::SingleCharFallback,
                                settled: false,
                                char_pos: cur_char,
                                span: None,
                            }],
                            is_pre_phonemized: false,
                        });
                    }
                }
                cur_char += 1;
            }
        }
    }
    if !run_words.is_empty() {
        resolve_hanzi_words(&mut run_words, jieba, lexicon);
        words.append(&mut run_words);
    }

    for w in &words {
        for tok in &w.tokens {
            if tok.char_pos == char_idx {
                if tok.is_erhua {
                    return "r5".to_string();
                }
                return tok.syl.to_cpp_pinyin();
            }
        }
    }

    if let Some(ch) = clean_sent.chars().nth(char_idx) {
        if let Some(syl) = default_syllable(ch, lexicon) {
            return syl.to_cpp_pinyin();
        }
    }
    String::new()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dropped_unknown_hanzi_keeps_surface_synced_with_tokens() {
        let mut jieba = Jieba::empty();
        let lexicon = Lexicon::load_embedded();
        // U+2F9F9 is in CJK Compatibility Ideographs Supplement (is_hanzi=true) and absent from lexicon.
        let unmapped = '\u{2F9F9}';
        assert!(lexicon.lookup_char(unmapped).is_none());

        let word = format!("中{unmapped}国");
        jieba.add_word(&word, Some(100), Some("n"));
        let char_spans = vec![
            TextSpan {
                char_start: 0,
                char_end: 1,
                utf16_start: 0,
                utf16_end: 1,
            },
            TextSpan {
                char_start: 1,
                char_end: 2,
                utf16_start: 1,
                utf16_end: 3,
            },
            TextSpan {
                char_start: 2,
                char_end: 3,
                utf16_start: 3,
                utf16_end: 4,
            },
        ];
        let spans = vec![NormSpan::Text {
            text: word,
            char_spans,
        }];
        let items = g2p_spans(&spans, &jieba, &lexicon);
        assert_eq!(items.len(), 1);
        let ClauseItem::Word(w) = &items[0] else {
            panic!("expected Word");
        };
        assert_eq!(w.surface, "中国");
        assert_eq!(w.surface.chars().count(), w.tokens.len());
    }
}
