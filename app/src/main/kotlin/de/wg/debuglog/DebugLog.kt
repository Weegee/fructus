// SPDX-License-Identifier: GPL-3.0-or-later
// Debug log template for Android apps: copy this file and DebugLogTest.kt unchanged.
// Origin: Metron, app/src/main/java/de/wg/debuglog/DebugLog.kt. Guide: docs/development/debug-log-template.md.
// A copy adds one line here and changes nothing else: "Copied from Metron, commit <hash>".
// Copied from Metron, commit 60739ad
package de.wg.debuglog

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.UserManager
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

/**
 * A small local debug log: JSON Lines, size and age limited, redacted, never sent anywhere by itself.
 *
 * A call only captures its values and offers them to a bounded queue; one background thread formats and writes.
 * DEBUG lines stay in memory and reach the file only together with an ERROR or a crash. No call ever throws.
 *
 * With redaction (the default) only fields named in [allowed] are written, exception messages are left out, and
 * private data in the remaining text is replaced. Secrets are removed in either case.
 *
 * @param directory where the files go; null while the storage is locked, then nothing is written.
 * @param allowed names of fields that never hold private data.
 * @param header what the first line of every file says about app and device.
 */
class DebugLog(
    private val directory: () -> File?,
    allowed: Set<String> = emptySet(),
    private val header: () -> List<Pair<String, Any?>> = { emptyList() },
    private val maxFileBytes: Long = 2L * 1024 * 1024,
    private val maxFiles: Int = 5,
    private val maxAgeMs: Long = TimeUnit.DAYS.toMillis(14),
    private val ringSize: Int = 500,
    queueSize: Int = 1000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Level { DEBUG, INFO, WARN, ERROR, FATAL }

    /** How an earlier process of the app ended. */
    class Exit(
        val reason: String,
        val failed: Boolean,
        val atMs: Long,
        val status: Int = 0,
        val importance: Int = 0,
        val pssKb: Long = 0,
        val rssKb: Long = 0,
        val detail: String? = null,
    )

    private class Entry(
        val ts: Long,
        val mono: Long,
        val level: Level,
        val comp: String,
        val event: String,
        val fields: List<Pair<String, Any?>>,
        val error: Throwable?,
    )

    private val allowed = allowed + OWN_FIELDS
    private val run = UUID.randomUUID().toString().take(8)
    private val born = System.nanoTime()
    private val queue = ArrayBlockingQueue<Any>(queueSize)
    private val ring = ArrayDeque<Entry>()
    private val dropped = AtomicInteger()
    private val lock = ReentrantLock()

    @Volatile private var folder: File? = null
    @Volatile private var on = true
    @Volatile private var hide = true
    @Volatile private var worker: Thread? = null

    // Only touched while holding the lock.
    private var opened = false
    private var headerDue = true
    private var fileStartedMs = 0L
    private var previousStartMs: Long? = null
    private var lastKey: List<Any?>? = null
    private var repeats = 0
    private val hosts = HashMap<String, String>()

    init {
        folder()
    }

    /** Off stops all writing; what is already written stays until [clear]. */
    var enabled: Boolean
        get() {
            folder()
            return on
        }
        set(value) = guarded {
            on = value
            if (!value) forgetPending()
            mark("off", !value)
        }

    /** Switching redaction back on deletes the log, because it may hold private data. */
    var redact: Boolean
        get() {
            folder()
            return hide
        }
        set(value) = guarded {
            val wasPlain = !hide
            synchronized(ring) { ring.clear() }
            hide = value
            mark("plain", !value)
            if (value && wasPlain) clear()
        }

    fun debug(comp: String, event: String, vararg fields: Pair<String, Any?>) = add(Level.DEBUG, comp, event, fields, null)

    fun info(comp: String, event: String, vararg fields: Pair<String, Any?>) = add(Level.INFO, comp, event, fields, null)

    fun warn(comp: String, event: String, vararg fields: Pair<String, Any?>, error: Throwable? = null) =
        add(Level.WARN, comp, event, fields, error)

    fun error(comp: String, event: String, vararg fields: Pair<String, Any?>, error: Throwable? = null) =
        add(Level.ERROR, comp, event, fields, error)

    /** Writes an uncaught exception at once, then hands it to the handler that was there before. */
    fun installCrashHandler() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                crash(thread.name, error)
            } catch (_: Throwable) {
                // The crash itself matters more than its record.
            } finally {
                before?.uncaughtException(thread, error)
            }
        }
    }

    /** Reports the exits of [source] that happened since the run before this one began. */
    fun reportPreviousExits(source: () -> List<Exit>) {
        if (!enabled) return
        offer(Runnable {
            val since = previousStartMs ?: return@Runnable
            source().filter { it.atMs >= since }.sortedBy { it.atMs }.forEach {
                val fields = listOf(
                    "reason" to it.reason, "at" to TIME.format(Instant.ofEpochMilli(it.atMs)), "status" to it.status,
                    "importance" to it.importance, "pss_kb" to it.pssKb, "rss_kb" to it.rssKb, "detail" to it.detail,
                )
                write(entry(if (it.failed) Level.ERROR else Level.INFO, "run", "run.previous_exit", fields, null))
            }
        })
    }

    /** Waits until everything logged so far is in the file; false after [timeoutMs]. */
    fun flush(timeoutMs: Long = 1000): Boolean {
        if (worker == null) return true
        val done = CountDownLatch(1)
        return try {
            queue.offer(done, timeoutMs, TimeUnit.MILLISECONDS) && done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** Copies the whole log, oldest lines first. Unlike logging it throws, so that the person learns of a failure. */
    fun writeTo(out: OutputStream) {
        flush()
        lock.lock()
        try {
            val dir = folder() ?: return
            logFiles(dir).asReversed().filter { it.isFile }.forEach { file -> file.inputStream().use { it.copyTo(out) } }
        } finally {
            lock.unlock()
        }
    }

    /** Deletes the log. The two switches stay as they are. */
    fun clear() = guarded {
        forgetPending()
        folder()?.let { dir -> logFiles(dir).forEach { it.delete() } }
        headerDue = true
        lastKey = null
        repeats = 0
    }

    private fun add(level: Level, comp: String, event: String, fields: Array<out Pair<String, Any?>>, error: Throwable?) {
        if (!on) return
        // Values are fixed now: the caller may change an object before the writer gets to it.
        val kept = fields.map { (name, value) ->
            name to when (value) {
                null, is String, is Number, is Boolean -> value
                else -> runCatching { value.toString() }.getOrDefault("?")
            }
        }
        val entry = entry(level, comp, event, kept, error)
        if (level == Level.DEBUG) {
            synchronized(ring) {
                ring.addLast(entry)
                while (ring.size > ringSize) ring.removeFirst()
            }
        } else {
            offer(entry)
        }
    }

    private fun entry(level: Level, comp: String, event: String, fields: List<Pair<String, Any?>>, error: Throwable?) =
        Entry(clock(), (System.nanoTime() - born) / 1_000_000, level, comp, event, fields, error)

    private fun offer(item: Any) {
        if (worker == null) startWorker()
        if (!queue.offer(item)) dropped.incrementAndGet()
    }

    @Synchronized
    private fun startWorker() {
        if (worker != null) return
        worker = Thread {
            while (true) {
                try {
                    handle(queue.take())
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Exception) {
                    // A broken disk or value must not end the writer.
                }
            }
        }.apply {
            name = "debuglog"
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    private fun handle(item: Any) {
        lock.lock()
        try {
            when (item) {
                is Entry -> write(item)
                is Runnable -> {
                    open()
                    item.run()
                }
                is CountDownLatch -> {
                    writeRepeats()
                    item.countDown()
                }
            }
            val lost = dropped.getAndSet(0)
            if (lost > 0) write(entry(Level.WARN, "log", "log.dropped", listOf("count" to lost), null))
        } finally {
            lock.unlock()
        }
    }

    private fun crash(thread: String, error: Throwable) {
        if (!on) return
        // A writer stuck on the storage must not keep the app from ending.
        if (!lock.tryLock(500, TimeUnit.MILLISECONDS)) return
        try {
            while (true) {
                when (val item = queue.poll() ?: break) {
                    is Entry -> write(item)
                    is CountDownLatch -> item.countDown()
                }
            }
            write(entry(Level.FATAL, "run", "crash", listOf("thread" to thread), error))
        } finally {
            lock.unlock()
        }
    }

    private fun write(entry: Entry) {
        if (!on || !open()) return
        if (entry.level >= Level.ERROR) {
            val past = synchronized(ring) { ring.toList().also { ring.clear() } }
            past.forEach { append(line(it)) }
        }
        // The same line again and again becomes one line and a count.
        val key = if (entry.error == null) listOf(entry.level, entry.comp, entry.event, entry.fields) else null
        if (key != null && key == lastKey) {
            repeats++
            return
        }
        writeRepeats()
        lastKey = key
        append(line(entry))
    }

    private fun writeRepeats() {
        if (repeats == 0 || !on || !open()) return
        val count = repeats
        repeats = 0
        append(line(entry(Level.INFO, "log", "log.repeated", listOf("count" to count), null)))
    }

    /** True when there is a place to write to; the first time it takes note of the run before. */
    private fun open(): Boolean {
        val dir = folder() ?: return false
        if (opened) return true
        if (!dir.isDirectory && !dir.mkdirs()) return false
        ownerOnly(dir, directory = true)
        val marker = File(dir, "run")
        previousStartMs = runCatching { marker.readText().substringAfter(' ').trim().toLong() }.getOrNull()
        runCatching { marker.writeText("$run ${clock()}") }
        val current = File(dir, CURRENT)
        fileStartedMs = runCatching {
            val first = current.bufferedReader().use { it.readLine() }
            Instant.parse(first.substringAfter("\"ts\":\"").substringBefore('"')).toEpochMilli()
        }.getOrDefault(clock())
        opened = true
        prune(dir)
        return true
    }

    private fun append(line: String) {
        val dir = folder() ?: return
        try {
            if (!dir.isDirectory && !dir.mkdirs()) return
            val current = File(dir, CURRENT)
            val bytes = (line + "\n").toByteArray()
            // Each file covers a fifth of the age limit, so that old lines can go with their file.
            if (current.length() > 0 &&
                (current.length() + bytes.size > maxFileBytes || clock() - fileStartedMs > maxAgeMs / maxFiles)
            ) {
                rotate(dir)
            }
            val fresh = current.length() == 0L
            if (fresh) fileStartedMs = clock()
            val head = if (fresh || headerDue) (headerLine() + "\n").toByteArray() else ByteArray(0)
            FileOutputStream(current, true).use { it.write(head + bytes) }
            if (fresh) ownerOnly(current, directory = false)
            headerDue = false
        } catch (_: Exception) {
            // Full or broken storage: the app goes on, the line is lost.
        }
    }

    private fun rotate(dir: File) {
        val files = logFiles(dir)
        files.last().delete()
        for (i in files.size - 2 downTo 0) if (files[i].exists()) files[i].renameTo(files[i + 1])
        prune(dir)
    }

    private fun prune(dir: File) {
        val oldest = clock() - (maxAgeMs - maxAgeMs / maxFiles)
        logFiles(dir).forEach { if (it.isFile && it.lastModified() < oldest) it.delete() }
    }

    /** Newest first. */
    private fun logFiles(dir: File) = listOf(File(dir, CURRENT)) + (1 until maxFiles).map { File(dir, "debug.$it.jsonl") }

    private fun headerLine(): String {
        val facts = runCatching { header() }.getOrDefault(emptyList())
        val fields = facts + listOf("redacted" to hide)
        return line(entry(Level.INFO, "run", "run.header", fields, null), trusted = true)
    }

    private fun line(entry: Entry, trusted: Boolean = false): String = buildString {
        append("{\"ts\":\"").append(TIME.format(Instant.ofEpochMilli(entry.ts))).append('"')
        append(",\"mono_ms\":").append(entry.mono)
        put("sev", entry.level.name)
        put("comp", clean(entry.comp))
        put("event", clean(entry.event))
        put("run", run)
        for ((name, value) in entry.fields) {
            val written = when {
                value == null -> null
                SECRET_NAME.containsMatchIn(name) -> SECRET
                hide && !trusted && name !in allowed -> HIDDEN
                value is String -> clean(value)
                else -> value
            }
            put(if (name in RESERVED) "f_$name" else name, written)
        }
        entry.error?.let { put("stack", trace(it)) }
        append('}')
    }

    private fun StringBuilder.put(name: String, value: Any?) {
        append(',').appendJson(name).append(':')
        when {
            value == null -> append("null")
            value is Boolean -> append(value)
            value is Int || value is Long -> append(value)
            value is Number && value.toDouble().isFinite() -> append(value)
            else -> appendJson(value.toString())
        }
    }

    private fun StringBuilder.appendJson(text: String): StringBuilder {
        append('"')
        for (c in text) {
            when {
                c == '"' || c == '\\' -> append('\\').append(c)
                c == '\n' -> append("\\n")
                c == '\t' -> append("\\t")
                c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
        }
        return append('"')
    }

    /** Class names and places; messages are free text and appear without redaction only. */
    private fun trace(error: Throwable): String = buildString {
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < 5) {
            if (depth > 0) append("caused by: ")
            append(cause.javaClass.name)
            if (!hide) cause.message?.let { append(": ").append(clean(it)) }
            append('\n')
            cause.stackTrace.take(30).forEach { append("  at ").append(it).append('\n') }
            cause = cause.cause
            depth++
        }
    }.take(MAX_STACK)

    private fun clean(text: String): String {
        var out = text.take(MAX_TEXT)
        for ((pattern, replacement) in SECRETS) out = pattern.replace(out, replacement)
        if (!hide) return out
        out = URL.replace(out) { "${it.groupValues[1]}://${alias(it.groupValues[2])}" }
        out = MAIL.replace(out, "(mail)")
        out = MAC.replace(out, "(mac)")
        out = IP.replace(out) { alias(it.value) }
        out = APP_PATH.replace(out, "~")
        out = SHARED_PATH.replace(out, "(path)")
        return NUMBER.replace(out, "(number)")
    }

    /** The same host keeps its name within a run. */
    private fun alias(host: String): String = synchronized(hosts) { hosts.getOrPut(host) { "host-${hosts.size + 1}" } }

    private fun folder(): File? {
        folder?.let { return it }
        val dir = runCatching(directory).getOrNull() ?: return null
        on = !File(dir, "off").exists()
        hide = !File(dir, "plain").exists()
        folder = dir
        return dir
    }

    private fun mark(name: String, set: Boolean) {
        val dir = folder() ?: return
        dir.mkdirs()
        val file = File(dir, name)
        if (set) file.createNewFile() else file.delete()
    }

    private fun forgetPending() {
        synchronized(ring) { ring.clear() }
        // Waiting flushes stay, everything else goes.
        queue.removeIf { it !is CountDownLatch }
    }

    private fun guarded(block: () -> Unit) {
        lock.lock()
        try {
            block()
        } catch (_: Exception) {
            // As with writing: the log never breaks the app.
        } finally {
            lock.unlock()
        }
    }

    private fun ownerOnly(file: File, directory: Boolean) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
        if (directory) file.setExecutable(true, true)
    }

    private companion object {
        const val CURRENT = "debug.jsonl"
        const val SECRET = "***"
        const val HIDDEN = "(hidden)"
        const val MAX_TEXT = 4000
        const val MAX_STACK = 8000
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
        val RESERVED = setOf("ts", "mono_ms", "sev", "comp", "event", "run", "stack")

        /** Fields the log itself writes; they never hold private data. */
        val OWN_FIELDS = setOf("reason", "at", "status", "importance", "pss_kb", "rss_kb", "count", "thread")

        private const val WORDS = "pass(?:word|wd|phrase)?|pwd|secret|token|api[_-]?key|access[_-]?key|private[_-]?key|" +
            "credentials?|cookie|session(?:[_-]?id)?|authorization|auth|psk|pin|key"
        val SECRET_NAME = Regex("(?i)pass|pwd|secret|token|key|auth|cookie|session|credential|psk|(^|_)pin($|_)")
        val SECRETS: List<Pair<Regex, String>> = listOf(
            Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)") to SECRET,
            Regex("(?i)\\b(bearer|basic|token)\\s+[A-Za-z0-9._~+/=%-]{6,}") to "$1 $SECRET",
            Regex("\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*") to SECRET,
            Regex("\\b(gh[pousr]_|github_pat_|glpat-|sk-|xox[abpr]-|AKIA|AIza)[A-Za-z0-9_-]{8,}") to SECRET,
            // User and password in front of a host, also an unencoded password with a slash in it.
            Regex("(?i)\\b([a-z][a-z0-9+.-]*://)(?:[^/\\s\"'@]+@|[^/\\s\"'@:]*:(?!\\d+/)[^\\s\"'@]*@)") to "$1$SECRET@",
            Regex("(?i)($WORDS)(\\\\?[\"']?\\s*[=:]\\s*\\\\?[\"']?)(?!\\*\\*\\*)[^\\s\"'&,;}\\\\]+") to "$1$2$SECRET",
        )
        val URL = Regex("(?i)\\b([a-z][a-z0-9+.-]*)://([^/\\s\"'?#]*)[^\\s\"']*")
        val MAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        val MAC = Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b")
        val IP = Regex(
            "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b|\\b(?:[0-9a-fA-F]{1,4}:){4,7}[0-9a-fA-F]{1,4}\\b|" +
                "\\b(?:[0-9a-fA-F]{1,4}:){1,6}:(?:[0-9a-fA-F]{1,4}\\b)?",
        )
        val APP_PATH = Regex("/data/(?:data|user(?:_de)?/\\d+)/[A-Za-z0-9._]+")
        val SHARED_PATH = Regex("(?:/storage/|/sdcard/|content://|file://)[^\"'\\n:]*")
        val NUMBER = Regex("\\+?\\b\\d{7,}\\b")
    }
}

/** What the log needs from Android. No permission and no library. */
object DebugLogAndroid {
    /** The log in the storage that no backup copies; nothing is written before the first unlock. */
    fun create(context: Context, allowed: Set<String>): DebugLog {
        val app = context.applicationContext ?: context
        return DebugLog(
            directory = {
                if (app.getSystemService(UserManager::class.java)?.isUserUnlocked == false) null
                else File(app.noBackupFilesDir, "debuglog")
            },
            allowed = allowed,
            header = {
                val info = app.packageManager.getPackageInfo(app.packageName, 0)
                listOf(
                    "app" to app.packageName, "version" to info.versionName, "build" to info.longVersionCode,
                    "android" to Build.VERSION.RELEASE, "sdk" to Build.VERSION.SDK_INT,
                    "os_build" to Build.DISPLAY, "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                )
            },
        )
    }

    /** Call once at the start of the process: crashes are written, and how the run before ended. */
    fun start(context: Context, log: DebugLog) {
        log.installCrashHandler()
        val app = context.applicationContext ?: context
        log.reportPreviousExits { exits(app) }
    }

    // The check stays for apps with an older minSdk, which copy this file unchanged.
    @Suppress("ObsoleteSdkInt")
    private fun exits(context: Context): List<DebugLog.Exit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return manager.getHistoricalProcessExitReasons(null, 0, 8).map {
            val (name, failed) = when (it.reason) {
                ApplicationExitInfo.REASON_CRASH -> "crash" to true
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash" to true
                ApplicationExitInfo.REASON_ANR -> "anr" to true
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "start_failed" to true
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resources" to true
                ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory" to false
                ApplicationExitInfo.REASON_SIGNALED -> "signal" to false
                ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested" to false
                ApplicationExitInfo.REASON_EXIT_SELF -> "exit" to false
                else -> "other_${it.reason}" to false
            }
            DebugLog.Exit(name, failed, it.timestamp, it.status, it.importance, it.pss, it.rss, it.description)
        }
    }
}
