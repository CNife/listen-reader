//! Curated modern tech/brand/proper-noun overrides, pronounceable acronyms,
//! letter-spelled acronyms, and General American letter/digit spelling tables.

use crate::symbols::{parse_arpa_seq, Phone, STRESS_PRIMARY, STRESS_SECONDARY};

/// Sorted lowercase table of curated modern tech, AI, brand, media, and loanword
/// pronunciations (overrides CMUdict or fills post-2015 gaps).
pub const TECH_OVERRIDES: &[(&str, &str)] = &[
    ("ableton", "EY1 B AH0 L T AH0 N"),
    ("aftereffects", "AE1 F T ER0 IH0 F EH1 K T S"),
    ("airbnb", "EH1 R B IY2 EH2 N B IY1"),
    ("airbyte", "EH1 R B AY2 T"),
    ("airflow", "EH1 R F L OW2"),
    ("airpods", "EH1 R P AA2 D Z"),
    ("akamai", "AA1 K AH0 M AY2"),
    ("alacritty", "AH0 L AE1 K R IH0 T IY0"),
    ("alexa", "AH0 L EH1 K S AH0"),
    ("algolia", "AE0 L G OW1 L IY0 AH0"),
    ("alipay", "AA1 L IY0 P EY2"),
    ("android", "AE1 N D R OY2 D"),
    ("anker", "AE1 NG K ER0"),
    ("anki", "AA1 NG K IY0"),
    ("ansible", "AE1 N S AH0 B AH0 L"),
    ("anthropic", "AE0 N TH R AA1 P IH0 K"),
    ("argocd", "AA1 R G OW0 S IY2 D IY1"),
    ("arpabet", "AA1 R P AH0 B EH2 T"),
    ("arxiv", "AA1 R K AY2 V"),
    ("ascii", "AE1 S K IY0"),
    ("assemblyai", "AH0 S EH1 M B L IY0 EY2 AY1"),
    ("asus", "EY1 S UW2 S"),
    ("audible", "AO1 D AH0 B AH0 L"),
    ("awq", "EY2 D AH1 B AH0 L Y UW0 K Y UW1"),
    ("axum", "AE1 K S AH0 M"),
    ("azure", "AE1 ZH ER0"),
    ("bazel", "B EY1 Z AH0 L"),
    ("beyerdynamic", "B AY1 ER0 D AY0 N AE1 M IH0 K"),
    ("bigquery", "B IH1 G K W IH1 R IY0"),
    ("bilibili", "B IY1 L IY0 B IY1 L IY0"),
    ("bitbucket", "B IH1 T B AH2 K IH0 T"),
    ("bitcoin", "B IH1 T K OY2 N"),
    ("bluesky", "B L UW1 S K AY2"),
    ("bluetooth", "B L UW1 T UW2 TH"),
    ("brotli", "B R AA1 T L IY0"),
    ("btrfs", "B AH1 T ER0 EH2 F EH1 S"),
    ("bytedance", "B AY1 T D AE2 N S"),
    ("cafe", "K AE0 F EY1"),
    ("cargo", "K AA1 R G OW0"),
    ("cartesia", "K AA0 R T IY1 ZH AH0"),
    ("chatgpt", "CH AE1 T JH IY2 P IY2 T IY1"),
    ("chibi", "CH IY1 B IY0"),
    ("chrome", "K R OW1 M"),
    ("clang", "K L AE1 NG"),
    ("claude", "K L AO1 D"),
    ("cliche", "K L IY0 SH EY1"),
    ("clickhouse", "K L IH1 K HH AW2 S"),
    ("clippy", "K L IH1 P IY0"),
    ("cloudflare", "K L AW1 D F L EH2 R"),
    ("cmake", "S IY1 M EY2 K"),
    ("co-op", "K OW1 AA2 P"),
    ("colab", "K OW1 L AE2 B"),
    ("comfyui", "K AH1 M F IY0 Y UW2 AY1"),
    ("commonvoice", "K AA1 M AH0 N V OY1 S"),
    ("conda", "K AA1 N D AH0"),
    ("confluence", "K AA1 N F L UW0 AH0 N S"),
    ("containerd", "K AH0 N T EY1 N ER0 D IY1"),
    ("copilot", "K OW1 P AY2 L AH0 T"),
    ("coursera", "K AO0 R S EH1 R AH0"),
    ("covid", "K OW1 V IH0 D"),
    ("cuda", "K UW1 D AH0"),
    ("cursor", "K ER1 S ER0"),
    ("cython", "S AY1 TH AA2 N"),
    ("dagster", "D AE1 G S T ER0"),
    ("dask", "D AE1 S K"),
    ("databricks", "D EY1 T AH0 B R IH2 K S"),
    ("datadog", "D EY1 T AH0 D AO2 G"),
    ("debian", "D EH1 B IY0 AH0 N"),
    ("deepgram", "D IY1 P G R AE2 M"),
    ("deepmind", "D IY1 P M AY2 N D"),
    ("deepspeed", "D IY1 P S P IY2 D"),
    ("deno", "D IY1 N OW0"),
    ("diffusers", "D IH0 F Y UW1 Z ER0 Z"),
    ("digitalocean", "D IH1 JH IH0 T AH0 L OW1 SH AH0 N"),
    ("directx", "D ER0 EH1 K T EH1 K S"),
    ("discord", "D IH1 S K AO2 R D"),
    ("django", "JH AE1 NG G OW0"),
    ("dji", "D IY2 JH EY2 AY1"),
    ("docker", "D AA1 K ER0"),
    ("dolby", "D OW1 L B IY0"),
    ("doordash", "D AO1 R D AE2 SH"),
    ("duckdb", "D AH1 K D IY2 B IY1"),
    ("duolingo", "D UW2 OW0 L IH1 NG G OW0"),
    ("e-mail", "IY1 M EY2 L"),
    ("ebpf", "IY2 B IY2 P IY2 EH1 F"),
    ("elasticsearch", "IH0 L AE1 S T IH0 K S ER1 CH"),
    ("elevenlabs", "IH0 L EH1 V AH0 N L AE1 B Z"),
    ("elixir", "IH0 L IH1 K S ER0"),
    ("emacs", "IY1 M AE2 K S"),
    ("entree", "AA1 N T R EY2"),
    ("esbuild", "IY2 EH2 S B IH1 L D"),
    ("esim", "IY1 S IH2 M"),
    ("eslint", "IY2 EH2 S L IH1 N T"),
    ("ethereum", "IH0 TH IH1 R IY0 AH0 M"),
    ("ethernet", "IY1 TH ER0 N EH2 T"),
    ("facade", "F AH0 S AA1 D"),
    ("faiss", "F EY1 S"),
    ("fastapi", "F AE1 S T EY2 P IY2 AY1"),
    ("ffmpeg", "EH2 F EH2 F EH1 M P EH2 G"),
    ("fiance", "F IY0 AA1 N S EY2"),
    ("figma", "F IH1 G M AH0"),
    ("firefox", "F AY1 ER0 F AA2 K S"),
    ("fitbit", "F IH1 T B IH2 T"),
    ("fivetran", "F AY1 V T R AE2 N"),
    ("flashattention", "F L AE1 SH AH0 T EH1 N SH AH0 N"),
    ("flatbuffers", "F L AE1 T B AH1 F ER0 Z"),
    ("flutter", "F L AH1 T ER0"),
    ("fujifilm", "F UW1 JH IY0 F IH2 L M"),
    ("garcon", "G AA0 R S AO1 N"),
    ("garmin", "G AA1 R M IH0 N"),
    ("gemini", "JH EH1 M IH0 N AY2"),
    ("ggml", "JH IY2 JH IY2 EH2 M EH1 L"),
    ("gguf", "JH IY2 JH IY2 Y UW2 EH1 F"),
    ("ghibli", "JH IH1 B L IY0"),
    ("ghostty", "G OW1 S T IY0"),
    ("gif", "G IH1 F"),
    ("github", "G IH1 T HH AH2 B"),
    ("gitlab", "G IH1 T L AE2 B"),
    ("godot", "G AH0 D OW1"),
    ("golang", "G OW1 L AE2 NG"),
    ("goodreads", "G UH1 D R IY2 D Z"),
    ("gopro", "G OW1 P R OW2"),
    ("gptq", "JH IY2 P IY2 T IY2 K Y UW1"),
    ("grafana", "G R AH0 F AA1 N AH0"),
    ("graphql", "G R AE1 F K Y UW2 EH1 L"),
    ("grpc", "JH IY2 AA2 R P IY2 S IY1"),
    ("gstreamer", "JH IY1 S T R IY2 M ER0"),
    ("gui", "G UW1 IY0"),
    ("haproxy", "EY2 CH EY2 P R AA1 K S IY0"),
    ("harfbuzz", "HH AA1 R F B AH2 Z"),
    ("haskell", "HH AE1 S K AH0 L"),
    ("heroku", "HH ER0 OW1 K UW0"),
    ("hetzner", "HH EH1 T S N ER0"),
    ("homebrew", "HH OW1 M B R UW2"),
    ("htmx", "EY2 CH T IY2 EH2 M EH1 K S"),
    ("huawei", "HH W AA1 W EY2"),
    ("hubspot", "HH AH1 B S P AA2 T"),
    ("huggingface", "HH AH1 G IH0 NG F EY2 S"),
    ("instacart", "IH1 N S T AH0 K AA2 R T"),
    ("instagram", "IH1 N S T AH0 G R AE2 M"),
    ("intellij", "IH0 N T EH1 L IH0 JH EY2"),
    ("ios", "AY2 OW2 EH1 S"),
    ("ipad", "AY1 P AE2 D"),
    ("iphone", "AY1 F OW2 N"),
    ("jalapeno", "HH AA2 L AH0 P EY1 N Y OW0"),
    ("javascript", "JH AA1 V AH0 S K R IH2 P T"),
    ("jax", "JH AE1 K S"),
    ("jetbrains", "JH EH1 T B R EY2 N Z"),
    ("jira", "JH IH1 R AH0"),
    ("jpeg", "JH EY1 P EH2 G"),
    ("json", "JH EY1 S AA0 N"),
    ("jupyter", "JH UW1 P IH0 T ER0"),
    ("kafka", "K AA1 F K AH0"),
    ("kaggle", "K AE1 G AH0 L"),
    ("kindle", "K IH1 N D AH0 L"),
    ("kling", "K L IH1 NG"),
    ("kotlin", "K AA1 T L IH0 N"),
    ("kubernetes", "K UW2 B ER0 N EH1 T IY0 Z"),
    ("langchain", "L AE1 NG CH EY2 N"),
    ("leetcode", "L IY1 T K OW2 D"),
    ("leica", "L AY1 K AH0"),
    ("lenovo", "L AH0 N OW1 V OW0"),
    ("letterboxd", "L EH1 T ER0 B AA2 K S T"),
    ("libritts", "L IY1 B R IY0 T IY2 T IY2 EH1 S"),
    ("lidar", "L AY1 D AA2 R"),
    ("linkedin", "L IH1 NG K T IH2 N"),
    ("linode", "L IH1 N OW2 D"),
    ("linux", "L IH1 N AH0 K S"),
    ("linxi", "L IH1 N SH IY0"),
    ("llama", "L AA1 M AH0"),
    ("llamaindex", "L AA1 M AH0 IH1 N D EH2 K S"),
    ("llvm", "EH2 L EH2 L V IY2 EH1 M"),
    ("lmstudio", "EH2 L EH2 M S T UW1 D IY0 OW0"),
    ("logitech", "L AA1 JH IH0 T EH2 K"),
    ("logseq", "L AO1 G S IY2 K"),
    ("lora", "L AO1 R AH0"),
    ("luchuan", "L UW1 CH W AA2 N"),
    ("lyft", "L IH1 F T"),
    ("macbook", "M AE1 K B UH2 K"),
    ("macos", "M AE1 K OW2 EH1 S"),
    ("magsafe", "M AE1 G S EY2 F"),
    ("mastodon", "M AE1 S T AH0 D AA2 N"),
    ("matplotlib", "M AE1 T P L AA2 T L IH2 B"),
    ("midjourney", "M IH1 D JH ER2 N IY0"),
    ("mili", "M IY1 L IY0"),
    ("milvus", "M IH1 L V AH0 S"),
    ("mistral", "M IH1 S T R AH0 L"),
    ("mixpanel", "M IH1 K S P AE2 N AH0 L"),
    ("miyazaki", "M IY2 Y AA0 Z AA1 K IY0"),
    ("mlflow", "EH2 M EH2 L F L OW1"),
    ("mlx", "EH2 M EH2 L EH1 K S"),
    ("mojo", "M OW1 JH OW0"),
    ("mozilla", "M OW0 Z IH1 L AH0"),
    ("mpeg", "EH1 M P EH2 G"),
    ("mypy", "M AY1 P AY2"),
    ("mysql", "M AY1 EH2 S K Y UW2 EH1 L"),
    ("naive", "N AY0 IY1 V"),
    ("nasa", "N AE1 S AH0"),
    ("nato", "N EY1 T OW0"),
    ("neovim", "N IY1 OW0 V IH2 M"),
    ("netflix", "N EH1 T F L IH2 K S"),
    ("netlify", "N EH1 T L IH0 F AY2"),
    ("nextjs", "N EH1 K S T JH EY2 EH1 S"),
    ("nginx", "EH1 N JH IH0 N EH1 K S"),
    ("ngrok", "EH1 N G R AA2 K"),
    ("nintendo", "N IH0 N T EH1 N D OW0"),
    ("nixos", "N IH1 K S OW2 EH1 S"),
    ("nodejs", "N OW1 D JH EY2 EH1 S"),
    ("notion", "N OW1 SH AH0 N"),
    ("numba", "N AH1 M B AH0"),
    ("numpy", "N AH1 M P AY2"),
    ("nuxt", "N AH1 K S T"),
    ("nvidia", "EH0 N V IH1 D IY0 AH0"),
    ("oauth", "OW1 AO2 TH"),
    ("obsidian", "AH0 B S IH1 D IY0 AH0 N"),
    ("ollama", "OW0 L AA1 M AH0"),
    ("onnx", "AA1 N IH0 K S"),
    ("openai", "OW1 P AH0 N EY2 AY1"),
    ("openapi", "OW1 P AH0 N EY2 P IY2 AY1"),
    ("opencv", "OW1 P AH0 N S IY2 V IY1"),
    ("opengl", "OW1 P AH0 N JH IY2 EH1 L"),
    ("opentofu", "OW1 P AH0 N T OW1 F UW0"),
    ("openvpn", "OW1 P AH0 N V IY2 P IY2 EH1 N"),
    ("oura", "AO1 R AH0"),
    ("oyomi", "OW0 Y OW1 M IY0"),
    ("pagerduty", "P EY1 JH ER0 D UW1 T IY0"),
    ("pandas", "P AE1 N D AH0 Z"),
    ("parquet", "P AA0 R K EY1"),
    ("patreon", "P EY1 T R IY0 AA2 N"),
    ("paypal", "P EY1 P AE2 L"),
    ("peloton", "P EH1 L AH0 T AA2 N"),
    ("perplexity", "P ER0 P L EH1 K S AH0 T IY0"),
    ("pinecone", "P AY1 N K OW2 N"),
    ("pipewire", "P AY1 P W AY2 ER0"),
    ("playstation", "P L EY1 S T EY2 SH AH0 N"),
    ("plotly", "P L AA1 T L IY0"),
    ("pnpm", "P IY2 EH2 N P IY2 EH1 M"),
    ("podman", "P AA1 D M AE2 N"),
    ("polars", "P OW1 L ER0 Z"),
    ("posix", "P AA1 Z IH0 K S"),
    ("postgresql", "P OW1 S T G R EH2 S K Y UW2 EH1 L"),
    ("posthog", "P OW1 S T HH AO2 G"),
    ("prettier", "P R IH1 T IY0 ER0"),
    ("prisma", "P R IH1 Z M AH0"),
    ("prometheus", "P R AH0 M IY1 TH IY0 AH0 S"),
    ("protobuf", "P R OW1 T OW0 B AH2 F"),
    ("pulumi", "P UW0 L UW1 M IY0"),
    ("pycharm", "P AY1 CH AA2 R M"),
    ("pydantic", "P AY0 D AE1 N T IH0 K"),
    ("pypi", "P AY1 P IY2 AY1"),
    ("pytest", "P AY1 T EH2 S T"),
    ("pytorch", "P AY1 T AO2 R CH"),
    ("qdrant", "K Y UW1 D R AH0 N T"),
    ("qemu", "K Y UW1 IY2 M Y UW2"),
    ("qlora", "K Y UW1 L AO1 R AH0"),
    ("quic", "K W IH1 K"),
    ("qwik", "K W IH1 K"),
    ("raycast", "R EY1 K AE2 S T"),
    ("reddit", "R EH1 D IH0 T"),
    ("redis", "R EH1 D IH0 S"),
    ("regex", "R EH1 JH EH2 K S"),
    ("reqwest", "R IH0 K W EH1 S T"),
    ("resume", "R EH1 Z AH0 M EY2"),
    ("ripgrep", "R IH1 P G R EH2 P"),
    ("rmsnorm", "AA2 R EH2 M EH2 S N AO1 R M"),
    ("rocm", "R AA1 K AH0 M"),
    ("rope", "R OW1 P"),
    ("rust", "R AH1 S T"),
    ("rustfmt", "R AH1 S T F AO1 R M AE2 T"),
    ("rustup", "R AH1 S T AH2 P"),
    ("safari", "S AH0 F AA1 R IY0"),
    ("safetensors", "S EY1 F T EH1 N S ER0 Z"),
    ("salesforce", "S EY1 L Z F AO2 R S"),
    ("scala", "S K AA1 L AH0"),
    ("scipy", "S AY1 P AY2"),
    ("sdxl", "EH2 S D IY2 EH2 K S EH1 L"),
    ("seaborn", "S IY1 B AO2 R N"),
    ("sendgrid", "S EH1 N D G R IH2 D"),
    ("sennheiser", "S EH1 N HH AY2 Z ER0"),
    ("serde", "S ER1 D IY0"),
    ("sglang", "EH2 S JH IY2 L AE1 NG"),
    ("shopify", "SH AA1 P IH0 F AY2"),
    ("shure", "SH UH1 R"),
    ("simd", "S IH1 M D IY0"),
    ("siri", "S IH1 R IY0"),
    ("skia", "S K IY1 AH0"),
    ("slack", "S L AE1 K"),
    ("snowflake", "S N OW1 F L EY2 K"),
    ("solana", "S OW0 L AA1 N AH0"),
    ("solidjs", "S AA1 L IH0 D JH EY2 EH1 S"),
    ("sonos", "S OW1 N OW0 S"),
    ("sora", "S AO1 R AH0"),
    ("spacex", "S P EY1 S EH1 K S"),
    ("spotify", "S P AA1 T IH0 F AY2"),
    ("sqlalchemy", "EH2 S K Y UW2 EH2 L AE1 L K AH0 M IY0"),
    ("sqlite", "EH2 S K Y UW2 EH2 L L AY1 T"),
    ("strava", "S T R AA1 V AH0"),
    ("stripe", "S T R AY1 P"),
    ("substack", "S AH1 B S T AE2 K"),
    ("suno", "S UW1 N OW0"),
    ("supabase", "S UW1 P AH0 B EY2 S"),
    ("suqing", "S UW1 CH IH1 NG"),
    ("svelte", "S V EH1 L T"),
    ("swift", "S W IH1 F T"),
    ("swiglu", "S W IH1 G L UW0"),
    ("synology", "S IH0 N AA1 L AH0 JH IY0"),
    ("systemd", "S IH1 S T AH0 M D IY1"),
    ("tailscale", "T EY1 L S K EY2 L"),
    ("tailwind", "T EY1 L W IH2 N D"),
    ("tauri", "T AW1 R IY0"),
    ("telegram", "T EH1 L AH0 G R AE2 M"),
    ("tensorflow", "T EH1 N S ER0 F L OW2"),
    ("tensorrt", "T EH1 N S ER0 AA2 R T IY1"),
    ("terraform", "T EH1 R AH0 F AO2 R M"),
    ("tesla", "T EH1 S L AH0"),
    ("tiktok", "T IH1 K T AA2 K"),
    ("tmux", "T IY1 M AH2 K S"),
    ("tokio", "T OW1 K IY0 OW0"),
    ("toml", "T AA1 M AH0 L"),
    ("traefik", "T R AE1 F IH0 K"),
    ("triton", "T R AY1 T AH0 N"),
    ("trpc", "T IY2 AA2 R P IY2 S IY1"),
    ("turbopack", "T ER1 B OW0 P AE2 K"),
    ("twilio", "T W IH1 L IY0 OW0"),
    ("typescript", "T AY1 P S K R IH2 P T"),
    ("uber", "UW1 B ER0"),
    ("ubiquiti", "Y UW0 B IH1 K W IH0 T IY0"),
    ("ubuntu", "UW0 B UH1 N T UW0"),
    ("udemy", "Y UW1 D AH0 M IY0"),
    ("unicode", "Y UW1 N IH0 K OW2 D"),
    ("venmo", "V EH1 N M OW0"),
    ("veo", "V IY1 OW0"),
    ("vercel", "V ER0 S EH1 L"),
    ("vim", "V IH1 M"),
    ("vite", "V IY1 T"),
    ("vllm", "V IY2 EH2 L EH2 L EH1 M"),
    ("vocoder", "V OW1 K OW2 D ER0"),
    ("voip", "V OY1 P"),
    ("vulkan", "V AH1 L K AH0 N"),
    ("vultr", "V AH1 L CH ER0"),
    ("wandb", "W AA1 N D B IY1"),
    ("wasm", "W AA1 Z AH0 M"),
    ("wayland", "W EY1 L AH0 N D"),
    ("weaviate", "W IY1 V IY0 EY2 T"),
    ("webassembly", "W EH1 B AH0 S EH1 M B L IY0"),
    ("webgpu", "W EH1 B JH IY2 P IY2 Y UW1"),
    ("webpack", "W EH1 B P AE2 K"),
    ("webrtc", "W EH1 B AA2 R T IY2 S IY1"),
    ("wechat", "W IY1 CH AE2 T"),
    ("wezterm", "W EH1 Z T ER2 M"),
    ("whatsapp", "W AH1 T S AE2 P"),
    ("whisper", "W IH1 S P ER0"),
    ("wi-fi", "W AY1 F AY2"),
    ("wifi", "W AY1 F AY2"),
    ("wikipedia", "W IH2 K IH0 P IY1 D IY0 AH0"),
    ("wireguard", "W AY1 ER0 G AA2 R D"),
    ("x-ray", "EH1 K S R EY2"),
    ("xbox", "EH1 K S B AA2 K S"),
    ("xiaomi", "SH AW1 M IY0"),
    ("yaml", "Y AE1 M AH0 L"),
    ("youtube", "Y UW1 T UW2 B"),
    ("zelle", "Z EH1 L"),
    ("zendesk", "Z EH1 N D EH2 S K"),
    ("zig", "Z IH1 G"),
    ("zigbee", "Z IH1 G B IY2"),
    ("zsh", "Z IY1 SH EH2 L"),
    ("zstd", "Z IY1 S T AE1 N D ER0 D"),
];

/// Pronounceable ALL-CAPS acronyms (spoken as words or canonical readings rather than spelled letter-by-letter).
pub const PRONOUNCEABLE_ACRONYMS: &[(&str, &str)] = &[
    ("ANSI", "AE1 N S IY0"),
    ("ARXIV", "AA1 R K AY2 V"),
    ("ASAP", "EY1 S AE2 P"),
    ("ASCII", "AE1 S K IY0"),
    ("CORS", "K AO1 R Z"),
    ("COVID", "K OW1 V IH0 D"),
    ("CRUD", "K R AH1 D"),
    ("CUDA", "K UW1 D AH0"),
    ("DAAS", "D AE1 S"),
    ("FAQ", "EH2 F EY2 K Y UW1"),
    ("GGUF", "JH IY2 JH IY2 Y UW2 EH1 F"),
    ("GIF", "G IH1 F"),
    ("GUI", "G UW1 IY0"),
    ("IAAS", "AY1 AE2 S"),
    ("JPEG", "JH EY1 P EH2 G"),
    ("JSON", "JH EY1 S AA0 N"),
    ("KAGGLE", "K AE1 G AH0 L"),
    ("LASER", "L EY1 Z ER0"),
    ("LIDAR", "L AY1 D AA2 R"),
    ("LORA", "L AO1 R AH0"),
    ("MPEG", "EH1 M P EH2 G"),
    ("NASA", "N AE1 S AH0"),
    ("NATO", "N EY1 T OW0"),
    ("NEON", "N IY1 AA0 N"),
    ("NGINX", "EH1 N JH IH0 N EH1 K S"),
    ("OAUTH", "OW1 AO2 TH"),
    ("ONNX", "AA1 N IH0 K S"),
    ("PAAS", "P AE1 S"),
    ("PIN", "P IH1 N"),
    ("POSIX", "P AA1 Z IH0 K S"),
    ("PYPI", "P AY1 P IY2 AY1"),
    ("QUIC", "K W IH1 K"),
    ("RADAR", "R EY1 D AA2 R"),
    ("RAM", "R AE1 M"),
    ("REDIS", "R EH1 D IH0 S"),
    ("ROPE", "R OW1 P"),
    ("SAAS", "S AE1 S"),
    ("SCALA", "S K AA1 L AH0"),
    ("SCUBA", "S K UW1 B AH0"),
    ("SIM", "S IH1 M"),
    ("SIMD", "S IH1 M D IY0"),
    ("SOC", "S AA1 K"),
    ("SONAR", "S OW1 N AA2 R"),
    ("SORA", "S AO1 R AH0"),
    ("TOML", "T AA1 M AH0 L"),
    ("UNICEF", "Y UW1 N IH0 S EH2 F"),
    ("VLLM", "V IY2 EH2 L EH2 L EH1 M"),
    ("WAF", "W AE1 F"),
    ("WASM", "W AA1 Z AH0 M"),
    ("WIFI", "W AY1 F AY2"),
    ("YAML", "Y AE1 M AH0 L"),
    ("YOLO", "Y OW1 L OW0"),
];

/// Acronyms that are unambiguously spelled letter-by-letter when written in ALL-CAPS.
pub const LETTER_SPELLED_ACRONYMS: &[&str] = &[
    "ABC", "AES", "AFK", "AI", "AKS", "AMC", "AMD", "AMOLED", "API", "AR", "ASIC", "ASML", "ASR",
    "ATM", "AWS", "BA", "BBC", "BGP", "BLE", "BMW", "BRB", "BS", "CBS", "CCPA", "CD", "CDC", "CDN",
    "CEO", "CFO", "CI", "CIA", "CLI", "CMU", "CNN", "COO", "CPU", "CSRF", "CSS", "CTO", "DB",
    "DDOS", "DDR", "DHCP", "DHL", "DIY", "DJ", "DL", "DM", "DMV", "DNS", "DPO", "DPU", "DRAM",
    "EC2", "ECB", "ECDSA", "EKS", "EPA", "ESPN", "ETA", "ETH", "EU", "EV", "FAA", "FBI", "FCC",
    "FDA", "FPGA", "FTC", "FYI", "GAN", "GCC", "GCP", "GDP", "GDPR", "GKE", "GM", "GNSS", "GPS",
    "GPU", "GRPC", "GRPO", "HBO", "HDMI", "HDR", "HIPAA", "HP", "HR", "HTML", "HTTP", "HTTPS",
    "IAM", "IBM", "ID", "IEEE", "IETF", "IMF", "IMHO", "IMO", "IO", "IOT", "IP", "IRS", "ISO",
    "JBL", "JD", "JWT", "KPI", "KVM", "LCD", "LED", "LG", "LLM", "LLVM", "LOL", "MA", "MBA", "MC",
    "MD", "MIT", "ML", "MLB", "MMS", "MOE", "MS", "MTV", "NBA", "NBC", "NFC", "NFL", "NHL", "NLG",
    "NLP", "NLU", "NPR", "NPU", "NSA", "NVME", "NYU", "OCR", "OK", "OLED", "OMG", "OS", "PBS",
    "PC", "PCIE", "PDF", "PHD", "PM", "POV", "PR", "QA", "RAG", "RDS", "RFID", "RLHF", "RNN",
    "ROI", "RSA", "S3", "SDK", "SEC", "SHA", "SMS", "SQL", "SRAM", "SSA", "SSH", "SSL", "STT",
    "SUV", "TBA", "TBD", "TCP", "TLDR", "TLS", "TPU", "TSMC", "TTS", "TV", "UCLA", "UDP", "UFC",
    "UI", "UK", "UN", "UPS", "URL", "USA", "USB", "USC", "USPS", "USSR", "UTF", "UX", "VAE", "VM",
    "VP", "VPC", "VPN", "VR", "VRAM", "VW", "W3C", "WSL", "WTO", "WWE", "XML", "XR", "XSS",
];

/// Case-sensitive 2-letter ALL-CAPS acronyms that collide with common lowercase words.
/// Only expanded as letters when written in uppercase inside non-all-caps text.
pub fn is_case_sensitive_allcaps_acronym(surface: &str) -> bool {
    matches!(surface, "US" | "IT" | "AM" | "PM")
}

pub fn lookup_override(lower: &str) -> Option<Vec<Phone>> {
    TECH_OVERRIDES
        .binary_search_by_key(&lower, |&(k, _)| k)
        .ok()
        .and_then(|idx| parse_arpa_seq(TECH_OVERRIDES[idx].1))
}

pub fn lookup_pronounceable_acronym(upper: &str) -> Option<Vec<Phone>> {
    PRONOUNCEABLE_ACRONYMS
        .binary_search_by_key(&upper, |&(k, _)| k)
        .ok()
        .and_then(|idx| parse_arpa_seq(PRONOUNCEABLE_ACRONYMS[idx].1))
}

pub fn is_letter_spelled_acronym(upper: &str) -> bool {
    LETTER_SPELLED_ACRONYMS.binary_search(&upper).is_ok()
}

/// Canonical General American spoken name of an ASCII letter or digit.
pub fn letter_or_digit_arpa(ch: char) -> Option<&'static str> {
    match ch.to_ascii_uppercase() {
        'A' => Some("EY1"),
        'B' => Some("B IY1"),
        'C' => Some("S IY1"),
        'D' => Some("D IY1"),
        'E' => Some("IY1"),
        'F' => Some("EH1 F"),
        'G' => Some("JH IY1"),
        'H' => Some("EY1 CH"),
        'I' => Some("AY1"),
        'J' => Some("JH EY1"),
        'K' => Some("K EY1"),
        'L' => Some("EH1 L"),
        'M' => Some("EH1 M"),
        'N' => Some("EH1 N"),
        'O' => Some("OW1"),
        'P' => Some("P IY1"),
        'Q' => Some("K Y UW1"),
        'R' => Some("AA1 R"),
        'S' => Some("EH1 S"),
        'T' => Some("T IY1"),
        'U' => Some("Y UW1"),
        'V' => Some("V IY1"),
        'W' => Some("D AH1 B AH0 L Y UW0"),
        'X' => Some("EH1 K S"),
        'Y' => Some("W AY1"),
        'Z' => Some("Z IY1"),
        '0' => Some("Z IH1 R OW0"),
        '1' => Some("W AH1 N"),
        '2' => Some("T UW1"),
        '3' => Some("TH R IY1"),
        '4' => Some("F AO1 R"),
        '5' => Some("F AY1 V"),
        '6' => Some("S IH1 K S"),
        '7' => Some("S EH1 V AH0 N"),
        '8' => Some("EY1 T"),
        '9' => Some("N AY1 N"),
        _ => None,
    }
}

/// Spell an alphanumeric acronym (e.g. `"API"`, `"EC2"`, `"W3C"`) into `Phone`s.
/// In multi-character acronyms, non-final characters take secondary stress (`STRESS_SECONDARY`)
/// and the final character keeps primary stress (`STRESS_PRIMARY`), matching CMUdict conventions
/// (e.g. `U.S.A.` -> `Y UW2 EH2 S EY1`).
pub fn spell_acronym_phones(token: &str) -> Vec<Phone> {
    let chars: Vec<char> = token
        .chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .collect();
    let n = chars.len();
    let mut out = Vec::new();
    for (idx, ch) in chars.into_iter().enumerate() {
        if let Some(arpa) = letter_or_digit_arpa(ch) {
            if let Some(mut phones) = parse_arpa_seq(arpa) {
                if n > 1 && idx + 1 < n {
                    for p in &mut phones {
                        if p.stress == STRESS_PRIMARY {
                            p.stress = STRESS_SECONDARY;
                        }
                    }
                }
                out.extend(phones);
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_tables_sorted_unique_and_valid_arpa() {
        for w in TECH_OVERRIDES.windows(2) {
            assert!(
                w[0].0 < w[1].0,
                "TECH_OVERRIDES not strictly sorted at {:?} >= {:?}",
                w[0].0,
                w[1].0
            );
        }
        for &(word, arpa) in TECH_OVERRIDES {
            assert_eq!(word, word.to_ascii_lowercase(), "key not lowercase: {word}");
            let phones = parse_arpa_seq(arpa)
                .unwrap_or_else(|| panic!("invalid ARPAbet for TECH_OVERRIDES[{word}]: {arpa}"));
            assert!(!phones.is_empty());
        }

        for w in PRONOUNCEABLE_ACRONYMS.windows(2) {
            assert!(
                w[0].0 < w[1].0,
                "PRONOUNCEABLE_ACRONYMS not strictly sorted at {:?} >= {:?}",
                w[0].0,
                w[1].0
            );
        }
        for &(word, arpa) in PRONOUNCEABLE_ACRONYMS {
            assert_eq!(word, word.to_ascii_uppercase(), "key not uppercase: {word}");
            let phones = parse_arpa_seq(arpa).unwrap_or_else(|| {
                panic!("invalid ARPAbet for PRONOUNCEABLE_ACRONYMS[{word}]: {arpa}")
            });
            assert!(!phones.is_empty());
        }

        for w in LETTER_SPELLED_ACRONYMS.windows(2) {
            assert!(
                w[0] < w[1],
                "LETTER_SPELLED_ACRONYMS not strictly sorted at {:?} >= {:?}",
                w[0],
                w[1]
            );
        }
        for &acr in LETTER_SPELLED_ACRONYMS {
            assert_eq!(acr, acr.to_ascii_uppercase(), "key not uppercase: {acr}");
            assert!(
                lookup_pronounceable_acronym(acr).is_none(),
                "acronym in both PRONOUNCEABLE and LETTER_SPELLED: {acr}"
            );
        }
    }

    #[test]
    fn spell_acronym_stress_matches_cmudict_style() {
        let usa: Vec<String> = spell_acronym_phones("USA")
            .into_iter()
            .map(Phone::to_arpa)
            .collect();
        assert_eq!(usa, vec!["Y", "UW2", "EH2", "S", "EY1"]);

        let led: Vec<String> = spell_acronym_phones("LED")
            .into_iter()
            .map(Phone::to_arpa)
            .collect();
        assert_eq!(led, vec!["EH2", "L", "IY2", "D", "IY1"]);
    }
}
