@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.e2e

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.YiqiDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.ExperimentalTime

internal object E2ETestSupport {

    const val DAY_MS = 24L * 60L * 60L * 1000L
    const val HOUR_MS = 60L * 60L * 1000L
    const val MIN_MS = 60L * 1000L

    val SHANGHAI: TimeZone = TimeZone.of("Asia/Shanghai")
    val UTC: TimeZone = TimeZone.UTC

    /** 2026-11-25 09:00:00 Asia/Shanghai (Wednesday). */
    val FIXED_NOW: Long = millisAt(2026, 11, 25, 9, 0, SHANGHAI)

    fun millisAt(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
        zone: TimeZone = SHANGHAI,
    ): Long = LocalDateTime(year, month, day, hour, minute, 0)
        .toInstant(zone)
        .toEpochMilliseconds()

    fun ymd(date: LocalDate): Long =
        (date.year * 10000 + date.monthNumber * 100 + date.dayOfMonth).toLong()

    /**
     * Runs [block] with an isolated directory under `build/e2e-tmp` (avoiding OS temp dirs)
     * and guarantees recursive cleanup in `finally`.
     */
    fun withTempDir(prefix: String = "e2e-", block: (File) -> Unit) {
        val base = File("build/e2e-tmp").apply { mkdirs() }
        val dir = Files.createTempDirectory(base.toPath(), prefix).toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    fun openRawFileDriver(dbFile: File): JdbcSqliteDriver {
        dbFile.parentFile?.mkdirs()
        return JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
    }

    fun fileDb(
        dir: File,
        name: String = "yiqi.db",
        nowMillis: Long = FIXED_NOW,
        runDataMigration: Boolean = true,
    ): Db {
        val driver = openRawFileDriver(File(dir, name))
        return try {
            SchemaMigrations.openAndMigrate(driver, nowMillis, runDataMigration)
        } catch (t: Throwable) {
            runCatching { driver.close() }
            throw t
        }
    }

    fun reopenFileDb(
        dir: File,
        name: String = "yiqi.db",
        nowMillis: Long = FIXED_NOW,
        runDataMigration: Boolean = true,
    ): Db = fileDb(dir, name, nowMillis, runDataMigration)

    inline fun <T> useFileDb(
        dir: File,
        name: String = "yiqi.db",
        nowMillis: Long = FIXED_NOW,
        runDataMigration: Boolean = true,
        block: (Db) -> T,
    ): T {
        val db = fileDb(dir, name, nowMillis, runDataMigration)
        return try {
            block(db)
        } finally {
            db.driver.close()
        }
    }

    /**
     * Seeds a legacy v0.1/v0.2 schema at [targetSchemaVersion] (1..4) and writes
     * `PRAGMA user_version = reportedUserVersion` (e.g. `4` for Android v0.2, `0` for legacy Desktop).
     */
    fun seedLegacyV02Schema(
        driver: JdbcSqliteDriver,
        targetSchemaVersion: Long = 4L,
        reportedUserVersion: Long = targetSchemaVersion,
    ) {
        require(targetSchemaVersion in 1L..4L) { "targetSchemaVersion must be 1..4" }
        val v1Ddl = listOf(
            "CREATE TABLE lists (_id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, color INTEGER NOT NULL, icon INTEGER NOT NULL DEFAULT 0, grp TEXT NOT NULL DEFAULT '', sort INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, default_kind INTEGER NOT NULL DEFAULT 0, uuid TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_lists ON lists(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE series (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, note TEXT NOT NULL, priority INTEGER NOT NULL, private INTEGER NOT NULL, start INTEGER NOT NULL, frequency INTEGER NOT NULL, interval INTEGER NOT NULL, until_time INTEGER, zone TEXT NOT NULL, notify INTEGER NOT NULL, cursor INTEGER NOT NULL DEFAULT 0, list_id INTEGER, minutes TEXT NOT NULL DEFAULT '', uuid TEXT, deleted INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_series ON series(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE tasks (_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, due INTEGER, remind INTEGER, note TEXT NOT NULL DEFAULT '', priority INTEGER NOT NULL DEFAULT 0, private INTEGER NOT NULL DEFAULT 0, series INTEGER, slot INTEGER, completed INTEGER, list_id INTEGER, \"end\" INTEGER, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX task_occurrence ON tasks(series, slot)",
            "CREATE UNIQUE INDEX sync_uuid_tasks ON tasks(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE reminders (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, minutes INTEGER NOT NULL, snooze INTEGER, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_reminders ON reminders(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE subs (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX sync_uuid_subs ON subs(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE tags (_id INTEGER PRIMARY KEY AUTOINCREMENT, task INTEGER NOT NULL, tag TEXT NOT NULL, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE UNIQUE INDEX tag_once ON tags(task, tag)",
            "CREATE UNIQUE INDEX sync_uuid_tags ON tags(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE notes (_id INTEGER PRIMARY KEY AUTOINCREMENT, list_id INTEGER, title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', url TEXT, created INTEGER NOT NULL, updated INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX notes_list ON notes(list_id)",
            "CREATE INDEX notes_updated ON notes(updated)",
            "CREATE UNIQUE INDEX sync_uuid_notes ON notes(uuid) WHERE uuid IS NOT NULL",
            "CREATE TABLE attachments (_id INTEGER PRIMARY KEY AUTOINCREMENT, note INTEGER NOT NULL, path TEXT NOT NULL, mime TEXT NOT NULL, size INTEGER NOT NULL DEFAULT 0, duration INTEGER NOT NULL DEFAULT 0, sort INTEGER NOT NULL DEFAULT 0, uuid TEXT, updated_at INTEGER NOT NULL DEFAULT 0)",
            "CREATE INDEX attachments_note ON attachments(note)",
            "CREATE UNIQUE INDEX sync_uuid_attachments ON attachments(uuid) WHERE uuid IS NOT NULL",
        )
        v1Ddl.forEach { driver.execute(null, it, 0, null) }
        if (targetSchemaVersion > 1L) {
            YiqiDatabase.Schema.migrate(driver, 1L, targetSchemaVersion).value
        }
        SchemaMigrations.writeUserVersion(driver, reportedUserVersion)
    }

    data class WavHeader(
        val riffId: String,
        val chunkSize: Int,
        val waveId: String,
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val byteRate: Int,
        val blockAlign: Int,
        val bitsPerSample: Int,
        val dataBytes: Int,
    )

    /** Generates a valid RIFF/WAVE 16kHz 16-bit mono PCM byte array. */
    fun createWavBytes(
        durationMs: Int = 500,
        sampleRate: Int = 16000,
        freqHz: Int = 440,
    ): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val sampleCount = (sampleRate * durationMs) / 1000
        val dataSize = sampleCount * channels * (bitsPerSample / 8)
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val totalSize = 44 + dataSize

        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(StandardCharsets.US_ASCII))
        buf.put("fmt ".toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(16) // PCM fmt chunk size
        buf.putShort(1.toShort()) // PCM = 1
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bitsPerSample.toShort())
        buf.put("data".toByteArray(StandardCharsets.US_ASCII))
        buf.putInt(dataSize)
        for (i in 0 until sampleCount) {
            val angle = 2.0 * PI * freqHz * i / sampleRate
            val sample = (sin(angle) * 12000.0).toInt().toShort()
            buf.putShort(sample)
        }
        return buf.array()
    }

    fun parseWavHeader(bytes: ByteArray): WavHeader {
        require(bytes.size >= 44) { "WAV shorter than 44 bytes" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = ByteArray(4).also { buf.get(it) }.toString(StandardCharsets.US_ASCII)
        val chunkSize = buf.int
        val wave = ByteArray(4).also { buf.get(it) }.toString(StandardCharsets.US_ASCII)
        val fmt = ByteArray(4).also { buf.get(it) }.toString(StandardCharsets.US_ASCII)
        require(fmt == "fmt ") { "Unexpected fmt chunk: $fmt" }
        val fmtSize = buf.int
        require(fmtSize >= 16) { "Unexpected fmt size: $fmtSize" }
        val audioFormat = buf.short.toInt() and 0xFFFF
        val channels = buf.short.toInt() and 0xFFFF
        val sampleRate = buf.int
        val byteRate = buf.int
        val blockAlign = buf.short.toInt() and 0xFFFF
        val bitsPerSample = buf.short.toInt() and 0xFFFF
        if (fmtSize > 16) {
            buf.position(buf.position() + (fmtSize - 16))
        }
        val dataId = ByteArray(4).also { buf.get(it) }.toString(StandardCharsets.US_ASCII)
        require(dataId == "data") { "Expected data chunk, got $dataId" }
        val dataBytes = buf.int
        return WavHeader(
            riffId = riff,
            chunkSize = chunkSize,
            waveId = wave,
            audioFormat = audioFormat,
            channels = channels,
            sampleRate = sampleRate,
            byteRate = byteRate,
            blockAlign = blockAlign,
            bitsPerSample = bitsPerSample,
            dataBytes = dataBytes,
        )
    }

    fun createPngBytes(tag: String = "yiqi-png"): ByteArray {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        return sig + tag.toByteArray(StandardCharsets.UTF_8)
    }

    fun createM4aBytes(tag: String = "yiqi-m4a"): ByteArray {
        val header = byteArrayOf(0, 0, 0, 0x18) + "ftypM4A ".toByteArray(StandardCharsets.US_ASCII)
        return header + tag.toByteArray(StandardCharsets.UTF_8)
    }

    fun createMp4Bytes(tag: String = "yiqi-mp4"): ByteArray {
        val header = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray(StandardCharsets.US_ASCII)
        return header + tag.toByteArray(StandardCharsets.UTF_8)
    }

    fun buildZipBackup(
        dataJson: String,
        media: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            zip.putNextEntry(ZipEntry("data.json"))
            zip.write(dataJson.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
            for ((name, bytes) in media) {
                zip.putNextEntry(ZipEntry("media/$name"))
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.finish()
        }
        return out.toByteArray()
    }

    fun buildZipWithRawEntries(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            for ((entryName, bytes) in entries) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
            zip.finish()
        }
        return out.toByteArray()
    }
}
