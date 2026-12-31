//! English-aware sentence splitter with abbreviation guards and exact UTF-16 `TextSpan` tracking.

use crate::TextSpan;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SentenceSlice {
    pub text: String,
    pub span: TextSpan,
}

const NON_TERMINAL_ABBREVS: &[&str] = &[
    "dr", "mr", "mrs", "ms", "prof", "sr", "jr", "st", "vs", "etc", "no", "fig", "inc", "ltd",
    "corp", "co", "dept", "est", "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept",
    "oct", "nov", "dec", "mon", "tue", "wed", "thu", "fri", "sat", "sun", "gen", "col", "lt",
    "sgt", "capt", "rev", "hon", "gov", "sen", "rep", "pres", "ave", "blvd", "rd", "ln", "mt",
    "ft", "vol", "pp", "al",
];

fn is_terminal_punct(ch: char) -> bool {
    matches!(ch, '!' | '?' | '！' | '？' | '。')
}

fn is_clause_punct(ch: char) -> bool {
    matches!(ch, ';' | ':' | ',' | '—' | '–')
}

fn is_closing_quote_or_bracket(ch: char) -> bool {
    matches!(ch, '"' | '\'' | '”' | '’' | ')' | ']' | '}')
}

fn is_opening_quote_or_bracket(ch: char) -> bool {
    matches!(ch, '“' | '(' | '[' | '{')
}

/// Check whether a `.` at `chars[dot_idx]` belongs to a non-terminal abbreviation,
/// initialism (`U.S.`, `e.g.`, `i.e.`, `a.m.`, `p.m.`, `J. K.`), decimal (`3.14`),
/// version (`v2.14.1`), or domain (`example.com`).
fn is_non_terminal_dot(chars: &[char], dot_idx: usize, trim_start: usize, trim_end: usize) -> bool {
    // Decimal / version / IP: digit.digit
    if dot_idx > trim_start
        && chars[dot_idx - 1].is_ascii_digit()
        && dot_idx + 1 < trim_end
        && chars[dot_idx + 1].is_ascii_digit()
    {
        return true;
    }

    // Domain / file extension: letter.letter with no whitespace after dot (e.g. `example.com`, `e.g.`, `U.S.`)
    if dot_idx > trim_start
        && chars[dot_idx - 1].is_ascii_alphanumeric()
        && dot_idx + 1 < trim_end
        && chars[dot_idx + 1].is_ascii_alphabetic()
    {
        return true;
    }

    // Collect the alphabetic token immediately preceding the dot.
    let mut start = dot_idx;
    while start > trim_start && chars[start - 1].is_ascii_alphabetic() {
        start -= 1;
    }
    if start == dot_idx {
        return false;
    }
    let word: String = chars[start..dot_idx]
        .iter()
        .map(|c| c.to_ascii_lowercase())
        .collect();

    // Multi-dot initialisms like `e.g.`, `i.e.`, `a.m.`, `p.m.`, `U.S.`, `Ph.D.`
    if start >= trim_start + 2 && chars[start - 1] == '.' && chars[start - 2].is_ascii_alphabetic() {
        // Peek next non-space character: if it starts a new capitalized sentence after `U.S.` or `a.m.`,
        // allow splitting only for `a.m.` / `p.m.` / `etc.` when followed by whitespace + uppercase
        // that isn't a known continuation. Actually `e.g.` and `i.e.` are never sentence-final.
        if matches!(word.as_str(), "g" | "e") {
            return true;
        }
        // Check if followed by lowercase or comma -> definitely mid-sentence!
        let mut nxt = dot_idx + 1;
        while nxt < trim_end && chars[nxt].is_whitespace() {
            nxt += 1;
        }
        if nxt < trim_end && (chars[nxt].is_ascii_lowercase() || matches!(chars[nxt], ',' | ';')) {
            return true;
        }
        // `U.S.` before a capitalized noun (`U.S. Supreme Court`, `U.S. Army`)
        if word == "s" && start >= trim_start + 2 && chars[start - 2].eq_ignore_ascii_case(&'u') {
            if nxt < trim_end && chars[nxt].is_ascii_alphabetic() {
                return true;
            }
        }
    }

    // Single-letter middle initial like `John F. Kennedy`
    if word.len() == 1 && chars[start].is_ascii_uppercase() {
        let mut nxt = dot_idx + 1;
        while nxt < trim_end && chars[nxt].is_whitespace() {
            nxt += 1;
        }
        if nxt < trim_end && chars[nxt].is_ascii_uppercase() {
            return true;
        }
    }

    if NON_TERMINAL_ABBREVS.contains(&word.as_str()) {
        // For title abbreviations (`Dr.`, `Mr.`, `Mrs.`, `Ms.`, `Prof.`, `St.`, `vs.`, `No.`, `Fig.`, months),
        // don't split when followed by a word or digit; only split if at very end or followed by nothing.
        let mut nxt = dot_idx + 1;
        while nxt < trim_end && chars[nxt].is_whitespace() {
            nxt += 1;
        }
        if nxt < trim_end {
            // Abbreviations like `Inc.`, `Ltd.`, `Corp.`, `etc.`, `Jr.`, `Sr.` CAN end a sentence
            // if the next word starts with an uppercase letter (and is not a continuation like `,`).
            if matches!(word.as_str(), "inc" | "ltd" | "corp" | "etc" | "jr" | "sr" | "st") {
                if chars[nxt].is_ascii_lowercase() || matches!(chars[nxt], ',' | ';') {
                    return true;
                }
                // `St. Louis` / `St. Mary` (even after "to St. Louis", "in St. Louis") -> do not split.
                // `Main St. We went` -> previous word is a capitalized street name (not a preposition) -> split!
                if word == "st" {
                    let mut p_end = start;
                    while p_end > trim_start && chars[p_end - 1].is_whitespace() {
                        p_end -= 1;
                    }
                    let mut p_start = p_end;
                    while p_start > trim_start && chars[p_start - 1].is_ascii_alphanumeric() {
                        p_start -= 1;
                    }
                    let prev_is_cap_street = p_start < p_end
                        && chars[p_start].is_ascii_uppercase()
                        && {
                            let pw: String = chars[p_start..p_end]
                                .iter()
                                .map(|c| c.to_ascii_lowercase())
                                .collect();
                            !matches!(pw.as_str(), "in" | "at" | "to" | "from" | "of" | "near" | "visit" | "the")
                        };
                    if !prev_is_cap_street && chars[nxt].is_ascii_uppercase() {
                        return true;
                    }
                    return false;
                }
                return false;
            }
            return true;
        }
    }

    false
}

fn make_trimmed_slice(
    chars: &[char],
    utf16_prefix: &[usize],
    base_char: usize,
    start: usize,
    end: usize,
) -> Option<SentenceSlice> {
    let mut s = start;
    let mut e = end;
    while s < e && chars[s].is_whitespace() {
        s += 1;
    }
    while e > s && chars[e - 1].is_whitespace() {
        e -= 1;
    }
    if s == e {
        return None;
    }
    Some(SentenceSlice {
        text: chars[s..e].iter().collect(),
        span: TextSpan {
            char_start: base_char + s,
            char_end: base_char + e,
            utf16_start: utf16_prefix[s],
            utf16_end: utf16_prefix[e],
        },
    })
}

fn split_long_sentence_with_spans(slice: SentenceSlice, max_chars: usize) -> Vec<SentenceSlice> {
    let chars: Vec<char> = slice.text.chars().collect();
    if max_chars == 0 || chars.len() <= max_chars {
        return vec![slice];
    }

    let mut utf16_prefix = Vec::with_capacity(chars.len() + 1);
    let mut u16_acc = slice.span.utf16_start;
    utf16_prefix.push(u16_acc);
    for &ch in &chars {
        u16_acc += ch.len_utf16();
        utf16_prefix.push(u16_acc);
    }
    let base_char = slice.span.char_start;

    let mut out = Vec::new();
    let mut start = 0usize;
    while start < chars.len() {
        let rem = chars.len() - start;
        if rem <= max_chars {
            if let Some(chunk) =
                make_trimmed_slice(&chars, &utf16_prefix, base_char, start, chars.len())
            {
                out.push(chunk);
            }
            break;
        }
        let limit = start + max_chars;
        let min_pos = start + (max_chars / 3).max(1);
        let mut split_at = None;
        for idx in (min_pos..limit).rev() {
            if is_clause_punct(chars[idx]) {
                split_at = Some(idx + 1);
                break;
            }
        }
        if split_at.is_none() {
            for idx in (min_pos..limit).rev() {
                if chars[idx].is_whitespace() {
                    split_at = Some(idx);
                    break;
                }
            }
        }
        let end = split_at.unwrap_or(limit);
        if let Some(chunk) = make_trimmed_slice(&chars, &utf16_prefix, base_char, start, end) {
            out.push(chunk);
        }
        start = end;
        while start < chars.len() && chars[start].is_whitespace() {
            start += 1;
        }
    }
    out
}

/// Split English paragraphs into sentences with exact original `TextSpan` offsets.
pub fn split_sentences_with_spans(text: &str, max_chars: usize) -> Vec<SentenceSlice> {
    let chars: Vec<char> = text.chars().collect();
    let mut trim_start = 0usize;
    let mut trim_end = chars.len();
    while trim_start < trim_end && chars[trim_start].is_whitespace() {
        trim_start += 1;
    }
    while trim_end > trim_start && chars[trim_end - 1].is_whitespace() {
        trim_end -= 1;
    }
    if trim_start == trim_end {
        return Vec::new();
    }

    let mut utf16_prefix = Vec::with_capacity(chars.len() + 1);
    let mut u16_acc = 0usize;
    utf16_prefix.push(0);
    for &ch in &chars {
        u16_acc += ch.len_utf16();
        utf16_prefix.push(u16_acc);
    }

    let mut raw_sents: Vec<SentenceSlice> = Vec::new();
    let mut seg_start = trim_start;
    let mut quote_depth: usize = 0;
    let mut i = trim_start;

    while i < trim_end {
        let ch = chars[i];

        if ch == '\n' || ch == '\r' {
            if let Some(s) = make_trimmed_slice(&chars, &utf16_prefix, 0, seg_start, i) {
                raw_sents.push(s);
            }
            quote_depth = 0;
            i += 1;
            seg_start = i;
            continue;
        }

        if is_opening_quote_or_bracket(ch) {
            quote_depth += 1;
            i += 1;
            continue;
        }

        let is_ellipsis = ch == '…'
            || (ch == '.' && i + 2 < trim_end && chars[i + 1] == '.' && chars[i + 2] == '.');
        let is_period =
            ch == '.' && !is_ellipsis && !is_non_terminal_dot(&chars, i, trim_start, trim_end);

        if is_terminal_punct(ch) || is_ellipsis || is_period {
            while i < trim_end {
                let c = chars[i];
                let c_is_ascii_ellipsis =
                    c == '.' && i + 2 < trim_end && chars[i + 1] == '.' && chars[i + 2] == '.';
                if is_terminal_punct(c) || c == '…' {
                    i += 1;
                } else if c == '.' && (is_ellipsis || is_period || c_is_ascii_ellipsis) {
                    while i < trim_end && chars[i] == '.' {
                        i += 1;
                    }
                } else {
                    break;
                }
            }

            while i < trim_end && is_closing_quote_or_bracket(chars[i]) {
                quote_depth = quote_depth.saturating_sub(1);
                i += 1;
            }

            if quote_depth == 0 {
                if let Some(s) = make_trimmed_slice(&chars, &utf16_prefix, 0, seg_start, i) {
                    raw_sents.push(s);
                }
                seg_start = i;
            }
            continue;
        }

        if is_closing_quote_or_bracket(ch) {
            quote_depth = quote_depth.saturating_sub(1);
            i += 1;
            continue;
        }

        i += 1;
    }

    if let Some(rem) = make_trimmed_slice(&chars, &utf16_prefix, 0, seg_start, trim_end) {
        raw_sents.push(rem);
    }

    let mut out = Vec::with_capacity(raw_sents.len());
    for s in raw_sents {
        out.extend(split_long_sentence_with_spans(s, max_chars));
    }
    out
}

pub fn split_sentences(text: &str, max_chars: usize) -> Vec<String> {
    split_sentences_with_spans(text, max_chars)
        .into_iter()
        .map(|s| s.text)
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn english_abbreviations_and_sentences() {
        assert_eq!(
            split_sentences("Dr. Smith went to St. Louis. He met Prof. Lee at 3.14 p.m.", 200),
            vec![
                "Dr. Smith went to St. Louis.",
                "He met Prof. Lee at 3.14 p.m.",
            ]
        );
        assert_eq!(
            split_sentences("Use e.g. Rust or Python, vs. C++. Is it fast?!", 200),
            vec!["Use e.g. Rust or Python, vs. C++.", "Is it fast?!"]
        );
        assert_eq!(
            split_sentences("Visit https://example.com/v2.14.1 today. Done!", 200),
            vec!["Visit https://example.com/v2.14.1 today.", "Done!"]
        );
    }

    #[test]
    fn utf16_spans_with_emoji() {
        let s = "Hi 😀. Next!";
        let slices = split_sentences_with_spans(s, 200);
        assert_eq!(slices.len(), 2);
        assert_eq!(slices[0].text, "Hi 😀.");
        assert_eq!(slices[0].span.char_start, 0);
        assert_eq!(slices[0].span.char_end, 5);
        assert_eq!(slices[0].span.utf16_start, 0);
        assert_eq!(slices[0].span.utf16_end, 6); // 😀 is 2 UTF-16 code units
        assert_eq!(slices[1].text, "Next!");
        assert_eq!(slices[1].span.utf16_start, 7);
        assert_eq!(slices[1].span.utf16_end, 12);
    }
}
