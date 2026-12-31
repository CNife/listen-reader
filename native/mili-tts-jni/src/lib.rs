mod bilingual;

use std::any::Any;
use std::collections::HashMap;
use std::sync::{LazyLock, Mutex};

use chibi_core::memory;
use chibi_tts::film::FilmAdapter;
use chibi_tts::model::{Model, Options};
use en_frontend::EnFrontend;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jfloat, jfloatArray, jint, jstring};
use jni::JNIEnv;
use zh_frontend::{MiliYomiZh, ZhFrontend};

use crate::bilingual::{read_sentences, BilingualSentence};

const PEAK_LIMIT: f32 = 0.99;
const REST_CHUNK_DIVISOR: usize = 100;
const REST_THRESHOLD: f32 = 0.04;

fn limit_peak(audio: &mut [f32]) -> Result<(), String> {
    let mut loudest = 0.0f32;
    for &sample in audio.iter() {
        if !sample.is_finite() {
            return Err("synthesized audio contained a non-finite sample".to_string());
        }
        let abs = sample.abs();
        if abs > loudest {
            loudest = abs;
        }
    }
    if loudest > PEAK_LIMIT {
        let scale = PEAK_LIMIT / loudest;
        for sample in audio.iter_mut() {
            *sample *= scale;
        }
    }
    Ok(())
}

struct LoadedTrunk {
    model: Model<'static>,
    symbols_to_id: HashMap<String, usize>,
}

impl LoadedTrunk {
    fn from_model(model: Model<'static>) -> Self {
        let symbols_to_id = model
            .config
            .symbols
            .iter()
            .enumerate()
            .map(|(id, sym)| (sym.clone(), id))
            .collect();
        Self { model, symbols_to_id }
    }
}

struct Mili {
    zh_frontend: ZhFrontend,
    en_frontend: EnFrontend,
    yomi: Option<MiliYomiZh>,
    trunk: Option<LoadedTrunk>,
    adapters: Vec<FilmAdapter<'static>>,
}

impl Mili {
    fn new() -> Self {
        Self {
            zh_frontend: ZhFrontend::new(),
            en_frontend: EnFrontend::new(),
            yomi: None,
            trunk: None,
            adapters: Vec::new(),
        }
    }

    fn load_yomi_bytes(&mut self, bytes: &[u8]) -> Result<(), String> {
        if self.yomi.is_some() {
            return Ok(());
        }
        self.yomi = Some(MiliYomiZh::from_bytes(bytes)?);
        Ok(())
    }

    fn load_trunk_static(&mut self, bytes: &'static [u8]) -> Result<(), String> {
        if self.trunk.is_some() {
            return Ok(());
        }
        let file = chibi_core::gguf::read(bytes)?;
        let model = Model::new(&file)?;
        self.trunk = Some(LoadedTrunk::from_model(model));
        Ok(())
    }

    fn load_adapter_static(&mut self, bytes: &'static [u8]) -> Result<usize, String> {
        let trunk = self
            .trunk
            .as_ref()
            .ok_or_else(|| "call load_trunk first".to_string())?;
        let file = chibi_core::gguf::read(bytes)?;
        let adapter = FilmAdapter::new(&file, &trunk.model.config)?;
        self.adapters.push(adapter);
        Ok(self.adapters.len() - 1)
    }

    fn sample_rate(&self) -> u32 {
        self.trunk
            .as_ref()
            .map_or(24_000, |t| t.model.config.sample_rate as u32)
    }

    fn read_bilingual(&self, text: &str) -> Vec<BilingualSentence> {
        read_sentences(&self.zh_frontend, &self.en_frontend, self.yomi.as_ref(), text)
    }

    fn synthesize_sentence(
        &self,
        sentence: &BilingualSentence,
        adapter: usize,
        speed: f32,
        pitch_shift: f32,
        seed: u32,
    ) -> Result<Vec<f32>, String> {
        let trunk = self
            .trunk
            .as_ref()
            .ok_or_else(|| "call load_trunk first".to_string())?;
        let film = self
            .adapters
            .get(adapter)
            .ok_or_else(|| "call load_adapter first".to_string())?;
        let ids: Vec<usize> = sentence
            .symbols
            .iter()
            .map(|symbol| {
                trunk
                    .symbols_to_id
                    .get(symbol)
                    .copied()
                    .ok_or_else(|| format!("unknown symbol {symbol}"))
            })
            .collect::<Result<_, _>>()?;
        let stress: Vec<usize> = sentence.tones.iter().map(|&t| usize::from(t)).collect();
        let options = Options {
            voice: 0,
            speed,
            pitch_shift,
            pitch_range: 1.0,
            seed,
        };
        let mut out = trunk
            .model
            .synthesize_with_film::<String>(&ids, &stress, &options, Some(film), None, None, Ok)?;
        limit_peak(&mut out.audio)?;
        Ok(out.audio)
    }

    fn synthesize(&self, text: &str, adapter: usize, speed: f32, seed: u32) -> Result<Vec<f32>, String> {
        let sentences = self.read_bilingual(text);
        if sentences.is_empty() {
            return Err("no pronounceable text".to_string());
        }
        let rate = self.sample_rate() as usize;
        let chunk = (rate / REST_CHUNK_DIVISOR).max(1);
        let mut audio = Vec::new();
        for (index, sentence) in sentences.iter().enumerate() {
            let sentence_speed = if speed > 0.0 {
                (speed * sentence.default_speed).clamp(0.25, 4.0)
            } else {
                sentence.default_speed
            };
            let part = self.synthesize_sentence(sentence, adapter, sentence_speed, 0.0, seed)?;
            let rest = if index + 1 < sentences.len() {
                trailing_rest(sentence)
            } else {
                0.0
            };
            append_with_rest(&mut audio, &part, rest, rate, chunk);
        }
        Ok(audio)
    }
}

fn trailing_rest(sentence: &BilingualSentence) -> f32 {
    let mark = sentence
        .symbols
        .get(sentence.symbols.len().saturating_sub(2))
        .map(String::as_str);
    match mark {
        Some(".") | Some("!") | Some("?") | Some("…") => 0.5,
        Some(",") | Some(";") => 0.25,
        _ => 0.0,
    }
}

fn rest_target_len(audio: &[f32], seconds: f32, rate: usize, chunk: usize) -> usize {
    if seconds <= 0.0 || audio.is_empty() {
        return audio.len();
    }
    let last_loud = audio
        .chunks(chunk)
        .rposition(|chunk| chunk.iter().any(|sample| sample.abs() > REST_THRESHOLD));
    let Some(last_chunk) = last_loud else {
        return audio.len();
    };
    ((last_chunk + 1) * chunk + (seconds * rate as f32).ceil() as usize).max(audio.len())
}

fn append_with_rest(audio: &mut Vec<f32>, part: &[f32], rest: f32, rate: usize, chunk: usize) {
    let start = audio.len();
    let target = start + rest_target_len(part, rest, rate, chunk);
    audio.extend_from_slice(part);
    if audio.len() < target {
        audio.resize(target, 0.0);
    }
}

fn aligned_words(bytes: &[u8]) -> Vec<u32> {
    let mut words = vec![0u32; bytes.len().div_ceil(4).max(1)];
    let aligned = unsafe { std::slice::from_raw_parts_mut(words.as_mut_ptr().cast::<u8>(), bytes.len()) };
    aligned.copy_from_slice(bytes);
    words
}

fn validate_trunk_bytes(bytes: &[u8]) -> Result<(), String> {
    let words = aligned_words(bytes);
    let aligned = unsafe { std::slice::from_raw_parts(words.as_ptr().cast::<u8>(), bytes.len()) };
    let file = chibi_core::gguf::read(aligned)?;
    Model::new(&file)?;
    Ok(())
}

fn validate_adapter_bytes(bytes: &[u8], trunk: &LoadedTrunk) -> Result<(), String> {
    let words = aligned_words(bytes);
    let aligned = unsafe { std::slice::from_raw_parts(words.as_ptr().cast::<u8>(), bytes.len()) };
    let file = chibi_core::gguf::read(aligned)?;
    FilmAdapter::new(&file, &trunk.model.config)?;
    Ok(())
}

struct GlobalMili(Option<Mili>);

unsafe impl Send for GlobalMili {}

fn panic_text(payload: Box<dyn Any + Send>) -> String {
    if let Some(text) = payload.downcast_ref::<&str>() {
        (*text).to_string()
    } else if let Some(text) = payload.downcast_ref::<String>() {
        text.clone()
    } else {
        "native panic".to_string()
    }
}

fn guarded<T: Copy>(env: &mut JNIEnv, default: T, body: impl FnOnce(&mut JNIEnv) -> Result<T, String>) -> T {
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| body(env))) {
        Ok(Ok(value)) => value,
        Ok(Err(message)) => {
            let _ = env.throw_new("java/lang/RuntimeException", message);
            default
        }
        Err(payload) => {
            let _ = env.throw_new("java/lang/RuntimeException", format!("native panic: {}", panic_text(payload)));
            default
        }
    }
}

fn read_byte_array(env: &mut JNIEnv, array: &JByteArray) -> Result<Vec<u8>, String> {
    let length = env
        .get_array_length(array)
        .map_err(|error| format!("read byte array length: {error}"))?;
    if length < 0 {
        return Err("negative byte array length".to_string());
    }
    let mut raw = vec![0i8; length as usize];
    env.get_byte_array_region(array, 0, &mut raw)
        .map_err(|error| format!("read byte array: {error}"))?;
    let mut bytes = vec![0u8; raw.len()];
    for (index, value) in raw.iter().enumerate() {
        bytes[index] = *value as u8;
    }
    Ok(bytes)
}

fn read_string(env: &mut JNIEnv, text: &JString) -> Result<String, String> {
    let java = env
        .get_string(text)
        .map_err(|error| format!("read text argument: {error}"))?;
    Ok(java.to_string_lossy().into_owned())
}

fn lock_mili() -> std::sync::MutexGuard<'static, GlobalMili> {
    static GLOBAL_MILI: LazyLock<Mutex<GlobalMili>> =
        LazyLock::new(|| Mutex::new(GlobalMili(Some(Mili::new()))));
    GLOBAL_MILI.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeLoadYomi(
    mut env: JNIEnv,
    _class: JClass,
    bytes: JByteArray,
) {
    guarded(&mut env, (), |env| {
        let bytes = read_byte_array(env, &bytes)?;
        let mut slot = lock_mili();
        let mili = slot.0.get_or_insert_with(Mili::new);
        mili.load_yomi_bytes(&bytes)
    });
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeLoadTrunk(
    mut env: JNIEnv,
    _class: JClass,
    bytes: JByteArray,
) {
    guarded(&mut env, (), |env| {
        let bytes = read_byte_array(env, &bytes)?;
        let mut slot = lock_mili();
        let mili = slot.0.get_or_insert_with(Mili::new);
        if mili.trunk.is_some() {
            return Ok(());
        }
        validate_trunk_bytes(&bytes)?;
        let aligned = memory::leak_aligned(&bytes);
        mili.load_trunk_static(aligned)
    });
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeLoadAdapter(
    mut env: JNIEnv,
    _class: JClass,
    bytes: JByteArray,
) -> jint {
    guarded(&mut env, -1, |env| {
        let bytes = read_byte_array(env, &bytes)?;
        let mut slot = lock_mili();
        let mili = slot.0.get_or_insert_with(Mili::new);
        {
            let trunk = mili
                .trunk
                .as_ref()
                .ok_or_else(|| "call load_trunk first".to_string())?;
            validate_adapter_bytes(&bytes, trunk)?;
        }
        let aligned = memory::leak_aligned(&bytes);
        mili.load_adapter_static(aligned)
            .map(|handle| handle as jint)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeSynthesize(
    mut env: JNIEnv,
    _class: JClass,
    text: jstring,
    adapter: jint,
    speed: jfloat,
    seed: jint,
) -> jfloatArray {
    let default = std::ptr::null_mut();
    guarded(&mut env, default, |env| {
        if adapter < 0 {
            return Err("invalid adapter handle".to_string());
        }
        let text_ref = unsafe { JString::from_raw(text) };
        let text = read_string(env, &text_ref)?;
        if text.trim().is_empty() {
            return Err("没有可合成的文本".to_string());
        }
        let slot = lock_mili();
        let mili = slot
            .0
            .as_ref()
            .ok_or_else(|| "native handle is closed".to_string())?;
        let audio = mili.synthesize(&text, adapter as usize, speed, seed as u32)?;
        let array = env
            .new_float_array(audio.len() as i32)
            .map_err(|error| format!("allocate audio array: {error}"))?;
        env.set_float_array_region(&array, 0, &audio)
            .map_err(|error| format!("write audio array: {error}"))?;
        Ok(array.into_raw())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeSampleRate(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    guarded(&mut env, 24_000, |_env| {
        let slot = lock_mili();
        Ok(slot.0.as_ref().map_or(24_000, |mili| mili.sample_rate() as jint))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_cnife_listenreader_tts_MiliTtsNative_nativeRelease(
    mut env: JNIEnv,
    _class: JClass,
) {
    guarded(&mut env, (), |_env| {
        let mut slot = lock_mili();
        slot.0 = None;
        Ok(())
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn append_with_rest_adds_silence_after_each_sentence() {
        let mut audio = Vec::new();
        let first = vec![0.5f32; 240];
        let second = vec![0.25f32; 240];
        append_with_rest(&mut audio, &first, 0.5, 24000, 240);
        let first_len = audio.len();
        append_with_rest(&mut audio, &second, 0.25, 24000, 240);
        assert_eq!(first_len, 240 + 12000);
        let second_len = first_len + 240 + 6000;
        assert_eq!(audio.len(), second_len);
        assert!(audio[240..first_len].iter().all(|sample| *sample == 0.0));
        assert_eq!(audio[first_len], 0.25);
        assert!(audio[first_len + 240..second_len].iter().all(|sample| *sample == 0.0));
    }
}
