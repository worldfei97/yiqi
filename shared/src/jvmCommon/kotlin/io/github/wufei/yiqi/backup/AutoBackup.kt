@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.db.Db
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 自动本地备份管理器（Android / Windows 共用）：
 * - 按时间间隔（默认 24 小时）将完整 ZIP 备份原子写入本地目录；
 * - 滚动保留最近 maxKeep 份（默认 7 份），自动清理过期自动备份；
 * - 导入 / 恢复前的安全副本也写入同一目录并参与滚动清理，
 *   长期操作不会在应用目录里无限累积；
 * - 仅操作受管前缀文件，绝不误删用户手动备份。
 */
object AutoBackup {
    const val PREFIX = "yiqi-auto-"
    const val SUFFIX = ".zip"
    const val DEFAULT_MAX_KEEP = 7
    const val DEFAULT_INTERVAL_MS = 24L * 60 * 60 * 1000

    /** 安全副本前缀：与自动备份同目录，但语义上标记操作发生前的完整快照。 */
    private val SAFETY_PREFIXES = listOf("pre-import-", "pre-restore-", "pre-sync-")
    private val TIMESTAMP = Regex("(\\d{8}-\\d{6})")

    fun fileName(nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String =
        PREFIX + timestamp(nowMillis, zone) + SUFFIX

    /** 导入 / 恢复前的安全副本文件名，例如 `pre-import-20261127-093000.zip`。 */
    fun safetyFileName(
        nowMillis: Long,
        kind: String,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): String = kind.trim().trim('-') + "-" + timestamp(nowMillis, zone) + SUFFIX

    /** 是否为本模块管理的备份/安全副本（不含用户手动导出的 `yiqi-backup-*.zip`）。 */
    fun isManaged(file: File): Boolean =
        file.isFile && file.name.endsWith(SUFFIX) &&
            (file.name.startsWith(PREFIX) || SAFETY_PREFIXES.any { file.name.startsWith(it) })

    /** 列出目录内全部受管备份，按时间倒序（最新在前）。 */
    fun list(backupDir: File): List<File> {
        if (!backupDir.isDirectory) return emptyList()
        return backupDir.listFiles { f -> isManaged(f) }
            ?.sortedWith(
                compareByDescending<File> { timestampOf(it.name) }
                    .thenByDescending { it.lastModified() }
                    .thenByDescending { it.name },
            )
            ?: emptyList()
    }

    /** 备份列表中的可读名称（区分自动备份与导入/恢复/同步前安全副本）。 */
    fun displayName(file: File): String {
        val stem = file.name.removeSuffix(SUFFIX)
        val stamp = TIMESTAMP.find(stem)?.groupValues?.get(1).orEmpty()
        val label = when {
            stem.startsWith("pre-import-") -> "导入前安全副本"
            stem.startsWith("pre-restore-") -> "恢复前安全副本"
            stem.startsWith("pre-sync-") -> "同步前安全副本"
            else -> "自动备份"
        }
        return if (stamp.isEmpty()) stem else "$label · $stamp"
    }

    /** 仅当距上次自动备份已超过 intervalMs 且库内存在任务、记事、想法或习惯时执行一次备份。 */
    fun runIfDue(
        backupDir: File,
        db: Db,
        nowMillis: Long,
        lastBackupMillis: Long,
        intervalMs: Long = DEFAULT_INTERVAL_MS,
        maxKeep: Int = DEFAULT_MAX_KEEP,
        settings: JsonObject? = null,
        mediaLoader: (String) -> ByteArray? = { null },
    ): File? {
        if (lastBackupMillis > 0L && nowMillis - lastBackupMillis < intervalMs) return null
        val hasTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList().any { it.deleted == 0L }
        val hasNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList().any { it.deleted == 0L }
        val hasIdeas = db.yiqi.ideasQueries.countAliveIdeas().executeAsOne() > 0L
        val hasHabits = db.yiqi.habitsQueries.countAliveHabits().executeAsOne() > 0L
        if (!hasTasks && !hasNotes && !hasIdeas && !hasHabits) return null
        return runNow(backupDir, db, nowMillis, maxKeep, settings, mediaLoader)
    }

    /** 立即执行一次本地自动备份，原子落盘后滚动清理旧副本。 */
    fun runNow(
        backupDir: File,
        db: Db,
        nowMillis: Long,
        maxKeep: Int = DEFAULT_MAX_KEEP,
        settings: JsonObject? = null,
        mediaLoader: (String) -> ByteArray? = { null },
    ): File {
        val target = writeAtomic(
            backupDir = backupDir,
            baseName = fileName(nowMillis),
            db = db,
            settings = settings,
            mediaLoader = mediaLoader,
        )
        prune(backupDir, maxKeep)
        return target
    }

    /**
     * 写入一份操作前安全副本（导入 / 恢复），并参与同一套滚动清理。
     * 调用方只需提供目标目录与完整备份所需的数据，不再各自散落在应用根目录。
     */
    fun writeSafetyCopy(
        backupDir: File,
        db: Db,
        nowMillis: Long,
        kind: String,
        maxKeep: Int = DEFAULT_MAX_KEEP,
        settings: JsonObject? = null,
        mediaLoader: (String) -> ByteArray? = { null },
    ): File {
        val target = writeAtomic(
            backupDir = backupDir,
            baseName = safetyFileName(nowMillis, kind),
            db = db,
            settings = settings,
            mediaLoader = mediaLoader,
        )
        prune(backupDir, maxKeep)
        return target
    }

    /** 滚动保留最新 maxKeep 份受管备份（含安全副本），返回本次删除的文件数。 */
    fun prune(backupDir: File, maxKeep: Int = DEFAULT_MAX_KEEP): Int {
        val keep = maxKeep.coerceAtLeast(1)
        val files = list(backupDir)
        if (files.size <= keep) return 0
        var removed = 0
        for (old in files.drop(keep)) {
            if (old.delete()) removed++
        }
        return removed
    }

    private fun writeAtomic(
        backupDir: File,
        baseName: String,
        db: Db,
        settings: JsonObject?,
        mediaLoader: (String) -> ByteArray?,
    ): File {
        if (!backupDir.exists() && !backupDir.mkdirs()) {
            throw IOException("无法创建备份目录：${backupDir.absolutePath}")
        }
        val targetName = uniqueName(backupDir, baseName)
        val target = File(backupDir, targetName)
        val tmp = File(backupDir, "$targetName.tmp")
        try {
            tmp.outputStream().use { out ->
                Backup.exportTo(out, db, settings, mediaLoader = mediaLoader)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        return target
    }

    private fun timestamp(nowMillis: Long, zone: TimeZone): String {
        val t = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        return "%04d%02d%02d-%02d%02d%02d".format(
            t.year, t.month.number, t.day, t.hour, t.minute, t.second,
        )
    }

    private fun timestampOf(name: String): String =
        TIMESTAMP.find(name)?.groupValues?.get(1).orEmpty()

    private fun uniqueName(dir: File, baseName: String): String {
        if (!File(dir, baseName).exists()) return baseName
        val stem = baseName.removeSuffix(SUFFIX)
        var i = 1
        while (true) {
            val candidate = "$stem-$i$SUFFIX"
            if (!File(dir, candidate).exists()) return candidate
            i++
        }
    }
}
