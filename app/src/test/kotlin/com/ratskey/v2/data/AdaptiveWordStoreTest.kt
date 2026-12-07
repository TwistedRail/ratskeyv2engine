package com.ratskey.v2.data

import com.ratskey.engine.AdaptiveWordModel
import com.ratskey.engine.WordCandidate
import java.io.File
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdaptiveWordStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1_800_000_000_000L

    private val candidates = listOf(
        WordCandidate("car", 1000, 0),
        WordCandidate("cat", 850, 1),
    )

    private fun open(file: File, queue: ManualExecutor) = AdaptiveWordStore(file, { now }, queue)

    @Test
    fun recordsAreImmediatelyRankableAndPersistAcrossRestart() {
        val file = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(file, queue)
        repeat(3) { store.record("en", "cat", true) }
        assertEquals("cat", store.rank("en", candidates).first().word)
        assertTrue(file.listFiles().orEmpty().isEmpty())
        queue.drain()
        store.close()
        val restartedQueue = ManualExecutor()
        val restarted = open(file, restartedQueue)
        assertSame(candidates, restarted.rank("en", candidates))
        restartedQueue.drain()
        assertEquals("cat", restarted.rank("en", candidates).first().word)
        assertSame(candidates, restarted.rank("fr", candidates))
        restarted.close()
    }

    @Test
    fun resetBeforeLoadPreventsOldPreferencesReturning() {
        val folder = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(folder, queue)
        repeat(4) { store.record("en", "cat", true) }
        queue.drain()
        store.close()
        val restartedQueue = ManualExecutor()
        val restarted = open(folder, restartedQueue)
        restarted.reset()
        assertSame(candidates, restarted.rank("en", candidates))
        restartedQueue.drain()
        assertSame(candidates, restarted.rank("en", candidates))
        restarted.close()
        val finalQueue = ManualExecutor()
        val finalStore = open(folder, finalQueue)
        finalQueue.drain()
        assertSame(candidates, finalStore.rank("en", candidates))
        finalStore.close()
    }

    @Test
    fun queuedWritesCannotRestorePreResetModel() {
        val path = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(path, queue)
        queue.drain()
        repeat(4) { store.record("en", "cat", true) }
        assertEquals(1, queue.size)
        store.reset()
        store.record("en", "car", true)
        assertSame(candidates, store.rank("en", candidates))
        queue.drain()
        store.close()
        val newQueue = ManualExecutor()
        val restarted = open(path, newQueue)
        newQueue.drain()
        assertSame(candidates, restarted.rank("en", candidates))
        val reversed = listOf(candidates[1].copy(score = 1000), candidates[0].copy(score = 950))
        assertEquals("car", restarted.rank("en", reversed).first().word)
        restarted.close()
    }

    @Test
    fun corruptedDataRecoversToEmptyAndCanBeSavedAgain() {
        val path = folder.newFolder()
        File(path, AdaptiveWordStore.FILE_NAME).writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        val queue = ManualExecutor()
        val store = open(path, queue)
        queue.drain()
        assertSame(candidates, store.rank("en", candidates))
        repeat(3) { store.record("en", "cat", true) }
        queue.drain()
        store.close()
        val restartedQueue = ManualExecutor()
        val restarted = open(path, restartedQueue)
        restartedQueue.drain()
        assertEquals("cat", restarted.rank("en", candidates).first().word)
        restarted.close()
    }

    @Test
    fun pendingAcceptanceMergesWithPersistedPreferencesDuringLoad() {
        val path = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(path, queue)
        store.record("en", "cat", true)
        queue.drain()
        store.close()
        val pendingQueue = ManualExecutor()
        val pending = open(path, pendingQueue)
        pending.record("en", "cat", true)
        assertSame(candidates, pending.rank("en", candidates))
        pendingQueue.drain()
        assertEquals("cat", pending.rank("en", candidates).first().word)
        pending.close()
    }

    @Test
    fun resetStatusWaitsForDurableWriteAndFailureCanBeRetried() {
        val path = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(path, queue)
        repeat(4) {
            store.record("en", "cat", true)
            store.record("fr", "cat", true)
        }
        queue.drain()
        val staging = File(path, AdaptiveWordStore.FILE_NAME + ".tmp")
        assertTrue(staging.mkdir())
        val outcomes = mutableListOf<Boolean>()
        val before = store.resetRevision
        store.reset { outcomes += it }
        assertTrue(store.resetRevision > before)
        assertSame(candidates, store.rank("en", candidates))
        assertSame(candidates, store.rank("fr", candidates))
        assertTrue(outcomes.isEmpty())
        queue.drain()
        assertEquals(listOf(false), outcomes)
        store.close()

        val reopenedQueue = ManualExecutor()
        val reopened = open(path, reopenedQueue)
        reopenedQueue.drain()
        assertEquals("cat", reopened.rank("en", candidates).first().word)
        assertEquals("cat", reopened.rank("fr", candidates).first().word)
        reopened.reset { outcomes += it }
        assertEquals(listOf(false), outcomes)
        reopenedQueue.drain()
        assertEquals(listOf(false, true), outcomes)
        reopened.close()

        val finalQueue = ManualExecutor()
        val finalStore = open(path, finalQueue)
        finalQueue.drain()
        assertSame(candidates, finalStore.rank("en", candidates))
        assertSame(candidates, finalStore.rank("fr", candidates))
        finalStore.close()
    }

    @Test
    fun resetRejectsStaleAcceptanceTokenAndCompletesSupersedingRequests() {
        val path = folder.newFolder()
        val queue = ManualExecutor()
        val store = open(path, queue)
        queue.drain()
        val oldRevision = store.resetRevision
        repeat(4) { store.record("en", "cat", true) }
        val outcomes = mutableListOf<Boolean>()
        store.reset { outcomes += it }
        store.reset { outcomes += it }
        repeat(4) { store.recordIfCurrent("en", "cat", true, oldRevision) }
        assertSame(candidates, store.rank("en", candidates))
        assertTrue(outcomes.isEmpty())
        queue.drain()
        assertEquals(listOf(true, true), outcomes)
        store.close()
    }

    @Test
    fun profileSnapshotWaitsForLoadAndMergeIsDurableAndIdempotent() {
        val path = folder.newFolder()
        val languages = setOf("en", "fr")
        val oldCat = AdaptiveWordModel.Entry("en", "cat", 12000, now - AdaptiveWordModel.HALF_LIFE_MILLIS)
        val oldCar = AdaptiveWordModel.Entry("en", "car", 9000, now)
        val newCat = AdaptiveWordModel.Entry("en", "cat", 6000, now)
        val weakCar = AdaptiveWordModel.Entry("en", "car", 16000, now - AdaptiveWordModel.HALF_LIFE_MILLIS)
        val french = AdaptiveWordModel.Entry("fr", "été", 3000, now - 1000L)
        val incoming = listOf(newCat, weakCar, french)

        AdaptiveWordStore(path, { now }).use { store ->
            assertEquals(2, store.importProfileEntries(listOf(oldCat, oldCar), languages).added)
        }
        // A newly opened store loads asynchronously, but the export waits for it.
        AdaptiveWordStore(path, { now }).use { store ->
            assertEquals(listOf(oldCar, oldCat), store.snapshotForProfile())
            val oldRevision = store.resetRevision
            val imported = store.importProfileEntries(incoming, languages)
            assertEquals(AdaptiveWordStore.ProfileImportResult(true, 1, 1, 1), imported)
            assertTrue(store.resetRevision > oldRevision)
            // Feedback prepared before the import must not overwrite imported state.
            store.recordIfCurrent("en", "cat", true, oldRevision)
            val expected = listOf(oldCar, newCat, french)
            assertEquals(expected, store.snapshotForProfile())
            assertEquals(AdaptiveWordStore.ProfileImportResult(true, 0, 0, 3),
                store.importProfileEntries(incoming, languages))
            assertEquals(expected, store.snapshotForProfile())
        }
        AdaptiveWordStore(path, { now }).use { restarted ->
            assertEquals(listOf(oldCar, newCat, french), restarted.snapshotForProfile())
        }
    }

    @Test
    fun malformedProfileRankingsAreRejectedWithoutChangingState() {
        val path = folder.newFolder()
        val languages = setOf("en")
        val valid = AdaptiveWordModel.Entry("en", "cat", 1000, now)
        AdaptiveWordStore(path, { now }).use { store ->
            assertTrue(store.importProfileEntries(listOf(valid), languages).committed)
            val savedRevision = store.resetRevision
            val invalid = listOf(
                listOf(valid, valid),
                listOf(valid.copy(language = "zz")),
                listOf(valid.copy(word = "Cat")),
                listOf(valid.copy(word = "c a t")),
                listOf(valid.copy(word = "a".repeat(AdaptiveWordModel.MAX_WORD_LENGTH + 1))),
                listOf(valid.copy(strength = 0)),
                listOf(valid.copy(strength = AdaptiveWordModel.MAX_STRENGTH + 1)),
                listOf(valid.copy(updatedAt = -1L)),
                listOf(valid.copy(updatedAt = Long.MAX_VALUE)),
                List(AdaptiveWordModel.MAX_ENTRIES + 1) { valid },
            )
            for (entries in invalid) {
                assertThrows(IllegalArgumentException::class.java) { store.validateProfileEntries(entries, languages) }
                assertThrows(IllegalArgumentException::class.java) { store.importProfileEntries(entries, languages) }
            }
            assertEquals(listOf(valid), store.snapshotForProfile())
            assertEquals(savedRevision, store.resetRevision)
        }
    }

    @Test
    fun profileMergePreservesExistingSlotsAndAdmitsStrongestNewEntriesWithinLimit() {
        fun letters(number: Int) = buildString {
            append("word")
            append(('a'.code + (number / (26 * 26) % 26)).toChar())
            append(('a'.code + (number / 26 % 26)).toChar())
            append(('a'.code + (number % 26)).toChar())
        }
        val entries = (0 until AdaptiveWordModel.MAX_ENTRIES - 1).map {
            AdaptiveWordModel.Entry("en", letters(it), 1000, now - 1000L)
        }
        val low = AdaptiveWordModel.Entry("en", "newlow", 1000, now)
        val strong = AdaptiveWordModel.Entry("en", "newstrong", 2000, now)
        AdaptiveWordStore(folder.newFolder(), { now }).use { store ->
            assertTrue(store.importProfileEntries(entries, setOf("en")).committed)
            assertEquals(AdaptiveWordStore.ProfileImportResult(true, 1, 0, 1),
                store.importProfileEntries(listOf(low, strong), setOf("en")))
            val result = store.snapshotForProfile().toSet()
            assertEquals(AdaptiveWordModel.MAX_ENTRIES, result.size)
            assertTrue(result.containsAll(entries))
            assertTrue(strong in result)
            assertFalse(low in result)
        }
    }

    @Test
    fun rankingImportFailureDoesNotChangeMemoryOrDurableData() {
        val path = folder.newFolder()
        val initial = AdaptiveWordModel.Entry("en", "cat", 1000, now)
        val incoming = AdaptiveWordModel.Entry("en", "car", 2000, now)
        AdaptiveWordStore(path, { now }).use { store ->
            assertTrue(store.importProfileEntries(listOf(initial), setOf("en")).committed)
            val revision = store.resetRevision
            assertTrue(File(path, AdaptiveWordStore.FILE_NAME + ".tmp").mkdir())
            assertFalse(store.importProfileEntries(listOf(incoming), setOf("en")).committed)
            assertEquals(revision, store.resetRevision)
            assertEquals(listOf(initial), store.snapshotForProfile())
        }
        AdaptiveWordStore(path, { now }).use { restarted ->
            assertEquals(listOf(initial), restarted.snapshotForProfile())
        }
    }

    @Test
    fun concurrentLearningDuringProfileStagingIsIncludedByRetry() {
        runProfileRace(reset = false)
    }

    @Test
    fun resetDuringProfileStagingSupersedesImportWithoutResurrectingRankings() {
        runProfileRace(reset = true)
    }

    private fun runProfileRace(reset: Boolean) {
        val path = folder.newFolder()
        val workerName = "adaptive-profile-store-test"
        val worker = Executors.newSingleThreadExecutor { Thread(it, workerName) }
        val caller = Executors.newSingleThreadExecutor()
        val armed = AtomicBoolean(false)
        val captured = CountDownLatch(1)
        val release = CountDownLatch(1)
        val clock = {
            if (Thread.currentThread().name == workerName && armed.compareAndSet(true, false)) {
                captured.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            now
        }
        val imported = AdaptiveWordModel.Entry("en", "cat", 4000, now)
        val learned = AdaptiveWordModel.Entry("en", "car", 1000, now)
        try {
            AdaptiveWordStore(path, clock, worker).use { store ->
                assertTrue(store.snapshotForProfile().isEmpty())
                armed.set(true)
                val task = caller.submit<AdaptiveWordStore.ProfileImportResult> {
                    store.importProfileEntries(listOf(imported), setOf("en"))
                }
                assertTrue(captured.await(10, TimeUnit.SECONDS))
                if (reset) store.reset() else store.record("en", "car", false)
                release.countDown()
                assertEquals(!reset, task.get(10, TimeUnit.SECONDS).committed)
                val expected = if (reset) emptyList() else listOf(learned, imported)
                assertEquals(expected, store.snapshotForProfile())
            }
            AdaptiveWordStore(path, { now }).use { restarted ->
                assertEquals(if (reset) emptyList() else listOf(learned, imported), restarted.snapshotForProfile())
            }
        } finally {
            release.countDown()
            caller.shutdownNow()
            worker.shutdownNow()
        }
    }

    private class ManualExecutor : AbstractExecutorService() {
        private var stopped = false
        private val tasks = ArrayDeque<Runnable>()
        val size get() = tasks.size
        override fun execute(command: Runnable) { check(!stopped); tasks.addLast(command) }
        fun drain() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }
        override fun shutdown() { stopped = true }
        override fun shutdownNow() = tasks.toMutableList().also { tasks.clear(); shutdown() }
        override fun isShutdown() = stopped
        override fun isTerminated() = stopped && tasks.isEmpty()
        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = isTerminated
    }
}
