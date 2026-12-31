//! Compresses the word table for the binary; `src/polyphone_words.txt` stays the only source.

use std::{env, fs, path::Path};

fn main() {
    let source = "src/polyphone_words.txt";
    println!("cargo:rerun-if-changed={source}");
    println!("cargo:rerun-if-changed=build.rs");
    let text = fs::read(source).expect("read the word table");
    let out = Path::new(&env::var_os("OUT_DIR").expect("OUT_DIR")).join("polyphone_words.txt.zlib");
    fs::write(out, miniz_oxide::deflate::compress_to_vec_zlib(&text, 10)).expect("write the word table");
}
