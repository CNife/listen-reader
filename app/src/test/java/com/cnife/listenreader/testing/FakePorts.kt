package com.cnife.listenreader.testing

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.cnife.listenreader.core.RuleSegmenter
import com.cnife.listenreader.data.library.LibraryItemStats
import com.cnife.listenreader.data.library.toLibraryItem
import com.cnife.listenreader.model.AudioClip
import com.cnife.listenreader.model.AudioTrack
import com.cnife.listenreader.model.ClipStatus
import com.cnife.listenreader.model.LibraryItem
import com.cnife.listenreader.model.Resource
import com.cnife.listenreader.model.Segment
import com.cnife.listenreader.model.SegmentDraft
import com.cnife.listenreader.model.ThemeMode
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.service.StorageUsage
import com.cnife.listenreader.service.ports.AppSettings
import com.cnife.listenreader.service.ports.AuditionPlayer
import com.cnife.listenreader.service.ports.CleanResult
import com.cnife.listenreader.service.ports.ConnectionTestResult
import com.cnife.listenreader.service.ports.DocumentContent
import com.cnife.listenreader.service.ports.DocumentReader
import com.cnife.listenreader.service.ports.LibraryStore
import com.cnife.listenreader.service.ports.PageExtraction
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
import com.cnife.listenreader.tts.MiliModelSource
import com.cnife.listenreader.tts.MiliSpeechSynthesizer
import com.cnife.listenreader.tts.MiliTtsEngine
import com.cnife.listenreader.tts.SpeechException
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class FakeLibraryStore(
    initialItems: List<LibraryItem> = emptyList(),
) : LibraryStore {
    private val items = MutableStateFlow(initialItems)
    private val resources = mutableMapOf<String, Resource>()
    private val segmentsByResource = mutableMapOf<String, List<Segment>>()
    private val tracksByResource = mutableMapOf<String, MutableList<AudioTrack>>()
    private val clipsByTrack = mutableMapOf<String, MutableList<AudioClip>>()

    var failCreate: Boolean = false

    var failDelete: Boolean = false

    var lastOpened: String? = null
    var audioRoot: File = File("build/tmp/audio")
    val progressWrites = mutableListOf<Pair<Int, Long>>()
    val openedCalls = mutableListOf<String>()

    var savedSegments: List<SegmentDraft> = emptyList()
        private set
    var createdResource: Resource? = null
        private set
    var createdSourceText: String? = null
        private set
    var createdHtml: String? = null
        private set
    var createCount: Int = 0
        private set

    fun addResource(
        resource: Resource,
        segments: List<Segment> = emptyList(),
        tracks: List<AudioTrack> = emptyList(),
        clips: List<AudioClip> = emptyList(),
    ) {
        resources[resource.id] = resource
        segmentsByResource[resource.id] = segments
        tracksByResource[resource.id] = tracks.toMutableList()
        clips.forEach { clip -> clipsByTrack.getOrPut(clip.trackId) { mutableListOf() }.add(clip) }
        upsertItem(resource)
    }

    private fun upsertItem(resource: Resource) {
        val segments = segmentsByResource[resource.id].orEmpty()
        val readyClips = resource.activeTrackId
            ?.let { clipsByTrack[it] }
            .orEmpty()
            .filter { it.status == ClipStatus.READY }
        val item = resource.toLibraryItem(
            LibraryItemStats(
                segmentCount = segments.size,
                durationMs = readyClips.sumOf { it.durationMs },
            ),
        )
        items.update { current -> current.filterNot { it.id == item.id } + item }
    }

    fun clip(trackId: String, segmentIndex: Int): AudioClip? =
        clipsByTrack[trackId]?.firstOrNull { it.segmentIndex == segmentIndex }

    override fun observeItems(): Flow<List<LibraryItem>> = items

    override suspend fun getResource(id: String): Resource? = resources[id]

    override suspend fun getSegments(resourceId: String): List<Segment> =
        segmentsByResource[resourceId].orEmpty()

    override suspend fun getTracks(resourceId: String): List<AudioTrack> =
        tracksByResource[resourceId].orEmpty()

    override suspend fun getClips(trackId: String): List<AudioClip> =
        clipsByTrack[trackId].orEmpty()

    override suspend fun createResource(
        resource: Resource,
        sourceText: String,
        html: String?,
        segments: List<SegmentDraft>,
    ): String {
        if (failCreate) throw IllegalStateException("disk full")
        createdResource = resource
        createdSourceText = sourceText
        createdHtml = html
        savedSegments = segments.ifEmpty { RuleSegmenter.segment(resource.title, sourceText) }
        createCount++
        return resource.id
    }

    override suspend fun updateTitle(resourceId: String, title: String) {
        val updated = resources[resourceId]?.copy(title = title) ?: return
        resources[resourceId] = updated
        upsertItem(updated)
    }

    override suspend fun updateProgress(resourceId: String, segmentIndex: Int, positionMs: Long) {
        progressWrites += segmentIndex to positionMs
        resources[resourceId]?.let {
            resources[resourceId] = it.copy(currentSegmentIndex = segmentIndex, currentPositionMs = positionMs)
            upsertItem(resources.getValue(resourceId))
        }
    }

    override suspend fun markOpened(resourceId: String, at: Long) {
        openedCalls += resourceId
        lastOpened = resourceId
        resources[resourceId]?.let {
            resources[resourceId] = it.copy(lastOpenedAt = at)
            upsertItem(resources.getValue(resourceId))
        }
    }

    override suspend fun setActiveTrack(resourceId: String, trackId: String?) {
        resources[resourceId]?.let { resources[resourceId] = it.copy(activeTrackId = trackId) }
    }

    override suspend fun createTrack(track: AudioTrack) {
        tracksByResource.getOrPut(track.resourceId) { mutableListOf() }.add(track)
    }

    override suspend fun upsertClip(clip: AudioClip) {
        val list = clipsByTrack.getOrPut(clip.trackId) { mutableListOf() }
        list.removeAll { it.id == clip.id || it.segmentIndex == clip.segmentIndex }
        list.add(clip)
    }

    override suspend fun deleteResource(resourceId: String) {
        if (failDelete) throw IllegalStateException("delete failed")
        resources.remove(resourceId)
        segmentsByResource.remove(resourceId)
        tracksByResource.remove(resourceId)?.forEach { clipsByTrack.remove(it.id) }
        if (lastOpened == resourceId) lastOpened = null
        items.update { current -> current.filterNot { it.id == resourceId } }
    }

    override fun audioFile(resourceId: String, trackId: String, segmentIndex: Int, model: String?): File {
        val directory = File(audioRoot, "$resourceId/$trackId")
        val preferred = if (model != null && TtsModels.vendorOf(model) == TtsVendor.MILI) "wav" else "mp3"
        val preferredFile = File(directory, "$segmentIndex.$preferred")
        if (preferredFile.exists()) return preferredFile
        val alternativeFile = File(directory, "$segmentIndex." + if (preferred == "wav") "mp3" else "wav")
        return if (alternativeFile.exists()) alternativeFile else preferredFile
    }

    val deletedTrackIds = mutableListOf<String>()

    override suspend fun deleteUnusedTracks(): Long {
        val active = resources.values.mapNotNull { it.activeTrackId }.toSet()
        val unused = tracksByResource.values.flatten().filter { it.id !in active }
        var freed = 0L
        unused.forEach { track ->
            val directory = File(audioRoot, "${track.resourceId}/${track.id}")
            freed += directorySize(directory)
            deletedTrackIds += track.id
            tracksByResource[track.resourceId]?.removeAll { it.id == track.id }
            clipsByTrack.remove(track.id)
            directory.deleteRecursively()
        }
        return freed
    }

    override suspend fun lastOpenedResourceId(): String? = lastOpened

    override fun saveLastOpenedResourceId(resourceId: String?) {
        lastOpened = resourceId
    }

    override suspend fun computeStorageUsage(): StorageUsage = computeUsage()

    private fun computeUsage(): StorageUsage {
        var activeBytes = 0L
        var oldBytes = 0L
        val resourceDirs = audioRoot.listFiles()?.filter { it.isDirectory }.orEmpty()
        resourceDirs.forEach { resourceDir ->
            val activeTrackId = resources[resourceDir.name]?.activeTrackId
            val trackDirs = resourceDir.listFiles()?.filter { it.isDirectory }.orEmpty()
            trackDirs.forEach { trackDir ->
                val bytes = directorySize(trackDir)
                if (trackDir.name == activeTrackId) {
                    activeBytes += bytes
                } else {
                    oldBytes += bytes
                }
            }
        }
        return StorageUsage(activeBytes, oldBytes)
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}

class FakeSettingsStore(
    initial: AppSettings = AppSettings(),
) : SettingsStore {
    private val state = MutableStateFlow(initial)
    private var stepFunKey: String? = null
    private var qwenKey: String? = null
    private var llmKey: String? = null
    override val settings: Flow<AppSettings> = state

    val current: AppSettings get() = state.value

    override suspend fun setThemeMode(mode: ThemeMode) {
        state.update { it.copy(themeMode = mode) }
    }

    override suspend fun setTtsModel(model: String) {
        state.update { it.copy(ttsModel = model) }
    }

    override suspend fun setVoice(voice: String) {
        state.update { it.copy(voice = voice) }
    }

    override suspend fun setVoiceSelection(model: String, voice: String) {
        state.update { it.copy(ttsModel = model, voice = voice) }
    }

    override suspend fun setPrefetchCount(count: Int) {
        state.update { it.copy(prefetchCount = count) }
    }

    override suspend fun setPlaybackSpeed(speed: Float) {
        state.update { it.copy(playbackSpeed = speed) }
    }

    var stepFunGate: CompletableDeferred<Unit>? = null
    var failStepFunKey: Boolean = false

    override suspend fun setStepFunKey(key: String) {
        stepFunGate?.await()
        if (failStepFunKey) throw IllegalStateException("stepfun key write failed")
        stepFunKey = key.ifBlank { null }
        state.update { it.copy(stepFunKeyConfigured = stepFunKey != null) }
    }

    override suspend fun stepFunKey(): String? = stepFunKey

    override suspend fun setQwenKey(key: String) {
        qwenKey = key.ifBlank { null }
        state.update { it.copy(qwenKeyConfigured = qwenKey != null) }
    }

    override suspend fun qwenKey(): String? = qwenKey

    override suspend fun setLlmConfig(endpoint: String, model: String, key: String?) {
        llmKey = key
        state.update {
            it.copy(llmEndpoint = endpoint, llmModel = model, llmKeyConfigured = key != null)
        }
    }

    override suspend fun llmEndpoint(): String = state.value.llmEndpoint

    override suspend fun llmModel(): String = state.value.llmModel

    override suspend fun llmKey(): String? = llmKey

    override suspend fun setAutoCheckUpdate(enabled: Boolean) {
        state.update { it.copy(autoCheckUpdate = enabled) }
    }

    override suspend fun saveReleaseCheck(atMs: Long, release: RemoteRelease) {
        state.update {
            it.copy(
                lastUpdateCheckAt = atMs,
                knownReleaseVersion = release.version,
                knownReleaseUrl = release.url,
                knownReleaseNotes = release.notes,
            )
        }
    }

    override suspend fun setIgnoredUpdateVersion(version: String?) {
        state.update { it.copy(ignoredUpdateVersion = version) }
    }
}

class FakeUpdateChecker(
    var release: RemoteRelease = RemoteRelease(
        version = "0.2.0",
        url = "https://example.test/listen-reader-0.2.0.apk",
        notes = "更新说明",
    ),
    var failure: UpdateCheckException? = null,
) : UpdateChecker {

    var calls: Int = 0
        private set

    override suspend fun latestRelease(): RemoteRelease {
        calls++
        failure?.let { throw it }
        return release
    }
}

class FakePageSession : PageSession {
    private val pageState = MutableStateFlow<PageSessionState>(PageSessionState.Idle)
    override val state: StateFlow<PageSessionState> = pageState.asStateFlow()

    var loadedUrl: String? = null
    var reloadCount: Int = 0
    var backCalls: Int = 0
    var releaseCount: Int = 0
    var canGoBack: Boolean = false

    var pageStateValue: PageSessionState
        get() = pageState.value
        set(value) { pageState.value = value }

    var extraction: PageExtraction = PageExtraction(
        title = "",
        byline = null,
        publishedAt = null,
        markdown = "",
        text = "",
        pageText = "",
        extractor = "fake",
        score = 0.0,
        confidence = 0.0,
        needsExpand = false,
    )
    var extractionError: Throwable? = null

    var expandedExtraction: PageExtraction? = null
    var expandCalls: Int = 0
    var expandError: Throwable? = null

    override fun createView(context: Context): View = FrameLayout(context)

    override fun load(url: String) {
        loadedUrl = url
        pageState.value = PageSessionState.Loading(0)
    }

    override fun reload() {
        reloadCount++
        pageState.value = PageSessionState.Loading(0)
    }

    override fun goBack(): Boolean {
        backCalls++
        return canGoBack
    }

    suspend fun extract(): PageExtraction {
        extractionError?.let { throw it }
        return extraction
    }

    override suspend fun expandAndExtract(): PageExtraction {
        expandCalls++
        expandError?.let { throw it }
        expandedExtraction?.let { return it }
        return extract()
    }

    override fun release() {
        releaseCount++
        pageState.value = PageSessionState.Idle
    }
}

class FakeDocumentReader(
    var content: DocumentContent = DocumentContent("note.txt", "文件内容足够长的句子。"),
    var failure: Throwable? = null,
) : DocumentReader {

    val uris = mutableListOf<String>()

    override suspend fun read(uri: String): DocumentContent {
        uris += uri
        failure?.let { throw it }
        return content
    }
}

class FakeScriptCleaner(
    var configured: Boolean = false,
    var result: CleanResult = CleanResult.Failure("not configured", retryable = false),
    var testResult: ConnectionTestResult = ConnectionTestResult(false, "not configured"),
    var testError: Throwable? = null,
    var gate: CompletableDeferred<Unit>? = null,
    var generatedTitle: CompletableDeferred<String?>? = null,
) : ScriptCleaner {

    val calls = mutableListOf<Pair<String, String>>()

    override fun isConfigured(): Boolean = configured

    override suspend fun generateTitle(body: String): String? = generatedTitle?.await()

    override suspend fun clean(title: String, markdown: String): CleanResult {
        calls += title to markdown
        gate?.await()
        return result
    }

    override suspend fun testConnection(): ConnectionTestResult {
        testError?.let { throw it }
        return testResult
    }
}

class FakeSpeechSynthesizer(
    var durationMs: Long = 1_200L,
    var failure: SpeechException? = null,
) : SpeechSynthesizer {
    data class Call(val text: String, val model: String, val voice: String, val destination: File)

    val calls = mutableListOf<Call>()
    var testResult: ConnectionTestResult = ConnectionTestResult(false, "not configured")
    var lastTestModel: String? = null
    var lastTestVoice: String? = null

    var failureFor: ((String) -> SpeechException?)? = null

    var synthDelayMs: Long = 0L

    var concurrent: Int = 0
        private set
    var maxConcurrent: Int = 0
        private set

    override suspend fun synthesize(
        text: String,
        model: String,
        voice: String,
        destination: File,
        priority: TtsPriority,
    ): Long {
        calls += Call(text, model, voice, destination)
        concurrent++
        maxConcurrent = maxOf(maxConcurrent, concurrent)
        try {
            if (synthDelayMs > 0L) kotlinx.coroutines.delay(synthDelayMs)
            failureFor?.invoke(text)?.let { throw it }
            failure?.let { throw it }
            destination.parentFile?.mkdirs()
            destination.writeBytes(byteArrayOf(0x49, 0x44, 0x33))
            return durationMs
        } finally {
            concurrent--
        }
    }

    override suspend fun testConnection(model: String, voice: String): ConnectionTestResult {
        lastTestModel = model
        lastTestVoice = voice
        return testResult
    }
}

class FakeAuditionPlayer : AuditionPlayer {
    val played = mutableListOf<File>()

    override fun play(file: File) {
        played += file
    }
}

class FakePlaybackEngine : PlaybackEngine {
    private val engineState = MutableStateFlow<PlaybackEngineState>(PlaybackEngineState.Idle)
    override val state: StateFlow<PlaybackEngineState> = engineState.asStateFlow()

    var preparedFile: File? = null
    lateinit var preparedMediaId: String
        private set
    var preparedStartMs: Long = 0L
    var readyDurationMs: Long = 0L
    var playbackSpeed: Float = 1.0f
    val events = mutableListOf<String>()

    override suspend fun prepare(file: File, startPositionMs: Long, mediaId: String) {
        preparedMediaId = mediaId
        preparedFile = file
        preparedStartMs = startPositionMs
        events += "prepare"
        engineState.value = PlaybackEngineState.Ready(readyDurationMs, false, startPositionMs)
    }

    override fun play() {
        events += "play"
        engineState.value = PlaybackEngineState.Ready(readyDurationMs, true, preparedStartMs)
    }

    override fun pause() {
        events += "pause"
        val current = engineState.value as? PlaybackEngineState.Ready
        engineState.value = PlaybackEngineState.Ready(
            durationMs = current?.durationMs ?: readyDurationMs,
            isPlaying = false,
            positionMs = current?.positionMs ?: 0,
        )
    }

    override fun setSpeed(speed: Float) {
        this.playbackSpeed = speed
    }

    override fun release() {
        events += "release"
        engineState.value = PlaybackEngineState.Idle
    }

    fun emit(state: PlaybackEngineState) {
        engineState.value = state
    }
}

class FixedTimeProvider(private val millis: Long = 1_000L) : TimeProvider {
    override fun now(): Long = millis
}

fun testSegment(resourceId: String, index: Int, text: String) = Segment(
    resourceId = resourceId,
    index = index,
    text = text,
    kind = com.cnife.listenreader.model.SegmentKind.PARAGRAPH,
)

fun testClip(
    trackId: String,
    index: Int,
    file: File,
    durationMs: Long = 1_000L,
    status: ClipStatus = ClipStatus.READY,
) = AudioClip(
    id = "$trackId-$index",
    trackId = trackId,
    segmentIndex = index,
    filePath = file.absolutePath,
    durationMs = durationMs,
    status = status,
    error = null,
)

class FakeMiliTtsEngine(
    var samples: FloatArray = FloatArray(2400) { 0.25f },
    var sampleRateValue: Int = 24000,
) : MiliTtsEngine {
    data class SynthCall(val text: String, val adapter: Int, val speed: Float, val seed: Int)

    val yomiLoads = mutableListOf<ByteArray>()
    val trunkLoads = mutableListOf<ByteArray>()
    val adapterLoads = mutableListOf<ByteArray>()
    val synthCalls = mutableListOf<SynthCall>()
    var failure: Throwable? = null
    var closed = false

    override fun loadYomi(bytes: ByteArray) {
        yomiLoads += bytes
        failure?.let { throw it }
    }

    override fun loadTrunk(bytes: ByteArray) {
        trunkLoads += bytes
        failure?.let { throw it }
    }

    override fun loadAdapter(bytes: ByteArray): Int {
        adapterLoads += bytes
        failure?.let { throw it }
        return adapterLoads.lastIndex
    }

    override fun synthesize(text: String, adapter: Int, speed: Float, seed: Int): FloatArray {
        synthCalls += SynthCall(text, adapter, speed, seed)
        failure?.let { throw it }
        return samples
    }

    override fun sampleRate(): Int = sampleRateValue

    override fun close() {
        closed = true
    }
}

class FakeMiliModelSource(
    private val files: Map<String, ByteArray> = emptyMap(),
) : MiliModelSource {
    val reads = mutableListOf<String>()

    override fun read(fileName: String): ByteArray {
        reads += fileName
        return files[fileName] ?: ByteArray(8) { fileName.length.toByte() }
    }
}

fun fakeMiliSynthesizer(
    cacheDir: File,
    engine: FakeMiliTtsEngine = FakeMiliTtsEngine(),
    models: FakeMiliModelSource = FakeMiliModelSource(),
): MiliSpeechSynthesizer = MiliSpeechSynthesizer(
    engine = engine,
    models = models,
    cacheDir = cacheDir,
    log = {},
)
