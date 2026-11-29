package com.cnife.listenreader.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.cnife.listenreader.ListenReaderApp
import com.cnife.listenreader.core.RuleSegmenter
import com.cnife.listenreader.data.db.ListenReaderDatabase
import com.cnife.listenreader.model.QwenDefaults
import com.cnife.listenreader.model.Resource
import com.cnife.listenreader.model.SourceKind
import com.cnife.listenreader.model.StepFunDefaults
import com.cnife.listenreader.model.ThemeMode
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.ports.LibraryStore
import com.cnife.listenreader.service.ports.SettingsStore
import com.cnife.listenreader.service.ports.SpeechSynthesizer
import com.cnife.listenreader.tts.QwenSpeechSynthesizer
import com.cnife.listenreader.tts.RoutingSpeechSynthesizer
import com.cnife.listenreader.tts.StepFunSpeechSynthesizer
import com.cnife.listenreader.di.DEBUG_PREFS
import com.cnife.listenreader.di.KEY_QWEN_ENDPOINT
import com.cnife.listenreader.di.KEY_STEPFUN_ENDPOINT
import com.cnife.listenreader.di.KEY_UPDATE_ENDPOINT
import com.cnife.listenreader.service.ports.UpdateChecker
import com.cnife.listenreader.update.GitHubReleaseChecker
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DebugControlReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val application = context.applicationContext as? ListenReaderApp ?: return
        val container = application.container
        val pending = goAsync()
        val command = intent.getStringExtra("cmd").orEmpty()
        container.appScope.launch {
            val result = try {
                DebugCommands.execute(context.applicationContext, command, intent)
            } catch (t: Throwable) {
                Log.w(TAG, "debug command failed: $command", t)
                buildJsonObject {
                    put("ok", false)
                    put("cmd", command)
                    put("error", t.message ?: t::class.java.simpleName)
                }.toString()
            }
            Log.i(TAG, result)
            pending?.finish()
        }
    }

    companion object {
        const val ACTION = "com.cnife.listenreader.DEBUG_CONTROL"
        const val TAG = "ListenReaderDebug"
    }
}

internal object DebugCommands {

    suspend fun execute(context: Context, command: String, intent: Intent): String {
        val container = (context.applicationContext as ListenReaderApp).container
        return execute(
            context = context,
            command = command,
            intent = intent,
            settingsStore = container.settingsStore,
            libraryStore = container.libraryStore,
            database = container.database,
            readingService = container.readingService,
            synthesizer = container.speechSynthesizer,
            updateChecker = container.updateChecker,
        )
    }

    suspend fun execute(
        context: Context,
        command: String,
        intent: Intent,
        settingsStore: SettingsStore,
        libraryStore: LibraryStore,
        database: ListenReaderDatabase,
        readingService: ReadingService,
        synthesizer: SpeechSynthesizer,
        updateChecker: UpdateChecker,
    ): String = when (command) {
        "configure" -> configure(context, intent, settingsStore, synthesizer, updateChecker)
        "seed_resource" -> seedResource(intent, settingsStore, libraryStore, readingService)
        "clear_state" -> clearState(
            context,
            settingsStore,
            libraryStore,
            database,
            readingService,
            synthesizer,
            updateChecker,
        )
        "dump_state" -> dumpState(synthesizer, readingService, updateChecker)
        else -> result(command, ok = false, error = "unknown cmd")
    }

    private suspend fun configure(
        context: Context,
        intent: Intent,
        settingsStore: SettingsStore,
        synthesizer: SpeechSynthesizer,
        updateChecker: UpdateChecker,
    ): String {
        intent.getStringExtra("stepfun_endpoint")?.let { endpoint ->
            val prefs = context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE)
            val normalized = endpoint.trim().trimEnd('/')
            if (normalized.isEmpty()) {
                prefs.edit().remove(KEY_STEPFUN_ENDPOINT).apply()
                applyEndpoint(synthesizer, StepFunDefaults.BASE_URL)
            } else {
                prefs.edit().putString(KEY_STEPFUN_ENDPOINT, normalized).apply()
                applyEndpoint(synthesizer, normalized)
            }
        }
        intent.getStringExtra("qwen_endpoint")?.let { endpoint ->
            val prefs = context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE)
            val normalized = endpoint.trim().trimEnd('/')
            if (normalized.isEmpty()) {
                prefs.edit().remove(KEY_QWEN_ENDPOINT).apply()
                applyQwenEndpoint(synthesizer, QwenDefaults.BASE_URL)
            } else {
                prefs.edit().putString(KEY_QWEN_ENDPOINT, normalized).apply()
                applyQwenEndpoint(synthesizer, normalized)
            }
        }
        intent.getStringExtra("update_endpoint")?.let { endpoint ->
            val prefs = context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE)
            val normalized = endpoint.trim().trimEnd('/')
            if (normalized.isEmpty()) {
                prefs.edit().remove(KEY_UPDATE_ENDPOINT).apply()
                applyUpdateEndpoint(updateChecker, GitHubReleaseChecker.RELEASE_API_URL)
            } else {
                prefs.edit().putString(KEY_UPDATE_ENDPOINT, normalized).apply()
                applyUpdateEndpoint(updateChecker, normalized)
            }
        }
        if (hasAny(intent, "self_endpoint", "self_key")) {
            val endpoint = (intent.getStringExtra("self_endpoint") ?: settingsStore.selfEndpoint())
                .trim()
                .trimEnd('/')
            val key = if (intent.hasExtra("self_key")) {
                intent.getStringExtra("self_key")?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                settingsStore.selfKey()
            }
            settingsStore.setSelfConfig(endpoint, key)
        }
        intent.getStringExtra("stepfun_key")?.let { settingsStore.setStepFunKey(it) }
        intent.getStringExtra("qwen_key")?.let { settingsStore.setQwenKey(it) }
        if (hasAny(intent, "llm_endpoint", "llm_model", "llm_key")) {
            val endpoint = intent.getStringExtra("llm_endpoint") ?: settingsStore.llmEndpoint()
            val model = intent.getStringExtra("llm_model") ?: settingsStore.llmModel()
            val key = intent.getStringExtra("llm_key") ?: settingsStore.llmKey()
            settingsStore.setLlmConfig(endpoint, model, key)
        }
        intent.getStringExtra("tts_model")?.let { settingsStore.setTtsModel(it) }
        intent.getStringExtra("voice")?.let { settingsStore.setVoice(it) }
        intent.getStringExtra("theme")?.let { raw ->
            ThemeMode.entries
                .firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?.let { settingsStore.setThemeMode(it) }
        }
        if (intent.hasExtra("prefetch_count")) {
            settingsStore.setPrefetchCount(intent.getIntExtra("prefetch_count", DEFAULT_PREFETCH))
        }
        if (intent.hasExtra("playback_speed")) {
            settingsStore.setPlaybackSpeed(intent.getFloatExtra("playback_speed", 1.0f))
        }
        return buildJsonObject {
            put("ok", true)
            put("cmd", "configure")
            put("stepFunEndpoint", synthesizer.endpoint())
            put("qwenEndpoint", synthesizer.qwenEndpoint())
            put("updateEndpoint", updateChecker.endpoint())
        }.toString()
    }

    private suspend fun seedResource(
        intent: Intent,
        settingsStore: SettingsStore,
        libraryStore: LibraryStore,
        readingService: ReadingService,
    ): String {
        val title = intent.getStringExtra("title")?.takeIf { it.isNotBlank() } ?: DEFAULT_TITLE
        val text = intent.getStringExtra("text")?.takeIf { it.isNotBlank() } ?: DEFAULT_TEXT
        val sourceKind = intent.getStringExtra("source_kind")
            ?.let { raw -> SourceKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
            ?: SourceKind.TEXT
        val sourceUrl = intent.getStringExtra("source_url")
        val now = System.currentTimeMillis()
        val resourceId = UUID.randomUUID().toString()
        val heading = if (sourceKind == SourceKind.TEXT) "" else title
        val drafts = RuleSegmenter.segment(heading, text)
        val resource = Resource(
            id = resourceId,
            title = title,
            sourceKind = sourceKind,
            sourceUrl = sourceUrl,
            byline = null,
            publishedAt = null,
            extractor = "debug-seed",
            snapshotPath = null,
            currentSegmentIndex = 0,
            currentPositionMs = 0,
            activeTrackId = null,
            createdAt = now,
            lastOpenedAt = now,
        )
        libraryStore.createResource(resource, sourceText = text, html = null, segments = drafts)
        readingService.refreshLibrary()
        val open = intent.getBooleanExtra("open", false)
        if (open) readingService.openResource(resourceId)
        return buildJsonObject {
            put("ok", true)
            put("cmd", "seed_resource")
            put("resourceId", resourceId)
            put("segmentCount", drafts.size)
            put("opened", open)
        }.toString()
    }

    private suspend fun clearState(
        context: Context,
        settingsStore: SettingsStore,
        libraryStore: LibraryStore,
        database: ListenReaderDatabase,
        readingService: ReadingService,
        synthesizer: SpeechSynthesizer,
        updateChecker: UpdateChecker,
    ): String {
        readingService.closePlayer()
        readingService.discardCapture()
        withContext(Dispatchers.IO) {
            database.clearAllTables()
            File(context.filesDir, "audio").deleteRecursively()
            File(context.filesDir, "sources").deleteRecursively()
            File(context.filesDir, "previews").deleteRecursively()
            File(context.cacheDir, "tts").deleteRecursively()
        }
        context.getSharedPreferences(DEBUG_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        libraryStore.saveLastOpenedResourceId(null)
        applyEndpoint(synthesizer, StepFunDefaults.BASE_URL)
        applyQwenEndpoint(synthesizer, QwenDefaults.BASE_URL)
        applyUpdateEndpoint(updateChecker, GitHubReleaseChecker.RELEASE_API_URL)
        settingsStore.setSelfConfig("", null)
        readingService.refreshLibrary()
        return result("clear_state", ok = true, error = null)
    }

    private suspend fun dumpState(
        synthesizer: SpeechSynthesizer,
        readingService: ReadingService,
        updateChecker: UpdateChecker,
    ): String {
        val library = readingService.library.value
        val player = readingService.player.value
        val capture = readingService.capture.value
        val settings = readingService.settings.value
        return buildJsonObject {
            put("ok", true)
            put("cmd", "dump_state")
            put("stepFunEndpoint", synthesizer.endpoint())
            put("qwenEndpoint", synthesizer.qwenEndpoint())
            put("updateEndpoint", updateChecker.endpoint())
            put(
                "library",
                buildJsonObject {
                    put("isLoading", library.isLoading)
                    put("itemCount", library.items.size)
                    put("continueId", library.continueListening?.id)
                    put("error", library.error?.message)
                },
            )
            put(
                "player",
                buildJsonObject {
                    put("resourceId", player.resourceId)
                    put("title", player.title)
                    put("currentIndex", player.currentIndex)
                    put("isPlaying", player.isPlaying)
                    put("isPreparing", player.isPreparing)
                    put("segmentCount", player.segments.size)
                    put("readyClipCount", player.segments.count { it.status.name == "READY" })
                    put("generatingClipCount", player.segments.count { it.status.name == "SYNTHESIZING" })
                    put("failedClipCount", player.segments.count { it.status.name == "ERROR" })
                    put("error", player.error?.message)
                },
            )
            put(
                "capture",
                buildJsonObject {
                    put("mode", capture.mode.name)
                    put("url", capture.url)
                    put("isExtracting", capture.isExtracting)
                    put("l2Status", capture.preview?.l2Status?.name)
                    put("previewSegmentCount", capture.preview?.segmentDrafts?.size)
                    put("savedResourceId", capture.savedResourceId)
                    put("error", capture.error?.message)
                },
            )
            put(
                "settings",
                buildJsonObject {
                    put("themeMode", settings.themeMode.name)
                    put("ttsModel", settings.ttsModel)
                    put("voice", settings.voice)
                    put("prefetchCount", settings.prefetchCount)
                    put("stepFunKeyConfigured", settings.stepFunKeyConfigured)
                    put("qwenKeyConfigured", settings.qwenKeyConfigured)
                    put("llmEndpoint", settings.llmEndpoint)
                    put("llmModel", settings.llmModel)
                    put("llmKeyConfigured", settings.llmKeyConfigured)
                    put(
                        "update",
                        buildJsonObject {
                            put("currentVersion", settings.update.currentVersion)
                            put("autoCheck", settings.update.autoCheck)
                            put("releaseVersion", settings.update.release?.version)
                            put("releaseUrl", settings.update.release?.url)
                            put("ignored", settings.update.ignored)
                            put("check", settings.update.check.javaClass.simpleName)
                        },
                    )
                },
            )
            put(
                "segments",
                buildJsonArray {
                    player.segments.forEach { segment ->
                        add(
                            buildJsonObject {
                                put("index", segment.index)
                                put("status", segment.status.name)
                                put("text", JsonPrimitive(segment.text.take(40)))
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    private fun applyEndpoint(synthesizer: SpeechSynthesizer, endpoint: String) {
        when (synthesizer) {
            is StepFunSpeechSynthesizer -> synthesizer.baseUrl = endpoint
            is RoutingSpeechSynthesizer -> synthesizer.stepFun.baseUrl = endpoint
        }
    }

    private fun applyQwenEndpoint(synthesizer: SpeechSynthesizer, endpoint: String) {
        when (synthesizer) {
            is QwenSpeechSynthesizer -> synthesizer.baseUrl = endpoint
            is RoutingSpeechSynthesizer -> synthesizer.qwen.baseUrl = endpoint
        }
    }

    private fun SpeechSynthesizer.endpoint(): String = when (this) {
        is StepFunSpeechSynthesizer -> baseUrl
        is RoutingSpeechSynthesizer -> stepFun.baseUrl
        else -> StepFunDefaults.BASE_URL
    }

    private fun SpeechSynthesizer.qwenEndpoint(): String = when (this) {
        is QwenSpeechSynthesizer -> baseUrl
        is RoutingSpeechSynthesizer -> qwen.baseUrl
        else -> QwenDefaults.BASE_URL
    }

    private fun applyUpdateEndpoint(checker: UpdateChecker, endpoint: String) {
        (checker as? GitHubReleaseChecker)?.releaseApiUrl = endpoint
    }

    private fun UpdateChecker.endpoint(): String =
        (this as? GitHubReleaseChecker)?.releaseApiUrl ?: GitHubReleaseChecker.RELEASE_API_URL

    private fun result(command: String, ok: Boolean, error: String?): String = buildJsonObject {
        put("ok", ok)
        put("cmd", command)
        if (error != null) put("error", error)
    }.toString()

    private fun hasAny(intent: Intent, vararg keys: String): Boolean = keys.any { intent.hasExtra(it) }

    const val DEFAULT_PREFETCH = 6
    const val DEFAULT_TITLE = "调试测试文章"
    const val DEFAULT_TEXT =
        "第一句用于验证即时朗读合成。第二句用于验证后台并行预取队列。" +
            "第三句用于验证跨语段自动推进。第四句用于验证全部语段缓存就绪。"
}
