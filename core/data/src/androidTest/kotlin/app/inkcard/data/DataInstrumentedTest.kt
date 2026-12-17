package app.inkcard.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.inkcard.protocol.Capability
import app.inkcard.protocol.CardSnapshot
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: InkDatabase
    private lateinit var root: File
    private var now = 1_000L

    @Before fun setUp() {
        db = InkDatabase.inMemory(context)
        root = File(context.cacheDir, "history-test").apply { deleteRecursively() }
    }

    @After fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    @Test fun keystoreRoundTripUsesFreshIv() {
        val cipher = KeystoreCipher("inkcard_test_key")
        val a = cipher.encrypt("sk-secret".encodeToByteArray())
        val b = cipher.encrypt("sk-secret".encodeToByteArray())
        assertFalse(a.contentEquals(b))
        assertArrayEquals("sk-secret".encodeToByteArray(), cipher.decrypt(a))
    }

    @Test fun cardsAreUniqueByAddressAndCacheSnapshot() = runTest {
        val repo = CardRepository(db.cards()) { now }
        val id = repo.addOrUpdateAssociation("aa:bb:cc:dd:ee:ff", 3, "XIAO-1")
        assertEquals(id, repo.addOrUpdateAssociation("AA:BB:CC:DD:EE:FF", 4, null))
        val cap = Capability(1, 4, 528, 792, 192, 77, busy = false, fastSendMode = false)
        repo.saveSnapshot(id, CardSnapshot(null, cap))
        val card = repo.get(id)!!
        assertEquals(4, card.associationId)
        assertEquals("XIAO-1", card.name)
        assertEquals(528, card.width)
        assertEquals(77, card.battery)
        assertEquals(1_000L, card.infoUpdatedAt)
    }

    @Test fun unfinishedTasksBecomeInterrupted() = runTest {
        val dao = db.tasks()
        val running = dao.insert(TaskEntity(kind = TaskKind.UPLOAD, status = TaskStatus.RUNNING, createdAt = 1, updatedAt = 1))
        val queued = dao.insert(TaskEntity(kind = TaskKind.GENERATE_HTML, status = TaskStatus.QUEUED, createdAt = 2, updatedAt = 2))
        val done = dao.insert(TaskEntity(kind = TaskKind.UPLOAD, status = TaskStatus.SUCCEEDED, createdAt = 3, updatedAt = 3))
        assertEquals(2, dao.markInterrupted(10))
        assertEquals(TaskStatus.INTERRUPTED, dao.get(running)!!.status)
        assertEquals(TaskStatus.INTERRUPTED, dao.get(queued)!!.status)
        assertEquals(TaskStatus.SUCCEEDED, dao.get(done)!!.status)
    }

    private fun item(source: HistorySource, at: Long) =
        HistoryEntity(source = source, createdAt = at, cardW = 528, cardH = 792, colorTypeCode = 4)

    @Test fun historyFilesOrderingAndPrune() = runTest {
        val repo = HistoryRepository(db.history(), HistoryFiles(root)) { now }
        val a = repo.create(item(HistorySource.PICK, 1), ByteArray(100), originalWebp = ByteArray(50))
        val b = repo.create(item(HistorySource.HTML, 2), ByteArray(100), html = "<p>x</p>")
        val c = repo.create(item(HistorySource.T2I, 3), ByteArray(100))
        assertEquals(150L, repo.get(a)!!.sizeBytes)
        assertEquals("<p>x</p>", repo.htmlFile(b).readText())

        repo.setPinned(a, true)
        assertEquals(listOf(a, c, b), repo.observe().first().map { it.id })
        assertEquals(listOf(b), repo.observe(HistorySource.HTML).first().map { it.id })

        assertEquals(1, repo.prune(maxItems = 2, maxBytes = Long.MAX_VALUE))
        assertNull(repo.get(b))
        assertFalse(repo.htmlFile(b).exists())
        assertTrue(repo.processedFile(a).exists())

        repo.markUploaded(c, cardId = 9)
        val uploaded = repo.get(c)!!
        assertEquals(UploadState.UPLOADED, uploaded.uploadState)
        assertEquals(9L, uploaded.lastCardId)

        repo.clear()
        assertTrue(repo.observe().first().isEmpty())
        assertTrue(root.listFiles().isNullOrEmpty())
    }

    @Test fun builtInTemplateOverrideIsUniquePerKind() = runTest {
        val dao = db.templates()
        dao.upsert(TemplateEntity(kind = TemplateKind.HTML, name = "Default", body = "v1", builtInKey = "default", updatedAt = 1))
        val o = dao.builtInOverride(TemplateKind.HTML, "default")!!
        dao.upsert(o.copy(body = "v2"))
        assertEquals("v2", dao.builtInOverride(TemplateKind.HTML, "default")!!.body)
        assertNull(dao.builtInOverride(TemplateKind.IMAGE, "default"))
        dao.upsert(TemplateEntity(kind = TemplateKind.HTML, name = "Mine", body = "x", updatedAt = 2))
        dao.upsert(TemplateEntity(kind = TemplateKind.HTML, name = "Mine2", body = "y", updatedAt = 3))
        assertEquals(listOf("Default", "Mine", "Mine2"), dao.observe(TemplateKind.HTML).first().map { it.name })
    }
}
