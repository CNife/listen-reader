import ael
import ael.impl
import ael.ref

ael.Requirement("local_capture_library") {
    title = "Capture into local library"
    statement = "Users capture web pages, pasted text, and imported files into durable local Resources with offline snapshots and scripts."
    description = "Every captured Resource stores its source snapshot, ordered Segments, an initial AudioTrack, and an active-track marker in local storage; deletion cascades across Script rows, source snapshots, and cached audio files."
}

ael.Requirement("llm_script_cleaning") {
    title = "Clean scripts with optional LLM"
    statement = "Optional OpenAI-compatible LLM cleaning turns captured text into speech-friendly Segments while deterministic rule segmentation remains available."
    description = "L2 sends numbered Markdown blocks within 8000 characters per batch, validates strict JSON selections, and segments retained source text locally. Invalid selections retry once before rule fallback with a readable error."
}

ael.Requirement("byok_tts_playback") {
    title = "Synthesize and play speech"
    statement = "Users read cached Segment audio continuously in the background through Media3, with bundled local mili-tts as the default synthesizer and optional StepFun or Qwen BYOK vendors."
    description = "mili-tts v0.3.0 runs on-device from bundled Q8_0 assets with linxi, suqing, and luchuan voices and a one-time migration from legacy TTS settings that keeps existing API keys; StepFun and Qwen remain selectable. Voice selection normalizes to the target model, clip audio is cached per track and Segment, and background playback supports sleep timer, speed, and follow scrolling."
}

ael.Requirement("update_notification") {
    title = "Check and surface updates"
    statement = "The app checks official GitHub Releases under cooldown rules and surfaces strictly newer versions with browser download fallback."
    description = "Only /releases/latest is requested so Draft and Pre-release entries are excluded; downloads prefer the listen-reader-<version>.apk asset and fall back to the Release page. Manual checks bypass the 24-hour cooldown and restore ignored versions; automatic check failures stay silent without refreshing the cooldown timestamp so the next launch retries; known releases persist for offline display."
}

ael.Requirement("dev_verification") {
    title = "Verify through reproducible gates"
    statement = "Developers verify extraction, UI, service behavior, and device flows through deterministic local gates and harnesses without editing production source."
    description = "The ladder runs JVM tests, Roborazzi snapshots for manual visual review, the jsdom extraction harness, and an isolated-package emulator E2E through -PappIdSuffix with the mock backend and debug-only broadcast control; release builds exclude the debug control receiver."
}

ael.Constraint("android_platform_boundary") {
    category = "platform"
    title = "Android platform baseline"
    statement = "The app targets Android minSdk 26 and compileSdk 35 using Kotlin, Jetpack Compose, Room, DataStore, and Media3."
    scope = [ref.component("android_shell"), ref.component("reading_service"), ref.component("capture_extraction"), ref.component("audio_playback"), ref.component("local_storage")]
}

ael.Constraint("local_data_and_secret_boundary") {
    category = "security"
    title = "Local data and secret boundary"
    statement = "Snapshots, scripts, settings, and audio stay in app-local storage while API keys remain encrypted and never logged or echoed."
    scope = [ref.component("local_storage"), ref.component("reading_service"), ref.component("tts_synthesis"), ref.component("script_cleaning")]
}

ael.Constraint("comment_free_first_party_source") {
    category = "policy"
    title = "Comment-free first-party source"
    statement = "First-party code carries no comments; naming, types, and tests express behavior while rationale lives in this specification."
    description = "Applies to KDoc, line, block, XML, and CI configuration comments. Only Python shebang and PEP 723 metadata, app/src/main/assets/extract/readability.js, app/schemas/, and test fixtures are exempt; .githooks/ stays inside the budget scan. CommentPolicyTest enforces app/comment-baseline.txt with a default zero budget per file and runs in every testDebugUnitTest and CI run; new comments fail, budgets only decrease, and UPDATE_COMMENT_BASELINE=1 ./gradlew :app:testDebugUnitTest --tests \"com.cnife.listenreader.CommentPolicyTest\" rewrites the baseline only when comments were removed. Silent fallback behavior must be fixed under a tracked issue rather than justified with a comment."
    scope = [ref.component("android_shell"), ref.component("reading_service"), ref.component("capture_extraction"), ref.component("script_cleaning"), ref.component("tts_synthesis"), ref.component("audio_playback"), ref.component("local_storage"), ref.component("update_check"), ref.component("domain_model"), ref.component("dev_tooling")]
}

ael.Constraint("release_version_mapping") {
    category = "compatibility"
    title = "Release version mapping"
    statement = "Release tags use vX.Y.Z and map to versionCode as major times one million plus minor thousand plus patch."
    description = "The same mapping is implemented identically in .github/workflows/release.yml. Minor and patch stay under 1000 and segments reject leading zeros; 0.0.0 is invalid so releases start at v0.0.1. The release workflow parses tags without head to avoid aapt2 SIGPIPE under pipefail, validates the tag, signs the APK, checks alignment, and publishes the matching GitHub Release. PR builds only compile unsigned assembleRelease, while partially set release signing variables fail the build immediately so unsigned artifacts cannot flow into release."
    scope = [ref.component("update_check"), ref.component("android_shell")]
}

ael.Invariant("single_state_orchestration") {
    category = "consistency"
    title = "Single state orchestration layer"
    statement = "The reading service owns all feature state orchestration and writes storage, network, and IO failures into the visible State.error."
    description = "Initialization, library refresh, capture, playback, settings, and update entry points share the same coroutine scope and error reporting discipline on Dispatchers.Main.immediate."
    scope = [ref.component("reading_service")]
}

ael.Invariant("suspend_io_without_run_blocking") {
    category = "consistency"
    title = "Suspend IO without runBlocking"
    statement = "Blocking file, database, and network operations run through suspend functions and the service layer never calls runBlocking."
    scope = [ref.component("reading_service")]
}

ael.Invariant("derived_state_sync") {
    category = "consistency"
    title = "Derived state stays synchronised"
    statement = "Every preview or resource switch and settings change recomputes derived fields consistently."
    description = "Current preview, active track, continue-listening, update remote version, and ignored flags stay derived: every settings change recomputes update fields, a manual check of the same ignored version restores the library notice, and every preview or resource switch updates dependent state."
    scope = [ref.component("reading_service")]
}

ael.Invariant("stale_async_results_discarded") {
    category = "consistency"
    title = "Stale async results discarded"
    statement = "Capture epochs, L2 epochs, preview revisions, and track epochs cause late async results to be discarded or isolated."
    description = "Editing preview text invalidates in-flight L2 work and each L2 run carries an independent epoch so stale cleaning never writes the current preview; switching tracks increments trackEpoch so late synthesis only writes the old track file and rows; discarded captures increment captureEpoch, and capture session ids plus preview revisions reject late results and deduplicate UI navigation."
    scope = [ref.component("reading_service"), ref.component("capture_extraction")]
}

ael.Invariant("cached_audio_plays_offline") {
    category = "liveness"
    title = "Cached audio plays offline"
    statement = "Segments with ready cached audio play without querying keys or issuing synthesis requests, including after process restart."
    description = "Cached clip files play directly and bypass key checks and synthesis requests even when credentials are absent or offline."
    scope = [ref.component("reading_service"), ref.component("local_storage"), ref.component("tts_synthesis")]
}

ael.Invariant("segment_synthesis_isolation") {
    category = "consistency"
    title = "Per-segment synthesis isolation"
    statement = "Each Segment has one synthesis lock, prefetch uses a bounded parallel window, and a Segment failure marks only that Segment."
    description = "Each Segment has one synthesis lock so the same sentence is never requested twice while different sentences run in parallel; prefetch recalculates from the current Segment index, skips already-running indices, and uses a dedicated concurrency limit independent of foreground synthesis, with old tasks allowed to finish without blocking a moved window; a prefetch failure marks only that Segment ERROR without interrupting playback or writing a global error."
    scope = [ref.component("reading_service"), ref.component("tts_synthesis")]
}

ael.Invariant("room_schema_matches_entities") {
    category = "consistency"
    title = "Room schema matches entities"
    statement = "The exported Room schema version and four tables stay in sync with production entities and migrations."
    scope = [ref.component("local_storage")]
}

ael.Invariant("extraction_click_policy_in_kotlin") {
    category = "security"
    title = "Extraction click policy in Kotlin"
    statement = "Page scripts only collect candidates and clicks while Kotlin L3Rules decides which elements are safe to click."
    description = "L3Rules is a pure JVM-testable function outside page context; only templates declaring revealSelectors may clear hidden content, generic and plain-text paths keep the page unchanged, and hidden-content clearing operates on an extraction copy without mutating the user's page. L3 scrollIntoView failure falls back to scrollTo and still fails by returning scroll_failed rather than pretending a click succeeded."
    scope = [ref.component("capture_extraction")]
}

ael.Invariant("secrets_encrypted_and_unlogged") {
    category = "security"
    title = "Secrets encrypted and unlogged"
    statement = "API keys are encrypted with Android Keystore before persistence, never echoed back, and never written to logs."
    description = "API keys are AES/GCM encrypted with Android Keystore, stored in DataStore, and exposed only as write-only configured flags; undecryptable keys are treated as unconfigured without crashing, logs record only HTTP methods, status codes, and retry counts, and a blank key field preserves the previous value."
    scope = [ref.component("local_storage"), ref.component("reading_service"), ref.component("tts_synthesis"), ref.component("script_cleaning")]
}

ael.Invariant("extraction_content_rules") {
    category = "consistency"
    title = "Extraction content transforms"
    statement = "Extraction normalizes inline-only sections, removes only short copyright tails, and keeps in-page links inside WebView."
    description = "WeChat bodies often stack section elements that Readability does not score, so inline-only sections become paragraphs; copyright removal only deletes blocks up to 160 characters that contain no long-body structures; extracted same-site http(s) links stay in WebView while tel and mailto schemes are rejected instead of handed to the system to avoid jumps and crashes; invalid template selectors are recorded in extraction diagnostics and built-in templates are validated by JsExtractorContractTest through jsdom."
    scope = [ref.component("capture_extraction")]
}

ael.Invariant("capture_entry_routing") {
    category = "consistency"
    title = "Capture entry routing"
    statement = "Shared text with a usable http(s) URL starts web capture; otherwise it starts text capture, and blocked pages hand control back."
    description = "On first capture entry, the first usable http(s) URL in text selects URL mode and other text selects text mode; login, captcha, or anti-bot signals surface NeedsUserAction and the service never auto logs in, submits forms, or pays."
    scope = [ref.component("reading_service"), ref.component("capture_extraction")]
}

ael.Invariant("storage_layout_and_authority") {
    category = "consistency"
    title = "Local storage layout and authority"
    statement = "Audio and source snapshots use deterministic filesDir paths, Room is the active-track authority, and deletion cascades cleanup."
    description = "Clips live at filesDir/audio/<resourceId>/<trackId>/<segmentIndex>.mp3 and snapshots at filesDir/sources/<resourceId>.md; the active AudioTrack is read from Room while the in-process cache only serves synchronous storage stats; deleting a Resource cascades its Script rows, cached audio, and source snapshot."
    scope = [ref.component("local_storage"), ref.component("reading_service")]
}

ael.Invariant("playback_intent_ownership") {
    category = "consistency"
    title = "Playback intent ownership"
    statement = "Service-driven prepare and play pauses never clear the should-play intent; only user intent changes do."
    description = "Engine pauses while the service prepares or starts a track are not treated as notification-bar pauses; only explicit user playback actions clear the intended playing state."
    scope = [ref.component("reading_service"), ref.component("audio_playback")]
}

ael.Invariant("verification_tooling_contract") {
    category = "consistency"
    title = "Verification tooling contract"
    statement = "Verification gates stay comment-aware, install JS dependencies incrementally, and isolate debug controls from release artifacts."
    description = "The pre-commit service-layer runBlocking check strips block and line comments before matching so comment examples never false-positive; the Gradle installJsTestDeps task runs npm ci automatically for fresh worktrees and stays UP-TO-DATE when package files are unchanged; -PappIdSuffix builds a coexisting isolated package without source edits; DebugControlReceiver injects mock endpoints, seeded Resources, and state snapshots through broadcasts only in debug builds while release excludes it, and update-check, StepFun, and Qwen endpoints allow runtime overrides only in debug with production defaults. Service flow tests assemble through TestReadingService so adding ports changes one place and test fakes reuse the production toLibraryItem mapping; ArchitectureContractTest fixes service no runBlocking, no dead port members, Room schema sync, and valid template regexes as deterministic JVM tests, with dead-member detection excluding implementation self-member calls and private helpers; the jsdom harness executes scripts with runScripts dangerously, fills innerText and geometry shims, drops only unsupported navigation Not implemented errors while surfacing other console errors, and leaves click decisions in Kotlin."
    scope = [ref.component("dev_tooling"), ref.component("reading_service")]
}

ael.Interface("reading_service_api") {
    mechanism = "api"
    compatibility = "In-process Kotlin interface consumed by Compose UI"
    title = "ReadingService interface"
    statement = "The Compose shell observes four StateFlows and calls command methods on the reading service for every user action."
}

ael.Interface("web_extraction_protocol") {
    mechanism = "wire"
    compatibility = "JavaScript bridge messages between WebViewPageSession and l1.js or l3.js"
    title = "Web extraction protocol"
    statement = "The WebView bridge requests DOM snapshots, extraction results, candidate collection, and single-candidate clicks from injected scripts."
}

ael.Interface("mock_backend_http") {
    mechanism = "wire"
    compatibility = "Local HTTP mock for StepFun, Qwen, OpenAI-compatible LLM, GitHub Releases, and fixtures"
    title = "Mock backend HTTP"
    statement = "The mock server exposes TTS, LLM, release, and fixture routes with health metrics for on-device verification."
}

ael.State(ref.component("reading_service"), "ui_states") {
    title = "UI StateFlows"
    statement = "The service publishes immutable library, player, capture, and settings snapshots as StateFlows for the Compose shell."
    form = "model"
    persistence = "memory"
    consistency = "single-writer service updates"
    preserves = [ref.invariant("single_state_orchestration"), ref.invariant("derived_state_sync")]
}

ael.State(ref.component("local_storage"), "library_db") {
    title = "Library database and files"
    statement = "Room stores Resources, Segments, AudioTracks, and AudioClips while source snapshots and audio files live under app files directories."
    form = "store"
    persistence = "disk"
    consistency = "transactional Room writes with cascade deletes"
    preserves = [ref.invariant("room_schema_matches_entities"), ref.invariant("cached_audio_plays_offline")]
}

ael.State(ref.component("local_storage"), "settings_store") {
    title = "Settings and encrypted keys"
    statement = "DataStore stores user preferences and Keystore-encrypted provider credentials with bounded value clamping on read and write."
    form = "store"
    persistence = "disk"
    consistency = "single DataStore flow with legacy value normalization"
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
}

ael.Component("android_shell") {
    runtime = "android_application"
    title = "Compose Android shell"
    statement = "Provides the Android activity, Compose navigation, screens, theme, notification permission, and dependency assembly around the reading service."
    uses = [
        ael.Use(ref.component("reading_service")) { purpose = "Observes StateFlows and sends every capture, playback, and settings command." }
    ]
    satisfies = [ref.requirement("local_capture_library"), ref.requirement("byok_tts_playback"), ref.requirement("update_notification")]
}

ael.Component("reading_service") {
    runtime = "in_process_service"
    title = "Reading service"
    statement = "Orchestrates capture, preview, library, synthesis, playback, settings, and update flows through coroutines and port interfaces."
    implements = [ref.interface("reading_service_api")]
    uses = [
        ael.Use(ref.component("capture_extraction")) { purpose = "Loads pages and extracts expanded readable content." }
        ael.Use(ref.component("script_cleaning")) { purpose = "Segments text by rules and cleans scripts through the optional LLM." }
        ael.Use(ref.component("tts_synthesis")) { purpose = "Synthesizes audible clip files for the active model and voice." }
        ael.Use(ref.component("audio_playback")) { purpose = "Prepares and plays clip files with Media3 session controls." }
        ael.Use(ref.component("local_storage")) { purpose = "Persists resources, tracks, clips, settings, and encrypted keys." }
        ael.Use(ref.component("update_check")) { purpose = "Fetches the latest GitHub Release for update checks." }
    ]
    forbids = [
        ael.Forbid(ref.component("android_shell")) { reason = "The service owns orchestration and never depends on Compose screens or navigation." }
    ]
    satisfies = [ref.requirement("local_capture_library"), ref.requirement("llm_script_cleaning"), ref.requirement("byok_tts_playback"), ref.requirement("update_notification")]
    preserves = [ref.invariant("single_state_orchestration"), ref.invariant("suspend_io_without_run_blocking"), ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded"), ref.invariant("cached_audio_plays_offline"), ref.invariant("segment_synthesis_isolation"), ref.invariant("secrets_encrypted_and_unlogged"), ref.invariant("capture_entry_routing"), ref.invariant("playback_intent_ownership"), ref.invariant("storage_layout_and_authority")]
}

ael.Component("capture_extraction") {
    runtime = "android_webview"
    title = "Capture and web extraction"
    statement = "Owns WebView page sessions, injected extraction scripts, template matching, safe expand clicking, and text or file import helpers."
    implements = [ref.interface("web_extraction_protocol")]
    uses = [
        ael.Use(ref.component("android_runtime")) { purpose = "Hosts WebView, COOP or DOM callbacks, and JavaScript evaluation." }
    ]
    preserves = [ref.invariant("extraction_click_policy_in_kotlin"), ref.invariant("stale_async_results_discarded"), ref.invariant("extraction_content_rules"), ref.invariant("capture_entry_routing")]
    satisfies = [ref.requirement("local_capture_library")]
}

ael.Component("script_cleaning") {
    runtime = "in_process_service"
    title = "Rule segmentation and L2 cleaning"
    statement = "Segments text deterministically by rules and optionally cleans Markdown through an OpenAI-compatible LLM with strict JSON validation."
    uses = [
        ael.Use(ref.component("llm_provider")) { purpose = "Calls chat completions for script cleaning and connection tests." }
    ]
    forbids = [
        ael.Forbid(ref.component("android_shell")) { reason = "Cleaning logic stays independent of Compose screens." }
        ael.Forbid(ref.component("local_storage")) { reason = "Cleaning reads configuration through its port rather than touching persistence directly." }
    ]
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
    satisfies = [ref.requirement("llm_script_cleaning")]
}

ael.Component("tts_synthesis") {
    runtime = "in_process_service"
    title = "TTS synthesis vendors"
    statement = "Routes synthesis by vendor model to on-device mili-tts, StepFun, or Qwen implementations with atomic file writes and retries."
    uses = [
        ael.Use(ref.component("tts_providers")) { purpose = "Calls vendor TTS HTTP APIs for synthesis and connection tests." }
        ael.Use(ref.component("android_runtime")) { purpose = "Loads the bundled mili-tts JNI library and reads model assets through AssetManager." }
    ]
    forbids = [
        ael.Forbid(ref.component("android_shell")) { reason = "Synthesis providers stay independent of UI state." }
    ]
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
    satisfies = [ref.requirement("byok_tts_playback")]
}

ael.Component("audio_playback") {
    runtime = "android_media_session"
    title = "Media3 audio playback"
    statement = "Wraps ExoPlayer and MediaSessionService to prepare, pause, seek, and speed-adjust cached clip files in the background."
    uses = [
        ael.Use(ref.component("android_runtime")) { purpose = "Uses ExoPlayer and MediaSessionService platform integration." }
    ]
    preserves = [ref.invariant("playback_intent_ownership")]
    satisfies = [ref.requirement("byok_tts_playback")]
}

ael.Component("local_storage") {
    runtime = "android_room_datastore"
    title = "Local persistence"
    statement = "Owns Room library tables, snapshot and audio files, DataStore settings, encrypted credential storage, and document content reading."
    uses = [
        ael.Use(ref.component("android_runtime")) { purpose = "Uses Room, DataStore, ContentResolver, and Android Keystore." }
    ]
    forbids = [
        ael.Forbid(ref.component("android_shell")) { reason = "Persistence never depends on UI components." }
        ael.Forbid(ref.component("llm_provider")) { reason = "Storage performs no LLM network calls." }
        ael.Forbid(ref.component("tts_providers")) { reason = "Storage performs no TTS network calls." }
        ael.Forbid(ref.component("github_releases")) { reason = "Storage performs no GitHub network calls." }
    ]
    preserves = [ref.invariant("room_schema_matches_entities"), ref.invariant("cached_audio_plays_offline"), ref.invariant("secrets_encrypted_and_unlogged"), ref.invariant("storage_layout_and_authority")]
}

ael.Component("update_check") {
    runtime = "in_process_service"
    title = "GitHub release update check"
    statement = "Parses GitHub latest-release responses into version, download URL, and notes while comparing versions by release rules."
    uses = [
        ael.Use(ref.component("github_releases")) { purpose = "Requests the latest official GitHub Release JSON." }
    ]
    satisfies = [ref.requirement("update_notification")]
}

ael.Component("domain_model") {
    runtime = "in_process_model"
    title = "Shared domain model"
    statement = "Defines Resource, Script, Segment, AudioTrack, settings, TTS catalogs, defaults, and version comparison types shared across layers."
    forbids = [
        ael.Forbid(ref.component("android_shell")) { reason = "Domain types stay free of UI dependencies." }
        ael.Forbid(ref.component("reading_service")) { reason = "Domain types stay free of service orchestration." }
        ael.Forbid(ref.component("local_storage")) { reason = "Domain types stay free of persistence implementations." }
        ael.Forbid(ref.component("llm_provider")) { reason = "Domain types perform no network calls." }
        ael.Forbid(ref.component("tts_providers")) { reason = "Domain types perform no network calls." }
    ]
}

ael.Component("dev_tooling") {
    runtime = "local_scripts_and_android_debug"
    title = "Development and verification tooling"
    statement = "Provides deterministic check-fast checks, the jsdom extraction harness, the mock HTTP backend, the debug-only broadcast control receiver, and isolated-package build tooling."
    implements = [ref.interface("mock_backend_http")]
    preserves = [ref.invariant("verification_tooling_contract")]
    satisfies = [ref.requirement("dev_verification")]
}

ael.Component("android_runtime") {
    external = True
    title = "Android platform runtime"
    statement = "Platform WebView, Media3 ExoPlayer, MediaSessionService, Room, DataStore, Keystore, and ContentResolver services."
}

ael.Component("llm_provider") {
    external = True
    title = "OpenAI-compatible LLM provider"
    statement = "External chat-completions HTTP endpoint configured by the user for optional L2 script cleaning."
}

ael.Component("tts_providers") {
    external = True
    title = "External TTS providers"
    statement = "StepFun and Qwen HTTP services configured by the user for speech synthesis."
}

ael.Component("github_releases") {
    external = True
    title = "GitHub Releases API"
    statement = "Public CNife/listen-reader release endpoint returning the latest official release and APK assets."
}

ael.Operation(ref.component("reading_service"), "refresh_library") {
    title = "Refresh library state"
    statement = "Loads filtered Resources from Room and publishes continue-listening, item lists, and any storage failure into LibraryState."
    writes = [ref.component("reading_service").state("ui_states")]
    satisfies = [ref.requirement("local_capture_library")]
    preserves = [ref.invariant("single_state_orchestration"), ref.invariant("derived_state_sync")]
    errors = {
        load_failed = "Storage failures are written into LibraryState.error and keep the screen retryable."
    }
}

ael.Operation(ref.component("reading_service"), "capture_url_page") {
    title = "Capture a web page"
    statement = "Opens the URL in WebView, extracts or expands the page, builds a preview with rule drafts, and starts L2 when configured."
    calls = [
        ref.component("capture_extraction").operation("extract_page"),
        ref.component("script_cleaning").operation("segment_with_rules"),
    ]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded"), ref.invariant("extraction_click_policy_in_kotlin"), ref.invariant("capture_entry_routing")]
    satisfies = [ref.requirement("local_capture_library")]
    errors = {
        needs_user_action = "Login, captcha, or anti-bot signals surface a retryable page error and never trigger automatic login, form submission, or payment."
        no_body = "Empty extraction returns a guidance error asking for visible body text or text capture."
        stale = "Results arriving after a newer capture epoch are silently discarded."
    }
}

ael.Operation(ref.component("reading_service"), "capture_text_or_file") {
    title = "Capture pasted or imported text"
    statement = "Normalizes pasted text, shared text, or an imported text file into a preview with deterministic rule segmentation."
    calls = [ref.component("script_cleaning").operation("segment_with_rules")]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded"), ref.invariant("capture_entry_routing")]
    satisfies = [ref.requirement("local_capture_library")]
    errors = {
        read_failed = "Document read or decoding failures surface a retryable capture error without creating a Resource."
    }
}

ael.Operation(ref.component("reading_service"), "clean_preview_with_llm") {
    title = "Clean preview with L2"
    statement = "Runs or retries L2 cleaning on the current preview and replaces rule drafts with validated segments or falls back."
    calls = [ref.component("script_cleaning").operation("clean_markdown")]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded")]
    satisfies = [ref.requirement("llm_script_cleaning")]
    errors = {
        not_configured = "Missing LLM credentials block L2 with guidance and keep rule drafts."
        failed = "Cleaning failures keep rule drafts and expose a readable error; stale epochs are discarded."
    }
}

ael.Operation(ref.component("reading_service"), "save_capture") {
    title = "Save preview as Resource"
    statement = "Persists the preview title, body snapshot, and current segments as one Resource with an initial AudioTrack."
    calls = [ref.component("local_storage").operation("create_resource")]
    writes = [ref.component("reading_service").state("ui_states")]
    satisfies = [ref.requirement("local_capture_library")]
    preserves = [ref.invariant("stale_async_results_discarded")]
    errors = {
        empty_body = "Blank previews are rejected without writing a Resource."
        save_failed = "Persistence failures keep the preview open with a retryable error."
    }
}

ael.Operation(ref.component("reading_service"), "open_and_play_resource") {
    title = "Open and play a Resource"
    statement = "Loads a Resource and its active track, ensures the current clip exists, and drives playback, prefetch, and progress saving."
    calls = [
        ref.component("tts_synthesis").operation("synthesize_segment"),
        ref.component("audio_playback").operation("play_clip"),
    ]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded"), ref.invariant("cached_audio_plays_offline"), ref.invariant("segment_synthesis_isolation"), ref.invariant("playback_intent_ownership")]
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        no_key = "Missing credentials show NO_KEY guidance without issuing synthesis requests."
        segment_failed = "A failed Segment is marked ERROR while cached audio and other segments remain usable; prefetch failure does not interrupt current playback or write a global error."
    }
}

ael.Operation(ref.component("reading_service"), "switch_voice_or_model") {
    title = "Switch voice or model"
    statement = "Normalizes the chosen model or voice, creates a new active AudioTrack, and cancels stale synthesis for the previous track."
    calls = [ref.component("local_storage").operation("persist_track_switch")]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded")]
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        persist_failed = "Track switch failures surface a retryable error and restore the prior state."
    }
}

ael.Operation(ref.component("reading_service"), "manage_credentials") {
    title = "Manage provider credentials"
    statement = "Saves, clears, and tests StepFun, Qwen, and LLM credentials while keeping stored keys write-only."
    calls = [ref.component("local_storage").operation("persist_settings")]
    writes = [ref.component("reading_service").state("ui_states")]
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        encrypt_failed = "Encryption failures keep the previous credential state and expose a retryable error."
        test_failed = "Connection test failures report a user-visible reason without altering saved credentials."
    }
}

ael.Operation(ref.component("reading_service"), "check_for_update") {
    title = "Check for app updates"
    statement = "Runs manual or cooldown-gated automatic release checks and updates visible version, ignored, and download state."
    calls = [
        ref.component("update_check").operation("check_latest_release"),
        ref.component("local_storage").operation("persist_settings"),
    ]
    writes = [ref.component("reading_service").state("ui_states")]
    satisfies = [ref.requirement("update_notification")]
    errors = {
        auto_failed = "Automatic failures stay silent and do not refresh the cooldown timestamp, so the next launch retries."
        manual_failed = "Manual failures show the reason in the settings version section."
    }
}

ael.Operation(ref.component("capture_extraction"), "extract_page") {
    title = "Extract expanded page content"
    statement = "Runs template, Readability, or density extraction in the page, expands safe hidden content, and returns structured extraction results."
    description = "Template, Readability, and density paths operate on extraction copies so the user's browsing page stays unchanged; only templates declaring revealSelectors clear hidden content, generic and plain-text paths keep the page as-is, inline-only WeChat section stacks become paragraphs for Readability scoring, and copyright removal deletes only short blocks without long-body structures."
    preserves = [ref.invariant("extraction_click_policy_in_kotlin"), ref.invariant("extraction_content_rules")]
    satisfies = [ref.requirement("local_capture_library")]
    errors = {
        page_failure = "Extraction failures raise PageExtractionException surfaced by the service as a retryable page error."
        blocked_click = "Unsafe candidates and external links are rejected by L3Rules and never clicked."
    }
}

ael.Operation(ref.component("script_cleaning"), "segment_with_rules") {
    title = "Segment text by rules"
    statement = "Splits normalized text into ordered speech Segments by punctuation and length rules without network access."
    satisfies = [ref.requirement("llm_script_cleaning")]
}

ael.Operation(ref.component("script_cleaning"), "clean_markdown") {
    title = "Clean Markdown with LLM"
    statement = "Batches numbered source blocks within 8000 characters, requests strict JSON block selections, retries once on invalid output, and returns locally segmented drafts."
    description = "LlmScriptCleaner requests up to 8192 output tokens. Each batch numbers nonblank lines from zero and requires drop, headings, quotes and clean. Only in-range, nonconflicting indices and deletion-only local edits are accepted. RuleSegmenter splits retained blocks in source order. Empty output or removing over 70% of more than 300 source characters across all batches triggers rule fallback. OpenAiCompatibleClient owns HTTP and error mapping; endpoints trim trailing slashes with blank falling back to the default OpenRouter endpoint; logs record method and status only."
    satisfies = [ref.requirement("llm_script_cleaning")]
    errors = {
        empty = "Empty input fails without calling the LLM."
        invalid_output = "Malformed JSON or missing fields retry once and then return a retryable failure."
        network = "HTTP and timeout errors map to a retryable failure while logging only method and status."
    }
}

ael.Operation(ref.component("tts_synthesis"), "synthesize_segment") {
    title = "Synthesize one Segment"
    statement = "Routes the model to its vendor synthesizer and writes decoded or downloaded audio atomically to the destination file."
    description = "mili-tts loads bundled Q8_0 yomi, trunk, and voice adapter bytes through AssetManager on first use, hot-switches adapters per voice, synthesizes 24 kHz f32 PCM concatenated across bilingual sentences, and writes 16-bit mono WAV atomically; unsupported voices and native failures surface as SpeechException. StepFun and Qwen use non-streaming requests: 2xx writes <destination>.tmp and renames atomically; 429, 5xx, timeouts, and IO failures retry twice with exponential backoff while other 4xx fail immediately; logs record status codes and retry counts without keys or bodies. Qwen prefers Base64 output.audio.data and otherwise downloads output.audio.url, upgrading non-loopback http:// to https:// for Android release cleartext policy. Unreadable clip duration throws a retryable SpeechException instead of returning zero."
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        missing_key = "Missing credentials fail before any network call."
        retryable = "Rate limits, server errors, timeouts, and IO failures retry twice with exponential backoff."
        client_error = "Non-retryable 4xx responses fail immediately and never log bodies or keys."
    }
}

ael.Operation(ref.component("tts_synthesis"), "test_connection") {
    title = "Test TTS connection"
    statement = "Verifies the selected vendor credentials and model with a minimal synthesis or connection request."
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        failed = "Failures return an ok=false result with a user-visible message."
    }
}

ael.Operation(ref.component("audio_playback"), "play_clip") {
    title = "Play an audio clip"
    statement = "Prepares the cached clip file in Media3 and applies play, pause, seek, speed, and session state updates."
    satisfies = [ref.requirement("byok_tts_playback")]
    errors = {
        engine_error = "Playback engine errors propagate to the service as a retryable player error."
    }
}

ael.Operation(ref.component("local_storage"), "create_resource") {
    title = "Create a Resource transactionally"
    statement = "Writes the Resource, source snapshot, ordered Segments, and initial AudioTrack atomically and returns the Resource identifier."
    writes = [ref.component("local_storage").state("library_db")]
    satisfies = [ref.requirement("local_capture_library")]
    preserves = [ref.invariant("room_schema_matches_entities")]
    errors = {
        snapshot_failed = "Snapshot or database failures roll back so no partial Resource remains."
    }
}

ael.Operation(ref.component("local_storage"), "persist_track_switch") {
    title = "Persist active AudioTrack"
    statement = "Creates the new AudioTrack row, marks it active, and keeps prior track clips for later cleanup."
    writes = [ref.component("local_storage").state("library_db")]
    preserves = [ref.invariant("room_schema_matches_entities")]
}

ael.Operation(ref.component("local_storage"), "persist_settings") {
    title = "Persist settings and keys"
    statement = "Writes bounded preferences and encrypted credentials to DataStore and normalizes legacy model and voice values on read."
    reads = [ref.component("local_storage").state("settings_store")]
    writes = [ref.component("local_storage").state("settings_store")]
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
}

ael.Operation(ref.component("update_check"), "check_latest_release") {
    title = "Fetch latest release"
    statement = "Requests the GitHub latest release endpoint and parses version, APK download URL, notes, and fallback page URL."
    description = "Only /releases/latest is requested, excluding Draft and Pre-release entries; downloads prefer the listen-reader-<version>.apk asset and fall back to the Release html_url when absent."
    satisfies = [ref.requirement("update_notification")]
    errors = {
        malformed = "Malformed responses raise UpdateCheckException without exposing internals."
        network = "Network and non-success responses raise UpdateCheckException for caller-specific handling."
    }
}

ael.Operation(ref.component("dev_tooling"), "mock_e2e_backend") {
    title = "Serve mock verification backend"
    statement = "Serves configurable TTS, LLM, release, fixture routes, and health counters for isolated on-device verification runs."
    satisfies = [ref.requirement("dev_verification")]
}

ael.Operation(ref.component("dev_tooling"), "js_extract_harness") {
    title = "Run jsdom extraction harness"
    statement = "Loads readability, l1, l3, templates, and fixtures into jsdom and executes extract, collect, click, and validation operations."
    description = "Runs page scripts with runScripts set to dangerously, fills innerText and geometry shims, and keeps click decisions in Kotlin."
    satisfies = [ref.requirement("dev_verification")]
}

ael.Flow("capture_to_playback_pipeline") {
    title = "Capture to playback pipeline"
    statement = "A capture becomes an extracted preview, optional L2 cleaning, a saved local Resource, and a playable synthesized track."
    mode = "pipeline"
    trigger = ref.component("reading_service").operation("capture_url_page")
    steps = [
        ref.component("reading_service").operation("capture_url_page"),
        ref.component("capture_extraction").operation("extract_page"),
        ref.component("script_cleaning").operation("segment_with_rules"),
        ref.component("reading_service").operation("clean_preview_with_llm"),
        ref.component("script_cleaning").operation("clean_markdown"),
        ref.component("reading_service").operation("save_capture"),
        ref.component("local_storage").operation("create_resource"),
        ref.component("reading_service").operation("open_and_play_resource"),
        ref.component("tts_synthesis").operation("synthesize_segment"),
        ref.component("audio_playback").operation("play_clip"),
    ]
    satisfies = [ref.requirement("local_capture_library"), ref.requirement("llm_script_cleaning"), ref.requirement("byok_tts_playback")]
    preserves = [ref.invariant("derived_state_sync"), ref.invariant("stale_async_results_discarded"), ref.invariant("cached_audio_plays_offline"), ref.invariant("segment_synthesis_isolation")]
}

ael.Flow("playback_prefetch_pipeline") {
    title = "Playback and prefetch pipeline"
    statement = "Opening a Resource plays cached clips immediately while a bounded prefetch window synthesizes upcoming Segments in parallel."
    mode = "pipeline"
    trigger = ref.component("reading_service").operation("open_and_play_resource")
    steps = [
        ref.component("reading_service").operation("open_and_play_resource"),
        ref.component("tts_synthesis").operation("synthesize_segment"),
        ref.component("audio_playback").operation("play_clip"),
    ]
    satisfies = [ref.requirement("byok_tts_playback")]
    preserves = [ref.invariant("cached_audio_plays_offline"), ref.invariant("segment_synthesis_isolation")]
}

ael.Flow("update_check_pipeline") {
    title = "Update check pipeline"
    statement = "A manual or due automatic check fetches release metadata, compares versions, persists the result, and updates visible notice state."
    mode = "pipeline"
    trigger = ref.component("reading_service").operation("check_for_update")
    steps = [
        ref.component("reading_service").operation("check_for_update"),
        ref.component("update_check").operation("check_latest_release"),
        ref.component("local_storage").operation("persist_settings"),
    ]
    satisfies = [ref.requirement("update_notification")]
}

ael.Flow("credential_setup_pipeline") {
    title = "Credential setup pipeline"
    statement = "Credential saves, clears, and connection tests encrypt or verify provider settings and republish observable settings state."
    mode = "pipeline"
    trigger = ref.component("reading_service").operation("manage_credentials")
    steps = [
        ref.component("reading_service").operation("manage_credentials"),
        ref.component("local_storage").operation("persist_settings"),
        ref.component("tts_synthesis").operation("test_connection"),
    ]
    preserves = [ref.invariant("secrets_encrypted_and_unlogged")]
    satisfies = [ref.requirement("byok_tts_playback")]
}

ael.Decision("single_state_orchestration") {
    title = "Single state orchestration layer"
    statement = "All feature state transitions live in DefaultReadingService while UI, storage, network, and engines stay behind stateful interfaces and ports."
    rationale = "One orchestration layer keeps capture, playback, settings, and update errors on a shared reporting discipline and makes flows testable through TestReadingService without Compose."
    rejected_alternatives = {
        viewmodel_orchestration = "Splits epoch, lock, and error handling across screens and duplicates coordination logic."
        port_level_error_mapping = "Storage and network would decide user-visible error states inconsistently across sibling entry points."
    }
    governs = [ref.component("reading_service"), ref.component("android_shell"), ref.component("reading_service").state("ui_states")]
}

ael.Decision("local_first_byok") {
    title = "Local-first BYOK architecture"
    statement = "The app keeps all content, audio, and settings on-device, ships a local mili-tts synthesizer by default, and lets users optionally supply their own LLM and cloud TTS credentials."
    rationale = "Removes server infrastructure, account custody, and mandatory API keys while keeping reading history, snapshots, and cached speech usable offline."
    rejected_alternatives = {
        hosted_backend = "Adds account systems, server storage, and secret custody for an app designed as a local reader."
        bundled_api_keys = "Exposes shared provider keys and shifts billing and abuse controls onto the app owner."
    }
    governs = [ref.component("local_storage"), ref.component("tts_synthesis"), ref.component("script_cleaning"), ref.component("local_storage").state("library_db"), ref.component("local_storage").state("settings_store")]
}

ael.Decision("encrypted_keystore_credentials") {
    title = "Encrypt credentials with Android Keystore"
    statement = "Provider keys are encrypted with Android Keystore AES-GCM entries and exposed only through write-only configured flags."
    description = "Keys are stored encrypted in DataStore, write-only in the UI, and a blank key field preserves the existing value; decryption failures behave as unconfigured without crashing."
    rationale = "Keeps plaintext keys out of preferences and backups while making undecryptable keys behave as unconfigured rather than crashing."
    rejected_alternatives = {
        plaintext_datastore = "Leaks provider keys to root access, backup, and debugging tools."
        readable_key_roundtrip = "Returning stored keys to the UI expands exposure surface without a product need."
    }
    governs = [ref.component("local_storage"), ref.component("reading_service"), ref.component("local_storage").state("settings_store")]
}

ael.Decision("llm_cleaning_with_rule_fallback") {
    title = "Optional LLM cleaning with rule fallback"
    statement = "LLM script cleaning is optional and always paired with deterministic rule segmentation fallback when credentials are absent or cleaning fails."
    description = "OpenAiCompatibleClient owns HTTP and error mapping while LlmScriptCleaner owns bounded batch assembly, validation of block indices and deletion-only edits, and local segmentation through RuleSegmenter. Invalid JSON or missing fields retry once and then fall back to rule segmentation. Endpoints trim trailing slashes and blank endpoints fall back to the default OpenRouter endpoint, and logs record method and status only."
    rationale = "Keeps capture usable without any LLM configuration while still improving speech segmentation when an OpenAI-compatible service is available."
    rejected_alternatives = {
        llm_required = "Blocks capture and playback entirely when users have no LLM key or network."
        on_device_llm = "Adds large model packaging and device performance constraints for a cleaning step that rules handle acceptably."
        full_text_rewrite = "Returning every Segment through the model increases output cost and lets unintended paraphrases or omissions replace the source."
    }
    governs = [ref.component("script_cleaning"), ref.component("reading_service"), ref.component("script_cleaning").operation("clean_markdown")]
}

ael.Decision("webview_js_extraction_with_kotlin_policy") {
    title = "WebView JS extraction with Kotlin click policy"
    statement = "Extraction runs injected readability and template scripts in WebView while Kotlin L3Rules alone decides which revealed candidates may be clicked."
    description = "L3Rules is a pure JVM-testable function outside page context; only templates declaring revealSelectors clear hidden content, generic and plain-text paths keep the page unchanged, and hidden clearing runs on an extraction copy."
    rationale = "Reuses live page DOM and lazy-loaded content while keeping click safety testable in JVM unit tests and preventing page scripts from mutating user-visible pages."
    rejected_alternatives = {
        server_side_fetch = "Misses JavaScript-rendered pages, anti-bot states, and user login context."
        in_page_click_policy = "Hides safety rules in injected scripts that cannot run under plain JVM tests."
    }
    governs = [ref.component("capture_extraction"), ref.component("capture_extraction").operation("extract_page")]
}

ael.Decision("kotlin_compose_media3") {
    title = "Kotlin Compose and Media3 stack"
    statement = "Build the Android client with Kotlin, Jetpack Compose, Room, DataStore, and Media3 ExoPlayer in a single app module."
    rationale = "Matches the platform media session, notification, and Keystore integrations while keeping one Gradle module simple for a single-screen-set personal app."
    rejected_alternatives = {
        cross_platform_framework = "Adds runtime overhead and duplicate native bridges for background playback and Keystore access."
        multi_module_android = "Delays iteration for a single-team app without independent build or deployment boundaries."
    }
    governs = [ref.component("android_shell"), ref.component("reading_service"), ref.component("audio_playback")]
}

ael.Decision("epoch_based_async_cancellation") {
    title = "Epochs isolate stale async work"
    statement = "Capture epochs, preview revisions, L2 epochs, and track epochs invalidate late results instead of cancelling every shared coroutine."
    rationale = "Makes stale-result correctness explicit and testable when edits, retries, discards, and voice switches overlap with in-flight network or file work."
    rejected_alternatives = {
        global_cancel_and_restart = "Cancels unrelated foreground and prefetch work and still races completion callbacks."
        ignoring_completion_order = "Lets late L2 drafts or old-track clips overwrite newer user-visible state."
    }
    governs = [ref.component("reading_service"), ref.component("reading_service").operation("capture_url_page"), ref.component("reading_service").operation("switch_voice_or_model")]
}

ael.Decision("comment_free_first_party_source") {
    title = "Comment-free first-party source"
    statement = "First-party source carries no comments and relies on naming, types, tests, and this specification for rationale."
    description = "KDoc, line, block, XML, and CI comments stay out of first-party code; only Python shebang and PEP 723 metadata, readability.js, app/schemas/, and test fixtures are exempt, while .githooks/ remains in the scanned budget. app/comment-baseline.txt starts at zero and only shrinks through UPDATE_COMMENT_BASELINE=1. Silent fallbacks are fixed under issues instead of explained in comments; the original audit issues #24 through #28 are closed, including navigation-only Not implemented filtering and the shared LibraryItem mapping."
    rationale = "Comments drift without enforcement and previously mixed tautologies, stale summaries, and excuses for fallback behavior; one zero-budget gate keeps rationale in this single specification."
    rejected_alternatives = {
        mandatory_kdoc = "Duplicates type signatures and drifts whenever signatures change."
        selective_comments = "Requires judgment calls per file and silently accumulates stale explanations."
        separate_decision_store = "Separate decision documents duplicate governance outside this architecture spec."
        fallback_comments = "Explaining a silent fallback in a comment spreads the bad implementation instead of opening an issue and fixing it."
    }
    governs = [ref.component("android_shell"), ref.component("reading_service"), ref.component("capture_extraction"), ref.component("script_cleaning"), ref.component("tts_synthesis"), ref.component("audio_playback"), ref.component("local_storage"), ref.component("update_check"), ref.component("domain_model"), ref.component("dev_tooling")]
}

ael.Decision("tiered_local_verification_ladder") {
    title = "Tiered local verification ladder"
    statement = "Verification escalates from fast JVM tests to visual snapshots and finally isolated-device E2E only when real platform integrations are touched."
    rationale = "Keeps routine changes in seconds while preserving reproducible paths for WebView extraction, Media3 background playback, and real TTS synthesis."
    rejected_alternatives = {
        device_e2e_for_every_change = "Requires emulator startup and minutes per iteration for logic changes JVM tests cover."
        no_device_verification = "Leaves WebView, Media3, and network integration regressions unproven until release."
    }
    governs = [ref.component("dev_tooling"), ref.component("dev_tooling").operation("mock_e2e_backend"), ref.component("dev_tooling").operation("js_extract_harness")]
}

ael.Decision("notion_design_language") {
    title = "Notion design language"
    statement = "The Compose UI uses a warm paper palette, one structural blue accent, system sans typography, and a single dark night island."
    description = "A warm paper canvas with white surface cards and 1px hairlines carries hierarchy. #0075DE is the only structural accent and is used for primary actions, selected states, and progress fill; links use #005BAB in light and #62AEF0 in dark; status, error, and destructive actions never use semantic red or green buttons. Typography uses system sans with no bundled Inter, Chinese never tightens tracking, body and button tracking stay at 0, and negative tracking applies only to headings at 22sp or above (library 32/-0.6; player and preview 24 to 26/-0.3). The continue-listening Resource card is the only dark island (#213183 light, #2A3166 dark); sky, purple, teal, green, orange, and pink sticker colors decorate Source type tiles, flow dots, and status dots only and never fill buttons or structural blocks. Radii: cards 12px, night island and dialogs 16px, inputs 4px, CTA pills fully rounded; 1px hairlines carry default elevation with light lift allowed only on sheets and dialogs; dialog actions stay text links plus the single blue pill. Meta text uses #716C65 on canvas, #78736C on white surface, and #9A958E in dark; input borders #DDD in light and #3A3A37 in dark intentionally fall below WCAG 1.4.11 3:1 because fields also carry labels and placeholders and focus switches the border to blue. Light and dark are structurally isomorphic with swapped tokens for layout, spacing, typography, semantic roles, testTags, and interactions; LrColors in ui/theme/Color.kt is the sole token exit, new UI takes colors only from it, and UiSnapshotTest real-render snapshots are manually reviewed rather than locking color literals in assertions. docs/design/ui-v2.md remains a historical record; adding another structural accent or a second dark island requires a new decision in this specification rather than a local color, and changing button or status-card shapes confirms the primary action and dark island stay unique."
    rationale = "The old ochre accent, pure white backdrop, separator-heavy groups, and inconsistent dark skeleton read as a feature list rather than a sheet made for long reading; warm paper, white cards, hairlines, one blue action, and one dark hero give a calm reading surface across library, capture, preview, playback, and settings."
    rejected_alternatives = {
        ochre_red_accent = "Competes with the link and action signal and breaks the single blue affordance language."
        bundled_inter_tight_cjk_tracking = "Adds font payload while Chinese glyphs are already dense enough that tighter tracking hurts legibility; negative tracking stays reserved for large headings."
        multiple_dark_islands = "Multiple dark blocks fragment each page into competing hero zones and break the single continue-listening emphasis."
        semantic_red_green_buttons = "Semantic status colors as buttons compete with the brand blue click signal and blur action hierarchy."
    }
    governs = [ref.component("android_shell")]
}

ael.Assumption("kotlin_bound_by_file_anchors") {
    title = "Kotlin components bound by file anchors"
    statement = "AEL 0.3.0 indexes JavaScript and Python sources, so Kotlin components rely on explicit file anchors for ownership coverage."
    description = "Kotlin imports are not parsed for forbidden-edge or absence checks; ArchitectureContractTest and JVM tests enforce the corresponding boundaries."
    if_broken = "Kotlin dependency violations or moved files pass ael check until file anchors are updated manually."
    status = "active"
}

impl.Bind(ref.component("android_shell")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/MainActivity.kt", purpose = "Activity entry point wiring share intents into the reading service."),
        impl.file("app/src/main/java/com/cnife/listenreader/ListenReaderApp.kt", purpose = "Application container holder and Compose theme root."),
        impl.file("app/src/main/java/com/cnife/listenreader/di/AppContainer.kt", purpose = "Manual dependency assembly for ports and the reading service."),
        impl.file("app/src/main/java/com/cnife/listenreader/ui/nav/AppNavHost.kt", purpose = "Compose route graph from library through settings."),
        impl.file("app/src/main/java/com/cnife/listenreader/ui/theme/Color.kt", purpose = "LrColors token definitions and the sole color exit for light and dark themes."),
        impl.file("app/src/main/java/com/cnife/listenreader/ui/theme/Shapes.kt", purpose = "Card, night island, sheet, input, and CTA pill corner radii."),
        impl.file("app/src/main/java/com/cnife/listenreader/ui/theme/Theme.kt", purpose = "Compose Material theme wiring for color, shapes, and typography."),
        impl.file("app/src/main/java/com/cnife/listenreader/ui/theme/Type.kt", purpose = "System sans typography with negative tracking limited to large headings."),
    ]
}

impl.Bind(ref.component("reading_service")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/service/DefaultReadingService.kt", purpose = "Only state orchestration implementation for capture, library, playback, settings, and updates."),
        impl.file("app/src/main/java/com/cnife/listenreader/service/ReadingService.kt", purpose = "UI-facing command interface and immutable state models."),
    ]
}

impl.Bind(ref.component("capture_extraction")) {
    owns = [
        impl.glob("app/src/main/assets/extract/readability.js", purpose = "Vendored Readability extraction script loaded into the page."),
        impl.glob("app/src/main/assets/extract/l1.js", purpose = "Injected extraction script for template, Readability, and density paths."),
        impl.glob("app/src/main/assets/extract/l3.js", purpose = "Injected candidate collection and single-click helper script."),
    ]
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/capture/webview/WebViewPageSession.kt", purpose = "WebView lifecycle, page state callbacks, and extraction bridge."),
        impl.file("app/src/main/java/com/cnife/listenreader/capture/webview/L3Rules.kt", purpose = "Pure Kotlin policy deciding safe expand candidates and clicks."),
        impl.file("app/src/main/assets/extract/templates.json", purpose = "Site templates, reveal selectors, and URL regex patterns."),
    ]
}

impl.Bind(ref.component("script_cleaning")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/l2/LlmScriptCleaner.kt", purpose = "L2 chunking, prompt request, JSON validation, retry, and fallback orchestration."),
        impl.file("app/src/main/java/com/cnife/listenreader/l2/OpenAiCompatibleClient.kt", purpose = "Chat-completions HTTP adapter with status-only logging."),
        impl.file("app/src/main/java/com/cnife/listenreader/l2/ScriptChunker.kt", purpose = "Markdown chunker bounded under 8000 characters."),
        impl.file("app/src/main/java/com/cnife/listenreader/core/RuleSegmenter.kt", purpose = "Deterministic punctuation and length rule segmenter."),
    ]
}

impl.Bind(ref.component("tts_synthesis")) {
    owns = [
        impl.glob("native/mili-tts-jni/**", purpose = "Pinned Rust JNI cdylib source, vendored frontends, and lockfile for on-device mili-tts inference."),
        impl.glob("app/src/main/assets/mili-tts/**", purpose = "Bundled Q8_0 model files, SHA256 checksums, and Apache-2.0 NOTICE."),
    ]
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/tts/RoutingSpeechSynthesizer.kt", purpose = "Routes models to mili-tts, StepFun, or Qwen synthesizers."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/MiliSpeechSynthesizer.kt", purpose = "On-device mili-tts synthesis with lazy model load, adapter hot-switching, and 24 kHz WAV writing."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/MiliTtsEngine.kt", purpose = "Narrow MiliTtsEngine bridge and AssetManager model source isolating JNI from JVM tests."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/MiliTtsNative.kt", purpose = "JNI external declarations for the bundled mili-tts native library."),
        impl.file("native/mili-tts-jni/src/lib.rs", purpose = "Rust JNI cdylib wrapping the pinned mili-tts inference pipeline with panic guards."),
        impl.file("native/mili-tts-jni/Cargo.toml", purpose = "Pinned native crate build profile with unwind panics, LTO, and stripped symbols."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/StepFunSpeechSynthesizer.kt", purpose = "StepFun non-streaming synthesis with retry and atomic rename."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/QwenSpeechSynthesizer.kt", purpose = "Qwen synthesis decoding base64 or downloading URL audio."),
        impl.file("app/src/main/java/com/cnife/listenreader/tts/SpeechException.kt", purpose = "Speech synthesis error model carrying retryability."),
    ]
}

impl.Bind(ref.component("audio_playback")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/playback/Media3PlaybackEngine.kt", purpose = "PlaybackEngine adapter around Media3 ExoPlayer."),
        impl.file("app/src/main/java/com/cnife/listenreader/playback/PlaybackService.kt", purpose = "MediaSessionService exposing background playback and notification controls."),
        impl.file("app/src/main/java/com/cnife/listenreader/playback/MediaPlayerAuditionPlayer.kt", purpose = "Voice audition playback helper."),
    ]
}

impl.Bind(ref.component("local_storage")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/data/library/RoomLibraryStore.kt", purpose = "Room and filesystem implementation of LibraryStore including transactional creation."),
        impl.file("app/src/main/java/com/cnife/listenreader/data/db/Entities.kt", purpose = "Room entities and converters for the four exported tables."),
        impl.file("app/src/main/java/com/cnife/listenreader/data/settings/DataStoreSettingsStore.kt", purpose = "DataStore preferences, legacy normalization, and encrypted credential writes."),
        impl.file("app/src/main/java/com/cnife/listenreader/data/settings/EncryptedKeyStore.kt", purpose = "Android Keystore AES-GCM encrypt and decrypt helper."),
        impl.file("app/src/main/java/com/cnife/listenreader/data/document/ContentDocumentReader.kt", purpose = "ContentResolver text document reader for imported files."),
    ]
}

impl.Bind(ref.component("update_check")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/update/GitHubReleaseChecker.kt", purpose = "GitHub latest release HTTP fetcher and parser."),
        impl.file("app/src/main/java/com/cnife/listenreader/core/AppVersion.kt", purpose = "Version parser and versionCode mapping."),
    ]
}

impl.Bind(ref.component("domain_model")) {
    code = [
        impl.file("app/src/main/java/com/cnife/listenreader/model/Models.kt", purpose = "Shared Resource, Script, Segment, AudioTrack, and library models."),
        impl.file("app/src/main/java/com/cnife/listenreader/model/Defaults.kt", purpose = "TTS model, voice catalog, and provider defaults."),
    ]
}

impl.Bind(ref.component("dev_tooling")) {
    owns = [
        impl.glob("scripts/**", purpose = "Deterministic fast checks, jsdom extraction harness, and local mock backend."),
    ]
    code = [
        impl.file(".githooks/pre-commit", purpose = "Commit hook executing the staged fast check."),
        impl.file("app/src/debug/java/com/cnife/listenreader/debug/DebugControlReceiver.kt", purpose = "Debug-only broadcast control for configure, seed, dump, and clear commands."),
    ]
}

impl.Bind(ref.component("android_runtime")) {
    packages = ["android", "androidx"]
}

impl.Bind(ref.invariant("single_state_orchestration")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/DefaultReadingServiceTest.kt", purpose = "Service error recovery and state rollback behavior."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/LibraryFlowTest.kt", purpose = "Library load, delete, and continue-listening state updates."),
    ]
}

impl.Bind(ref.invariant("suspend_io_without_run_blocking")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/ArchitectureContractTest.kt", purpose = "serviceLayer_neverUsesRunBlocking enforces no runBlocking in service sources."),
    ]
}

impl.Bind(ref.invariant("derived_state_sync")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/L2FlowTest.kt", purpose = "Preview rebuilding and derived draft synchronization across edits and retries."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/PlaybackFlowTest.kt", purpose = "Player state, active track, and progress synchronization."),
    ]
}

impl.Bind(ref.invariant("stale_async_results_discarded")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/L2FlowTest.kt", purpose = "stale l2 result is discarded after the body is edited."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/TtsLifecycleTest.kt", purpose = "Track epoch isolation across voice and model switches."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/UrlCaptureFlowTest.kt", purpose = "Capture epoch and page extraction state transitions."),
    ]
}

impl.Bind(ref.invariant("cached_audio_plays_offline")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/PlaybackFlowTest.kt", purpose = "Cached clip playback and synthesis failure isolation."),
        impl.file("app/src/test/java/com/cnife/listenreader/data/library/RoomLibraryStoreTest.kt", purpose = "hasCachedAudio requires every segment of the active track to be ready."),
    ]
}

impl.Bind(ref.invariant("segment_synthesis_isolation")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/PlaybackFlowTest.kt", purpose = "Synthesis failure marks only the current segment and keeps cached audio."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/TtsLifecycleTest.kt", purpose = "Prefetch windows and per-segment synthesis concurrency behavior."),
    ]
}

impl.Bind(ref.invariant("room_schema_matches_entities")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/ArchitectureContractTest.kt", purpose = "roomSchema_versionOneIsExportedAndComplete checks version and four tables."),
    ]
}

impl.Bind(ref.invariant("extraction_click_policy_in_kotlin")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/capture/webview/L3RulesTest.kt", purpose = "Rejects risky wording and external links and picks innermost candidates."),
        impl.file("app/src/test/java/com/cnife/listenreader/capture/webview/JsExtractorContractTest.kt", purpose = "Runs real extraction scripts in jsdom against fixtures and expansion safety."),
    ]
}

impl.Bind(ref.invariant("secrets_encrypted_and_unlogged")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/data/settings/DataStoreSettingsStoreTest.kt", purpose = "Keys are stored encrypted; undecryptable keys read as unconfigured."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/DefaultReadingServiceTest.kt", purpose = "Credential clear failure restores state with retryable error."),
    ]
    unverified = [impl.Gap { reason = "No test scans all log calls to guarantee no future logger writes a key or body." }]
}

impl.Bind(ref.requirement("local_capture_library")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/UrlCaptureFlowTest.kt", purpose = "URL capture and extraction state flow."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/TextCaptureFlowTest.kt", purpose = "Text capture and preview flow."),
        impl.file("app/src/test/java/com/cnife/listenreader/service/FileCaptureFlowTest.kt", purpose = "File import capture flow."),
    ]
}

impl.Bind(ref.requirement("llm_script_cleaning")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/L2FlowTest.kt", purpose = "Automatic L2, failure fallback, retry, and stale-result behavior."),
        impl.file("app/src/test/java/com/cnife/listenreader/l2/LlmScriptCleanerTest.kt", purpose = "Chunk eligibility, LLM JSON validation, retry, and fallback."),
    ]
}

impl.Bind(ref.requirement("byok_tts_playback")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/PlaybackFlowTest.kt", purpose = "Playback flow and segment failure handling."),
        impl.file("app/src/test/java/com/cnife/listenreader/tts/StepFunSpeechSynthesizerTest.kt", purpose = "StepFun synthesis atomic writes and retries."),
        impl.file("app/src/test/java/com/cnife/listenreader/tts/QwenSpeechSynthesizerTest.kt", purpose = "Qwen synthesis decoding and routing."),
        impl.file("app/src/test/java/com/cnife/listenreader/tts/MiliSpeechSynthesizerTest.kt", purpose = "Mili WAV output, lazy loading, adapter switching, and error mapping."),
    ]
}

impl.Bind(ref.requirement("update_notification")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/service/UpdateCheckFlowTest.kt", purpose = "Cooldown, silent automatic failure, manual failure reporting, and ignored versions."),
        impl.file("app/src/test/java/com/cnife/listenreader/update/GitHubReleaseCheckerTest.kt", purpose = "Release response parsing and fallback URLs."),
    ]
}

impl.Bind(ref.requirement("dev_verification")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/debug/DebugControlReceiverTest.kt", purpose = "Debug broadcast command contract."),
        impl.file("app/src/test/java/com/cnife/listenreader/capture/webview/JsExtractorContractTest.kt", purpose = "Harness-driven extraction contract in jsdom."),
    ]
}

impl.Bind(ref.constraint("comment_free_first_party_source")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/CommentPolicyTest.kt", purpose = "Enforces zero-default per-file comment budgets from app/comment-baseline.txt with UPDATE_COMMENT_BASELINE=1 tightening only."),
    ]
}

impl.Bind(ref.decision("notion_design_language")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/ui/UiSnapshotTest.kt", purpose = "Real-render snapshots across library, capture, preview, player, settings, and dark theme for manual visual review rather than color assertions."),
    ]
}

impl.Bind(ref.constraint("release_version_mapping")) {
    verified_by = [
        impl.file("app/src/test/java/com/cnife/listenreader/core/AppVersionTest.kt", purpose = "Version parsing, leading-zero rejection, and versionCode mapping."),
    ]
}
