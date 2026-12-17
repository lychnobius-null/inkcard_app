package app.inkcard.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.inkcard.llm.AuthMode
import app.inkcard.protocol.AutoRecommendation
import app.inkcard.protocol.ColorMatch
import app.inkcard.protocol.DitherMode
import app.inkcard.protocol.ImageKind
import app.inkcard.protocol.PaletteProfile
import app.inkcard.protocol.ProcessingPreset
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PrunePolicyTest {
    private fun row(id: Long, at: Long, bytes: Long = 10, pinned: Boolean = false) = HistorySizeRow(id, at, pinned, bytes)

    @Test
    fun `within limits deletes nothing`() {
        assertTrue(PrunePolicy.select(listOf(row(1, 1), row(2, 2)), maxItems = 2, maxBytes = 20).isEmpty())
    }

    @Test
    fun `count limit removes oldest unpinned`() {
        val rows = listOf(row(1, 100, pinned = true), row(2, 200), row(3, 300), row(4, 50))
        assertEquals(listOf(4L, 2L), PrunePolicy.select(rows, maxItems = 2, maxBytes = Long.MAX_VALUE))
    }

    @Test
    fun `byte limit and pinned items are never removed`() {
        val rows = listOf(row(1, 1, bytes = 500, pinned = true), row(2, 2, bytes = 300), row(3, 3, bytes = 100))
        assertEquals(listOf(2L, 3L), PrunePolicy.select(rows, maxItems = 10, maxBytes = 450))
    }
}

class EditParamsTest {
    @Test
    fun `json round trip and tolerance`() {
        val p = EditParams(
            rotation = 90, cropLeft = 0.1f, contrast = 0.3f, dither = DitherMode.BLUE_NOISE,
            shadows = 0.2f, highlights = -0.3f, drc = 0.8f,
            palette = PaletteProfile.SPECTRA6_VIVID, colorMatch = ColorMatch.CHROMA,
            serpentine = false, protectTextAndGraphics = true,
        )
        assertEquals(p, EditParams.fromJson(p.toJson()))
        assertEquals(EditParams(rotation = 180), EditParams.fromJson("""{"rotation":180,"future":1}"""))
        assertFalse(EditParams().protectTextAndGraphics)
        assertNull(EditParams.fromJson("not json"))
        assertNull(EditParams.fromJson(null))

        val presetParams = EditParams(rotation = 90, cropLeft = 0.2f).withPreset(ProcessingPreset.VIVID)
        assertEquals(90, presetParams.rotation)
        assertEquals(0.2f, presetParams.cropLeft)
        assertEquals(ProcessingPreset.VIVID, presetParams.matchingPreset())

        val rec = AutoRecommendation(
            kind = ImageKind.PHOTO, palette = PaletteProfile.SPECTRA6_VIVID,
            colorMatch = ColorMatch.LAB, dither = DitherMode.BLUE_NOISE, drc = 0.9f,
        )
        val recParams = EditParams(rotation = 270).withRecommendation(rec)
        assertEquals(270, recParams.rotation)
        assertEquals(DitherMode.BLUE_NOISE, recParams.dither)
        assertEquals(0.9f, recParams.drc)
        assertFalse(recParams.protectTextAndGraphics)
    }
}

class HistoryFilesTest {
    @TempDir lateinit var tmp: File

    @Test
    fun `atomic write size orphans and delete`() {
        val files = HistoryFiles(File(tmp, "history"))
        files.write(files.processed(1), ByteArray(10))
        files.write(files.thumbnail(1), ByteArray(7))
        files.write(files.html(1), ByteArray(5))
        files.write(files.processed(2), ByteArray(3))
        assertEquals(22L, files.sizeOf(1))
        assertTrue(files.thumbnail(1).exists())
        assertFalse(File(files.dir(1), "processed.png.tmp").exists())
        val future = System.currentTimeMillis() + 60_000
        assertEquals(listOf(2L), files.orphans(setOf(1L), olderThan = future))
        assertTrue(files.orphans(setOf(1L), olderThan = 0).isEmpty())
        files.delete(1)
        assertFalse(files.dir(1).exists())
    }
}

class DataStoreTest {
    @TempDir lateinit var tmp: File
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @AfterEach fun stop() = scope.cancel()

    private fun store(name: String) =
        PreferenceDataStoreFactory.create(scope = scope) { File(tmp, "$name.preferences_pb") }

    /** Reversible stand-in for the Keystore; the real cipher is covered by the instrumented test. */
    private val xor = object : SecretCipher {
        override fun encrypt(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun decrypt(blob: ByteArray) = encrypt(blob)
    }

    @Test
    fun `settings round trip with profiles thinking and ble filter`() = runBlocking {
        val repo = SettingsRepository(store("settings"))
        assertEquals(AppSettings(), repo.current())
        assertTrue(repo.current().rotateOnUpload)
        val p1 = ChatEndpointProfile(
            id = "p1",
            name = " Claude ",
            settings = ChatSettings(
                url = " https://h/v1/messages ",
                model = "m",
                enableThinking = true,
                reasoningEffort = " high ",
                supportsImageInput = true,
                authMode = AuthMode.BEARER,
            ),
        )
        val p2 = ChatEndpointProfile(
            id = "p2",
            name = "OpenAI",
            settings = ChatSettings(url = "https://o/v1/chat/completions", model = "gpt-5"),
        )
        repo.update {
            it.upsertChatProfile(p1)
                .upsertChatProfile(p2)
                .copy(
                    autoUpload = true,
                    rotateOnUpload = false,
                    currentCardId = 7,
                    bleDisableFilter = true,
                    bleFilterPattern = " (?i).*INK.* ",
                    bleFilterUuid = " dd0a ",
                )
        }
        val s = repo.current()
        assertEquals(2, s.chatProfiles.size)
        assertEquals("p1", s.activeChatProfileId)
        assertEquals("Claude", s.activeChatProfile?.name)
        assertEquals("https://h/v1/messages", s.chat.url)
        assertTrue(s.chat.enableThinking)
        assertEquals("high", s.chat.reasoningEffort)
        assertTrue(s.chat.supportsImageInput)
        assertEquals(AuthMode.BEARER, s.chat.authMode)
        assertTrue(s.autoUpload && s.chat.isConfigured)
        assertFalse(s.rotateOnUpload)
        assertEquals(7L, s.currentCardId)
        assertTrue(s.bleDisableFilter)
        assertEquals("(?i).*INK.*", s.bleFilterPattern)
        assertEquals("dd0a", s.bleFilterUuid)

        repo.update { it.renameChatProfile("p1", "Claude Main").deleteChatProfile("p1").copy(currentCardId = null) }
        val afterDelete = repo.current()
        assertEquals(1, afterDelete.chatProfiles.size)
        assertEquals("p2", afterDelete.activeChatProfileId)
        assertNull(afterDelete.currentCardId)
    }

    @Test
    fun `legacy single endpoint migrates to default profile`() = runBlocking {
        val ds = store("legacy")
        ds.edit {
            it[stringPreferencesKey("chat_url")] = "https://legacy/v1/chat/completions"
            it[stringPreferencesKey("chat_model")] = "gpt-4o"
        }
        val repo = SettingsRepository(ds)
        val s = repo.current()
        assertEquals(1, s.chatProfiles.size)
        assertEquals(DEFAULT_PROFILE_ID, s.activeChatProfileId)
        assertEquals("https://legacy/v1/chat/completions", s.chat.url)
        assertEquals("gpt-4o", s.chat.model)
    }

    @Test
    fun `image config picks closest size when unset`() {
        val cfg = ImageGenSettings(url = "https://h/v1/images/generations", model = "m").toConfig(null, 528, 792)
        assertEquals("1024x1536", cfg.size)
        assertEquals(120_000L, cfg.readTimeoutMs)
    }

    @Test
    fun `secrets are stored encrypted and cleared by blank`() = runBlocking {
        val ds = store("secrets")
        val secrets = SecretStore(ds, xor)
        assertNull(secrets.get(SecretName.CHAT_API_KEY))
        secrets.set(SecretName.CHAT_API_KEY, "  sk-live-123  ")
        assertEquals("sk-live-123", secrets.get(SecretName.CHAT_API_KEY))
        assertTrue(secrets.isSet(SecretName.CHAT_API_KEY).first())
        assertFalse(secrets.isSet(SecretName.IMAGE_API_KEY).first())
        val raw = String(Files.readAllBytes(File(tmp, "secrets.preferences_pb").toPath()), Charsets.ISO_8859_1)
        assertFalse(raw.contains("sk-live-123"))
        secrets.set(SecretName.CHAT_API_KEY, " ")
        assertNull(secrets.get(SecretName.CHAT_API_KEY))
    }
}
