@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.db

import io.github.wufei.yiqi.core.HabitMath
import io.github.wufei.yiqi.core.Recurrence
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * 存量数据零丢失自动归位迁移器（单事务、严格幂等）：
 * 1. 清理尚未完成的重复展开实例 `tasks(series IS NOT NULL AND done = 0)`（连同其 reminders/subs/tags）；
 * 2. 保留所有已完成的历史重复实例 `tasks(series IS NOT NULL AND done != 0)`，清空 `series`/`slot` 并补齐 `uuid`；
 * 3. 在册重复规则 `series(deleted = 0)` 自动转为 `habits`，并软删原 `series` 防止重跑；
 * 4. 无日期待办 `tasks(due IS NULL AND done = 0 AND deleted = 0 AND project_id IS NULL)`（拼入子任务）迁入 `ideas`，并物理清理源行（不污染回收站）；
 *    `preserveUndatedTasksWithSubs = true`（已升级到 v5+/v7 的重复启动路径）时，带未删子任务的任务保留，不再硬删转想法；
 * 5. 未归类闪念 `notes(list_id IS NULL AND deleted = 0)` 迁入 `ideas`，并将附件改挂 `attachments.idea`，物理清理源 `notes` 行；
 * 6. 为 10 张同步事实表统一回填缺失的 UUID。
 */
object DataMigrator {

    private const val DEFAULT_MIGRATED_HABIT_COLOR = 0xFF4778E8L

    data class Result(
        val cleanedRecurringTasks: Int = 0,
        val detachedDoneRecurringTasks: Int = 0,
        val migratedSeries: Int = 0,
        val migratedUndatedTasks: Int = 0,
        val migratedUnfiledNotes: Int = 0,
        val backfilledUuids: Int = 0,
    ) {
        val totalChanges: Int
            get() = cleanedRecurringTasks + detachedDoneRecurringTasks +
                migratedSeries + migratedUndatedTasks + migratedUnfiledNotes + backfilledUuids
    }

    fun migrate(
        db: Db,
        nowMillis: Long,
        preserveUndatedTasksWithSubs: Boolean = false,
    ): Result {
        var result = Result()
        db.yiqi.transaction {
            var cleanedRecurring = 0
            var detachedDone = 0
            var migratedSeries = 0
            var migratedTasks = 0
            var migratedNotes = 0

            val initialTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()

            // 1. 清理尚未完成的重复展开实例（无论是否软删，防止残留在列表或回收站）
            for (t in initialTasks) {
                if (t.series != null && t.done == 0L) {
                    db.yiqi.remindersQueries.deleteForTask(t._id)
                    db.yiqi.subsQueries.deleteForTask(t._id)
                    db.yiqi.tagsQueries.deleteForTask(t._id)
                    db.yiqi.tasksQueries.deleteTaskHard(t._id)
                    cleanedRecurring++
                }
            }

            // 2. 保留所有已完成的历史重复实例：摘掉 series/slot 变为普通已完成历史待办
            for (t in initialTasks) {
                if (t.series != null && t.done != 0L) {
                    val ensuredUuid = t.uuid?.takeIf { it.isNotBlank() } ?: randomUuid()
                    val ensuredUpdatedAt = if (t.updated_at > 0L) t.updated_at else (t.completed ?: nowMillis)
                    db.driver.execute(
                        identifier = null,
                        sql = "UPDATE tasks SET series = NULL, slot = NULL, uuid = ?, updated_at = ? WHERE _id = ?",
                        parameters = 3,
                        binders = {
                            bindString(0, ensuredUuid)
                            bindLong(1, ensuredUpdatedAt)
                            bindLong(2, t._id)
                        },
                    )
                    detachedDone++
                }
            }

            // 3. 在册重复规则 series(deleted = 0) -> habits
            val activeSeries = db.yiqi.seriesQueries.selectAllSeries().executeAsList().filter { it.deleted == 0L }
            for (s in activeSeries) {
                val tz = runCatching { TimeZone.of(s.zone) }.getOrElse { TimeZone.currentSystemDefault() }
                val anchor = Instant.fromEpochMilliseconds(s.start).toLocalDateTime(tz)
                val (freqType, freqValue, extraNote) = when (s.frequency) {
                    1L -> Triple(HabitMath.FreqType.DAILY.toLong(), 1L, "")
                    2L -> Triple(HabitMath.FreqType.WEEKLY_DAYS.toLong(), (1 shl anchor.date.dayOfWeek.ordinal).toLong(), "")
                    else -> Triple(HabitMath.FreqType.WEEKLY_QUOTA.toLong(), 1L, "原每月重复规则迁移")
                }

                val subLines = Recurrence.decodeSubTemplates(s.subs_json)
                    .joinToString("\n") { "- [ ] $it" }
                val description = listOf(s.note.trim(), subLines, extraNote)
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")

                val remindMinutes = (anchor.hour * 60 + anchor.minute).toLong()
                val startDate = HabitMath.toYmd(anchor.date).toLong()
                val habitUuid = randomUuid()
                val habitUpdatedAt = if (s.updated_at > 0L) s.updated_at else nowMillis

                db.yiqi.habitsQueries.insertHabit(
                    title = s.title,
                    description = description,
                    icon = 0L,
                    color = DEFAULT_MIGRATED_HABIT_COLOR,
                    period_tag = HabitMath.PeriodTag.ANY.toLong(),
                    freq_type = freqType,
                    freq_value = freqValue,
                    target_count = 1L,
                    unit = "次",
                    remind_time = remindMinutes,
                    start_date = startDate,
                    archived = 0L,
                    sort = 0L,
                    created = s.start,
                    uuid = habitUuid,
                    updated_at = habitUpdatedAt,
                )
                db.yiqi.seriesQueries.tombstoneSeries(nowMillis, nowMillis, s._id)
                migratedSeries++
            }

            // 4. 无日期待办 tasks(due IS NULL AND done = 0 AND deleted = 0 AND project_id IS NULL) -> ideas
            //    项目主任务（project_id != null）允许 due = NULL 待排期，绝不可迁入 ideas；
            //    已升级数据库（v5+/v7）重复启动时，拥有至少一条未删子任务的任务也绝不可硬删转想法，
            //    防止曾被旧版解绑或旧桌面「有子任务无日期」待办在重启时丢失多级子任务树。
            val taskIdsWithActiveSubs = if (preserveUndatedTasksWithSubs) {
                db.yiqi.subsQueries.selectAllSubs().executeAsList()
                    .asSequence()
                    .filter { it.deleted == 0L }
                    .map { it.task }
                    .toHashSet()
            } else {
                emptySet()
            }
            val protectedTaskUuids = LegacyDataGuard.protectedTaskUuids(db)
            val undatedActiveTasks = db.yiqi.tasksQueries.selectAllTasks().executeAsList()
                .filter {
                    it.due == null && it.done == 0L && it.deleted == 0L && it.series == null &&
                        it.project_id == null && it._id !in taskIdsWithActiveSubs &&
                        it.uuid !in protectedTaskUuids
                }
            for (t in undatedActiveTasks) {
                val activeSubs = db.yiqi.subsQueries.selectForTask(t._id).executeAsList()
                    .map { it.title to (it.done != 0L) }
                val body = formatSubsBody(t.note, activeSubs)
                val content = listOf(t.title.trim(), body.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                val ideaUpdatedAt = if (t.updated_at > 0L) t.updated_at else nowMillis

                db.yiqi.ideasQueries.insertIdea(
                    content = content,
                    created = t.created,
                    uuid = randomUuid(),
                    updated_at = ideaUpdatedAt,
                )
                db.yiqi.remindersQueries.deleteForTask(t._id)
                db.yiqi.subsQueries.deleteForTask(t._id)
                db.yiqi.tagsQueries.deleteForTask(t._id)
                db.yiqi.tasksQueries.deleteTaskHard(t._id)
                migratedTasks++
            }

            // 5. 未归类闪念 notes(list_id IS NULL AND deleted = 0) -> ideas + 附件改挂 idea
            val unfiledActiveNotes = db.yiqi.notesQueries.selectAllNotes().executeAsList()
                .filter { it.list_id == null && it.deleted == 0L }
            for (n in unfiledActiveNotes) {
                val title = n.title.trim()
                val body = n.body.replace("\r\n", "\n").replace("\r", "\n").trimEnd()
                val content = when {
                    title.isNotEmpty() && body.isNotBlank() -> "$title\n$body"
                    title.isNotEmpty() -> title
                    body.isNotBlank() -> body.trimStart('\n')
                    else -> ""
                }
                val ideaUuid = randomUuid()
                val ideaUpdatedAt = if (n.updated_at > 0L) n.updated_at else n.updated.takeIf { it > 0L } ?: nowMillis

                db.yiqi.ideasQueries.insertIdea(
                    content = content,
                    created = n.created,
                    uuid = ideaUuid,
                    updated_at = ideaUpdatedAt,
                )
                val newIdeaId = db.yiqi.ideasQueries.selectIdeaIdByUuid(ideaUuid).executeAsOne()
                db.yiqi.attachmentsQueries.reassignNoteToIdea(newIdeaId, nowMillis, n._id)
                db.yiqi.notesQueries.deleteNoteHard(n._id)
                migratedNotes++
            }

            // 6. 统一回填 10 张同步表缺失的 UUID
            val backfilled = SchemaMigrations.backfillUuidsInTx(db, nowMillis)

            result = Result(
                cleanedRecurringTasks = cleanedRecurring,
                detachedDoneRecurringTasks = detachedDone,
                migratedSeries = migratedSeries,
                migratedUndatedTasks = migratedTasks,
                migratedUnfiledNotes = migratedNotes,
                backfilledUuids = backfilled,
            )
        }
        return result
    }

    private fun formatSubsBody(note: String, subs: List<Pair<String, Boolean>>): String {
        val cleanNote = note.trim()
        val checklist = subs
            .mapNotNull { (title, done) ->
                val t = title.trim()
                if (t.isEmpty()) null else if (done) "- [x] $t" else "- [ ] $t"
            }
            .joinToString("\n")
        return when {
            cleanNote.isEmpty() -> checklist
            checklist.isEmpty() -> cleanNote
            else -> "$cleanNote\n\n$checklist"
        }
    }
}
