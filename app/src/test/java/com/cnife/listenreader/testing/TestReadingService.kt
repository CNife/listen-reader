package com.cnife.listenreader.testing

import com.cnife.listenreader.service.DefaultReadingService
import com.cnife.listenreader.service.ports.AuditionPlayer
import com.cnife.listenreader.service.ports.DocumentReader
import com.cnife.listenreader.service.ports.LibraryStore
import com.cnife.listenreader.service.ports.NoopAuditionPlayer
import com.cnife.listenreader.service.ports.PageSession
import com.cnife.listenreader.service.ports.PlaybackEngine
import com.cnife.listenreader.service.ports.ScriptCleaner
import com.cnife.listenreader.service.ports.SettingsStore
import com.cnife.listenreader.service.ports.SpeechSynthesizer
import com.cnife.listenreader.service.ports.TimeProvider
import com.cnife.listenreader.service.ports.UpdateChecker
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

fun testReadingService(
    scope: CoroutineScope,
    pageSession: PageSession = FakePageSession(),
    scriptCleaner: ScriptCleaner = FakeScriptCleaner(),
    speechSynthesizer: SpeechSynthesizer = FakeSpeechSynthesizer(),
    libraryStore: LibraryStore = FakeLibraryStore(),
    documentReader: DocumentReader = FakeDocumentReader(),
    playbackEngine: PlaybackEngine = FakePlaybackEngine(),
    settingsStore: SettingsStore = FakeSettingsStore(),
    timeProvider: TimeProvider = FixedTimeProvider(),
    updateChecker: UpdateChecker = FakeUpdateChecker(),
    appVersion: String = "0.1.0",
    auditionPlayer: AuditionPlayer = NoopAuditionPlayer,
    previewDir: File? = null,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
): DefaultReadingService = DefaultReadingService(
    pageSession = pageSession,
    scriptCleaner = scriptCleaner,
    speechSynthesizer = speechSynthesizer,
    libraryStore = libraryStore,
    documentReader = documentReader,
    playbackEngine = playbackEngine,
    settingsStore = settingsStore,
    timeProvider = timeProvider,
    updateChecker = updateChecker,
    appVersion = appVersion,
    scope = scope,
    auditionPlayer = auditionPlayer,
    previewDir = previewDir,
    computeDispatcher = computeDispatcher,
)
