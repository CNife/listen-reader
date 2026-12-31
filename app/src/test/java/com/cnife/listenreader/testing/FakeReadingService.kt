package com.cnife.listenreader.testing

import android.content.Context
import android.view.View
import com.cnife.listenreader.capture.ShareText
import com.cnife.listenreader.core.RuleSegmenter
import com.cnife.listenreader.model.L2Status
import com.cnife.listenreader.model.LlmDefaults
import com.cnife.listenreader.model.LibraryFilter
import com.cnife.listenreader.model.LibraryItem
import com.cnife.listenreader.model.SegmentationSource
import com.cnife.listenreader.model.SourceKind
import com.cnife.listenreader.model.ThemeMode
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.CaptureMode
import com.cnife.listenreader.service.CaptureState
import com.cnife.listenreader.service.ExtractionInfo
import com.cnife.listenreader.service.LibraryState
import com.cnife.listenreader.service.PlayerState
import com.cnife.listenreader.service.PreviewState
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.service.TestState
import com.cnife.listenreader.service.UpdateCheckState
import com.cnife.listenreader.service.ports.PageExtraction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class FakeReadingService(
    initialLibrary: LibraryState = LibraryState(isLoading = false),
    initialSettings: SettingsState = SettingsState(),
    initialPlayer: PlayerState = PlayerState(),
    initialCapture: CaptureState = CaptureState(),
) : ReadingService {

    private val _library = MutableStateFlow(
        initialLibrary.copy(items = initialLibrary.items.sortedByDescending { it.createdAt }),
    )
    override val library: StateFlow<LibraryState> = _library.asStateFlow()

    private var allItems: List<LibraryItem> = _library.value.items

    val deletedIds = mutableListOf<String>()

    private val _player = MutableStateFlow(initialPlayer)
    override val player: StateFlow<PlayerState> = _player.asStateFlow()

    private val _capture = MutableStateFlow(initialCapture)
    override val capture: StateFlow<CaptureState> = _capture.asStateFlow()

    private val _settings = MutableStateFlow(initialSettings)
    override val settings: StateFlow<SettingsState> = _settings.asStateFlow()

    var lastThemeMode: ThemeMode? = null
        private set

    var lastSeekIndex: Int? = null
        private set

    val speedChanges = mutableListOf<Float>()
    val sleepTimerChanges = mutableListOf<Int?>()

    var stepFunTestResult: TestState = TestState.Success("连接成功，已合成试听音频")
    var qwenTestResult: TestState = TestState.Success("连接成功，已合成试听音频")
    var miliTestResult: TestState = TestState.Success("本地合成成功")

    var lastSavedStepFunKey: String? = null
        private set

    var lastSavedQwenKey: String? = null
    var lastClearedTtsVendor: TtsVendor? = null
        private set
    var lastLlmSave: Triple<String, String, String>? = null
        private set

    var llmKeyCleared: Boolean = false
        private set

    var retryL2Calls: Int = 0
        private set

    var lastFileUri: String? = null
        private set
    var fileContent: String? = null
    var fileName: String = "notes.txt"

    val voiceChanges = mutableListOf<String>()
    val selectedVoices = mutableListOf<Pair<String, String>>()
    val previewedVoices = mutableListOf<String>()
    val previewRequests = mutableListOf<Pair<String?, String>>()
    val retriedSegments = mutableListOf<Int>()
    var clearOldAudioTracksCalls: Int = 0
        private set

    var storageUsage: com.cnife.listenreader.service.StorageUsage =
        com.cnife.listenreader.service.StorageUsage(0, 0)

    private var savedCount = 0

    override fun refreshLibrary() {
        _library.update { it.copy(isLoading = false, items = visibleItems(it.query, it.filter)) }
    }

    override fun setLibraryQuery(query: String) {
        _library.update { it.copy(query = query, items = visibleItems(query, it.filter)) }
    }

    override fun setLibraryFilter(filter: LibraryFilter) {
        _library.update { it.copy(filter = filter, items = visibleItems(it.query, filter)) }
    }

    override fun openResource(resourceId: String) {
        val item = allItems.firstOrNull { it.id == resourceId }
        _player.update {
            it.copy(resourceId = resourceId, title = item?.title.orEmpty())
        }
        _library.update { it.copy(continueListening = item) }
    }

    override fun deleteResource(resourceId: String) {
        deletedIds += resourceId
        allItems = allItems.filterNot { it.id == resourceId }
        _library.update { state ->
            state.copy(
                items = visibleItems(state.query, state.filter),
                continueListening = state.continueListening?.takeIf { it.id != resourceId },
            )
        }
    }

    private fun visibleItems(query: String, filter: LibraryFilter): List<LibraryItem> {
        val needle = query.trim()
        return allItems
            .filter { item ->
                needle.isEmpty() ||
                    item.title.contains(needle, ignoreCase = true) ||
                    item.sourceLabel.contains(needle, ignoreCase = true)
            }
            .filter { item ->
                when (filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.WEB -> item.sourceKind == SourceKind.URL
                    LibraryFilter.TEXT -> item.sourceKind == SourceKind.TEXT || item.sourceKind == SourceKind.FILE
                    LibraryFilter.CACHED -> item.hasCachedAudio
                }
            }
            .sortedByDescending { it.createdAt }
    }

    override fun beginUrlCapture(url: String?) {
        _capture.value = CaptureState(
            mode = CaptureMode.URL,
            url = url.orEmpty(),
            sessionId = _capture.value.sessionId + 1,
        )
    }

    override fun beginTextCapture(text: String) {
        val normalized = text.trim()
        if (normalized.isEmpty()) {
            _capture.value = CaptureState(
                mode = CaptureMode.TEXT,
                url = text,
                error = com.cnife.listenreader.core.UiError(
                    "请先粘贴要朗读的文本",
                    com.cnife.listenreader.core.ErrorKind.UNKNOWN,
                ),
                sessionId = _capture.value.sessionId + 1,
            )
            return
        }
        val (title, body) = splitTitle(normalized)
        _capture.value = CaptureState(
            mode = CaptureMode.TEXT,
            url = text,
            extraction = ExtractionInfo(
                title = title,
                extractor = "文本输入",
                score = 1.0,
                confidence = 1.0,
                needsExpand = false,
            ),
            preview = newPreview(title, body),
            sessionId = _capture.value.sessionId + 1,
            previewRevision = _capture.value.previewRevision + 1,
        )
    }

    override fun beginFileCapture(uri: String) {
        lastFileUri = uri
        val text = fileContent?.trim().orEmpty()
        if (text.isEmpty()) return
        val (title, body) = splitTitle(text)
        val fromFileName = title == "粘贴文本"
        val resolvedTitle = if (fromFileName) fileName.substringBeforeLast('.').ifBlank { "文件" } else title
        _capture.value = CaptureState(
            mode = CaptureMode.TEXT,
            extraction = ExtractionInfo(
                title = resolvedTitle,
                extractor = "文件导入",
                score = 1.0,
                confidence = 1.0,
                needsExpand = false,
            ),
            preview = newPreview(
                title = resolvedTitle,
                body = if (fromFileName) text else body,
                sourceKind = SourceKind.FILE,
                sourceLabel = "文件",
                extractor = "文件导入",
                titleFromFileName = fromFileName,
            ),
            sessionId = _capture.value.sessionId + 1,
            previewRevision = _capture.value.previewRevision + 1,
        )
    }

    override fun handleShareIntent(text: String) {
        val url = ShareText.firstUrl(text)
        if (url != null) beginUrlCapture(url) else beginTextCapture(text)
    }

    override fun loadUrl(url: String) {
        _capture.update { it.copy(mode = CaptureMode.URL, url = url) }
    }

    override fun reloadPage() = Unit

    override fun pageBack(): Boolean = false

    override fun createPageView(context: Context): View? = null

    override fun releasePageView() = Unit

    var urlExtraction: PageExtraction? = null

    override fun extractPage() {
        val extraction = urlExtraction ?: return
        val url = _capture.value.url
        val title = extraction.title
        _capture.update { state ->
            state.copy(
                isExtracting = false,
                page = com.cnife.listenreader.service.PageUiState.Ready,
                extraction = ExtractionInfo(
                    title = title,
                    extractor = extraction.extractor,
                    score = extraction.score,
                    confidence = extraction.confidence,
                    needsExpand = extraction.needsExpand,
                    degradedReason = extraction.degradedReason,
                ),
                preview = PreviewState(
                    title = title,
                    body = extraction.text,
                    charCount = extraction.text.length,
                    segmentDrafts = RuleSegmenter.segment(title, extraction.text),
                    segmentation = SegmentationSource.RULE,
                    l2Status = L2Status.NOT_RUN,
                    sourceKind = SourceKind.URL,
                    sourceLabel = ShareText.sourceLabel(url),
                    extractor = extraction.extractor,
                    score = extraction.score,
                    sourceUrl = url,
                ),
                previewRevision = state.previewRevision + 1,
            )
        }
    }

    override fun useFullPage() = Unit

    override fun retryL2() {
        retryL2Calls++
    }

    override fun updatePreviewTitle(title: String) {
        _capture.update { state ->
            val preview = state.preview ?: return@update state
            state.copy(preview = newPreview(title, preview.body))
        }
    }

    override fun updatePreviewBody(body: String) {
        _capture.update { state ->
            val preview = state.preview ?: return@update state
            state.copy(preview = newPreview(preview.title, body))
        }
    }

    override fun saveCapture(): String? {
        val preview = _capture.value.preview ?: return null
        val resourceId = "fake-resource-${++savedCount}"
        val item = LibraryItem(
            id = resourceId,
            title = preview.title,
            sourceKind = preview.sourceKind,
            sourceLabel = preview.sourceLabel,
            segmentCount = preview.segmentDrafts.size,
            durationMs = 0,
            hasCachedAudio = false,
            currentSegmentIndex = 0,
            currentPositionMs = 0,
            lastOpenedAt = 0,
            createdAt = System.currentTimeMillis(),
        )
        allItems = allItems + item
        _library.update { state ->
            state.copy(isLoading = false, items = visibleItems(state.query, state.filter))
        }
        _capture.update { it.copy(isSaving = false, savedResourceId = resourceId) }
        return resourceId
    }

    private fun newPreview(
        title: String,
        body: String,
        sourceKind: SourceKind = SourceKind.TEXT,
        sourceLabel: String = "粘贴文本",
        extractor: String = "文本输入",
        titleFromFileName: Boolean = false,
    ) = PreviewState(
        title = title,
        body = body,
        charCount = body.length,
        segmentDrafts = RuleSegmenter.segment(if (titleFromFileName) "" else title, body),
        segmentation = SegmentationSource.RULE,
        l2Status = L2Status.NOT_RUN,
        sourceKind = sourceKind,
        sourceLabel = sourceLabel,
        extractor = extractor,
        score = 1.0,
        titleFromFileName = titleFromFileName,
    )

    private fun splitTitle(text: String): Pair<String, String> {
        val lines = text.lines()
        val first = lines.firstOrNull { it.isNotBlank() }?.trim() ?: return "粘贴文本" to text
        val rest = lines.drop(lines.indexOfFirst { it.isNotBlank() } + 1).joinToString("\n").trim()
        val titleLike = first.length <= 80 && first.last() !in charArrayOf('。', '！', '？', '!', '?', '；', ';', '…')
        return if (titleLike && rest.isNotEmpty()) first to rest else "粘贴文本" to text
    }

    override fun discardCapture() {
        _capture.value = CaptureState()
    }

    override fun play() {
        _player.update { it.copy(isPlaying = true) }
    }

    override fun pause() {
        _player.update { it.copy(isPlaying = false) }
    }

    override fun togglePlay() {
        _player.update { it.copy(isPlaying = !it.isPlaying) }
    }

    override fun nextSegment() {
        _player.update { it.copy(currentIndex = it.currentIndex + 1) }
    }

    override fun previousSegment() {
        _player.update { it.copy(currentIndex = (it.currentIndex - 1).coerceAtLeast(0)) }
    }

    override fun seekToSegment(index: Int) {
        lastSeekIndex = index
        _player.update { it.copy(currentIndex = index, positionInSegmentMs = 0) }
    }

    override fun setSpeed(speed: Float) {
        speedChanges += speed
        _player.update { it.copy(speed = speed) }
    }

    override fun setSleepTimer(minutes: Int?) {
        sleepTimerChanges += minutes
        _player.update {
            it.copy(
                sleepTimerMinutes = minutes,
                sleepTimerRemainingMs = minutes?.takeIf { value -> value > 0 }?.let { value -> value * 60_000L },
            )
        }
    }

    override fun setVoice(voiceId: String) {
        voiceChanges += voiceId
        _settings.update { it.copy(voice = voiceId) }
    }

    override fun setModel(modelId: String) {
        val normalizedModel = TtsModels.normalize(modelId)
        val nextVoice = Voices.normalizeForModel(normalizedModel, _settings.value.voice)
        _settings.update { it.copy(ttsModel = normalizedModel, voice = nextVoice) }
    }

    override fun selectVoice(modelId: String, voiceId: String) {
        val normalizedModel = TtsModels.normalize(modelId)
        val normalizedVoice = Voices.normalizeForModel(normalizedModel, voiceId)
        selectedVoices += normalizedModel to normalizedVoice
        _settings.update { it.copy(ttsModel = normalizedModel, voice = normalizedVoice) }
        _player.update { state ->
            val track = state.activeTrack ?: return@update state
            state.copy(activeTrack = track.copy(model = normalizedModel, voice = normalizedVoice))
        }
    }

    override fun retrySegment(index: Int) {
        retriedSegments += index
    }

    fun updatePlayer(transform: (PlayerState) -> PlayerState) {
        _player.update(transform)
    }

    override fun setFollow(enabled: Boolean) {
        _player.update { if (it.follow == enabled) it else it.copy(follow = enabled) }
    }

    override fun toggleFollow() {
        setFollow(!_player.value.follow)
    }

    override fun closePlayer() {
        _player.value = PlayerState()
    }

    override fun saveStepFunKey(key: String) {
        if (key.isBlank()) return
        lastSavedStepFunKey = key
        _settings.update { it.copy(stepFunKeyConfigured = true, ttsMessage = "已保存 StepFun Key") }
    }

    override fun saveQwenKey(key: String) {
        if (key.isBlank()) return
        lastSavedQwenKey = key
        _settings.update { it.copy(qwenKeyConfigured = true, ttsMessage = "已保存千问 Key") }
    }
    override fun clearTtsCredential(vendor: TtsVendor) {
        lastClearedTtsVendor = vendor
        _settings.update {
            when (vendor) {
                TtsVendor.STEPFUN -> it.copy(
                    stepFunKeyConfigured = false,
                    ttsMessage = "已清除 StepFun Key",
                )
                TtsVendor.QWEN -> it.copy(
                    qwenKeyConfigured = false,
                    ttsMessage = "已清除千问 Key",
                )
                TtsVendor.MILI -> it
            }
        }
    }
    override fun saveLlmConfig(endpoint: String, key: String, model: String) {
        lastLlmSave = Triple(endpoint, key, model)
        _settings.update {
            it.copy(
                llmEndpoint = endpoint.trim().ifBlank { LlmDefaults.ENDPOINT },
                llmModel = model.trim().ifBlank { LlmDefaults.MODEL },
                llmKeyConfigured = key.isNotBlank() || it.llmKeyConfigured,
                llmMessage = "已保存 LLM 配置",
            )
        }
    }

    override fun clearLlmKey() {
        llmKeyCleared = true
        _settings.update { it.copy(llmKeyConfigured = false, llmMessage = "已清除 LLM Key") }
    }

    override fun setThemeMode(mode: ThemeMode) {
        lastThemeMode = mode
        _settings.update { it.copy(themeMode = mode) }
    }

    override fun setPrefetchCount(count: Int) {
        _settings.update { it.copy(prefetchCount = count) }
    }

    override fun testStepFun() {
        _settings.update { it.copy(stepFunTest = TestState.Running) }
        _settings.update { it.copy(stepFunTest = stepFunTestResult) }
    }

    override fun testQwen() {
        _settings.update { it.copy(qwenTest = TestState.Running) }
        _settings.update { it.copy(qwenTest = qwenTestResult) }
    }
    override fun testMili() {
        _settings.update { it.copy(miliTest = TestState.Running) }
        _settings.update { it.copy(miliTest = miliTestResult) }
    }

    override fun testLlm() {
        _settings.update { it.copy(llmTest = TestState.Success("LLM 连接正常")) }
    }

    override fun previewVoice(voiceId: String, modelId: String?) {
        previewedVoices += voiceId
        previewRequests += modelId to voiceId
        _settings.update { it.copy(auditionVoice = voiceId, isAuditioning = false, auditionError = null) }
    }

    override fun clearOldAudioTracks() {
        clearOldAudioTracksCalls++
        _settings.update {
            it.copy(
                storage = com.cnife.listenreader.service.StorageUsage(storageUsage.activeBytes, 0),
                storageMessage = "已清理旧音轨",
            )
        }
    }

    override fun refreshStorageUsage() {
        _settings.update { it.copy(storage = storageUsage) }
    }

    var autoCheckChanges: MutableList<Boolean> = mutableListOf()
    var checkForUpdateCalls: Int = 0

    override fun setAutoCheckUpdate(enabled: Boolean) {
        autoCheckChanges += enabled
        _settings.update { it.copy(update = it.update.copy(autoCheck = enabled)) }
    }

    override fun checkForUpdate() {
        checkForUpdateCalls++
        _settings.update {
            it.copy(update = it.update.copy(check = UpdateCheckState.Latest(it.update.currentVersion)))
        }
    }

    override fun dismissUpdate() {
        _settings.update { it.copy(update = it.update.copy(ignored = true)) }
    }
}
