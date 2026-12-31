//! Case-sensitive English Text Normalization (TN) with exact UTF-16 `TextSpan` tracking.

use unicode_normalization::UnicodeNormalization;

use crate::lexicon::CmuLexicon;
use crate::overrides;
use crate::symbols::Phone;
use crate::TextSpan;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PunctKind {
    Comma,
    Period,
    Question,
    Exclam,
    Dash,
    Ellipsis,
    Pause,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum NormItem {
    Word {
        surface: String,
        lookup: String,
        is_all_caps: bool,
        fixed_phones: Option<Vec<Phone>>,
        span: TextSpan,
    },
    Punct {
        kind: PunctKind,
        span: TextSpan,
    },
}

#[derive(Debug, Clone, Copy)]
struct MappedChar {
    ch: char,
    span: TextSpan,
}

fn preprocess_chars(text: &str) -> Vec<MappedChar> {
    let mut out = Vec::with_capacity(text.len());
    let mut char_idx = 0usize;
    let mut utf16_idx = 0usize;

    for orig_ch in text.chars() {
        let u16_len = orig_ch.len_utf16();
        let span = TextSpan {
            char_start: char_idx,
            char_end: char_idx + 1,
            utf16_start: utf16_idx,
            utf16_end: utf16_idx + u16_len,
        };
        char_idx += 1;
        utf16_idx += u16_len;

        // Preserve key typographic punctuation directly before NFKC.
        match orig_ch {
            '’' | '‘' | '‛' | '′' => {
                out.push(MappedChar { ch: '\'', span });
                continue;
            }
            '“' | '”' | '„' | '″' => {
                out.push(MappedChar { ch: '"', span });
                continue;
            }
            '—' | '―' => {
                out.push(MappedChar { ch: '—', span });
                continue;
            }
            '–' => {
                out.push(MappedChar { ch: '–', span });
                continue;
            }
            '…' => {
                out.push(MappedChar { ch: '…', span });
                continue;
            }
            '°' | '£' | '€' | '¥' => {
                out.push(MappedChar { ch: orig_ch, span });
                continue;
            }
            _ => {}
        }

        // NFKC normalize, then fold Latin diacritics (e.g. café -> cafe, naïve -> naive, jalapeño -> jalapeno).
        let mut s_buf = [0u8; 4];
        let s = orig_ch.encode_utf8(&mut s_buf);
        for kc in s.nfkc() {
            if kc.is_ascii() {
                out.push(MappedChar { ch: kc, span });
            } else {
                let mut kb = [0u8; 4];
                let ks = kc.encode_utf8(&mut kb);
                for dc in ks.nfd() {
                    let cp = dc as u32;
                    // Strip combining diacritical marks (U+0300..=U+036F)
                    if (0x0300..=0x036F).contains(&cp) {
                        continue;
                    }
                    // Map common non-decomposing Latin letters (ß -> ss, œ -> oe, æ -> ae, ø -> o, ł -> l)
                    match dc {
                        'ß' => {
                            out.push(MappedChar { ch: 's', span });
                            out.push(MappedChar { ch: 's', span });
                        }
                        'œ' => {
                            out.push(MappedChar { ch: 'o', span });
                            out.push(MappedChar { ch: 'e', span });
                        }
                        'Œ' => {
                            out.push(MappedChar { ch: 'O', span });
                            out.push(MappedChar { ch: 'e', span });
                        }
                        'æ' => {
                            out.push(MappedChar { ch: 'a', span });
                            out.push(MappedChar { ch: 'e', span });
                        }
                        'Æ' => {
                            out.push(MappedChar { ch: 'A', span });
                            out.push(MappedChar { ch: 'e', span });
                        }
                        'ø' => out.push(MappedChar { ch: 'o', span }),
                        'Ø' => out.push(MappedChar { ch: 'O', span }),
                        'ł' => out.push(MappedChar { ch: 'l', span }),
                        'Ł' => out.push(MappedChar { ch: 'L', span }),
                        _ => out.push(MappedChar { ch: dc, span }),
                    }
                }
            }
        }
    }
    out
}

fn span_of(slice: &[MappedChar]) -> TextSpan {
    debug_assert!(!slice.is_empty());
    slice.first().unwrap().span.merge(slice.last().unwrap().span)
}

fn slice_to_string(slice: &[MappedChar]) -> String {
    slice.iter().map(|m| m.ch).collect()
}

fn push_word(out: &mut Vec<NormItem>, word: &str, span: TextSpan) {
    let lookup = word.to_ascii_lowercase();
    if lookup.is_empty() {
        return;
    }
    out.push(NormItem::Word {
        surface: word.to_string(),
        lookup,
        is_all_caps: false,
        fixed_phones: None,
        span,
    });
}

fn push_words(out: &mut Vec<NormItem>, words: &[&str], span: TextSpan) {
    for &w in words {
        push_word(out, w, span);
    }
}

fn push_fixed_word(out: &mut Vec<NormItem>, surface: &str, lookup: &str, phones: Vec<Phone>, span: TextSpan) {
    if phones.is_empty() {
        return;
    }
    out.push(NormItem::Word {
        surface: surface.to_string(),
        lookup: lookup.to_string(),
        is_all_caps: false,
        fixed_phones: Some(phones),
        span,
    });
}

fn push_phrase(out: &mut Vec<NormItem>, phrase: &str, span: TextSpan) {
    for w in phrase.split_whitespace() {
        push_word(out, w, span);
    }
}

fn push_punct(out: &mut Vec<NormItem>, kind: PunctKind, span: TextSpan) {
    out.push(NormItem::Punct { kind, span });
}

// ---------- Number verbalization ----------

const ONES: [&str; 20] = [
    "zero",
    "one",
    "two",
    "three",
    "four",
    "five",
    "six",
    "seven",
    "eight",
    "nine",
    "ten",
    "eleven",
    "twelve",
    "thirteen",
    "fourteen",
    "fifteen",
    "sixteen",
    "seventeen",
    "eighteen",
    "nineteen",
];

const TENS: [&str; 10] = [
    "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
];

const ORD_ONES: [&str; 20] = [
    "zeroth",
    "first",
    "second",
    "third",
    "fourth",
    "fifth",
    "sixth",
    "seventh",
    "eighth",
    "ninth",
    "tenth",
    "eleventh",
    "twelfth",
    "thirteenth",
    "fourteenth",
    "fifteenth",
    "sixteenth",
    "seventeenth",
    "eighteenth",
    "nineteenth",
];

const ORD_TENS: [&str; 10] = [
    "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth",
    "eightieth", "ninetieth",
];

fn under_1000_cardinal(n: u64, out: &mut Vec<String>) {
    let h = (n / 100) as usize;
    let rem = (n % 100) as usize;
    if h > 0 {
        out.push(ONES[h].to_string());
        out.push("hundred".to_string());
    }
    if rem >= 20 {
        out.push(TENS[rem / 10].to_string());
        if rem % 10 != 0 {
            out.push(ONES[rem % 10].to_string());
        }
    } else if rem > 0 {
        out.push(ONES[rem].to_string());
    }
}

pub fn cardinal_words(n: u64) -> Vec<String> {
    if n == 0 {
        return vec!["zero".to_string()];
    }
    const SCALES: &[(u64, &str)] = &[
        (1_000_000_000_000, "trillion"),
        (1_000_000_000, "billion"),
        (1_000_000, "million"),
        (1_000, "thousand"),
    ];
    let mut rem = n;
    let mut out = Vec::new();
    for &(scale, name) in SCALES {
        if rem >= scale {
            let chunk = rem / scale;
            under_1000_cardinal(chunk, &mut out);
            out.push(name.to_string());
            rem %= scale;
        }
    }
    if rem > 0 {
        under_1000_cardinal(rem, &mut out);
    }
    out
}

pub fn ordinal_words(n: u64) -> Vec<String> {
    if n < 20 {
        return vec![ORD_ONES[n as usize].to_string()];
    }
    let mut words = cardinal_words(n);
    if let Some(last) = words.last_mut() {
        let rem100 = (n % 100) as usize;
        if rem100 > 0 && rem100 < 20 {
            *last = ORD_ONES[rem100].to_string();
        } else if rem100 % 10 == 0 && rem100 >= 20 {
            *last = ORD_TENS[rem100 / 10].to_string();
        } else if rem100 % 10 != 0 {
            *last = ORD_ONES[rem100 % 10].to_string();
        } else {
            // hundredth, thousandth, millionth, etc.
            last.push_str("th");
        }
    }
    words
}

fn year_words(year: u64) -> Vec<String> {
    if year == 2000 {
        return vec!["two".to_string(), "thousand".to_string()];
    }
    if (2001..=2009).contains(&year) {
        let mut out = vec!["two".to_string(), "thousand".to_string()];
        out.push(ONES[(year - 2000) as usize].to_string());
        return out;
    }
    let hi = year / 100;
    let lo = year % 100;
    let mut out = cardinal_words(hi);
    if lo == 0 {
        out.push("hundred".to_string());
    } else if lo < 10 {
        out.push("oh".to_string());
        out.push(ONES[lo as usize].to_string());
    } else {
        out.extend(cardinal_words(lo));
    }
    out
}

fn emit_digits_one_by_one(s: &str, out: &mut Vec<NormItem>, span: TextSpan) {
    for b in s.bytes() {
        if b.is_ascii_digit() {
            push_word(out, ONES[(b - b'0') as usize], span);
        }
    }
}

fn emit_decimal_str(s: &str, out: &mut Vec<NormItem>, span: TextSpan) {
    if let Some((int_s, frac_s)) = s.split_once('.') {
        let clean_int: String = int_s.chars().filter(|c| c.is_ascii_digit()).collect();
        if let Ok(iv) = clean_int.parse::<u64>() {
            for w in cardinal_words(iv) {
                push_word(out, &w, span);
            }
        }
        push_word(out, "point", span);
        emit_digits_one_by_one(frac_s, out, span);
    } else {
        let clean_int: String = s.chars().filter(|c| c.is_ascii_digit()).collect();
        if let Ok(iv) = clean_int.parse::<u64>() {
            for w in cardinal_words(iv) {
                push_word(out, &w, span);
            }
        }
    }
}

fn parse_month_name(tok: &str) -> Option<&'static str> {
    match tok.trim_end_matches('.').to_ascii_lowercase().as_str() {
        "jan" | "january" => Some("january"),
        "feb" | "february" => Some("february"),
        "mar" | "march" => Some("march"),
        "apr" | "april" => Some("april"),
        "may" => Some("may"),
        "jun" | "june" => Some("june"),
        "jul" | "july" => Some("july"),
        "aug" | "august" => Some("august"),
        "sep" | "sept" | "september" => Some("september"),
        "oct" | "october" => Some("october"),
        "nov" | "november" => Some("november"),
        "dec" | "december" => Some("december"),
        _ => None,
    }
}

fn month_num_to_name(m: u64) -> Option<&'static str> {
    match m {
        1 => Some("january"),
        2 => Some("february"),
        3 => Some("march"),
        4 => Some("april"),
        5 => Some("may"),
        6 => Some("june"),
        7 => Some("july"),
        8 => Some("august"),
        9 => Some("september"),
        10 => Some("october"),
        11 => Some("november"),
        12 => Some("december"),
        _ => None,
    }
}

fn parse_roman_numeral(s: &str) -> Option<u64> {
    match s {
        "II" => Some(2),
        "III" => Some(3),
        "IV" => Some(4),
        "V" => Some(5),
        "VI" => Some(6),
        "VII" => Some(7),
        "VIII" => Some(8),
        "IX" => Some(9),
        "X" => Some(10),
        "XI" => Some(11),
        "XII" => Some(12),
        "XIII" => Some(13),
        "XIV" => Some(14),
        "XV" => Some(15),
        "XVI" => Some(16),
        "XVII" => Some(17),
        "XVIII" => Some(18),
        "XIX" => Some(19),
        "XX" => Some(20),
        _ => None,
    }
}

fn is_royal_roman_trigger(prev: &str) -> bool {
    matches!(
        prev,
        "king"
            | "queen"
            | "prince"
            | "princess"
            | "pope"
            | "emperor"
            | "tsar"
            | "czar"
            | "henry"
            | "elizabeth"
            | "charles"
            | "louis"
            | "george"
            | "edward"
            | "richard"
            | "james"
            | "william"
            | "philip"
            | "john"
            | "paul"
            | "benedict"
            | "francis"
            | "alexander"
            | "nicholas"
            | "peter"
            | "catherine"
            | "frederick"
            | "napoleon"
    )
}

fn is_cardinal_roman_trigger(prev: &str) -> bool {
    matches!(
        prev,
        "war"
            | "chapter"
            | "part"
            | "act"
            | "scene"
            | "volume"
            | "vol"
            | "book"
            | "section"
            | "phase"
            | "stage"
            | "tier"
            | "level"
            | "grade"
            | "type"
            | "class"
            | "episode"
            | "season"
            | "mark"
            | "apollo"
            | "bowl"
            | "article"
            | "amendment"
            | "annex"
            | "appendix"
            | "table"
            | "figure"
            | "series"
            | "version"
            | "generation"
            | "gen"
    )
}

fn unit_expansion(tok: &str, plural: bool) -> Option<&'static str> {
    match tok {
        "km/h" | "kph" => Some(if plural { "kilometers per hour" } else { "kilometer per hour" }),
        "mph" => Some(if plural { "miles per hour" } else { "mile per hour" }),
        "m/s" => Some(if plural { "meters per second" } else { "meter per second" }),
        "GHz" | "ghz" => Some("gigahertz"),
        "MHz" | "mhz" => Some("megahertz"),
        "kHz" | "khz" => Some("kilohertz"),
        "Hz" | "hz" => Some("hertz"),
        "TB" => Some(if plural { "terabytes" } else { "terabyte" }),
        "GB" => Some(if plural { "gigabytes" } else { "gigabyte" }),
        "MB" => Some(if plural { "megabytes" } else { "megabyte" }),
        "KB" | "kB" => Some(if plural { "kilobytes" } else { "kilobyte" }),
        "ms" => Some(if plural { "milliseconds" } else { "millisecond" }),
        "kg" => Some(if plural { "kilograms" } else { "kilogram" }),
        "km" => Some(if plural { "kilometers" } else { "kilometer" }),
        "cm" => Some(if plural { "centimeters" } else { "centimeter" }),
        "mm" => Some(if plural { "millimeters" } else { "millimeter" }),
        "mg" => Some(if plural { "milligrams" } else { "milligram" }),
        "ml" | "mL" => Some(if plural { "milliliters" } else { "milliliter" }),
        "lb" | "lbs" => Some(if plural { "pounds" } else { "pound" }),
        "oz" => Some(if plural { "ounces" } else { "ounce" }),
        "ft" => Some(if plural { "feet" } else { "foot" }),
        "°C" | "°c" => Some(if plural { "degrees celsius" } else { "degree celsius" }),
        "°F" | "°f" => Some(if plural { "degrees fahrenheit" } else { "degree fahrenheit" }),
        _ => None,
    }
}

fn is_token_char(ch: char) -> bool {
    !ch.is_whitespace()
        && !matches!(
            ch,
            '"' | '(' | ')' | '[' | ']' | '{' | '}' | '—' | '–' | '…' | ';' | '!' | '?'
        )
}

#[derive(Debug)]
struct RawTok {
    text: String,
    span: TextSpan,
    is_punct: bool,
    punct: Option<PunctKind>,
}

fn tokenize_raw(chars: &[MappedChar]) -> Vec<RawTok> {
    let mut toks = Vec::new();
    let n = chars.len();
    let mut i = 0usize;

    while i < n {
        let ch = chars[i].ch;
        if ch.is_whitespace() {
            i += 1;
            continue;
        }
        // Ellipsis `...` or `…`
        if ch == '…' {
            let start = i;
            while i < n && chars[i].ch == '…' {
                i += 1;
            }
            toks.push(RawTok {
                text: "…".to_string(),
                span: span_of(&chars[start..i]),
                is_punct: true,
                punct: Some(PunctKind::Ellipsis),
            });
            continue;
        }
        if ch == '.' && i + 2 < n && chars[i + 1].ch == '.' && chars[i + 2].ch == '.' {
            let start = i;
            while i < n && chars[i].ch == '.' {
                i += 1;
            }
            toks.push(RawTok {
                text: "...".to_string(),
                span: span_of(&chars[start..i]),
                is_punct: true,
                punct: Some(PunctKind::Ellipsis),
            });
            continue;
        }
        // Em-dash `—`, en-dash surrounded by space, or `--`
        if ch == '—' || (ch == '-' && i + 1 < n && chars[i + 1].ch == '-') {
            let start = i;
            if ch == '—' {
                i += 1;
            } else {
                while i < n && chars[i].ch == '-' {
                    i += 1;
                }
            }
            toks.push(RawTok {
                text: "—".to_string(),
                span: span_of(&chars[start..i]),
                is_punct: true,
                punct: Some(PunctKind::Dash),
            });
            continue;
        }
        if ch == '–' {
            let sp = chars[i].span;
            i += 1;
            // Between digits -> "to" range (e.g. `10–20`), otherwise Dash
            let prev_digit = start_digit_before(chars, i - 1);
            let next_digit = i < n && chars[i].ch.is_ascii_digit();
            if prev_digit && next_digit {
                toks.push(RawTok {
                    text: "to".to_string(),
                    span: sp,
                    is_punct: false,
                    punct: None,
                });
            } else {
                toks.push(RawTok {
                    text: "—".to_string(),
                    span: sp,
                    is_punct: true,
                    punct: Some(PunctKind::Dash),
                });
            }
            continue;
        }
        // Standalone punctuation
        if matches!(ch, '!' | '?' | ';') {
            let kind = match ch {
                '!' => PunctKind::Exclam,
                '?' => PunctKind::Question,
                ';' => PunctKind::Comma,
                _ => unreachable!(),
            };
            let sp = chars[i].span;
            i += 1;
            toks.push(RawTok {
                text: ch.to_string(),
                span: sp,
                is_punct: true,
                punct: Some(kind),
            });
            continue;
        }
        // Quotes & brackets -> ignored for speech (keep spans accurate for surrounding tokens)
        if matches!(ch, '"' | '(' | ')' | '[' | ']' | '{' | '}') {
            i += 1;
            continue;
        }

        // Collect a non-whitespace chunk
        let start = i;
        while i < n && is_token_char(chars[i].ch) {
            // Break before `--` or `...` inside a run
            if chars[i].ch == '-' && i + 1 < n && chars[i + 1].ch == '-' {
                break;
            }
            if chars[i].ch == '.'
                && i + 2 < n
                && chars[i + 1].ch == '.'
                && chars[i + 2].ch == '.'
            {
                break;
            }
            i += 1;
        }
        if i == start {
            i += 1;
            continue;
        }

        // Split leading/trailing punctuation cleanly (keeping abbreviations, contractions, URLs intact).
        emit_split_chunk(&chars[start..i], &mut toks);
    }
    toks
}

fn start_digit_before(chars: &[MappedChar], idx: usize) -> bool {
    idx > 0 && chars[idx - 1].ch.is_ascii_digit()
}

fn is_url_or_email(s: &str) -> bool {
    s.starts_with("http://")
        || s.starts_with("https://")
        || s.starts_with("www.")
        || (s.contains('@')
            && s.len() >= 5
            && !s.starts_with('@')
            && !s.ends_with('@')
            && s.split('@').nth(1).is_some_and(|d| d.contains('.')))
}

fn is_abbrev_with_dot(s: &str) -> bool {
    let low = s.to_ascii_lowercase();
    matches!(
        low.as_str(),
        "dr."
            | "mr."
            | "mrs."
            | "ms."
            | "prof."
            | "sr."
            | "jr."
            | "st."
            | "vs."
            | "e.g."
            | "i.e."
            | "etc."
            | "u.s."
            | "u.s.a."
            | "u.k."
            | "a.m."
            | "p.m."
            | "no."
            | "fig."
            | "inc."
            | "ltd."
            | "corp."
            | "ave."
            | "blvd."
            | "rd."
            | "mt."
            | "jan."
            | "feb."
            | "mar."
            | "apr."
            | "jun."
            | "jul."
            | "aug."
            | "sep."
            | "sept."
            | "oct."
            | "nov."
            | "dec."
    )
}

fn emit_split_chunk(chunk: &[MappedChar], toks: &mut Vec<RawTok>) {
    let mut s = 0usize;
    let mut e = chunk.len();

    // Strip leading single quotes / punctuation
    while s < e {
        let ch = chunk[s].ch;
        if ch == '\'' {
            // Keep leading apostrophe only for known contractions (`'em`, `'til`, `'twas`, `'tis`, `'bout`, `'cause`, `'round`, `'80s`)
            let rest = slice_to_string(&chunk[s..e]).to_ascii_lowercase();
            let keep = matches!(
                rest.as_str(),
                "'em" | "'til" | "'twas" | "'tis" | "'bout" | "'cause" | "'round" | "'kay"
            ) || (s + 1 < e && chunk[s + 1].ch.is_ascii_digit());
            if keep {
                break;
            }
            s += 1;
            continue;
        }
        if matches!(ch, ',' | ':') {
            let kind = if ch == ',' {
                PunctKind::Comma
            } else {
                PunctKind::Ellipsis
            };
            toks.push(RawTok {
                text: ch.to_string(),
                span: chunk[s].span,
                is_punct: true,
                punct: Some(kind),
            });
            s += 1;
            continue;
        }
        break;
    }

    // Collect trailing punctuation
    let mut trailing: Vec<RawTok> = Vec::new();
    while e > s {
        let cur = slice_to_string(&chunk[s..e]);
        let last = chunk[e - 1].ch;
        if last == ',' {
            trailing.push(RawTok {
                text: ",".to_string(),
                span: chunk[e - 1].span,
                is_punct: true,
                punct: Some(PunctKind::Comma),
            });
            e -= 1;
            continue;
        }
        if last == ':' {
            trailing.push(RawTok {
                text: ":".to_string(),
                span: chunk[e - 1].span,
                is_punct: true,
                punct: Some(PunctKind::Ellipsis),
            });
            e -= 1;
            continue;
        }
        if last == '.' {
            if is_abbrev_with_dot(&cur) {
                break;
            }
            trailing.push(RawTok {
                text: ".".to_string(),
                span: chunk[e - 1].span,
                is_punct: true,
                punct: Some(PunctKind::Period),
            });
            e -= 1;
            continue;
        }
        if last == '\'' {
            // Preserve plural possessive (`dogs'`, `students'`, `James'`), strip stray closing quote
            let keep = e - s >= 2 && chunk[e - 2].ch.eq_ignore_ascii_case(&'s');
            if keep {
                break;
            }
            e -= 1;
            continue;
        }
        break;
    }

    if s < e {
        toks.push(RawTok {
            text: slice_to_string(&chunk[s..e]),
            span: span_of(&chunk[s..e]),
            is_punct: false,
            punct: None,
        });
    }
    trailing.reverse();
    toks.extend(trailing);
}

fn is_sentence_all_caps(toks: &[RawTok]) -> bool {
    let mut alpha_words = 0usize;
    let mut upper_words = 0usize;
    for t in toks {
        if t.is_punct {
            continue;
        }
        let letters: Vec<char> = t.text.chars().filter(|c| c.is_ascii_alphabetic()).collect();
        if letters.len() >= 2 {
            alpha_words += 1;
            if letters.iter().all(|c| c.is_ascii_uppercase()) {
                upper_words += 1;
            }
        }
    }
    alpha_words >= 3 && upper_words * 10 >= alpha_words * 8
}

fn verbalize_url(url: &str, out: &mut Vec<NormItem>, span: TextSpan) {
    let mut rest = url;
    if let Some(r) = rest.strip_prefix("https://") {
        push_fixed_word(out, "https", "https", overrides::spell_acronym_phones("HTTPS"), span);
        push_words(out, &["colon", "slash", "slash"], span);
        rest = r;
    } else if let Some(r) = rest.strip_prefix("http://") {
        push_fixed_word(out, "http", "http", overrides::spell_acronym_phones("HTTP"), span);
        push_words(out, &["colon", "slash", "slash"], span);
        rest = r;
    }
    let parts: Vec<&str> = rest.split('/').filter(|p| !p.is_empty()).collect();
    for (p_idx, part) in parts.iter().enumerate() {
        if p_idx > 0 {
            push_word(out, "slash", span);
        }
        verbalize_dotted_segment(part, out, span);
    }
}

fn verbalize_dotted_segment(seg: &str, out: &mut Vec<NormItem>, span: TextSpan) {
    let sub: Vec<&str> = seg.split('.').filter(|p| !p.is_empty()).collect();
    for (idx, piece) in sub.iter().enumerate() {
        if idx > 0 {
            push_word(out, "dot", span);
        }
        if piece.eq_ignore_ascii_case("www") {
            push_fixed_word(out, "www", "www", overrides::spell_acronym_phones("WWW"), span);
        } else if let Ok(v) = piece.parse::<u64>() {
            for w in cardinal_words(v) {
                push_word(out, &w, span);
            }
        } else if piece.starts_with('v')
            && piece.len() >= 2
            && piece[1..].bytes().all(|b| b.is_ascii_digit())
        {
            push_word(out, "version", span);
            if let Ok(v) = piece[1..].parse::<u64>() {
                for w in cardinal_words(v) {
                    push_word(out, &w, span);
                }
            }
        } else {
            for subpiece in piece.split(['-', '_', '?', '=', '&']).filter(|s| !s.is_empty()) {
                if let Ok(v) = subpiece.parse::<u64>() {
                    for w in cardinal_words(v) {
                        push_word(out, &w, span);
                    }
                } else {
                    push_word(out, subpiece, span);
                }
            }
        }
    }
}

fn verbalize_email(email: &str, out: &mut Vec<NormItem>, span: TextSpan) {
    if let Some((user, domain)) = email.split_once('@') {
        verbalize_dotted_segment(user, out, span);
        push_word(out, "at", span);
        verbalize_dotted_segment(domain, out, span);
    }
}

fn try_verbalize_currency(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let mut chars = tok.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    let (sg, pl, sub_sg, sub_pl) = match first {
        '$' => ("dollar", "dollars", "cent", "cents"),
        '£' => ("pound", "pounds", "penny", "pence"),
        '€' => ("euro", "euros", "cent", "cents"),
        '¥' => ("yen", "yen", "sen", "sen"),
        _ => return false,
    };
    let rest = chars.as_str();
    if rest.is_empty() || !rest.as_bytes()[0].is_ascii_digit() {
        return false;
    }

    // Scale suffix: `$1.5M`, `$2B`, `$500K`, `$1.2T`
    let last_ch = rest.chars().last().unwrap();
    let scale = match last_ch {
        'K' | 'k' => Some("thousand"),
        'M' | 'm' => Some("million"),
        'B' | 'b' => Some("billion"),
        'T' | 't' => Some("trillion"),
        _ => None,
    };
    if let Some(scale_word) = scale {
        let num_part = &rest[..rest.len() - 1];
        if num_part.is_empty()
            || !num_part
                .bytes()
                .all(|b| b.is_ascii_digit() || b == b'.' || b == b',')
        {
            return false;
        }
        emit_decimal_str(num_part, out, span);
        push_word(out, scale_word, span);
        push_word(out, pl, span);
        return true;
    }

    if !rest
        .bytes()
        .all(|b| b.is_ascii_digit() || b == b'.' || b == b',')
    {
        return false;
    }

    if let Some((int_s, frac_s)) = rest.split_once('.') {
        let clean_int: String = int_s.chars().filter(|c| c.is_ascii_digit()).collect();
        let Ok(dollars) = clean_int.parse::<u64>() else {
            return false;
        };
        if frac_s.len() == 2 && frac_s.bytes().all(|b| b.is_ascii_digit()) {
            let cents = frac_s.parse::<u64>().unwrap_or(0);
            if dollars > 0 || cents == 0 {
                for w in cardinal_words(dollars) {
                    push_word(out, &w, span);
                }
                push_word(out, if dollars == 1 { sg } else { pl }, span);
            }
            if cents > 0 {
                if dollars > 0 {
                    push_word(out, "and", span);
                }
                for w in cardinal_words(cents) {
                    push_word(out, &w, span);
                }
                push_word(out, if cents == 1 { sub_sg } else { sub_pl }, span);
            }
            return true;
        }
        emit_decimal_str(rest, out, span);
        push_word(out, pl, span);
        return true;
    }

    let clean_int: String = rest.chars().filter(|c| c.is_ascii_digit()).collect();
    let Ok(val) = clean_int.parse::<u64>() else {
        return false;
    };
    for w in cardinal_words(val) {
        push_word(out, &w, span);
    }
    push_word(out, if val == 1 { sg } else { pl }, span);
    true
}

fn try_verbalize_iso_date(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let parts: Vec<&str> = tok.split('-').collect();
    if parts.len() != 3 {
        return false;
    }
    if parts[0].len() != 4 || parts[1].len() != 2 || parts[2].len() != 2 {
        return false;
    }
    let (Ok(y), Ok(m), Ok(d)) = (
        parts[0].parse::<u64>(),
        parts[1].parse::<u64>(),
        parts[2].parse::<u64>(),
    ) else {
        return false;
    };
    let Some(m_name) = month_num_to_name(m) else {
        return false;
    };
    if !(1..=31).contains(&d) || !(1000..=2999).contains(&y) {
        return false;
    }
    push_word(out, m_name, span);
    for w in ordinal_words(d) {
        push_word(out, &w, span);
    }
    for w in year_words(y) {
        push_word(out, &w, span);
    }
    true
}

fn try_verbalize_time(tok: &str, next_is_ampm: bool, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let Some((h_s, m_s)) = tok.split_once(':') else {
        return false;
    };
    if h_s.is_empty()
        || h_s.len() > 2
        || m_s.len() != 2
        || !h_s.bytes().all(|b| b.is_ascii_digit())
        || !m_s.bytes().all(|b| b.is_ascii_digit())
    {
        return false;
    }
    let (Ok(h), Ok(m)) = (h_s.parse::<u64>(), m_s.parse::<u64>()) else {
        return false;
    };
    if h > 23 || m > 59 {
        return false;
    }
    for w in cardinal_words(h) {
        push_word(out, &w, span);
    }
    if m == 0 {
        if !next_is_ampm && h <= 12 && h >= 1 {
            push_word(out, "o'clock", span);
        } else if h >= 13 || h == 0 {
            push_word(out, "hundred", span);
        }
    } else if m < 10 {
        push_word(out, "oh", span);
        push_word(out, ONES[m as usize], span);
    } else {
        for w in cardinal_words(m) {
            push_word(out, &w, span);
        }
    }
    true
}

fn try_verbalize_version(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let rest = if let Some(r) = tok.strip_prefix('v').or_else(|| tok.strip_prefix('V')) {
        r
    } else {
        return false;
    };
    if !rest.contains('.') {
        return false;
    }
    let parts: Vec<&str> = rest.split('.').collect();
    if parts.len() < 2
        || !parts
            .iter()
            .all(|p| !p.is_empty() && p.bytes().all(|b| b.is_ascii_digit()))
    {
        return false;
    }
    push_word(out, "version", span);
    for (idx, p) in parts.iter().enumerate() {
        if idx > 0 {
            push_word(out, "point", span);
        }
        if let Ok(v) = p.parse::<u64>() {
            for w in cardinal_words(v) {
                push_word(out, &w, span);
            }
        }
    }
    true
}

fn try_verbalize_fraction(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let Some((num_s, den_s)) = tok.split_once('/') else {
        return false;
    };
    if num_s.is_empty()
        || den_s.is_empty()
        || !num_s.bytes().all(|b| b.is_ascii_digit())
        || !den_s.bytes().all(|b| b.is_ascii_digit())
    {
        return false;
    }
    let (Ok(num), Ok(den)) = (num_s.parse::<u64>(), den_s.parse::<u64>()) else {
        return false;
    };
    if den == 0 || den > 1000 {
        return false;
    }
    for w in cardinal_words(num) {
        push_word(out, &w, span);
    }
    if den == 2 {
        push_word(out, if num == 1 { "half" } else { "halves" }, span);
    } else if den == 4 {
        push_word(out, if num == 1 { "quarter" } else { "quarters" }, span);
    } else {
        let mut ord = ordinal_words(den);
        if num != 1 {
            if let Some(last) = ord.last_mut() {
                last.push('s');
            }
        }
        for w in ord {
            push_word(out, &w, span);
        }
    }
    true
}

fn try_verbalize_ordinal(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let low = tok.to_ascii_lowercase();
    let num_s = low
        .strip_suffix("st")
        .or_else(|| low.strip_suffix("nd"))
        .or_else(|| low.strip_suffix("rd"))
        .or_else(|| low.strip_suffix("th"));
    let Some(num_s) = num_s else {
        return false;
    };
    if num_s.is_empty() || !num_s.bytes().all(|b| b.is_ascii_digit() || b == b',') {
        return false;
    }
    let clean: String = num_s.chars().filter(|c| c.is_ascii_digit()).collect();
    let Ok(val) = clean.parse::<u64>() else {
        return false;
    };
    for w in ordinal_words(val) {
        push_word(out, &w, span);
    }
    true
}

fn try_verbalize_decade(tok: &str, out: &mut Vec<NormItem>, span: TextSpan) -> bool {
    let t = tok.trim_start_matches('\'');
    let Some(num_s) = t.strip_suffix('s') else {
        return false;
    };
    if !num_s.bytes().all(|b| b.is_ascii_digit()) {
        return false;
    }
    let Ok(val) = num_s.parse::<u64>() else {
        return false;
    };
    if num_s.len() == 4 && (1100..=2090).contains(&val) && val % 10 == 0 {
        if val == 2000 {
            push_words(out, &["two", "thousands"], span);
            return true;
        }
        let hi = val / 100;
        let lo = val % 100;
        for w in cardinal_words(hi) {
            push_word(out, &w, span);
        }
        if lo == 0 {
            push_word(out, "hundreds", span);
        } else {
            let decade = pluralize_tens((lo / 10) as usize);
            push_word(out, decade, span);
        }
        return true;
    }
    if num_s.len() == 2 && val >= 20 && val % 10 == 0 {
        push_word(out, pluralize_tens((val / 10) as usize), span);
        return true;
    }
    false
}

fn pluralize_tens(d: usize) -> &'static str {
    match d {
        2 => "twenties",
        3 => "thirties",
        4 => "forties",
        5 => "fifties",
        6 => "sixties",
        7 => "seventies",
        8 => "eighties",
        9 => "nineties",
        _ => "tens",
    }
}

fn try_verbalize_number_with_unit(
    tok: &str,
    out: &mut Vec<NormItem>,
    span: TextSpan,
) -> Option<bool> {
    // Handles attached temperature/percentage/unit like `100%`, `3.5%`, `25°C`, `72°F`, `100km`, `16GB`, `500ms`.
    if let Some(num_s) = tok.strip_suffix('%') {
        if !num_s.is_empty()
            && num_s
                .bytes()
                .all(|b| b.is_ascii_digit() || b == b'.' || b == b',' || b == b'-')
        {
            let (neg, body) = if let Some(b) = num_s.strip_prefix('-') {
                (true, b)
            } else {
                (false, num_s)
            };
            if neg {
                push_word(out, "minus", span);
            }
            emit_decimal_str(body, out, span);
            push_word(out, "percent", span);
            return Some(true);
        }
    }

    // Split numeric prefix from unit suffix
    let mut split_idx = 0usize;
    let bytes = tok.as_bytes();
    if split_idx < bytes.len() && bytes[split_idx] == b'-' {
        split_idx += 1;
    }
    let digit_start = split_idx;
    while split_idx < bytes.len()
        && (bytes[split_idx].is_ascii_digit() || bytes[split_idx] == b'.' || bytes[split_idx] == b',')
    {
        split_idx += 1;
    }
    if split_idx > digit_start && split_idx < tok.len() {
        let num_part = &tok[..split_idx];
        let unit_part = &tok[split_idx..];
        let plural = num_part != "1" && num_part != "-1";
        if let Some(exp) = unit_expansion(unit_part, plural) {
            if let Some(body) = num_part.strip_prefix('-') {
                push_word(out, "minus", span);
                emit_decimal_str(body, out, span);
            } else {
                emit_decimal_str(num_part, out, span);
            }
            push_phrase(out, exp, span);
            return Some(true);
        }
    }
    None
}

fn should_read_as_year(
    tok: &str,
    prev_word_lower: Option<&str>,
    next_tok: Option<&RawTok>,
) -> Option<u64> {
    if tok.len() != 4 || !tok.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let val = tok.parse::<u64>().ok()?;
    if !(1100..=2099).contains(&val) {
        return None;
    }
    // If followed by a unit or currency/quantity noun, keep cardinal!
    if let Some(nt) = next_tok {
        if !nt.is_punct {
            let nl = nt.text.to_ascii_lowercase();
            if unit_expansion(&nt.text, true).is_some()
                || matches!(
                    nl.as_str(),
                    "dollars"
                        | "euros"
                        | "pounds"
                        | "yen"
                        | "cents"
                        | "percent"
                        | "miles"
                        | "kilometers"
                        | "meters"
                        | "feet"
                        | "bytes"
                        | "kilobytes"
                        | "megabytes"
                        | "gigabytes"
                        | "terabytes"
                        | "watts"
                        | "volts"
                        | "grams"
                        | "kilograms"
                        | "people"
                        | "users"
                        | "items"
                        | "words"
                        | "tokens"
                        | "frames"
                        | "samples"
                        | "hours"
                        | "minutes"
                        | "seconds"
                        | "days"
                        | "years"
                        | "px"
                        | "hz"
                )
            {
                return None;
            }
        }
    }
    // Explicit non-year cues
    if matches!(
        prev_word_lower,
        Some("number" | "port" | "error" | "code" | "room" | "flight" | "bus" | "route" | "over" | "around" | "about")
    ) {
        // Note: "around 1998" IS a year, wait: "around 1998" -> year; only "port/error/code/number" is non-year
        if matches!(
            prev_word_lower,
            Some("number" | "port" | "error" | "code" | "room")
        ) {
            return None;
        }
    }
    Some(val)
}

fn emit_word_token(
    raw: &str,
    span: TextSpan,
    sent_all_caps: bool,
    prev_word_lower: Option<&str>,
    prev_was_comma: bool,
    prev_surface_cap: bool,
    lexicon: &CmuLexicon,
    out: &mut Vec<NormItem>,
) {
    // Handle plural/possessive acronyms like `APIs`, `GPUs`, `LLMs`, `URLs`, `PDFs`, `API's`
    if let Some(stem) = raw.strip_suffix("'s").or_else(|| raw.strip_suffix('s')) {
        if stem.len() >= 2
            && stem.bytes().all(|b| b.is_ascii_uppercase() || b.is_ascii_digit())
            && stem.bytes().any(|b| b.is_ascii_uppercase())
            && (overrides::is_letter_spelled_acronym(stem)
                || overrides::lookup_pronounceable_acronym(stem).is_some())
        {
            let mut phones = overrides::lookup_pronounceable_acronym(stem)
                .unwrap_or_else(|| overrides::spell_acronym_phones(stem));
            crate::oov::append_s_suffix(&mut phones);
            push_fixed_word(out, raw, &raw.to_ascii_lowercase(), phones, span);
            return;
        }
    }

    // Check case-sensitive acronyms (`US`, `IT`, `AM`, `PM`, and state abbreviations `, OR` / `, IN`)
    if !sent_all_caps && overrides::is_case_sensitive_allcaps_acronym(raw) {
        let phones = overrides::spell_acronym_phones(raw);
        push_fixed_word(out, raw, &raw.to_ascii_lowercase(), phones, span);
        return;
    }
    if !sent_all_caps && prev_was_comma && prev_surface_cap && matches!(raw, "OR" | "IN") {
        let state = if raw == "OR" { "oregon" } else { "indiana" };
        push_word(out, state, span);
        return;
    }

    // Check ALL-CAPS acronyms (len >= 2)
    let letters: Vec<char> = raw.chars().filter(|c| c.is_ascii_alphabetic()).collect();
    let is_all_caps = letters.len() >= 2
        && raw
            .chars()
            .all(|c| !c.is_ascii_alphabetic() || c.is_ascii_uppercase());

    if is_all_caps && !sent_all_caps {
        let upper = raw.to_ascii_uppercase();
        if let Some(phones) = overrides::lookup_pronounceable_acronym(&upper) {
            push_fixed_word(out, raw, &raw.to_ascii_lowercase(), phones, span);
            return;
        }
        if overrides::is_letter_spelled_acronym(&upper) {
            let phones = overrides::spell_acronym_phones(&upper);
            push_fixed_word(out, raw, &raw.to_ascii_lowercase(), phones, span);
            return;
        }
        // Unknown consonant-only ALL-CAPS token (e.g. `KVM`, `WSL`, `BGP`, `FSDP`, `HQQ`) -> spell letters
        let lower = raw.to_ascii_lowercase();
        let has_vowel = letters
            .iter()
            .any(|c| matches!(c.to_ascii_uppercase(), 'A' | 'E' | 'I' | 'O' | 'U' | 'Y'));
        if !has_vowel
            && raw.len() <= 5
            && raw.bytes().all(|b| b.is_ascii_alphanumeric())
            && overrides::lookup_override(&lower).is_none()
            && !lexicon.contains(&lower)
        {
            let phones = overrides::spell_acronym_phones(&upper);
            push_fixed_word(out, raw, &lower, phones, span);
            return;
        }
    }

    // Contextual Roman numerals (without ever touching pronoun `I`!)
    if let (Some(prev), Some(val)) = (prev_word_lower, parse_roman_numeral(raw)) {
        if is_royal_roman_trigger(prev) {
            push_word(out, "the", span);
            for w in ordinal_words(val) {
                push_word(out, &w, span);
            }
            return;
        }
        if is_cardinal_roman_trigger(prev) {
            for w in cardinal_words(val) {
                push_word(out, &w, span);
            }
            return;
        }
    }

    // Hyphenated words: keep known overrides/lexicon entries intact (e.g. `wi-fi`, `x-ray`, `co-op`),
    // otherwise split on `-` into component words/numbers.
    let lower = raw.to_ascii_lowercase();
    if raw.contains('-') {
        if overrides::lookup_override(&lower).is_some() || lexicon.contains(&lower) {
            out.push(NormItem::Word {
                surface: raw.to_string(),
                lookup: lower,
                is_all_caps: is_all_caps && !sent_all_caps,
                fixed_phones: None,
                span,
            });
            return;
        }
        let parts: Vec<&str> = raw.split('-').filter(|p| !p.is_empty()).collect();
        if parts.len() >= 2 {
            // Check numeric range like `10-20`
            if parts.len() == 2
                && parts[0].bytes().all(|b| b.is_ascii_digit())
                && parts[1].bytes().all(|b| b.is_ascii_digit())
            {
                if let (Ok(a), Ok(b)) = (parts[0].parse::<u64>(), parts[1].parse::<u64>()) {
                    for w in cardinal_words(a) {
                        push_word(out, &w, span);
                    }
                    push_word(out, "to", span);
                    for w in cardinal_words(b) {
                        push_word(out, &w, span);
                    }
                    return;
                }
            }
            for p in parts {
                if let Ok(v) = p.parse::<u64>() {
                    for w in cardinal_words(v) {
                        push_word(out, &w, span);
                    }
                } else {
                    emit_word_token(p, span, sent_all_caps, None, false, false, lexicon, out);
                }
            }
            return;
        }
    }

    // Alphanumeric mix like `FP16`, `BF16`, `INT8`, `UTF8`, `3D`, `5G`, `x86`
    let has_alpha = raw.bytes().any(|b| b.is_ascii_alphabetic());
    let has_digit = raw.bytes().any(|b| b.is_ascii_digit());
    if has_alpha && has_digit {
        if let Some(phones) = overrides::lookup_override(&lower) {
            push_fixed_word(out, raw, &lower, phones, span);
            return;
        }
        // Split runs of letters vs digits
        let bytes = raw.as_bytes();
        let mut idx = 0usize;
        while idx < bytes.len() {
            if bytes[idx].is_ascii_alphabetic() {
                let st = idx;
                while idx < bytes.len() && bytes[idx].is_ascii_alphabetic() {
                    idx += 1;
                }
                let seg = &raw[st..idx];
                let seg_low = seg.to_ascii_lowercase();
                if seg.len() <= 3
                    && seg.bytes().all(|b| b.is_ascii_uppercase())
                    && !matches!(seg, "INT" | "BIT")
                {
                    push_fixed_word(
                        out,
                        seg,
                        &seg_low,
                        overrides::spell_acronym_phones(seg),
                        span,
                    );
                } else if seg.len() == 1 {
                    push_fixed_word(
                        out,
                        seg,
                        &seg_low,
                        overrides::spell_acronym_phones(seg),
                        span,
                    );
                } else {
                    push_word(out, seg, span);
                }
            } else if bytes[idx].is_ascii_digit() {
                let st = idx;
                while idx < bytes.len() && bytes[idx].is_ascii_digit() {
                    idx += 1;
                }
                if let Ok(v) = raw[st..idx].parse::<u64>() {
                    for w in cardinal_words(v) {
                        push_word(out, &w, span);
                    }
                }
            } else {
                idx += 1;
            }
        }
        return;
    }

    // Standard alphabetic / contraction / possessive word
    let cleaned_lookup: String = lower
        .chars()
        .filter(|c| c.is_ascii_alphabetic() || *c == '\'' || *c == '-')
        .collect();
    if cleaned_lookup.is_empty() || !cleaned_lookup.bytes().any(|b| b.is_ascii_alphabetic()) {
        return;
    }
    out.push(NormItem::Word {
        surface: raw.to_string(),
        lookup: cleaned_lookup,
        is_all_caps: is_all_caps && !sent_all_caps,
        fixed_phones: None,
        span,
    });
}

/// Normalize raw English text into a sequence of `NormItem`s with exact original UTF-16 `TextSpan`s.
pub fn normalize(text: &str, lexicon: &CmuLexicon) -> Vec<NormItem> {
    let mapped = preprocess_chars(text);
    let toks = tokenize_raw(&mapped);
    let sent_all_caps = is_sentence_all_caps(&toks);

    let mut out: Vec<NormItem> = Vec::with_capacity(toks.len() * 2);
    let mut last_was_number = false;
    let mut last_num_plural = true;
    let mut last_was_month = false;
    let mut last_word_lower: Option<String> = None;
    let mut last_word_surface_cap = false;
    let mut prev_was_comma = false;
    let mut prev_word_before_comma_cap = false;

    let mut i = 0usize;
    while i < toks.len() {
        let tok = &toks[i];
        let span = tok.span;

        if tok.is_punct {
            if let Some(kind) = tok.punct {
                push_punct(&mut out, kind, span);
                if kind == PunctKind::Comma {
                    prev_was_comma = true;
                    prev_word_before_comma_cap = last_word_surface_cap;
                } else {
                    prev_was_comma = false;
                    prev_word_before_comma_cap = false;
                }
            }
            last_was_number = false;
            last_was_month = false;
            i += 1;
            continue;
        }

        let t = tok.text.as_str();
        let next_tok = toks.get(i + 1);
        let prev_lower_ref = last_word_lower.as_deref();

        // 1. Technical symbols & standalone spaced hyphen (dash)
        if t == "-" {
            push_punct(&mut out, PunctKind::Dash, span);
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            i += 1;
            continue;
        }
        match t {
            "C++" | "c++" => {
                push_fixed_word(&mut out, "C", "c", overrides::spell_acronym_phones("C"), span);
                push_words(&mut out, &["plus", "plus"], span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("plus".to_string());
                i += 1;
                continue;
            }
            "C#" | "c#" => {
                push_fixed_word(&mut out, "C", "c", overrides::spell_acronym_phones("C"), span);
                push_word(&mut out, "sharp", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("sharp".to_string());
                i += 1;
                continue;
            }
            "F#" | "f#" => {
                push_fixed_word(&mut out, "F", "f", overrides::spell_acronym_phones("F"), span);
                push_word(&mut out, "sharp", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("sharp".to_string());
                i += 1;
                continue;
            }
            "&" => {
                push_word(&mut out, "and", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("and".to_string());
                i += 1;
                continue;
            }
            "@" => {
                push_word(&mut out, "at", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("at".to_string());
                i += 1;
                continue;
            }
            "+" => {
                push_word(&mut out, "plus", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("plus".to_string());
                i += 1;
                continue;
            }
            "=" => {
                push_word(&mut out, "equals", span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = Some("equals".to_string());
                i += 1;
                continue;
            }
            _ => {}
        }

        // `#1`, `#42` -> `number one`, `number forty two`
        if let Some(num_s) = t.strip_prefix('#') {
            if !num_s.is_empty() && num_s.bytes().all(|b| b.is_ascii_digit()) {
                if let Ok(val) = num_s.parse::<u64>() {
                    push_word(&mut out, "number", span);
                    for w in cardinal_words(val) {
                        push_word(&mut out, &w, span);
                    }
                    last_was_number = true;
                    last_num_plural = val != 1;
                    last_was_month = false;
                    prev_was_comma = false;
                    last_word_lower = Some("number".to_string());
                    i += 1;
                    continue;
                }
            }
        }

        // 2. URLs, emails, and file paths
        if is_url_or_email(t) {
            if t.contains('@') && !t.contains("://") {
                verbalize_email(t, &mut out, span);
            } else {
                verbalize_url(t, &mut out, span);
            }
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }
        // File paths like `/usr/local/bin/foo.rs` or `./src/lib.rs`
        if (t.starts_with('/') || t.starts_with("./") || t.starts_with("../"))
            && t.len() >= 2
            && t.bytes().any(|b| b.is_ascii_alphabetic())
        {
            let parts: Vec<&str> = t.split('/').filter(|p| !p.is_empty() && *p != "." && *p != "..").collect();
            for (idx, p) in parts.iter().enumerate() {
                if idx > 0 || t.starts_with('/') {
                    push_word(&mut out, "slash", span);
                }
                verbalize_dotted_segment(p, &mut out, span);
            }
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }

        // 3. Currencies (`$12.50`, `£5`, `€20`, `$1.5M`, `$1,998`)
        if try_verbalize_currency(t, &mut out, span) {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = Some("dollars".to_string());
            i += 1;
            continue;
        }

        // 4. Units following a number (`km/h`, `mph`, `MHz`, `GHz`, `GB`, `°C`, `°F`, `kg`, `ms`, ...)
        if last_was_number {
            if let Some(exp) = unit_expansion(t, last_num_plural) {
                push_phrase(&mut out, exp, span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = exp.split_whitespace().last().map(|s| s.to_string());
                i += 1;
                continue;
            }
        }
        // Standalone slash-units like `km/h` even without preceding number
        if matches!(t, "km/h" | "kph" | "mph" | "m/s") {
            if let Some(exp) = unit_expansion(t, true) {
                push_phrase(&mut out, exp, span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = exp.split_whitespace().last().map(|s| s.to_string());
                i += 1;
                continue;
            }
        }

        // 5. Abbreviations with periods (`Dr.`, `Mr.`, `Mrs.`, `Ms.`, `Prof.`, `vs.`, `e.g.`, `i.e.`, `St.`, months, `U.S.`, `a.m.`, `p.m.`)
        if t.ends_with('.') && is_abbrev_with_dot(t) {
            let low = t.to_ascii_lowercase();
            let handled = match low.as_str() {
                "dr." => {
                    push_word(&mut out, "doctor", span);
                    true
                }
                "mr." => {
                    push_word(&mut out, "mister", span);
                    true
                }
                "mrs." => {
                    push_word(&mut out, "missus", span);
                    true
                }
                "ms." => {
                    push_word(&mut out, "miz", span);
                    true
                }
                "prof." => {
                    push_word(&mut out, "professor", span);
                    true
                }
                "sr." => {
                    push_word(&mut out, "senior", span);
                    true
                }
                "jr." => {
                    push_word(&mut out, "junior", span);
                    true
                }
                "vs." => {
                    push_word(&mut out, "versus", span);
                    true
                }
                "e.g." => {
                    push_words(&mut out, &["for", "example"], span);
                    true
                }
                "i.e." => {
                    push_words(&mut out, &["that", "is"], span);
                    true
                }
                "etc." => {
                    push_words(&mut out, &["et", "cetera"], span);
                    true
                }
                "inc." => {
                    push_word(&mut out, "incorporated", span);
                    true
                }
                "ltd." => {
                    push_word(&mut out, "limited", span);
                    true
                }
                "corp." => {
                    push_word(&mut out, "corporation", span);
                    true
                }
                "ave." => {
                    push_word(&mut out, "avenue", span);
                    true
                }
                "blvd." => {
                    push_word(&mut out, "boulevard", span);
                    true
                }
                "rd." => {
                    push_word(&mut out, "road", span);
                    true
                }
                "mt." => {
                    push_word(&mut out, "mount", span);
                    true
                }
                "no." => {
                    push_word(&mut out, "number", span);
                    true
                }
                "fig." => {
                    push_word(&mut out, "figure", span);
                    true
                }
                "u.s." => {
                    push_fixed_word(&mut out, "U.S.", "u.s.", overrides::spell_acronym_phones("US"), span);
                    true
                }
                "u.s.a." => {
                    push_fixed_word(&mut out, "U.S.A.", "u.s.a.", overrides::spell_acronym_phones("USA"), span);
                    true
                }
                "u.k." => {
                    push_fixed_word(&mut out, "U.K.", "u.k.", overrides::spell_acronym_phones("UK"), span);
                    true
                }
                "a.m." => {
                    push_fixed_word(&mut out, "a.m.", "a.m.", overrides::spell_acronym_phones("AM"), span);
                    true
                }
                "p.m." => {
                    push_fixed_word(&mut out, "p.m.", "p.m.", overrides::spell_acronym_phones("PM"), span);
                    true
                }
                "st." => {
                    // `St. Louis` / `St. Paul` -> "saint"; `Main St.` / `5th St.` -> "street"
                    let next_is_cap_name = next_tok.is_some_and(|nt| {
                        !nt.is_punct
                            && nt
                                .text
                                .chars()
                                .next()
                                .is_some_and(|c| c.is_ascii_uppercase())
                    });
                    let prev_looks_like_street = last_was_number
                        || (last_word_surface_cap
                            && !matches!(
                                prev_lower_ref,
                                Some(
                                    "in" | "at"
                                        | "to"
                                        | "from"
                                        | "of"
                                        | "near"
                                        | "visit"
                                        | "visited"
                                        | "leaving"
                                        | "left"
                                        | "the"
                                        | "a"
                                )
                            ));
                    let expanded = if next_is_cap_name && !prev_looks_like_street {
                        "saint"
                    } else {
                        "street"
                    };
                    push_word(&mut out, expanded, span);
                    true
                }
                _ => {
                    if let Some(m_name) = parse_month_name(t) {
                        push_word(&mut out, m_name, span);
                        last_was_month = true;
                        last_was_number = false;
                        prev_was_comma = false;
                        last_word_lower = Some(m_name.to_string());
                        last_word_surface_cap = true;
                        i += 1;
                        continue;
                    }
                    false
                }
            };
            if handled {
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = out.last().and_then(|it| match it {
                    NormItem::Word { lookup, .. } => Some(lookup.clone()),
                    _ => None,
                });
                last_word_surface_cap = t.chars().next().is_some_and(|c| c.is_ascii_uppercase());
                i += 1;
                continue;
            }
        }

        // 6. Dates (`2026-12-29`), Times (`3:05`, `14:30`), Versions (`v2.14.1`), Fractions (`3/4`)
        if try_verbalize_iso_date(t, &mut out, span) {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }
        let next_is_ampm = next_tok.is_some_and(|nt| {
            matches!(
                nt.text.to_ascii_lowercase().as_str(),
                "am" | "pm" | "a.m." | "p.m."
            )
        });
        if try_verbalize_time(t, next_is_ampm, &mut out, span) {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }
        if try_verbalize_version(t, &mut out, span) {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }
        if try_verbalize_fraction(t, &mut out, span) {
            last_was_number = true;
            last_num_plural = true;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }

        // 7. Number + attached unit / percentage (`100%`, `25°C`, `72°F`, `16GB`)
        if try_verbalize_number_with_unit(t, &mut out, span).is_some() {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }

        // 8. Decades (`1900s`, `1990s`, `'80s`) & Ordinals (`1st`, `2nd`, `3rd`, `21st`)
        if try_verbalize_decade(t, &mut out, span) {
            last_was_number = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }
        if try_verbalize_ordinal(t, &mut out, span) {
            last_was_number = true;
            last_num_plural = false;
            last_was_month = false;
            prev_was_comma = false;
            last_word_lower = None;
            i += 1;
            continue;
        }

        // 9. Plain numbers: years, month-days, decimals, negatives, cardinals
        let is_plain_num = t.bytes().any(|b| b.is_ascii_digit())
            && t.bytes()
                .all(|b| b.is_ascii_digit() || b == b',' || b == b'.' || b == b'-');
        if is_plain_num && t != "-" && t != "." && t != "," {
            if let Some(body) = t.strip_prefix('-') {
                push_word(&mut out, "minus", span);
                emit_decimal_str(body, &mut out, span);
                last_was_number = true;
                last_num_plural = body != "1";
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = None;
                i += 1;
                continue;
            }
            if t.contains('.') {
                // Multi-dot IP/version without `v` prefix (e.g. `192.168.1.1` or `3.0.0`)
                if t.matches('.').count() >= 2 {
                    for (idx, part) in t.split('.').enumerate() {
                        if idx > 0 {
                            push_word(&mut out, "point", span);
                        }
                        if let Ok(v) = part.parse::<u64>() {
                            for w in cardinal_words(v) {
                                push_word(&mut out, &w, span);
                            }
                        }
                    }
                } else {
                    emit_decimal_str(t, &mut out, span);
                }
                last_was_number = true;
                last_num_plural = true;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = None;
                i += 1;
                continue;
            }
            // Day of month right after a month name (`Dec. 29, 2026` -> `December twenty ninth, twenty twenty six`)
            if last_was_month && !t.contains(',') {
                if let Ok(day) = t.parse::<u64>() {
                    if (1..=31).contains(&day) {
                        for w in ordinal_words(day) {
                            push_word(&mut out, &w, span);
                        }
                        last_was_number = false;
                        last_was_month = false;
                        prev_was_comma = false;
                        last_word_lower = None;
                        i += 1;
                        continue;
                    }
                }
            }
            // Year heuristic (4 digits without commas)
            if let Some(yr) = should_read_as_year(t, prev_lower_ref, next_tok) {
                for w in year_words(yr) {
                    push_word(&mut out, &w, span);
                }
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = None;
                i += 1;
                continue;
            }
            // Cardinal integer (including comma-grouped `1,998` -> `one thousand nine hundred ninety eight`)
            let clean: String = t.chars().filter(|c| c.is_ascii_digit()).collect();
            if let Ok(val) = clean.parse::<u64>() {
                for w in cardinal_words(val) {
                    push_word(&mut out, &w, span);
                }
                last_was_number = true;
                last_num_plural = val != 1;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = None;
                i += 1;
                continue;
            }
        }

        // 10. Slash-separated word alternatives like `and/or`, `input/output`
        if t.contains('/') && !t.starts_with('/') && t.bytes().any(|b| b.is_ascii_alphabetic()) {
            let parts: Vec<&str> = t.split('/').filter(|p| !p.is_empty()).collect();
            if parts.len() >= 2 {
                for (idx, p) in parts.iter().enumerate() {
                    if idx > 0 {
                        push_word(&mut out, "slash", span);
                    }
                    emit_word_token(p, span, sent_all_caps, None, false, false, lexicon, &mut out);
                }
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = parts.last().map(|s| s.to_ascii_lowercase());
                i += 1;
                continue;
            }
        }

        // 11. Domain names without `http://` (e.g. `example.com`, `github.com`, `llama.cpp`)
        if t.contains('.') && !t.starts_with('.') && !t.ends_with('.') {
            let parts: Vec<&str> = t.split('.').collect();
            if parts.len() >= 2 && parts.iter().all(|p| !p.is_empty()) {
                verbalize_dotted_segment(t, &mut out, span);
                last_was_number = false;
                last_was_month = false;
                prev_was_comma = false;
                last_word_lower = parts.last().map(|s| s.to_ascii_lowercase());
                i += 1;
                continue;
            }
        }

        // 12. Standard word / acronym / Roman numeral / hyphenated compound
        let cap_before = prev_word_before_comma_cap;
        emit_word_token(
            t,
            span,
            sent_all_caps,
            prev_lower_ref,
            prev_was_comma,
            cap_before,
            lexicon,
            &mut out,
        );
        let low_full = t.to_ascii_lowercase();
        last_was_month = parse_month_name(&low_full).is_some()
            && t.chars().next().is_some_and(|c| c.is_ascii_uppercase());
        last_was_number = false;
        prev_was_comma = false;
        last_word_surface_cap = t.chars().next().is_some_and(|c| c.is_ascii_uppercase());
        last_word_lower = out.last().and_then(|it| match it {
            NormItem::Word { lookup, .. } => Some(lookup.clone()),
            _ => None,
        });
        i += 1;
    }

    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn words_of(text: &str) -> Vec<String> {
        let lex = CmuLexicon::load_embedded();
        normalize(text, &lex)
            .into_iter()
            .filter_map(|it| match it {
                NormItem::Word { lookup, .. } => Some(lookup),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn years_vs_currency_and_numbers() {
        assert_eq!(words_of("1998"), vec!["nineteen", "ninety", "eight"]);
        assert_eq!(words_of("2005"), vec!["two", "thousand", "five"]);
        assert_eq!(words_of("2026"), vec!["twenty", "twenty", "six"]);
        assert_eq!(words_of("1900s"), vec!["nineteen", "hundreds"]);
        assert_eq!(
            words_of("$1,998"),
            vec!["one", "thousand", "nine", "hundred", "ninety", "eight", "dollars"]
        );
        assert_eq!(
            words_of("$12.50"),
            vec!["twelve", "dollars", "and", "fifty", "cents"]
        );
        assert_eq!(
            words_of("$1.5M"),
            vec!["one", "point", "five", "million", "dollars"]
        );
        assert_eq!(words_of("100%"), vec!["one", "hundred", "percent"]);
        assert_eq!(words_of("3.14"), vec!["three", "point", "one", "four"]);
        assert_eq!(words_of("3/4"), vec!["three", "quarters"]);
        assert_eq!(words_of("21st"), vec!["twenty", "first"]);
    }

    #[test]
    fn roman_numerals_never_mangle_pronoun_i() {
        assert_eq!(words_of("I went to World War II."), vec!["i", "went", "to", "world", "war", "two"]);
        assert_eq!(words_of("Chapter IV"), vec!["chapter", "four"]);
        assert_eq!(words_of("Henry VIII"), vec!["henry", "the", "eighth"]);
        assert_eq!(words_of("Queen Elizabeth II"), vec!["queen", "elizabeth", "the", "second"]);
    }

    #[test]
    fn saint_vs_street_and_abbrevs() {
        assert_eq!(words_of("Dr. Smith visited St. Louis."), vec!["doctor", "smith", "visited", "saint", "louis"]);
        assert_eq!(words_of("Turn onto Main St. now."), vec!["turn", "onto", "main", "street", "now"]);
        assert_eq!(words_of("3:05 PM"), vec!["three", "oh", "five", "pm"]);
        assert_eq!(words_of("v2.14.1"), vec!["version", "two", "point", "fourteen", "point", "one"]);
        assert_eq!(words_of("C++ and C# #1"), vec!["c", "plus", "plus", "and", "c", "sharp", "number", "one"]);
        assert_eq!(words_of("café naïve résumé"), vec!["cafe", "naive", "resume"]);
    }

    #[test]
    fn colon_maps_to_ellipsis_while_semicolon_and_time_preserved() {
        let lex = CmuLexicon::load_embedded();
        let puncts = |text: &str| -> Vec<PunctKind> {
            normalize(text, &lex)
                .into_iter()
                .filter_map(|it| match it {
                    NormItem::Punct { kind, .. } => Some(kind),
                    _ => None,
                })
                .collect()
        };
        assert_eq!(
            puncts("Note: first; second."),
            vec![PunctKind::Ellipsis, PunctKind::Comma, PunctKind::Period]
        );
        assert_eq!(
            puncts("Ready :go."),
            vec![PunctKind::Ellipsis, PunctKind::Period]
        );
        assert_eq!(words_of("Meet at 12:30 today."), vec!["meet", "at", "twelve", "thirty", "today"]);
        assert_eq!(puncts("Meet at 12:30 today."), vec![PunctKind::Period]);
    }
}
