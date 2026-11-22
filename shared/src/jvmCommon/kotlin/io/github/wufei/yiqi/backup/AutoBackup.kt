package io.github.wufei.yiqi.backup

import io.github.wufei.yiqi.db.Db
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException

/**
 * 自动本地备份管理器（Android / Windows 共用）：
 * - 按时间间隔（默认 24 小时）将完整 ZIP 备份原子写入本地目录；
 * - 滚动保留最近 maxKeep 份（默认 7 份），自动清理过期自动备份；
 * - 仅操作 `yiqi-auto-*.zip` 前缀文件，绝不误删用户手动备份。
 */
object AutoBackup {
    const val PREFIX = "yiqi-auto-"
    const val SUFFIX = ".zip"
    const val DEFAULT_MAX_KEEP = 7
    const val DEFAULT_INTERVAL_MS = 24L * 60 * 60 * 1000

    fun fileName(nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): String {
        @Suppress("DEPRECATION")
        val t = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
        return PREFIX + "%04d%02d%02d-%02d%02d%02d".format(
            t.year, t.month.number, t.day, t.hour, t.minute, t.second,
        ) + SUFFIX
    }

    /** 列出目录内全部自动备份文件，按时间倒序（最新在前）。 */
    fun list(backupDir: File): List<File> {
        if (!backupDir.isDirectory) return emptyList()
        return backupDir.listFiles { f ->
            f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX)
        }?.sortedWith(compareByDescending<File> { it.name }.thenByDescending { it.lastModified() })
            ?: emptyList()
    }

    /** 仅当距上次自动备份已超过 intervalMs 且库内存在任务或记事时执行一次备份。 */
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
        if (!hasTasks && !hasNotes) return null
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
        if (!backupDir.exists() && !backupDir.mkdirs()) {
            throw IOException("无法创建自动备份目录：${backupDir.absolutePath}")
        }
        val targetName = uniqueName(backupDir, fileName(nowMillis))
        val target = File(backupDir, targetName)
        val tmp = File(backupDir, "$targetName.tmp")
        try {
            tmp.outputStream().use { out ->
                Backup.exportTo(out, db, settings, mediaLoader)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
        prune(backupDir, maxKeep)
        return target
    }

    /** 滚动保留最新 maxKeep 份自动备份，返回本次删除的文件数。 */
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
