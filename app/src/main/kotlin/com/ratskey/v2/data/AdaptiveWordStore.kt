package com.ratskey.v2.data

import android.content.Context
import com.ratskey.engine.AdaptiveWordModel
import com.ratskey.engine.AdaptiveWordRanker
import com.ratskey.engine.WordCandidate
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Bounded local preference store. Ranking and learning use the in-memory model; disk reads/writes
 * run on one worker. Application consumers share a single instance in the no-backup directory.
 */
class AdaptiveWordStore internal constructor(
    directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
) : AdaptiveWordPreferences, AutoCloseable {
    private val file = File(directory, FILE_NAME)
    private val lock = Any()
    private var model = AdaptiveWordModel()
    private var loaded = false
    private var dirty = false
    private var flushScheduled = false
    private var generation = 0L
    // Unlike the generation, this also advances for ordinary learning. An import
    // can stage a disk snapshot without holding the lock through fsync, then
    // verify that edits made during staging are included before committing it.
    private var mutationSerial = 0L
    private val executingOnWorker = ThreadLocal<Boolean>()
    private val resetCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var closed = false

    init { worker.execute { onWorker(::load) } }

    override fun rank(language: String, candidates: List<WordCandidate>): List<WordCandidate> =
        synchronized(lock) { AdaptiveWordRanker.rank(candidates, language, model, clock()) }

    override val resetRevision: Long
        get() = synchronized(lock) { generation }

    override fun record(language: String, word: String, explicit: Boolean) =
        synchronized(lock) { recordLocked(language, word, explicit) }

    override fun recordIfCurrent(language: String, word: String, explicit: Boolean, revision: Long) {
        synchronized(lock) {
            if (generation != revision) return
            recordLocked(language, word, explicit)
        }
    }

    private fun recordLocked(language: String, word: String, explicit: Boolean) {
        if (closed || !model.record(language, word, explicit, clock())) return
        mutationSerial++
        dirty = true
        scheduleLocked()
    }

    /**
     * Clear memory immediately and invalidate pre-reset pending feedback, loads and queued writes.
     * Callbacks run on the persistence worker after the new generation is committed (or fails).
     */
    fun reset(onFinished: ((Boolean) -> Unit)? = null): Long {
        val revision = synchronized(lock) {
            if (closed) null else {
                generation++
                mutationSerial++
                model = AdaptiveWordModel()
                if (onFinished != null) resetCallbacks += onFinished
                dirty = true
                scheduleLocked()
                generation
            }
        }
        if (revision != null) return revision
        onFinished?.invoke(false)
        return resetRevision
    }

    internal data class ProfileImportResult(
        val committed: Boolean,
        val added: Int = 0,
        val updated: Int = 0,
        val skipped: Int = 0,
    )

    /**
     * A consistent, loaded snapshot for an explicitly requested profile export.
     * These blocking profile APIs must run on a caller-owned background worker,
     * not on the IME thread or inside a callback on this store's worker.
     */
    internal fun snapshotForProfile(): List<AdaptiveWordModel.Entry> {
        check(executingOnWorker.get() != true)
        val task = synchronized(lock) {
            check(!closed)
            worker.submit(Callable {
                onWorker {
                    synchronized(lock) {
                        check(loaded)
                        model.entries()
                    }.sortedWith(compareBy({ it.language }, { it.word }))
                }
            })
        }
        return await(task)
    }

    internal fun validateProfileEntries(
        entries: List<AdaptiveWordModel.Entry>,
        supportedLanguages: Set<String>,
    ) {
        require(entries.size <= AdaptiveWordModel.MAX_ENTRIES)
        val latest = clock().coerceIn(0L, Long.MAX_VALUE - PROFILE_FUTURE_SKEW_MILLIS) +
            PROFILE_FUTURE_SKEW_MILLIS
        // restore validates canonical word/language, strength, timestamp,
        // duplicate keys, length and the global entry limit.
        val validated = AdaptiveWordModel()
        for (entry in entries) {
            require(entry.language in supportedLanguages && entry.updatedAt <= latest)
            require(validated.restore(entry))
        }
    }

    /**
     * Merge a validated profile without replacing the user's current rankings.
     * Publish the merged model and invalidate pre-import feedback only after
     * the corresponding staged file is durably committed. An intervening reset
     * supersedes the import; ordinary concurrent learning may trigger a bounded
     * retry rather than silently losing those records.
     */
    internal fun importProfileEntries(
        entries: List<AdaptiveWordModel.Entry>,
        supportedLanguages: Set<String>,
    ): ProfileImportResult {
        check(executingOnWorker.get() != true)
        val acceptedGeneration = synchronized(lock) {
            if (closed) return ProfileImportResult(false)
            generation
        }
        require(entries.size <= AdaptiveWordModel.MAX_ENTRIES)
        val incoming = entries.toList()
        validateProfileEntries(incoming, supportedLanguages)
        val task = synchronized(lock) {
            if (closed || generation != acceptedGeneration) return ProfileImportResult(false)
            worker.submit(Callable { onWorker { importProfileOnWorker(incoming, acceptedGeneration) } })
        }
        return await(task)
    }

    private data class ProfileMerge(val model: AdaptiveWordModel, val result: ProfileImportResult)

    private fun importProfileOnWorker(
        incoming: List<AdaptiveWordModel.Entry>,
        acceptedGeneration: Long,
    ): ProfileImportResult {
        repeat(PROFILE_IMPORT_ATTEMPTS) {
            val (serial, existing) = synchronized(lock) {
                if (closed || !loaded || acceptedGeneration != generation) return ProfileImportResult(false)
                mutationSerial to model.entries()
            }
            val merge = mergeProfile(existing, incoming, clock().coerceAtLeast(0L))
            val result = stageAndCommit(merge.model.entries()) { staging ->
                when {
                    closed || generation != acceptedGeneration || mutationSerial != serial ->
                        WriteResult.SUPERSEDED
                    !staging.renameTo(file) -> WriteResult.FAILED
                    else -> {
                        // The worker is single-threaded; no previous flush can
                        // run concurrently or publish after this generation.
                        model = merge.model
                        mutationSerial++
                        generation++
                        // Any queued flush only needs to persist future learning:
                        // all records up to this serial are now in the file.
                        dirty = false
                        WriteResult.COMMITTED
                    }
                }
            }
            if (result == WriteResult.COMMITTED) return merge.result
            if (result == WriteResult.FAILED) return ProfileImportResult(false)
            // A serial change alone can be handled with a new snapshot. A reset
            // or close will be detected before the next staging attempt.
        }
        return ProfileImportResult(false)
    }

    private fun mergeProfile(
        existing: List<AdaptiveWordModel.Entry>,
        incoming: List<AdaptiveWordModel.Entry>,
        now: Long,
    ): ProfileMerge {
        val oldModel = AdaptiveWordModel().apply { existing.forEach { check(restore(it)) } }
        val incomingModel = AdaptiveWordModel().apply { incoming.forEach { check(restore(it)) } }
        val merged = existing.associateByTo(mutableMapOf()) { it.language to it.word }
        val newEntries = mutableListOf<Pair<AdaptiveWordModel.Entry, Int>>()
        var updated = 0
        var added = 0
        var skipped = 0
        for (entry in incoming) {
            val key = entry.language to entry.word
            val old = merged[key]
            val strength = incomingModel.strength(entry.language, entry.word, now)
            if (old == null) {
                newEntries += entry to strength
            } else {
                val oldStrength = oldModel.strength(old.language, old.word, now)
                // Use the stronger decayed value at a common instant, then the
                // newest original entry for ties. Never add strengths or refresh
                // timestamps: importing the same backup twice is idempotent.
                if (strength > oldStrength ||
                    (strength == oldStrength && (entry.updatedAt > old.updatedAt ||
                        (entry.updatedAt == old.updatedAt && entry.strength > old.strength)))
                ) {
                    merged[key] = entry
                    updated++
                } else skipped++
            }
        }
        // Existing keys retain their slots. If the union exceeds the bound,
        // admit the strongest/newest new keys with a deterministic lexical tie.
        val ordered = newEntries.sortedWith(
            compareByDescending<Pair<AdaptiveWordModel.Entry, Int>> { it.second }
                .thenByDescending { it.first.updatedAt }
                .thenBy { it.first.language }
                .thenBy { it.first.word }
        )
        for ((entry, _) in ordered) {
            if (merged.size >= AdaptiveWordModel.MAX_ENTRIES) {
                skipped++
            } else {
                merged[entry.language to entry.word] = entry
                added++
            }
        }
        val restored = AdaptiveWordModel().apply { merged.values.forEach { check(restore(it)) } }
        return ProfileMerge(restored, ProfileImportResult(true, added, updated, skipped))
    }

    private fun <T> onWorker(block: () -> T): T {
        executingOnWorker.set(true)
        return try { block() } finally { executingOnWorker.remove() }
    }

    // Once an explicit write is submitted, an interrupted caller must not see
    // a premature failure while the worker can still commit. Restore its flag
    // after returning the definitive result.
    private fun <T> await(task: Future<T>): T {
        var interrupted = false
        try {
            while (true) {
                try { return task.get() }
                catch (_: InterruptedException) { interrupted = true }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun scheduleLocked() {
        if (loaded && !flushScheduled) {
            flushScheduled = true
            worker.execute { onWorker(::flush) }
        }
    }

    private fun load() {
        val restored = readFile()
        val needsFlush = synchronized(lock) {
            if (generation == 0L) {
                val now = clock()
                model.entries().forEach { restored.merge(it, now) }
                model = restored
            }
            loaded = true
            // Use this worker directly, including if close() was called while loading.
            dirty.also { flushScheduled = it }
        }
        if (needsFlush) flush()
    }

    private fun flush() {
        while (true) {
            val (epoch, entries) = synchronized(lock) {
                if (!dirty) {
                    flushScheduled = false
                    return
                }
                dirty = false
                generation to model.entries()
            }
            val result = writeFile(epoch, entries)
            val (callbacks, failed) = synchronized(lock) {
                if (epoch != generation) {
                    // A newer reset superseded this snapshot; its pending write and callbacks
                    // stay together until the new generation is durable.
                    emptyList<(Boolean) -> Unit>() to false
                } else {
                    val failed = result == WriteResult.FAILED
                    if (failed) {
                        dirty = true
                        flushScheduled = false
                    }
                    resetCallbacks.toList().also { resetCallbacks.clear() } to failed
                }
            }
            callbacks.forEach { callback -> runCatching { callback(!failed) } }
            // Retry a failed write on the next record/reset; don't spin on a bad filesystem.
            if (failed) return
        }
    }

    private fun readFile(): AdaptiveWordModel {
        if (!file.isFile || file.length() !in 12L..MAX_FILE_BYTES) return AdaptiveWordModel()
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                require(input.readInt() == MAGIC && input.readInt() == VERSION)
                val count = input.readInt()
                require(count in 0..AdaptiveWordModel.MAX_ENTRIES)
                AdaptiveWordModel().also { result ->
                    repeat(count) {
                        require(result.restore(AdaptiveWordModel.Entry(
                            input.readUTF(),
                            input.readUTF(),
                            input.readInt(),
                            input.readLong(),
                        )))
                    }
                    require(input.read() == -1)
                }
            }
        } catch (_: IOException) {
            AdaptiveWordModel()
        } catch (_: IllegalArgumentException) {
            AdaptiveWordModel()
        }
    }

    private enum class WriteResult { COMMITTED, SUPERSEDED, FAILED }

    private fun writeFile(epoch: Long, entries: List<AdaptiveWordModel.Entry>): WriteResult =
        stageAndCommit(entries) { staging ->
            when {
                epoch != generation -> WriteResult.SUPERSEDED
                staging.renameTo(file) -> WriteResult.COMMITTED
                else -> WriteResult.FAILED
            }
        }

    private fun stageAndCommit(
        entries: List<AdaptiveWordModel.Entry>,
        commit: (File) -> WriteResult,
    ): WriteResult {
        val staging = File(file.parentFile, file.name + ".tmp")
        return try {
            file.parentFile?.mkdirs()
            staging.outputStream().use { stream ->
                val output = DataOutputStream(stream.buffered())
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(entries.size)
                entries.forEach {
                    output.writeUTF(it.language)
                    output.writeUTF(it.word)
                    output.writeInt(it.strength)
                    output.writeLong(it.updatedAt)
                }
                output.flush()
                stream.fd.sync()
            }
            // The rename and generation check are indivisible with respect to reset. Data encoding
            // and fsync are outside the lock; a superseded staging file can never be published.
            synchronized(lock) { commit(staging) }
        } catch (_: IOException) {
            WriteResult.FAILED
        } finally {
            staging.delete()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            worker.shutdown()
        }
    }

    companion object {
        internal const val FILE_NAME = "adaptive_words.bin"
        private const val MAGIC = 0x524B4157 // RKAW
        private const val VERSION = 1
        private const val MAX_FILE_BYTES = 2 * 1024 * 1024L
        private const val PROFILE_FUTURE_SKEW_MILLIS = 24L * 60 * 60 * 1000
        private const val PROFILE_IMPORT_ATTEMPTS = 3

        @Volatile private var shared: AdaptiveWordStore? = null

        /** Process-wide ownership avoids concurrent writers during IME recreation. */
        fun get(context: Context): AdaptiveWordStore =
            shared ?: synchronized(this) {
                shared ?: AdaptiveWordStore(context.noBackupFilesDir).also { shared = it }
            }
    }
}
