package com.cnife.listenreader.service

import android.content.Context
import android.view.View
import com.cnife.listenreader.capture.MarkdownText
import com.cnife.listenreader.capture.ShareText
import com.cnife.listenreader.core.AppVersion
import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.core.RuleSegmenter
import com.cnife.listenreader.core.TextTitles
import com.cnife.listenreader.core.UiError
import com.cnife.listenreader.model.AudioClip
import com.cnife.listenreader.model.AudioTrack
import com.cnife.listenreader.model.ClipStatus
import com.cnife.listenreader.model.L2Status
import com.cnife.listenreader.model.LibraryFilter
import com.cnife.listenreader.model.LibraryItem
import com.cnife.listenreader.model.LlmDefaults
import com.cnife.listenreader.model.Resource
import com.cnife.listenreader.model.Segment
import com.cnife.listenreader.model.SegmentDraft
import com.cnife.listenreader.model.SegmentationSource
import com.cnife.listenreader.model.SourceKind
import com.cnife.listenreader.model.ThemeMode
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.ports.AppSettings
import com.cnife.listenreader.service.ports.AuditionPlayer
import com.cnife.listenreader.service.ports.CleanResult
import com.cnife.listenreader.service.ports.DocumentContent
import com.cnife.listenreader.service.ports.DocumentReadException
import com.cnife.listenreader.service.ports.DocumentReader
import com.cnife.listenreader.service.ports.LibraryStore
import com.cnife.listenreader.service.ports.PageExtraction
import com.cnife.listenreader.service.ports.PageExtractionException
import com.cnife.listenreader.service.ports.PageSession
import com.cnife.listenreader.service.ports.PageSessionState
import com.cnife.listenreader.service.ports.PlaybackEngine
import com.cnife.listenreader.service.ports.PlaybackEngineState
import com.cnife.listenreader.service.ports.RemoteRelease
import com.cnife.listenreader.service.ports.ScriptCleaner
import com.cnife.listenreader.service.ports.SettingsStore
import com.cnife.listenreader.service.ports.SpeechSynthesizer
import com.cnife.listenreader.service.ports.TtsPriority
import com.cnife.listenreader.service.ports.TimeProvider
import com.cnife.listenreader.service.ports.UpdateCheckException
import com.cnife.listenreader.service.ports.UpdateChecker
import com.cnife.listenreader.tts.SpeechException
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.yield

class DefaultReadingService(
    private val pageSession: PageSession,
    private val scriptCleaner: ScriptCleaner,
    private val speechSynthesizer: SpeechSynthesizer,
    private val libraryStore: LibraryStore,
    private val documentReader: DocumentReader,
    private val playbackEngine: PlaybackEngine,
    private val settingsStore: SettingsStore,
    private val timeProvider: TimeProvider,
    private val updateChecker: UpdateChecker,
    private val appVersion: String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val auditionPlayer: AuditionPlayer = com.cnife.listenreader.service.ports.NoopAuditionPlayer,
    private val previewDir: File? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ReadingService {

    private val _library = MutableStateFlow(LibraryState())
    override val library: StateFlow<LibraryState> = _library.asStateFlow()

    private val _player = MutableStateFlow(PlayerState())
    override val player: StateFlow<PlayerState> = _player.asStateFlow()

    private val _capture = MutableStateFlow(CaptureState())
    override val capture: StateFlow<CaptureState> = _capture.asStateFlow()

    private val _settings = MutableStateFlow(SettingsState())
    override val settings: StateFlow<SettingsState> = _settings.asStateFlow()

    private var allItems: List<LibraryItem> = emptyList()

    private var lastOpenedId: String? = null

    private var captureEpoch = 0

    private var generatedTitle: Deferred<String?>? = null
    private var currentSegments: List<Segment> = emptyList()
    private var currentClips: MutableMap<Int, AudioClip> = mutableMapOf()
    private var activeTrack: AudioTrack? = null

    private var wantPlaying = false
    private var endedHandledFor: Int? = null
    private var playbackJob: Job? = null

    private val synthLocks = mutableMapOf<Int, Mutex>()

    private var sleepTimerJob: Job? = null

    private var pendingEngineStart = false
    private var preparedMediaId: String? = null
    private val prefetchFailures = mutableMapOf<Int, UiError>()

    private val prefetchJobs = mutableMapOf<Int, Job>()

    private val prefetchSemaphore = Semaphore(MAX_CONCURRENT_PREFETCH)

    private var trackEpoch = 0

    private var auditionJob: Job? = null

    private var l2Epoch = 0
    private var l2Job: Job? = null

    private var stepFunStoreJob: Job? = null
    private var qwenStoreJob: Job? = null
    private var llmConfigSaveJob: Job? = null

    private var updateCheckJob: Job? = null

    private var pendingMarkdown: String? = null
    private var pendingHtml: String? = null

    private var pendingPageText: String? = null

    init {
        scope.launch {
            settingsStore.settings.collect { appSettings ->
                _settings.update {
                    it.copy(
                        themeMode = appSettings.themeMode,
                        ttsModel = appSettings.ttsModel,
                        voice = appSettings.voice,
                        prefetchCount = appSettings.prefetchCount,
                        llmEndpoint = appSettings.llmEndpoint,
                        llmModel = appSettings.llmModel,
                        stepFunKeyConfigured = appSettings.stepFunKeyConfigured,
                        qwenKeyConfigured = appSettings.qwenKeyConfigured,
                        llmKeyConfigured = appSettings.llmKeyConfigured,
                        update = updateStateFor(appSettings, it.update.check),
                    )
                }
            }
        }
        scope.launch {
            libraryStore.observeItems().collect { items ->
                allItems = items
                val playingId = _player.value.resourceId
                if (playingId != null) {
                    val item = items.firstOrNull { it.id == playingId }
                    if (item != null && item.title != _player.value.title) {
                        _player.update { it.copy(title = item.title) }
                    }
                }
                lastOpenedId = readLastOpenedId()
                publishLibrary(isLoading = false, error = null)
            }
        }
        scope.launch {
            playbackEngine.state.collect { state -> onEngineState(state) }
        }
        scope.launch {
            pageSession.state.collect { pageState ->
                if (_capture.value.mode == CaptureMode.URL) {
                    _capture.update { it.copy(page = pageState.toUiState()) }
                }
            }
        }
        scope.launch {
            val resourceId = runCatching { libraryStore.lastOpenedResourceId() }.getOrNull()
            if (resourceId != null && _player.value.resourceId == null) {
                runCatching { loadResource(resourceId, markOpened = false) }
            }
        }
        updateCheckJob = scope.launch { autoCheckIfDue() }
    }

    override fun refreshLibrary() {
        _library.update { it.copy(isLoading = true, error = null) }
        scope.launch {
            try {
                val items = libraryStore.observeItems().first()
                allItems = items
                lastOpenedId = readLastOpenedId()
                publishLibrary(isLoading = false, error = null)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                publishLibrary(
                    isLoading = false,
                    error = UiError("资料库加载失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true),
                )
            }
        }
    }

    override fun setLibraryQuery(query: String) {
        _library.update { it.copy(query = query) }
        publishLibrary(isLoading = false, error = null)
    }

    override fun setLibraryFilter(filter: LibraryFilter) {
        _library.update { it.copy(filter = filter) }
        publishLibrary(isLoading = false, error = null)
    }

    override fun openResource(resourceId: String) {
        scope.launch {
            val loaded = try {
                loadResource(resourceId, markOpened = true)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _library.update {
                    it.copy(
                        error = UiError("打开失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
                return@launch
            }
            if (!loaded) {
                _library.update {
                    it.copy(error = UiError("找不到该资源", ErrorKind.UNKNOWN))
                }
            } else {
                lastOpenedId = readLastOpenedId()
                publishLibrary(isLoading = false, error = null)
            }
        }
    }

    override fun deleteResource(resourceId: String) {
        scope.launch {
            val existing = try {
                libraryStore.getResource(resourceId)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                reportDeleteFailure()
                return@launch
            }
            if (existing == null) {
                _library.update {
                    it.copy(error = UiError("该内容已不存在，可能已被删除", ErrorKind.UNKNOWN))
                }
                return@launch
            }
            try {
                libraryStore.deleteResource(resourceId)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                reportDeleteFailure()
                return@launch
            }
            if (_player.value.resourceId == resourceId) closePlayer()
            allItems = runCatching { libraryStore.observeItems().first() }
                .getOrDefault(allItems.filterNot { it.id == resourceId })
            lastOpenedId = readLastOpenedId()
            publishLibrary(isLoading = false, error = null)
        }
    }

    private fun reportDeleteFailure() {
        _library.update {
            it.copy(error = UiError("删除失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true))
        }
    }

    override fun beginUrlCapture(url: String?) {
        captureEpoch++
        invalidateL2()
        clearPendingExtraction()
        val requested = url?.trim().orEmpty()
        _capture.value = CaptureState(
            mode = CaptureMode.URL,
            url = requested,
            page = PageUiState.Idle,
            sessionId = _capture.value.sessionId + 1,
        )
        if (requested.isNotEmpty() && !openUrl(requested)) {
            _capture.update {
                it.copy(error = UiError("仅支持 http/https 网址", ErrorKind.PAGE))
            }
        }
    }

    override fun beginTextCapture(text: String) {
        captureEpoch++
        invalidateL2()
        clearPendingExtraction()
        val sessionId = _capture.value.sessionId + 1
        val normalized = normalizeText(text)
        if (normalized.isBlank()) {
            _capture.value = CaptureState(
                mode = CaptureMode.TEXT,
                url = text,
                page = PageUiState.Idle,
                error = UiError("请先粘贴要朗读的文本", ErrorKind.UNKNOWN),
                sessionId = sessionId,
            )
            return
        }
        val (heading, body) = TextTitles.split(normalized)
        val title = heading ?: TextTitles.firstSentence(body)
        applyTextPreview(
            title = title,
            body = body,
            sourceKind = SourceKind.TEXT,
            sourceLabel = TEXT_SOURCE_LABEL,
            extractor = TEXT_EXTRACTOR,
            speakTitle = heading != null,
            url = text,
            sessionId = sessionId,
            epoch = captureEpoch,
            drafts = RuleSegmenter.segment(heading.orEmpty(), body),
        )
    }

    override fun beginFileCapture(uri: String) {
        captureEpoch++
        invalidateL2()
        clearPendingExtraction()
        val sessionId = _capture.value.sessionId + 1
        _capture.value = CaptureState(
            mode = CaptureMode.TEXT,
            page = PageUiState.Idle,
            sessionId = sessionId,
        )
        val epoch = captureEpoch
        scope.launch {
            val content = try {
                documentReader.read(uri)
            } catch (c: CancellationException) {
                throw c
            } catch (e: DocumentReadException) {
                if (epoch == captureEpoch) {
                    _capture.update {
                        it.copy(
                            error = UiError(
                                e.message ?: FILE_READ_FAILURE,
                                ErrorKind.UNKNOWN,
                                retryable = true,
                            ),
                        )
                    }
                }
                return@launch
            } catch (t: Throwable) {
                if (epoch == captureEpoch) {
                    _capture.update {
                        it.copy(error = UiError(FILE_READ_FAILURE, ErrorKind.UNKNOWN, retryable = true))
                    }
                }
                return@launch
            }
            if (epoch != captureEpoch) return@launch
            val prepared = withContext(computeDispatcher) {
                prepareFileContent(content)
            }
            if (epoch != captureEpoch) return@launch
            if (prepared == null) {
                _capture.update { it.copy(error = UiError("文件内容为空", ErrorKind.UNKNOWN)) }
                return@launch
            }
            applyTextPreview(
                title = prepared.title,
                body = prepared.body,
                sourceKind = SourceKind.FILE,
                sourceLabel = FILE_SOURCE_LABEL,
                extractor = FILE_EXTRACTOR,
                speakTitle = prepared.speakTitle,
                url = "",
                sessionId = sessionId,
                epoch = epoch,
                drafts = prepared.drafts,
            )
        }
    }

    private fun prepareFileContent(content: DocumentContent): PreparedFilePreview? {
        val name = content.name?.trim().orEmpty()
        val parsed = if (isMarkdownName(name)) MarkdownText.parse(content.text) else null
        val body = normalizeText(parsed?.body ?: content.text)
        if (body.isBlank()) return null
        val heading = parsed?.title
        if (heading != null) {
            return PreparedFilePreview(
                title = heading,
                body = body,
                speakTitle = true,
                drafts = RuleSegmenter.segment(heading, body),
            )
        }
        val (headingText, previewBody) = TextTitles.split(body)
        return PreparedFilePreview(
            title = headingText ?: fileNameTitle(name),
            body = previewBody,
            speakTitle = headingText != null,
            drafts = RuleSegmenter.segment(headingText.orEmpty(), previewBody),
        )
    }

    private fun applyTextPreview(
        title: String,
        body: String,
        sourceKind: SourceKind,
        sourceLabel: String,
        extractor: String,
        speakTitle: Boolean,
        url: String,
        sessionId: Int,
        epoch: Int,
        drafts: List<SegmentDraft>,
    ) {
        if (epoch != captureEpoch) return
        val spokenTitle = if (speakTitle) title else ""
        val configured = scriptCleaner.isConfigured()
        val revision = _capture.value.previewRevision + 1
        _capture.value = CaptureState(
            mode = CaptureMode.TEXT,
            url = url,
            page = PageUiState.Idle,
            extraction = ExtractionInfo(
                title = title,
                extractor = extractor,
                score = 1.0,
                confidence = 1.0,
                needsExpand = false,
            ),
            preview = PreviewState(
                title = title,
                body = body,
                charCount = body.length,
                segmentDrafts = drafts,
                segmentation = SegmentationSource.RULE,
                l2Status = if (configured) L2Status.RUNNING else L2Status.NOT_CONFIGURED,
                l2Error = if (configured) null else NO_LLM_MESSAGE,
                sourceKind = sourceKind,
                sourceLabel = sourceLabel,
                extractor = extractor,
                score = 1.0,
                speakTitle = speakTitle,
            ),
            sessionId = sessionId,
            previewRevision = revision,
        )
        if (!configured) return
        if (sourceKind == SourceKind.TEXT && !speakTitle) {
            val request = scope.async {
                try {
                    scriptCleaner.generateTitle(body)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    null
                }
            }
            generatedTitle = request
            scope.launch {
                val result = request.await() ?: return@launch
                if (epoch != captureEpoch || generatedTitle !== request) return@launch
                _capture.update { state ->
                    state.copy(
                        extraction = state.extraction?.copy(title = result),
                        preview = state.preview?.copy(title = result),
                    )
                }
            }
        }
        startL2(epoch, spokenTitle, body)
    }

    private fun normalizeText(text: String): String {
        val normalized = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text
        return normalized.trim()
    }

    private fun clearPendingExtraction() {
        if (!_capture.value.isSaving) generatedTitle?.cancel()
        generatedTitle = null
        pendingMarkdown = null
        pendingHtml = null
        pendingPageText = null
    }

    private fun isMarkdownName(name: String): Boolean =
        name.endsWith(".md", ignoreCase = true) || name.endsWith(".markdown", ignoreCase = true)

    private fun fileNameTitle(name: String): String =
        name.substringBeforeLast('.', name).trim().ifBlank { FILE_SOURCE_LABEL }

    override fun handleShareIntent(text: String) {
        val url = ShareText.firstUrl(text)
        if (url != null) beginUrlCapture(url) else beginTextCapture(text)
    }

    override fun loadUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            _capture.update {
                it.copy(url = "", page = PageUiState.Idle, error = UiError("请输入网址", ErrorKind.PAGE))
            }
            return
        }
        if (!openUrl(trimmed)) {
            _capture.update {
                it.copy(url = trimmed, error = UiError("仅支持 http/https 网址", ErrorKind.PAGE))
            }
        }
    }

    private fun openUrl(raw: String): Boolean {
        val normalized = ShareText.normalizeUrl(raw) ?: return false
        captureEpoch++
        invalidateL2()
        clearPendingExtraction()
        _capture.update {
            it.copy(
                mode = CaptureMode.URL,
                url = normalized,
                page = PageUiState.Loading(0),
                extraction = null,
                preview = null,
                isExtracting = false,
                error = null,
            )
        }
        pageSession.load(normalized)
        return true
    }

    override fun reloadPage() {
        val state = _capture.value
        if (state.mode != CaptureMode.URL || state.url.isBlank()) return
        clearPendingExtraction()
        _capture.update {
            it.copy(page = PageUiState.Loading(0), error = null, extraction = null)
        }
        pageSession.reload()
    }

    override fun pageBack(): Boolean {
        if (_capture.value.mode != CaptureMode.URL) return false
        return pageSession.goBack()
    }

    override fun createPageView(context: Context): View? = try {
        pageSession.createView(context)
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        _capture.update {
            it.copy(
                page = PageUiState.Failed("网页视图不可用，请返回后重试"),
                error = UiError("网页视图不可用，请返回后重试", ErrorKind.PAGE, retryable = true),
            )
        }
        null
    }

    override fun releasePageView() {
        pageSession.release()
        if (_capture.value.mode == CaptureMode.URL) {
            _capture.update { it.copy(page = PageUiState.Idle) }
        }
    }

    override fun extractPage() {
        val state = _capture.value
        if (state.mode != CaptureMode.URL) {
            _capture.update {
                it.copy(error = UiError("请先打开网页", ErrorKind.PAGE))
            }
            return
        }
        if (state.url.isBlank()) {
            _capture.update {
                it.copy(error = UiError("请输入网址", ErrorKind.PAGE))
            }
            return
        }
        when (val page = state.page) {
            is PageUiState.NeedsUserAction -> {
                _capture.update { it.copy(error = UiError(page.reason, ErrorKind.PAGE, retryable = true)) }
                return
            }
            is PageUiState.Failed -> {
                _capture.update { it.copy(error = UiError(page.message, ErrorKind.PAGE, retryable = true)) }
                return
            }
            else -> Unit
        }
        if (state.isExtracting) return
        val epoch = captureEpoch
        _capture.update {
            it.copy(isExtracting = true, error = null, extractionStage = "正在提取正文…")
        }
        scope.launch {
            val progressJob = launch {
                pageSession.expandProgress.collect { message ->
                    if (message != null) {
                        _capture.update { current ->
                            if (current.isExtracting) current.copy(extractionStage = message) else current
                        }
                    }
                }
            }
            try {
                val extraction = pageSession.expandAndExtract()
                if (epoch != captureEpoch) return@launch
                applyPageExtraction(extraction)
            } catch (c: CancellationException) {
                throw c
            } catch (e: PageExtractionException) {
                if (epoch == captureEpoch) {
                    _capture.update {
                        it.copy(
                            isExtracting = false,
                            extractionStage = null,
                            error = UiError(e.message ?: "无法提取正文", ErrorKind.PAGE, retryable = true),
                        )
                    }
                }
            } catch (t: Throwable) {
                if (epoch == captureEpoch) {
                    _capture.update {
                        it.copy(
                            isExtracting = false,
                            extractionStage = null,
                            error = UiError("正文提取失败，请稍后重试", ErrorKind.PAGE, retryable = true),
                        )
                    }
                }
            } finally {
                progressJob.cancel()
            }
        }
    }

    private fun applyPageExtraction(extraction: PageExtraction) {
        val url = _capture.value.url
        val title = extraction.title.trim().ifBlank { ShareText.sourceLabel(url) }
        val body = stripLeadingTitle(title, extraction.text.ifBlank { extraction.markdown }.trim())
        if (body.isBlank()) {
            _capture.update {
                it.copy(
                    isExtracting = false,
                    extractionStage = null,
                    page = PageUiState.NeedsUserAction("没有提取到正文，请在页面内确认正文可见或改用「粘贴文本」"),
                    error = UiError("没有提取到正文，请确认页面正文可见", ErrorKind.PAGE, retryable = true),
                )
            }
            return
        }
        pendingMarkdown = extraction.markdown.ifBlank { null }
        pendingHtml = extraction.html
        pendingPageText = extraction.pageText.trim().ifBlank { null }
        val configured = scriptCleaner.isConfigured()
        val preview = PreviewState(
            title = title,
            body = body,
            charCount = body.length,
            segmentDrafts = RuleSegmenter.segment(title, body),
            segmentation = SegmentationSource.RULE,
            l2Status = if (configured) L2Status.RUNNING else L2Status.NOT_CONFIGURED,
            l2Error = if (configured) null else NO_LLM_MESSAGE,
            sourceKind = SourceKind.URL,
            sourceLabel = ShareText.sourceLabel(url),
            extractor = extraction.extractor,
            score = extraction.score,
            sourceUrl = url,
            byline = extraction.byline,
            publishedAt = extraction.publishedAt,
        )
        _capture.update {
            it.copy(
                page = PageUiState.Ready,
                isExtracting = false,
                extractionStage = null,
                error = null,
                savedResourceId = null,
                extraction = ExtractionInfo(
                    title = title,
                    extractor = extraction.extractor,
                    score = extraction.score,
                    confidence = extraction.confidence,
                    needsExpand = extraction.needsExpand,
                    degradedReason = extraction.degradedReason,
                    expandRounds = extraction.expandRounds,
                ),
                preview = preview,
                previewRevision = it.previewRevision + 1,
            )
        }
        if (configured) startL2(captureEpoch, title, body)
    }

    private fun stripLeadingTitle(title: String, body: String): String {
        if (title.isBlank() || !body.startsWith(title)) return body
        val rest = body.substring(title.length)
        if (rest.isEmpty()) return title
        if (!rest.first().isWhitespace()) return body
        return rest.trimStart().ifEmpty { title }
    }

    override fun useFullPage() {
        val state = _capture.value
        if (state.mode != CaptureMode.URL) return
        if (state.isExtracting) return
        val pageText = pendingPageText?.trim().orEmpty()
        if (pageText.isBlank()) {
            _capture.update {
                it.copy(error = UiError("还没有可用的页面全文，请先提取正文", ErrorKind.PAGE, retryable = true))
            }
            return
        }
        val title = state.extraction?.title?.trim().takeUnless { it.isNullOrBlank() }
            ?: ShareText.sourceLabel(state.url)
        val body = stripLeadingTitle(title, pageText)
        if (body.isBlank()) {
            _capture.update {
                it.copy(error = UiError("页面全文为空，请在页面内确认正文可见", ErrorKind.PAGE, retryable = true))
            }
            return
        }
        invalidateL2()
        val configured = scriptCleaner.isConfigured()
        val previous = state.preview
        val preview = PreviewState(
            title = title,
            body = body,
            charCount = body.length,
            segmentDrafts = RuleSegmenter.segment(title, body),
            segmentation = SegmentationSource.RULE,
            l2Status = if (configured) L2Status.RUNNING else L2Status.NOT_CONFIGURED,
            l2Error = if (configured) null else NO_LLM_MESSAGE,
            sourceKind = SourceKind.URL,
            sourceLabel = ShareText.sourceLabel(state.url),
            extractor = "page-text",
            score = null,
            sourceUrl = state.url,
            byline = previous?.byline,
            publishedAt = previous?.publishedAt,
        )
        _capture.update {
            it.copy(
                isExtracting = false,
                extractionStage = null,
                error = null,
                savedResourceId = null,
                extraction = ExtractionInfo(
                    title = title,
                    extractor = "page-text",
                    score = 0.3,
                    confidence = 0.3,
                    needsExpand = true,
                    usedFullPage = true,
                    degradedReason = "已使用页面全文，可能包含导航、页脚或推荐内容",
                    expandRounds = state.extraction?.expandRounds ?: 0,
                ),
                preview = preview,
                previewRevision = it.previewRevision + 1,
            )
        }
        if (configured) startL2(captureEpoch, title, body)
    }

    override fun retryL2() {
        val preview = _capture.value.preview ?: return
        invalidateL2()
        if (!scriptCleaner.isConfigured()) {
            _capture.update { state ->
                val current = state.preview ?: return@update state
                state.copy(
                    preview = current.copy(
                        segmentation = SegmentationSource.RULE,
                        l2Status = L2Status.NOT_CONFIGURED,
                        l2Error = NO_LLM_MESSAGE,
                    ),
                )
            }
            scheduleRuleDrafts()
            return
        }
        startL2(captureEpoch, spokenTitle(preview), preview.body)
    }

    override fun updatePreviewTitle(title: String) {
        generatedTitle?.cancel()
        generatedTitle = null
        invalidateL2()
        _capture.update { state ->
            val preview = state.preview ?: return@update state
            state.copy(
                preview = rebuildPreview(preview.copy(speakTitle = true), title = title),
            )
        }
        scheduleRuleDrafts()
    }

    override fun updatePreviewBody(body: String) {
        generatedTitle?.cancel()
        generatedTitle = null
        invalidateL2()
        _capture.update { state ->
            val preview = state.preview ?: return@update state
            val title = if (preview.sourceKind == SourceKind.TEXT && !preview.speakTitle) {
                TextTitles.firstSentence(body)
            } else {
                preview.title
            }
            state.copy(preview = rebuildPreview(preview, title = title, body = body))
        }
        scheduleRuleDrafts()
    }

    override fun saveCapture(): String? {
        if (_capture.value.isSaving) return null
        val preview = _capture.value.preview
        if (preview == null) {
            _capture.update {
                it.copy(error = UiError("没有可保存的预览内容", ErrorKind.UNKNOWN))
            }
            return null
        }
        val sourceKind = preview.sourceKind
        val sourceUrl = if (sourceKind == SourceKind.URL) {
            preview.sourceUrl ?: _capture.value.url.ifBlank { null }
        } else {
            null
        }
        val title = preview.title.trim().ifBlank {
            when (sourceKind) {
                SourceKind.URL -> ShareText.sourceLabel(sourceUrl.orEmpty())
                SourceKind.FILE -> FILE_SOURCE_LABEL
                SourceKind.TEXT -> TEXT_SOURCE_LABEL
            }
        }
        val body = preview.body.trim()
        val snapshotText = when (sourceKind) {
            SourceKind.URL -> pendingMarkdown ?: body
            SourceKind.TEXT -> body.ifEmpty {
                val original = normalizeText(_capture.value.url)
                if ('\n' !in original && original.isNotEmpty() && TextTitles.split(original).first == title) original else title
            }
            SourceKind.FILE -> body
        }
        val snapshotHtml = if (sourceKind == SourceKind.URL) pendingHtml else null
        val resourceId = UUID.randomUUID().toString()
        val epoch = captureEpoch
        val request = generatedTitle
        _capture.update { it.copy(isSaving = true, error = null, savedResourceId = null) }
        scope.launch {
            try {
                val drafts = if (preview.segmentation == SegmentationSource.RULE) {
                    withContext(computeDispatcher) {
                        RuleSegmenter.segment(spokenTitle(preview), body)
                    }
                } else {
                    preview.segmentDrafts
                }
                if (drafts.isEmpty()) {
                    if (epoch == captureEpoch) {
                        _capture.update {
                            it.copy(
                                isSaving = false,
                                savedResourceId = null,
                                error = UiError("正文为空，无法保存", ErrorKind.UNKNOWN),
                            )
                        }
                    }
                    return@launch
                }
                val now = timeProvider.now()
                val resource = Resource(
                    id = resourceId,
                    title = title,
                    sourceKind = sourceKind,
                    sourceUrl = sourceUrl,
                    byline = preview.byline,
                    publishedAt = preview.publishedAt,
                    extractor = preview.extractor ?: when (sourceKind) {
                        SourceKind.URL -> "l1"
                        SourceKind.FILE -> FILE_EXTRACTOR
                        SourceKind.TEXT -> TEXT_EXTRACTOR
                    },
                    snapshotPath = null,
                    currentSegmentIndex = 0,
                    currentPositionMs = 0,
                    activeTrackId = null,
                    createdAt = now,
                    lastOpenedAt = 0,
                )
                libraryStore.createResource(resource, snapshotText, snapshotHtml, drafts)
                if (request != null) {
                    scope.launch updateTitle@{
                        val result = request.await() ?: return@updateTitle
                        if (result == title) return@updateTitle
                        try {
                            libraryStore.updateTitle(resourceId, result)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            return@updateTitle
                        }
                    }
                }
                if (epoch == captureEpoch) {
                    generatedTitle = null
                    _capture.update {
                        it.copy(isSaving = false, savedResourceId = resourceId)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (epoch == captureEpoch) {
                    _capture.update {
                        it.copy(
                            isSaving = false,
                            savedResourceId = null,
                            error = UiError("保存失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true),
                        )
                    }
                }
            }
        }
        return resourceId
    }

    override fun discardCapture() {
        captureEpoch++
        invalidateL2()
        clearPendingExtraction()
        _capture.value = CaptureState(sessionId = _capture.value.sessionId + 1)
    }

    override fun play() {
        val state = _player.value
        if (state.resourceId == null || state.segments.isEmpty()) return
        val positionMs = playbackStartPosition(state.currentIndex, state.positionInSegmentMs)
        wantPlaying = true
        _player.update { it.copy(isPlaying = true, positionInSegmentMs = positionMs, error = null) }
        startEnginePlay(state.currentIndex, positionMs)
    }

    override fun pause() {
        wantPlaying = false
        pendingEngineStart = false
        _player.update { it.copy(isPlaying = false) }
        playbackEngine.pause()
        val state = _player.value
        persistProgress(state.currentIndex, state.positionInSegmentMs)
    }

    override fun togglePlay() {
        if (_player.value.isPlaying) pause() else play()
    }

    override fun nextSegment() {
        val state = _player.value
        if (state.segments.isEmpty()) return
        switchTo(state.currentIndex + 1, autoPlay = wantPlaying)
    }

    override fun previousSegment() {
        val state = _player.value
        if (state.segments.isEmpty()) return
        switchTo(state.currentIndex - 1, autoPlay = wantPlaying)
    }

    override fun seekToSegment(index: Int) {
        val state = _player.value
        if (state.resourceId == null || state.segments.isEmpty()) return
        switchTo(index, autoPlay = wantPlaying)
    }

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _player.update { it.copy(speed = clamped) }
        playbackEngine.setSpeed(clamped)
        persistSettings { settingsStore.setPlaybackSpeed(clamped) }
    }

    override fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        val totalMs = minutes?.takeIf { it > 0 }?.let { it * 60_000L }
        if (totalMs == null) {
            _player.update { it.copy(sleepTimerMinutes = null, sleepTimerRemainingMs = null) }
            return
        }
        _player.update { it.copy(sleepTimerMinutes = minutes, sleepTimerRemainingMs = totalMs) }
        sleepTimerJob = scope.launch {
            var remainingMs = totalMs
            while (remainingMs > 0) {
                delay(SLEEP_TIMER_TICK_MS)
                remainingMs -= SLEEP_TIMER_TICK_MS
                _player.update { it.copy(sleepTimerRemainingMs = remainingMs.coerceAtLeast(0)) }
            }
            pause()
            _player.update { it.copy(sleepTimerMinutes = null, sleepTimerRemainingMs = null) }
        }
    }

    override fun setVoice(voiceId: String) {
        _settings.update { it.copy(voice = voiceId) }
        persistSettings { settingsStore.setVoice(voiceId) }
        switchTrack(model = _settings.value.ttsModel, voice = voiceId)
    }

    override fun setModel(modelId: String) {
        val normalizedModel = TtsModels.normalize(modelId)
        val previousVoice = _settings.value.voice
        val nextVoice = Voices.normalizeForModel(normalizedModel, previousVoice)
        _settings.update { it.copy(ttsModel = normalizedModel, voice = nextVoice) }
        persistSettings {
            settingsStore.setTtsModel(normalizedModel)
            if (nextVoice != previousVoice) {
                settingsStore.setVoice(nextVoice)
            }
        }
        switchTrack(model = normalizedModel, voice = nextVoice)
    }

    override fun selectVoice(modelId: String, voiceId: String) {
        val normalizedModel = TtsModels.normalize(modelId)
        val normalizedVoice = Voices.normalizeForModel(normalizedModel, voiceId)
        val previousModel = _settings.value.ttsModel
        val previousVoice = _settings.value.voice
        _settings.update { it.copy(ttsModel = normalizedModel, voice = normalizedVoice) }
        persistSettings {
            if (normalizedModel != previousModel || normalizedVoice != previousVoice) {
                settingsStore.setVoiceSelection(normalizedModel, normalizedVoice)
            }
        }
        switchTrack(model = normalizedModel, voice = normalizedVoice)
    }

    private fun switchTrack(model: String, voice: String) {
        val resourceId = _player.value.resourceId ?: return
        scope.launch {
            if (_player.value.resourceId != resourceId) return@launch
            val existing = runCatching { libraryStore.getTracks(resourceId) }
                .getOrDefault(emptyList())
                .firstOrNull { it.model == model && it.voice == voice }
            val target = existing ?: AudioTrack(
                id = UUID.randomUUID().toString(),
                resourceId = resourceId,
                model = model,
                voice = voice,
                createdAt = timeProvider.now(),
            ).also { track -> runCatching { libraryStore.createTrack(track) } }
            if (activeTrack?.id == target.id) return@launch

            cancelPrefetch()
            cancelPlaybackJob()
            prefetchFailures.clear()
            trackEpoch++
            runCatching { libraryStore.setActiveTrack(resourceId, target.id) }
            activeTrack = target
            currentClips = runCatching { libraryStore.getClips(target.id) }
                .getOrDefault(emptyList())
                .associateBy { it.segmentIndex }
                .toMutableMap()

            val wasPlaying = wantPlaying
            val index = _player.value.currentIndex
            val positionMs = _player.value.positionInSegmentMs
            endedHandledFor = null
            _player.update { state ->
                state.copy(
                    segments = state.segments.map { segment ->
                        val clip = currentClips[segment.index]
                        segment.copy(
                            status = clip?.status ?: ClipStatus.PENDING,
                            durationMs = clip?.durationMs ?: 0L,
                        )
                    },
                    activeTrack = AudioTrackInfo(target.id, target.model, target.voice),
                    error = null,
                    isPreparing = false,
                )
            }
            refreshTotalDuration()

            val cached = currentClips[index]?.takeIf { it.isReadyFile() }?.filePath
            if (cached != null) {
                pendingEngineStart = true
                runCatching {
                    playbackEngine.setSpeed(_player.value.speed)
                    prepareMedia(File(cached), positionMs)
                }
                if (wasPlaying) playbackEngine.play()
                _player.update {
                    it.copy(isPlaying = wasPlaying, positionInSegmentMs = positionMs)
                }
                if (wasPlaying) schedulePrefetch()
            } else {
                startEnginePlay(index, positionMs, autoPlay = wasPlaying)
            }
        }
    }

    override fun retrySegment(index: Int) {
        val track = activeTrack ?: return
        if (currentClips[index].isReadyFile()) return
        if (index == _player.value.currentIndex) endedHandledFor = null
        updateSegment(index) { it.copy(status = ClipStatus.PENDING) }
        val epoch = trackEpoch
        scope.launch {
            val failure = synthLock(index).withLock {
                prefetchFailures.remove(index)
                synthesizeSegment(index, track, foreground = true, epoch = epoch)
            }
            if (epoch != trackEpoch || index != _player.value.currentIndex) return@launch
            if (failure != null) {
                _player.update { it.copy(error = failure) }
            } else {
                _player.update { it.copy(error = null, skippedSegment = null) }
                if (wantPlaying) startEnginePlay(index, 0)
            }
        }
    }

    override fun setFollow(enabled: Boolean) {
        _player.update { if (it.follow == enabled) it else it.copy(follow = enabled) }
    }

    override fun toggleFollow() {
        setFollow(!_player.value.follow)
    }

    override fun closePlayer() {
        val state = _player.value
        if (state.resourceId != null) persistProgress(state.currentIndex, state.positionInSegmentMs)
        wantPlaying = false
        pendingEngineStart = false
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        cancelPlaybackJob()
        prefetchFailures.clear()
        trackEpoch++
        cancelPrefetch()
        playbackEngine.pause()
        currentSegments = emptyList()
        currentClips = mutableMapOf()
        activeTrack = null
        endedHandledFor = null
        _player.value = PlayerState()
    }

    override fun saveStepFunKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        stepFunStoreJob = scope.launch {
            try {
                settingsStore.setStepFunKey(trimmed)
                _settings.update {
                    it.copy(
                        stepFunKeyConfigured = true,
                        error = null,
                        ttsMessage = "已保存 StepFun Key",
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        ttsMessage = null,
                        error = UiError("无法安全保存 StepFun Key，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun saveQwenKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        qwenStoreJob = scope.launch {
            try {
                settingsStore.setQwenKey(trimmed)
                _settings.update {
                    it.copy(
                        qwenKeyConfigured = true,
                        error = null,
                        ttsMessage = "已保存千问 Key",
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        ttsMessage = null,
                        error = UiError("无法安全保存千问 Key，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun clearTtsCredential(vendor: TtsVendor) {
        when (vendor) {
            TtsVendor.STEPFUN -> clearStepFunKey()
            TtsVendor.QWEN -> clearQwenKey()
            TtsVendor.MILI -> Unit
        }
    }

    private fun clearStepFunKey() {
        stepFunStoreJob?.cancel()
        val previousConfigured = _settings.value.stepFunKeyConfigured
        _settings.update {
            it.copy(
                stepFunKeyConfigured = false,
                ttsMessage = "已清除 StepFun Key",
                error = null,
            )
        }
        stepFunStoreJob = scope.launch {
            try {
                settingsStore.setStepFunKey("")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        stepFunKeyConfigured = previousConfigured,
                        ttsMessage = null,
                        error = UiError("无法清除 StepFun Key，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    private fun clearQwenKey() {
        qwenStoreJob?.cancel()
        val previousConfigured = _settings.value.qwenKeyConfigured
        _settings.update {
            it.copy(
                qwenKeyConfigured = false,
                ttsMessage = "已清除千问 Key",
                error = null,
            )
        }
        qwenStoreJob = scope.launch {
            try {
                settingsStore.setQwenKey("")
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        qwenKeyConfigured = previousConfigured,
                        ttsMessage = null,
                        error = UiError("无法清除千问 Key，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun saveLlmConfig(endpoint: String, key: String, model: String) {
        val normalizedEndpoint = endpoint.trim().ifBlank { LlmDefaults.ENDPOINT }
        val normalizedModel = model.trim().ifBlank { LlmDefaults.MODEL }
        val typedKey = key.trim()
        val previousKeyConfigured = _settings.value.llmKeyConfigured
        _settings.update {
            it.copy(
                llmEndpoint = normalizedEndpoint,
                llmModel = normalizedModel,
                llmKeyConfigured = typedKey.isNotEmpty() || it.llmKeyConfigured,
                llmMessage = "已保存 LLM 配置",
                error = null,
            )
        }
        llmConfigSaveJob = scope.launch {
            try {
                val existingKey = settingsStore.llmKey()
                val keyToStore = if (typedKey.isNotEmpty()) typedKey else existingKey
                settingsStore.setLlmConfig(normalizedEndpoint, normalizedModel, keyToStore)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        llmKeyConfigured = previousKeyConfigured,
                        llmMessage = null,
                        error = UiError("无法保存 LLM 配置，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun clearLlmKey() {
        val current = _settings.value
        if (!current.llmKeyConfigured) return
        llmConfigSaveJob?.cancel()
        _settings.update {
            it.copy(
                llmKeyConfigured = false,
                llmMessage = "已清除 LLM Key",
                error = null,
            )
        }
        llmConfigSaveJob = scope.launch {
            try {
                settingsStore.setLlmConfig(current.llmEndpoint, current.llmModel, null)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        llmKeyConfigured = current.llmKeyConfigured,
                        llmMessage = null,
                        error = UiError("无法清除 LLM Key，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun setThemeMode(mode: ThemeMode) {
        _settings.update { it.copy(themeMode = mode) }
        persistSettings { settingsStore.setThemeMode(mode) }
    }

    override fun setPrefetchCount(count: Int) {
        val normalized = count.coerceIn(0, 8)
        _settings.update { it.copy(prefetchCount = normalized) }
        persistSettings { settingsStore.setPrefetchCount(normalized) }
        if (wantPlaying) schedulePrefetch()
    }

    private fun persistSettings(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
                _settings.update { it.copy(error = null) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        error = UiError("设置保存失败，请重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun testStepFun() {
        _settings.update { it.copy(stepFunTest = TestState.Running, error = null) }
        scope.launch {
            stepFunStoreJob?.join()
            try {
                val voice = Voices.normalizeForModel(TtsModels.MINI, _settings.value.voice)
                val result = speechSynthesizer.testConnection(
                    TtsModels.MINI,
                    voice,
                )
                _settings.update {
                    it.copy(
                        stepFunTest = if (result.ok) TestState.Success(result.message)
                        else TestState.Failure(result.message),
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update { it.copy(stepFunTest = TestState.Failure("连接测试失败，请稍后重试")) }
            }
        }
    }

    override fun testQwen() {
        _settings.update { it.copy(qwenTest = TestState.Running, error = null) }
        scope.launch {
            qwenStoreJob?.join()
            try {
                val voice = Voices.normalizeForModel(TtsModels.QWEN_FLASH, _settings.value.voice)
                val result = speechSynthesizer.testConnection(
                    TtsModels.QWEN_FLASH,
                    voice,
                )
                _settings.update {
                    it.copy(
                        qwenTest = if (result.ok) TestState.Success(result.message)
                        else TestState.Failure(result.message),
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update { it.copy(qwenTest = TestState.Failure("连接测试失败，请稍后重试")) }
            }
        }
    }

    override fun testMili() {
        _settings.update { it.copy(miliTest = TestState.Running, error = null) }
        scope.launch {
            try {
                val voice = Voices.normalizeForModel(TtsModels.MILI_ZH_EN_V03, _settings.value.voice)
                val result = speechSynthesizer.testConnection(
                    TtsModels.MILI_ZH_EN_V03,
                    voice,
                )
                _settings.update {
                    it.copy(
                        miliTest = if (result.ok) TestState.Success(result.message)
                        else TestState.Failure(result.message),
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update { it.copy(miliTest = TestState.Failure("本地合成测试失败，请稍后重试")) }
            }
        }
    }

    override fun testLlm() {
        _settings.update { it.copy(llmTest = TestState.Running, error = null) }
        scope.launch {
            llmConfigSaveJob?.join()
            try {
                val result = scriptCleaner.testConnection()
                _settings.update {
                    it.copy(
                        llmTest = if (result.ok) {
                            TestState.Success(result.message)
                        } else {
                            TestState.Failure(result.message)
                        },
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update { it.copy(llmTest = TestState.Failure("连接测试失败，请稍后重试")) }
            }
        }
    }

    override fun previewVoice(voiceId: String, modelId: String?) {
        auditionJob?.cancel()
        val model = TtsModels.normalize(modelId ?: _settings.value.ttsModel)
        val voice = Voices.normalizeForModel(model, voiceId)
        val vendor = TtsModels.vendorOf(model)
        if (!_settings.value.keyConfiguredFor(vendor)) {
            _settings.update {
                it.copy(
                    auditionVoice = voice,
                    isAuditioning = false,
                    auditionError = "尚未完成${vendor.displayName}配置，请到设置填写",
                )
            }
            return
        }
        _settings.update {
            it.copy(auditionVoice = voice, isAuditioning = true, auditionError = null)
        }
        auditionJob = scope.launch {
            try {
                val directory = previewDir
                    ?: throw SpeechException(ErrorKind.UNKNOWN, "试听缓存目录不可用")
                val extension = if (vendor == TtsVendor.MILI) "wav" else "mp3"
                val file = File(directory, "${model}_${voice}.$extension")
                if (!file.isFile || file.length() <= 0L) {
                    directory.mkdirs()
                    speechSynthesizer.synthesize(PREVIEW_TEXT, model, voice, file)
                }
                auditionPlayer.play(file)
                _settings.update { it.copy(isAuditioning = false, auditionError = null) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: SpeechException) {
                val message = if (e.kind == ErrorKind.NETWORK) OFFLINE_MESSAGE else e.message
                _settings.update {
                    it.copy(isAuditioning = false, auditionError = message)
                }
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(isAuditioning = false, auditionError = "试听失败，请稍后重试")
                }
            }
        }
    }

    override fun clearOldAudioTracks() {
        _settings.update { it.copy(isClearing = true, error = null) }
        scope.launch {
            try {
                val freed = libraryStore.deleteUnusedTracks()
                val usage = libraryStore.computeStorageUsage()
                _settings.update {
                    it.copy(
                        isClearing = false,
                        storage = usage,
                        storageMessage = if (freed > 0) "已清理 ${freed / 1024} KB" else "没有可清理的旧音轨",
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        isClearing = false,
                        error = UiError("清理失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun refreshStorageUsage() {
        scope.launch {
            try {
                val usage = libraryStore.computeStorageUsage()
                _settings.update { it.copy(storage = usage) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        error = UiError("存储统计失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true),
                    )
                }
            }
        }
    }

    override fun setAutoCheckUpdate(enabled: Boolean) {
        _settings.update { it.copy(update = it.update.copy(autoCheck = enabled)) }
        persistSettings { settingsStore.setAutoCheckUpdate(enabled) }
    }

    override fun checkForUpdate() {
        updateCheckJob?.cancel()
        _settings.update { it.copy(update = it.update.copy(check = UpdateCheckState.Checking)) }
        updateCheckJob = scope.launch {
            val release = try {
                updateChecker.latestRelease()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                _settings.update {
                    it.copy(
                        update = it.update.copy(check = UpdateCheckState.Failed(updateFailureMessage(t))),
                    )
                }
                return@launch
            }
            persistManualCheck(release)
        }
    }

    override fun dismissUpdate() {
        val version = _settings.value.update.release?.version ?: return
        _settings.update { it.copy(update = it.update.copy(ignored = true)) }
        persistSettings { settingsStore.setIgnoredUpdateVersion(version) }
    }

    private suspend fun persistManualCheck(release: RemoteRelease) {
        try {
            settingsStore.setIgnoredUpdateVersion(null)
            settingsStore.saveReleaseCheck(timeProvider.now(), release)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            _settings.update {
                it.copy(
                    error = UiError("更新检查结果保存失败，请重试", ErrorKind.UNKNOWN, retryable = true),
                )
            }
        }
        _settings.update {
            it.copy(
                update = it.update.copy(
                    check = if (releaseIsNewer(release)) {
                        UpdateCheckState.Idle
                    } else {
                        UpdateCheckState.Latest(release.version)
                    },
                ),
            )
        }
    }

    private suspend fun autoCheckIfDue() {
        val stored = try {
            settingsStore.settings.first()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return
        }
        if (!stored.autoCheckUpdate) return
        val now = timeProvider.now()
        if (now - stored.lastUpdateCheckAt < UPDATE_CHECK_INTERVAL_MS) return
        val release = try {
            updateChecker.latestRelease()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return
        }
        val checkedAt = timeProvider.now()
        try {
            settingsStore.saveReleaseCheck(checkedAt, release)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return
        }
        _settings.update { it.copy(update = it.update.copy(check = UpdateCheckState.Idle)) }
    }

    private fun updateStateFor(settings: AppSettings, check: UpdateCheckState): UpdateState {
        val release = knownRelease(settings)
        return UpdateState(
            currentVersion = appVersion,
            autoCheck = settings.autoCheckUpdate,
            release = release,
            ignored = release != null && settings.ignoredUpdateVersion == release.version,
            check = check,
        )
    }

    private fun knownRelease(settings: AppSettings): AvailableUpdate? {
        val remote = AppVersion.parse(settings.knownReleaseVersion) ?: return null
        if (!releaseIsNewer(remote)) return null
        val url = settings.knownReleaseUrl?.takeIf { it.isNotBlank() } ?: return null
        return AvailableUpdate(remote.toString(), url, settings.knownReleaseNotes.orEmpty())
    }

    private fun releaseIsNewer(release: RemoteRelease): Boolean =
        AppVersion.parse(release.version)?.let { releaseIsNewer(it) } ?: false

    private fun releaseIsNewer(remote: AppVersion): Boolean {
        val current = AppVersion.parse(appVersion) ?: return false
        return remote > current
    }

    private fun updateFailureMessage(t: Throwable): String =
        (t as? UpdateCheckException)?.message ?: "检查更新失败，请稍后重试"

    private fun startEnginePlay(index: Int, positionMs: Long, autoPlay: Boolean = true) {
        cancelPlaybackJob()
        pendingEngineStart = true
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var target = index
            var offset = positionMs
            while (true) {
                val failure = try {
                    performPlay(target, offset, autoPlay)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                    UiError("播放失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true)
                } ?: return@launch
                currentCoroutineContext().ensureActive()
                if (!advanceAfterFailure(target, failure)) return@launch
                target++
                offset = 0
                yield()
                if (!wantPlaying) return@launch
            }
        }
        playbackJob = job
        job.start()
    }

    private fun advanceAfterFailure(index: Int, failure: UiError): Boolean {
        val state = _player.value
        if (state.resourceId == null || state.currentIndex != index) return false
        val configuration = failure.kind in CONFIGURATION_ERRORS
        if (failure.kind != ErrorKind.NO_KEY && currentClips[index]?.status != ClipStatus.ERROR) {
            markClipError(index, failure.message)
        }
        if (configuration || !wantPlaying || index >= state.segments.lastIndex) {
            wantPlaying = false
            pendingEngineStart = false
            cancelPrefetch()
            _player.update {
                it.copy(isPlaying = false, isPreparing = false, skippedSegment = null, error = failure)
            }
            return false
        }
        pendingEngineStart = true
        _player.update {
            it.copy(currentIndex = index + 1, positionInSegmentMs = 0, skippedSegment = index, error = null)
        }
        persistProgress(index + 1, 0)
        return true
    }

    private suspend fun performPlay(index: Int, positionMs: Long, autoPlay: Boolean): UiError? {
        endedHandledFor = null
        val track = activeTrack ?: return UiError("无法加载音轨，请重新打开资源", ErrorKind.UNKNOWN)
        if (currentClips[index]?.status != ClipStatus.READY) {
            if (!isKeyConfiguredFor(track.model)) {
                val vendorName = TtsModels.vendorOf(track.model).displayName
                return UiError("尚未配置 $vendorName Key，请到设置填写后再播放", ErrorKind.NO_KEY)
            }
            synthLock(index).withLock {
                prefetchFailures.remove(index)?.let { return it }
                if (currentClips[index]?.status != ClipStatus.READY) {
                    synthesizeSegment(index, track, foreground = true)?.let { return it }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        val file = currentClips[index]?.filePath?.let(::File)
        if (file == null || !file.isFile || file.length() == 0L) {
            return UiError("音频文件缺失或为空，请重试朗读", ErrorKind.UNKNOWN, retryable = true)
        }
        val startMs = playbackStartPosition(index, positionMs)
        _player.update { it.copy(isPreparing = false, positionInSegmentMs = startMs) }
        prepareMedia(file, startMs)
        playbackEngine.setSpeed(_player.value.speed)
        if (autoPlay && wantPlaying) {
            playbackEngine.play()
            _player.update { it.copy(isPlaying = true) }
            schedulePrefetch()
        } else {
            pendingEngineStart = false
            _player.update { it.copy(isPlaying = false) }
        }
        return null
    }

    private fun synthLock(index: Int): Mutex = synthLocks.getOrPut(index) { Mutex() }

    private suspend fun synthesizeSegment(
        index: Int,
        track: AudioTrack,
        foreground: Boolean,
        epoch: Int = trackEpoch,
    ): UiError? {
        if (epoch != trackEpoch) return null
        val segment = currentSegments.firstOrNull { it.index == index } ?: return null
        val file = libraryStore.audioFile(track.resourceId, track.id, index, track.model)
        val pendingClip = AudioClip(
            id = clipId(track, index),
            trackId = track.id,
            segmentIndex = index,
            filePath = null,
            durationMs = 0,
            status = ClipStatus.SYNTHESIZING,
            error = null,
        )
        if (epoch == trackEpoch) {
            currentClips[index] = pendingClip
            runCatching { libraryStore.upsertClip(pendingClip) }
            currentCoroutineContext().ensureActive()
            if (epoch != trackEpoch) return null
            updateSegment(index) { it.copy(status = ClipStatus.SYNTHESIZING, durationMs = 0) }
            refreshPreparing()
        }

        return try {
            val durationMs = speechSynthesizer.synthesize(
                text = segment.text,
                model = track.model,
                voice = track.voice,
                destination = file,
                priority = if (foreground) TtsPriority.HIGH else TtsPriority.LOW,
            )
            if (!file.isFile || file.length() == 0L) {
                throw SpeechException(ErrorKind.UNKNOWN, "合成音频缺失或为空", retryable = true)
            }
            val ready = pendingClip.copy(
                filePath = file.absolutePath,
                durationMs = durationMs,
                status = ClipStatus.READY,
            )
            runCatching { libraryStore.upsertClip(ready) }
            if (epoch == trackEpoch) {
                currentClips[index] = ready
                updateSegment(index) { it.copy(status = ClipStatus.READY, durationMs = durationMs) }
                refreshTotalDuration()
                refreshPreparing()
            }
            null
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val failure = when {
                e !is SpeechException -> UiError("合成失败，请稍后重试", ErrorKind.UNKNOWN, retryable = true)
                e.kind == ErrorKind.NETWORK -> UiError(OFFLINE_MESSAGE, e.kind, e.retryable)
                else -> UiError(e.message, e.kind, e.retryable)
            }
            if (epoch == trackEpoch) markClipError(index, failure.message)
            failure
        }
    }

    private fun markClipError(index: Int, message: String) {
        val existing = currentClips[index]
        val track = activeTrack
        val failed = (existing ?: AudioClip(
            id = if (track != null) clipId(track, index) else "$index",
            trackId = track?.id.orEmpty(),
            segmentIndex = index,
            filePath = null,
            durationMs = 0,
            status = ClipStatus.ERROR,
            error = message,
        )).copy(status = ClipStatus.ERROR, error = message)
        currentClips[index] = failed
        scope.launch { runCatching { libraryStore.upsertClip(failed) } }
        updateSegment(index) { it.copy(status = ClipStatus.ERROR) }
        refreshPreparing()
    }

    private fun schedulePrefetch() {
        val track = activeTrack ?: return
        if (!isKeyConfiguredFor(track.model)) return
        val window = _settings.value.prefetchCount
        if (window <= 0) return
        if (currentSegments.isEmpty()) return
        val fromIndex = _player.value.currentIndex
        val lastIndex = minOf(fromIndex + window, currentSegments.lastIndex)
        if (lastIndex <= fromIndex) return
        val epoch = trackEpoch
        for (index in fromIndex + 1..lastIndex) {
            val clip = currentClips[index]
            if (clip.isReadyFile()) continue
            if (clip?.status == ClipStatus.ERROR) continue
            if (prefetchJobs[index]?.isActive == true) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    prefetchSemaphore.withPermit { prefetchOne(index, track, epoch) }
                } finally {
                    if (prefetchJobs[index] === coroutineContext[Job]) prefetchJobs.remove(index)
                    refreshPreparing()
                }
            }
            prefetchJobs[index] = job
            job.start()
        }
    }

    private fun isKeyConfiguredFor(model: String): Boolean = when (TtsModels.vendorOf(model)) {
        TtsVendor.QWEN -> _settings.value.qwenKeyConfigured
        TtsVendor.STEPFUN -> _settings.value.stepFunKeyConfigured
        TtsVendor.MILI -> true
    }

    private suspend fun prefetchOne(index: Int, track: AudioTrack, epoch: Int) {
        synthLock(index).withLock {
            val clip = currentClips[index]
            if (clip.isReadyFile() || clip?.status == ClipStatus.ERROR) return@withLock
            val failure = synthesizeSegment(index, track, foreground = false, epoch = epoch)
            if (epoch == trackEpoch && failure != null) prefetchFailures[index] = failure
        }
    }

    private fun cancelPrefetch() {
        prefetchJobs.values.forEach { it.cancel() }
        prefetchJobs.clear()
    }

    private fun refreshPreparing() {
        _player.update { state ->
            val current = state.segments.getOrNull(state.currentIndex)
            val next = state.segments.getOrNull(state.currentIndex + 1)
            state.copy(
                isPreparing = current?.status == ClipStatus.SYNTHESIZING ||
                    next?.status == ClipStatus.SYNTHESIZING,
            )
        }
    }

    private fun switchTo(index: Int, autoPlay: Boolean) {
        val state = _player.value
        if (state.segments.isEmpty()) return
        val target = index.coerceIn(0, state.segments.lastIndex)
        persistProgress(state.currentIndex, state.positionInSegmentMs)
        endedHandledFor = null
        cancelPrefetch()
        cancelPlaybackJob()
        prefetchFailures.remove(target)
        _player.update {
            it.copy(currentIndex = target, positionInSegmentMs = 0, error = null, skippedSegment = null)
        }
        persistProgress(target, 0)
        wantPlaying = autoPlay
        if (autoPlay) {
            _player.update { it.copy(isPlaying = true) }
            startEnginePlay(target, 0)
        } else {
            val clip = currentClips[target]
            val path = clip?.takeIf { it.isReadyFile() }?.filePath
            if (path != null) {
                pendingEngineStart = true
                scope.launch {
                    runCatching {
                        playbackEngine.setSpeed(_player.value.speed)
                        prepareMedia(File(path), 0)
                    }
                }
            }
        }
    }

    private fun onEngineState(state: PlaybackEngineState) {
        when (state) {
            PlaybackEngineState.Idle -> Unit
            PlaybackEngineState.Preparing -> _player.update { it.copy(isPreparing = true) }
            is PlaybackEngineState.Ready -> {
                val wasPendingStart = pendingEngineStart
                if (state.isPlaying || !wantPlaying) pendingEngineStart = false
                if ((!wasPendingStart || state.isPlaying) && state.isPlaying != wantPlaying) {
                    wantPlaying = state.isPlaying
                    if (!state.isPlaying) {
                        persistProgress(_player.value.currentIndex, state.positionMs)
                    }
                }
                _player.update {
                    it.copy(
                        positionInSegmentMs = state.positionMs,
                        isPlaying = if (pendingEngineStart) wantPlaying else state.isPlaying,
                        skippedSegment = if (state.isPlaying) null else it.skippedSegment,
                    )
                }
                refreshPreparing()
            }
            is PlaybackEngineState.Ended -> {
                pendingEngineStart = false
                handleEnded(state.durationMs)
            }
            is PlaybackEngineState.Error -> {
                if (state.mediaId != preparedMediaId) return
                preparedMediaId = null
                val index = _player.value.currentIndex
                val failure = UiError(state.message, ErrorKind.UNKNOWN, retryable = true)
                if (advanceAfterFailure(index, failure)) startEnginePlay(index + 1, 0)
            }
        }
    }

    private fun handleEnded(engineDurationMs: Long) {
        val state = _player.value
        if (state.resourceId == null || state.segments.isEmpty()) return
        val index = state.currentIndex
        if (endedHandledFor == index) return
        endedHandledFor = index
        val duration = maxOf(engineDurationMs, state.segments.getOrNull(index)?.durationMs ?: 0)
        persistProgress(index, duration)
        if (index >= state.segments.lastIndex) {
            wantPlaying = false
            _player.update { it.copy(isPlaying = false, positionInSegmentMs = duration) }
            playbackEngine.pause()
            return
        }
        val next = index + 1
        _player.update { it.copy(currentIndex = next, positionInSegmentMs = 0) }
        refreshPreparing()
        if (wantPlaying) startEnginePlay(next, 0)
        schedulePrefetch()
    }

    private fun playbackStartPosition(index: Int, positionMs: Long): Long {
        val durationMs = _player.value.segments.getOrNull(index)?.durationMs ?: 0L
        return if (durationMs > 0L && positionMs >= durationMs) 0L else positionMs
    }

    private fun persistProgress(index: Int, positionMs: Long) {
        val resourceId = _player.value.resourceId ?: return
        scope.launch {
            runCatching { libraryStore.updateProgress(resourceId, index, positionMs) }
            allItems = allItems.map { item ->
                if (item.id == resourceId) {
                    item.copy(currentSegmentIndex = index, currentPositionMs = positionMs)
                } else {
                    item
                }
            }
            publishLibrary(isLoading = false, error = null)
        }
    }

    private fun updateSegment(index: Int, transform: (PlayerSegment) -> PlayerSegment) {
        _player.update { state ->
            state.copy(
                segments = state.segments.map { if (it.index == index) transform(it) else it },
            )
        }
    }

    private fun refreshTotalDuration() {
        _player.update { it.copy(totalDurationMs = estimateTotalDuration(it.segments)) }
    }

    private fun estimateTotalDuration(segments: List<PlayerSegment>): Long =
        segments.sumOf { it.playbackDurationMs() }

    private fun AudioClip?.isReadyFile(): Boolean =
        this != null && status == ClipStatus.READY && !filePath.isNullOrBlank() &&
            File(filePath!!).let { it.isFile && it.length() > 0L }

    private fun clipId(track: AudioTrack, index: Int): String = "${track.id}-$index"

    private suspend fun loadResource(resourceId: String, markOpened: Boolean): Boolean {
        val resource = libraryStore.getResource(resourceId) ?: return false
        val segments = libraryStore.getSegments(resourceId).sortedBy { it.index }
        val tracks = libraryStore.getTracks(resourceId)
        val track = tracks.firstOrNull { it.id == resource.activeTrackId } ?: tracks.lastOrNull()
            ?: createInitialTrack(resourceId)
        if (track != null && resource.activeTrackId != track.id) {
            libraryStore.setActiveTrack(resourceId, track.id)
        }
        val clips = track?.let { libraryStore.getClips(it.id) }.orEmpty()
            .associateBy { it.segmentIndex }
            .toMutableMap()

        currentSegments = segments
        activeTrack = track
        currentClips = clips
        endedHandledFor = null
        trackEpoch++
        prefetchFailures.clear()
        cancelPrefetch()
        cancelPlaybackJob()
        wantPlaying = false

        if (markOpened) {
            libraryStore.markOpened(resourceId, timeProvider.now())
            libraryStore.saveLastOpenedResourceId(resourceId)
        }

        val appSettings = settingsStore.settings.first()
        val speed = appSettings.playbackSpeed.coerceIn(0.5f, 2.0f)
        val previousTimer = _player.value
        val segmentStates = segments.map { segment ->
            val clip = clips[segment.index]
            PlayerSegment(
                index = segment.index,
                text = segment.text,
                kind = segment.kind,
                durationMs = clip?.durationMs ?: 0,
                status = clip?.status ?: ClipStatus.PENDING,
            )
        }
        val currentIndex = if (segments.isEmpty()) {
            resource.currentSegmentIndex
        } else {
            resource.currentSegmentIndex.coerceIn(0, segments.lastIndex)
        }
        val positionMs = if (currentIndex == resource.currentSegmentIndex) {
            resource.currentPositionMs.coerceAtLeast(0)
        } else {
            0
        }
        _player.value = PlayerState(
            resourceId = resourceId,
            title = allItems.firstOrNull { it.id == resourceId }?.title ?: resource.title,
            sourceKind = resource.sourceKind,
            sourceLabel = sourceLabelFor(resource.sourceKind, resource.sourceUrl),
            segments = segmentStates,
            currentIndex = currentIndex,
            positionInSegmentMs = positionMs,
            totalDurationMs = estimateTotalDuration(segmentStates),
            isPlaying = false,
            isPreparing = false,
            speed = speed,
            sleepTimerMinutes = previousTimer.sleepTimerMinutes,
            sleepTimerRemainingMs = previousTimer.sleepTimerRemainingMs,
            activeTrack = track?.let { AudioTrackInfo(it.id, it.model, it.voice) },
        )
        playbackEngine.setSpeed(speed)

        val currentClip = clips[currentIndex]
        val currentPath = currentClip?.takeIf { it.isReadyFile() }?.filePath
        if (currentPath != null) {
            runCatching { prepareMedia(File(currentPath), positionMs) }
        }
        return true
    }

    private suspend fun prepareMedia(file: File, positionMs: Long) {
        val id = UUID.randomUUID().toString()
        preparedMediaId = id
        playbackEngine.prepare(file, positionMs, id)
    }

    private fun cancelPlaybackJob() {
        preparedMediaId = null
        playbackJob?.cancel()
        playbackJob = null
        pendingEngineStart = false
    }

    private suspend fun createInitialTrack(resourceId: String): AudioTrack? {
        val appSettings = settingsStore.settings.first()
        val track = AudioTrack(
            id = UUID.randomUUID().toString(),
            resourceId = resourceId,
            model = appSettings.ttsModel,
            voice = appSettings.voice,
            createdAt = timeProvider.now(),
        )
        return runCatching {
            libraryStore.createTrack(track)
            libraryStore.setActiveTrack(resourceId, track.id)
            track
        }.getOrNull()
    }

    private fun invalidateL2() {
        l2Job?.cancel()
        l2Job = null
        l2Epoch++
    }

    private fun startL2(
        epoch: Int,
        spokenTitle: String,
        body: String,
    ) {
        l2Epoch++
        val runEpoch = l2Epoch
        _capture.update { state ->
            val preview = state.preview ?: return@update state
            state.copy(preview = preview.copy(l2Status = L2Status.RUNNING, l2Error = null))
        }
        l2Job = scope.launch {
            val ruleDrafts = withContext(computeDispatcher) {
                RuleSegmenter.segment(spokenTitle, body)
            }
            if (epoch != captureEpoch || runEpoch != l2Epoch) return@launch
            _capture.update { state ->
                val preview = state.preview ?: return@update state
                state.copy(
                    preview = preview.copy(
                        segmentDrafts = ruleDrafts,
                        segmentation = SegmentationSource.RULE,
                        l2Status = L2Status.RUNNING,
                        l2Error = null,
                    ),
                )
            }
            val result = try {
                scriptCleaner.clean(spokenTitle, body)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                CleanResult.Failure("L2 清洗失败，请稍后重试", retryable = true)
            }
            if (epoch != captureEpoch || runEpoch != l2Epoch) return@launch
            _capture.update { state ->
                val preview = state.preview ?: return@update state
                if (spokenTitle(preview) != spokenTitle || preview.body != body) return@update state
                when (result) {
                    is CleanResult.Success -> {
                        if (result.segments.isEmpty()) {
                            state.copy(
                                preview = preview.copy(
                                    segmentDrafts = ruleDrafts,
                                    segmentation = SegmentationSource.RULE,
                                    l2Status = L2Status.FAILED,
                                    l2Error = "LLM 没有返回任何分段，当前为规则分段",
                                ),
                            )
                        } else {
                            state.copy(
                                preview = preview.copy(
                                    segmentDrafts = result.segments,
                                    segmentation = SegmentationSource.L2,
                                    l2Status = L2Status.SUCCEEDED,
                                    l2Error = null,
                                ),
                            )
                        }
                    }
                    is CleanResult.Failure -> state.copy(
                        preview = preview.copy(
                            segmentDrafts = ruleDrafts,
                            segmentation = SegmentationSource.RULE,
                            l2Status = L2Status.FAILED,
                            l2Error = result.message.ifBlank { "L2 清洗失败，当前为规则分段" },
                        ),
                    )
                }
            }
        }
    }

    private fun rebuildPreview(
        preview: PreviewState,
        title: String = preview.title,
        body: String = preview.body,
    ): PreviewState {
        val unconfigured = preview.l2Status == L2Status.NOT_CONFIGURED
        return preview.copy(
            title = title,
            body = body,
            charCount = body.length,
            segmentation = SegmentationSource.RULE,
            l2Status = if (unconfigured) L2Status.NOT_CONFIGURED else L2Status.NOT_RUN,
            l2Error = if (unconfigured) NO_LLM_MESSAGE else null,
        )
    }

    private fun scheduleRuleDrafts() {
        val preview = _capture.value.preview ?: return
        l2Job = scope.launch {
            val drafts = withContext(computeDispatcher) {
                RuleSegmenter.segment(spokenTitle(preview), preview.body)
            }
            _capture.update { state ->
                val current = state.preview ?: return@update state
                if (spokenTitle(current) != spokenTitle(preview) || current.body != preview.body ||
                    current.segmentation != SegmentationSource.RULE
                ) {
                    return@update state
                }
                state.copy(preview = current.copy(segmentDrafts = drafts))
            }
        }
    }

    private fun spokenTitle(preview: PreviewState): String =
        if (preview.speakTitle) preview.title.trim() else ""

    private fun publishLibrary(isLoading: Boolean, error: UiError?) {
        _library.update { state ->
            val visible = allItems
                .filter { matchesQuery(it, state.query) }
                .filter(state.filter::matches)
            val continuation = lastOpenedId?.let { id -> allItems.firstOrNull { it.id == id } }
            state.copy(
                isLoading = isLoading,
                items = visible,
                continueListening = continuation,
                error = error,
            )
        }
    }

    private suspend fun readLastOpenedId(): String? =
        runCatching { libraryStore.lastOpenedResourceId() }.getOrNull()

    private fun matchesQuery(item: LibraryItem, query: String): Boolean {
        if (query.isBlank()) return true
        val needle = query.trim()
        return item.title.contains(needle, ignoreCase = true) ||
            item.sourceLabel.contains(needle, ignoreCase = true)
    }

    private fun sourceLabelFor(kind: SourceKind, url: String?): String = when (kind) {
        SourceKind.TEXT -> TEXT_SOURCE_LABEL
        SourceKind.FILE -> FILE_SOURCE_LABEL
        SourceKind.URL -> ShareText.sourceLabel(url.orEmpty())
    }

    private companion object {
        val CONFIGURATION_ERRORS = setOf(ErrorKind.NO_KEY, ErrorKind.AUTH, ErrorKind.BALANCE, ErrorKind.PERMISSION)
        const val TEXT_SOURCE_LABEL = "粘贴文本"
        const val TEXT_EXTRACTOR = "文本输入"
        const val FILE_SOURCE_LABEL = "文件"
        const val FILE_EXTRACTOR = "文件导入"
        const val FILE_READ_FAILURE = "读取文件失败，请稍后重试"
        const val SLEEP_TIMER_TICK_MS = 1_000L
        const val MAX_CONCURRENT_PREFETCH = 2
        const val UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        const val NO_LLM_MESSAGE = "尚未配置 LLM Key，当前使用规则分段；到设置填写后可重新 L2"
        const val OFFLINE_MESSAGE = "需要联网合成，请联网后重试"
        const val PREVIEW_TEXT = "你好，这是听我读的音色试听。"
    }
}

private data class PreparedFilePreview(
    val title: String,
    val body: String,
    val speakTitle: Boolean,
    val drafts: List<SegmentDraft>,
)

private fun PageSessionState.toUiState(): PageUiState = when (this) {
    is PageSessionState.Idle -> PageUiState.Idle
    is PageSessionState.Loading -> PageUiState.Loading(progress)
    is PageSessionState.Ready -> PageUiState.Ready
    is PageSessionState.NeedsUserAction -> PageUiState.NeedsUserAction(reason)
    is PageSessionState.Failed -> PageUiState.Failed(message)
}
