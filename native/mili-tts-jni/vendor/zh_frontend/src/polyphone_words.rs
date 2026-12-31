//! Readings of polyphones settled by the words around them (`polyphone_words.txt`).

use std::collections::HashMap;
use std::sync::OnceLock;

use crate::symbols::{parse_pinyin, ParsedSyllable};

/// `polyphone_words.txt`, compressed by `build.rs`.
static TABLE_ZLIB: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/polyphone_words.txt.zlib"));

const DIGITS: &str = "一二两三四五六七八九十百千万几半";
const DETERMINERS: &str = "多数每这那哪某各另整";
const MAX_GAP: usize = 6;

#[derive(Debug)]
enum What {
    Char(char),
    /// `edge`: the start or end of the clause also satisfies it.
    Class { chars: Vec<char>, negated: bool, edge: bool },
    Gap,
}

#[derive(Debug)]
struct Item {
    what: What,
    min: usize,
    max: usize,
}

#[derive(Debug)]
struct Pattern {
    /// Items left of the character, nearest first.
    left: Vec<Item>,
    /// Items right of the character, nearest first.
    right: Vec<Item>,
    weight: usize,
    reading: Reading,
}

#[derive(Debug, Clone)]
pub struct Reading {
    pub syl: ParsedSyllable,
    /// A best guess for the character on its own; rules, dictionary phrases and the model come first.
    pub guess: bool,
}

/// The characters that touch the target without a gap: `start..end`. An end that the pattern spells out
/// (`fixed`) must also be the end of a word; after a class of characters the word may go on.
#[derive(Debug, Clone, Copy)]
pub struct Core {
    pub start: usize,
    pub end: usize,
    pub start_fixed: bool,
    pub end_fixed: bool,
}

pub struct PolyphoneWords {
    by_char: HashMap<char, Vec<Pattern>>,
}

/// Walks away from the target. Returns how far the pattern reaches before its first gap, and whether that
/// end is spelled out.
fn walk(items: &[Item], text: &dyn Fn(usize) -> Option<char>, at: usize) -> Option<(usize, bool)> {
    let Some((item, rest)) = items.split_first() else {
        return Some((at, true));
    };
    match &item.what {
        What::Gap => {
            for skip in 0..=item.max {
                if walk(rest, text, at + skip).is_some() {
                    return Some((at, true));
                }
                text(at + skip)?;
            }
            None
        }
        What::Char(c) => {
            if text(at) == Some(*c) {
                if let Some(hit) = walk(rest, text, at + 1) {
                    return Some(hit);
                }
            }
            if item.min == 0 { walk(rest, text, at) } else { None }
        }
        What::Class { chars, negated, edge } => {
            let mut n = 0;
            while n < item.max && text(at + n).is_some_and(|c| chars.contains(&c) != *negated) {
                n += 1;
            }
            loop {
                if n >= item.min.max(1) {
                    if let Some((end, fixed)) = walk(rest, text, at + n) {
                        return Some((end, fixed && end != at + n));
                    }
                }
                if n == 0 {
                    break;
                }
                n -= 1;
            }
            let at_edge = (*edge || *negated) && text(at).is_none();
            if item.min == 0 || at_edge { walk(rest, text, at) } else { None }
        }
    }
}

fn parse_items(pattern: &str) -> Vec<(Item, bool)> {
    let class = |s: &str| {
        let mut chars = Vec::new();
        let negated = s.starts_with('!');
        let mut edge = false;
        for c in s.trim_start_matches('!').chars() {
            match c {
                'N' => chars.extend(DIGITS.chars().chain(DETERMINERS.chars())),
                'D' => chars.extend(DIGITS.chars()),
                '^' | '$' => edge = true,
                c => chars.push(c),
            }
        }
        What::Class { chars, negated, edge }
    };
    let mut out: Vec<(Item, bool)> = Vec::new();
    let mut rest = pattern;
    while let Some(c) = rest.chars().next() {
        rest = &rest[c.len_utf8()..];
        let what = match c {
            '[' => {
                let end = rest.find(']').expect("closed class");
                let what = class(&rest[..end]);
                rest = &rest[end + 1..];
                what
            }
            'N' | 'D' | '^' | '$' => class(&c.to_string()),
            '~' => What::Gap,
            '\'' | '?' | '*' => {
                let last = out.last_mut().expect("something to modify");
                match c {
                    '\'' => last.1 = true,
                    '?' if !matches!(last.0.what, What::Gap) => last.0.min = 0,
                    '*' => (last.0.min, last.0.max) = (0, MAX_GAP),
                    _ => {}
                }
                continue;
            }
            c => What::Char(c),
        };
        let max = if matches!(what, What::Gap) { MAX_GAP } else { 1 };
        out.push((Item { what, min: 1, max }, false));
    }
    out
}

fn weight(items: &[Item]) -> usize {
    items
        .iter()
        .map(|i| match &i.what {
            _ if i.min == 0 => 1,
            What::Char(_) => 4,
            What::Class { negated: false, chars, .. } if !chars.is_empty() => 3,
            What::Class { .. } => 1,
            What::Gap => 0,
        })
        .sum()
}

impl PolyphoneWords {
    pub fn get() -> &'static Self {
        static WORDS: OnceLock<PolyphoneWords> = OnceLock::new();
        WORDS.get_or_init(|| {
            let table = miniz_oxide::inflate::decompress_to_vec_zlib(TABLE_ZLIB).expect("valid zlib table");
            Self::parse(std::str::from_utf8(&table).expect("UTF-8 table"))
        })
    }

    fn parse(table: &str) -> Self {
        let mut by_char: HashMap<char, Vec<Pattern>> = HashMap::new();
        for line in table.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
            let mut fields = line.split(' ');
            let target = fields.next().and_then(|f| f.chars().next()).expect("a character");
            let reading = fields.next().expect("a reading");
            let guess = reading.ends_with('?');
            let syl = parse_pinyin(reading.trim_end_matches('?')).expect("a valid reading");
            let reading = Reading { syl, guess };
            for text in fields {
                let marked = text.contains('\'');
                let count = parse_items(text).len();
                let before = by_char.get(&target).map_or(0, Vec::len);
                for i in 0..count {
                    let mut items = parse_items(text);
                    let is_target = matches!(items[i].0.what, What::Char(c) if c == target);
                    if !is_target || (marked && !items[i].1) {
                        continue;
                    }
                    let right: Vec<Item> = items.drain(i + 1..).map(|x| x.0).collect();
                    let left: Vec<Item> = items.drain(..i).rev().map(|x| x.0).collect();
                    let weight = weight(&left) + weight(&right);
                    by_char.entry(target).or_default().push(Pattern { left, right, weight, reading: reading.clone() });
                }
                // `[各]省` holds the character, `[各][省]` only a class with it in.
                let found = by_char.get(&target).map_or(0, Vec::len) > before;
                assert!(found, "{target}: `{text}` does not mark the character");
            }
        }
        for patterns in by_char.values_mut() {
            patterns.sort_by_key(|p| std::cmp::Reverse(p.weight));
        }
        Self { by_char }
    }

    /// Reading of `chars[at]` from the longest pattern that `accept` agrees to, given its extent and whether it
    /// is only a guess.
    pub fn reading(
        &self,
        chars: &[char],
        at: usize,
        accept: impl Fn(Core, bool) -> bool,
    ) -> Option<&Reading> {
        let patterns = self.by_char.get(&chars[at])?;
        let to_left = |d: usize| at.checked_sub(d + 1).map(|i| chars[i]);
        let to_right = |d: usize| chars.get(at + 1 + d).copied();
        patterns.iter().find_map(|p| {
            let (right, end_fixed) = walk(&p.right, &to_right, 0)?;
            let (left, start_fixed) = walk(&p.left, &to_left, 0)?;
            let core = Core { start: at - left, end: at + 1 + right, start_fixed, end_fixed };
            accept(core, p.reading.guess).then_some(&p.reading)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn read(table: &str, text: &str, at: usize) -> Option<String> {
        let chars: Vec<char> = text.chars().collect();
        PolyphoneWords::parse(table).reading(&chars, at, |_, _| true).map(|r| r.syl.to_cpp_pinyin())
    }

    #[test]
    fn pattern_language() {
        let t = "量 liang2 量体温 [用拿]~量 量[$了]\n数 shu3 数'数\n种 zhong3 N种\n种 zhong4 [!N]种花\n折 she2 折[了]?[老]?本";
        assert_eq!(read(t, "先量体温", 1).as_deref(), Some("liang2"));
        assert_eq!(read(t, "用尺子量", 3).as_deref(), Some("liang2"));
        assert_eq!(read(t, "测量", 1).as_deref(), Some("liang2"));
        assert_eq!(read(t, "量少", 0), None);
        assert_eq!(read(t, "数数", 0).as_deref(), Some("shu3"));
        assert_eq!(read(t, "数数", 1), None);
        assert_eq!(read(t, "这种花", 1).as_deref(), Some("zhong3"));
        assert_eq!(read(t, "种花", 0).as_deref(), Some("zhong4"));
        assert_eq!(read(t, "折了本", 0).as_deref(), Some("she2"));
        assert_eq!(read(t, "折老本", 0).as_deref(), Some("she2"));
        assert_eq!(read(t, "折纸", 0), None);
    }

    #[test]
    fn table_parses() {
        assert!(PolyphoneWords::get().by_char.len() > 200);
    }

    #[test]
    #[should_panic(expected = "does not mark the character")]
    fn a_pattern_without_its_character_is_an_error() {
        PolyphoneWords::parse("省 sheng3 [各外][省]");
    }
}
