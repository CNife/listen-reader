//! Embedded BSD-2-Clause CMUdict (`cmudict.bin.zlib`) front-coded binary loader.

use std::cmp::Ordering;

use crate::symbols::{unpack_phone, Phone};

static CMUDICT_ZLIB: &[u8] = include_bytes!("../data/cmudict.bin.zlib");

#[inline]
fn read_u16_le(bytes: &[u8], off: usize) -> u16 {
    u16::from_le_bytes([bytes[off], bytes[off + 1]])
}

#[inline]
fn read_u32_le(bytes: &[u8], off: usize) -> u32 {
    u32::from_le_bytes([bytes[off], bytes[off + 1], bytes[off + 2], bytes[off + 3]])
}

pub struct CmuLexicon {
    data: Box<[u8]>,
    word_count: usize,
    block_size: usize,
    block_count: usize,
    word_offsets: Vec<u32>,
    phone_offsets: Vec<u32>,
    word_blob_off: usize,
    phone_blob_off: usize,
}

impl CmuLexicon {
    pub fn load_embedded() -> Self {
        let data = miniz_oxide::inflate::decompress_to_vec_zlib(CMUDICT_ZLIB)
            .expect("valid embedded cmudict.bin.zlib")
            .into_boxed_slice();
        let b: &[u8] = &data;
        assert!(&b[0..8] == b"ENLEX002", "invalid cmudict.bin magic");
        let word_count = read_u32_le(b, 8) as usize;
        let block_size = read_u16_le(b, 12) as usize;
        let block_count = read_u32_le(b, 16) as usize;

        let word_lens_off = 20;
        let phone_lens_off = word_lens_off + block_count * 2;
        let word_blob_off = phone_lens_off + block_count * 2;

        let mut word_offsets = Vec::with_capacity(block_count + 1);
        let mut phone_offsets = Vec::with_capacity(block_count + 1);
        let mut w_acc = 0u32;
        let mut p_acc = 0u32;
        for i in 0..block_count {
            word_offsets.push(w_acc);
            phone_offsets.push(p_acc);
            w_acc += read_u16_le(b, word_lens_off + i * 2) as u32;
            p_acc += read_u16_le(b, phone_lens_off + i * 2) as u32;
        }
        word_offsets.push(w_acc);
        phone_offsets.push(p_acc);

        let phone_blob_off = word_blob_off + (w_acc as usize);
        debug_assert_eq!(phone_blob_off + (p_acc as usize), b.len());

        Self {
            data,
            word_count,
            block_size,
            block_count,
            word_offsets,
            phone_offsets,
            word_blob_off,
            phone_blob_off,
        }
    }

    pub fn word_count(&self) -> usize {
        self.word_count
    }

    #[inline]
    fn block_first_word(&self, block_idx: usize) -> &[u8] {
        let start = self.word_blob_off + self.word_offsets[block_idx] as usize;
        let b = &self.data;
        debug_assert_eq!(b[start], 0);
        let slen = b[start + 1] as usize;
        &b[start + 2..start + 2 + slen]
    }

    /// O(log(block_count)) lookup of an ASCII lowercase word in CMUdict.
    pub fn lookup(&self, word: &str) -> Option<Vec<Phone>> {
        if word.is_empty() || !word.is_ascii() || self.block_count == 0 {
            return None;
        }
        let target_buf: String;
        let target = if word.bytes().any(|c| c.is_ascii_uppercase()) {
            target_buf = word.to_ascii_lowercase();
            target_buf.as_bytes()
        } else {
            word.as_bytes()
        };

        // Binary search the last block whose first word <= target.
        let mut lo = 0usize;
        let mut hi = self.block_count;
        while lo < hi {
            let mid = lo + (hi - lo) / 2;
            match self.block_first_word(mid).cmp(target) {
                Ordering::Less | Ordering::Equal => lo = mid + 1,
                Ordering::Greater => hi = mid,
            }
        }
        if lo == 0 {
            return None;
        }
        let block_idx = lo - 1;

        let w_start = self.word_blob_off + self.word_offsets[block_idx] as usize;
        let w_end = self.word_blob_off + self.word_offsets[block_idx + 1] as usize;
        let b = &self.data;

        let mut w_pos = w_start;
        let mut cur_word = Vec::with_capacity(32);
        let mut entry_in_block = 0usize;
        let mut found_idx = None;

        while w_pos < w_end {
            let plen = b[w_pos] as usize;
            let slen = b[w_pos + 1] as usize;
            w_pos += 2;
            cur_word.truncate(plen);
            cur_word.extend_from_slice(&b[w_pos..w_pos + slen]);
            w_pos += slen;

            match cur_word.as_slice().cmp(target) {
                Ordering::Equal => {
                    found_idx = Some(entry_in_block);
                    break;
                }
                Ordering::Greater => return None,
                Ordering::Less => {}
            }
            entry_in_block += 1;
            debug_assert!(entry_in_block <= self.block_size);
        }

        let target_idx = found_idx?;
        let p_start = self.phone_blob_off + self.phone_offsets[block_idx] as usize;
        let p_end = self.phone_blob_off + self.phone_offsets[block_idx + 1] as usize;
        let mut p_pos = p_start;
        let mut cur_phones = Vec::with_capacity(24);
        let mut idx = 0usize;

        while p_pos < p_end {
            let plen = b[p_pos] as usize;
            let slen = b[p_pos + 1] as usize;
            p_pos += 2;
            cur_phones.truncate(plen);
            cur_phones.extend_from_slice(&b[p_pos..p_pos + slen]);
            p_pos += slen;

            if idx == target_idx {
                return Some(cur_phones.into_iter().map(unpack_phone).collect());
            }
            idx += 1;
        }
        None
    }

    pub fn contains(&self, word: &str) -> bool {
        self.lookup(word).is_some()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cmudict_lookups() {
        let lex = CmuLexicon::load_embedded();
        assert!(lex.word_count() > 120_000);
        let apple: Vec<String> = lex
            .lookup("apple")
            .unwrap()
            .into_iter()
            .map(Phone::to_arpa)
            .collect();
        assert_eq!(apple, vec!["AE1", "P", "AH0", "L"]);

        let hour: Vec<String> = lex
            .lookup("hour")
            .unwrap()
            .into_iter()
            .map(Phone::to_arpa)
            .collect();
        assert_eq!(hour, vec!["AW1", "ER0"]);

        let univ: Vec<String> = lex
            .lookup("university")
            .unwrap()
            .into_iter()
            .map(Phone::to_arpa)
            .collect();
        assert_eq!(univ[0], "Y");

        assert!(lex.lookup("nonexistent_xyzzy_word").is_none());
    }
}
