package com.cnife.listenreader.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.Voices
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataStoreSettingsMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `explicit write before first read wins over one-time migration`() = runBlocking {
        val file = tempFolder.newFile("legacy_write_first.preferences_pb")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        val store = DataStoreSettingsStore(dataStore, EncryptedKeyStore(ReversibleEncryptor()))
        dataStore.edit { prefs ->
            prefs[stringPreferencesKey("ttsModel")] = TtsModels.MINI
            prefs[stringPreferencesKey("voice")] = Voices.WENROU
            prefs[stringPreferencesKey("stepFunKeyEncrypted")] = "enc:legacy-stepfun-key"
        }

        store.setTtsModel(TtsModels.QWEN_FLASH)
        store.setVoice(Voices.LONGANHUAN)

        val settings = store.settings.first()
        assertEquals(TtsModels.QWEN_FLASH, settings.ttsModel)
        assertEquals(Voices.LONGANHUAN, settings.voice)
        assertTrue(settings.stepFunKeyConfigured)
    }

    private class ReversibleEncryptor : KeyEncryptor {
        override fun encrypt(plain: String): String = "enc:"
        override fun decrypt(token: String): String? =
            if (token.startsWith("enc:")) token.removePrefix("enc:") else null
    }
}
