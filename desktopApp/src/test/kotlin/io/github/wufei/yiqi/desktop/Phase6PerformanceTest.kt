@file:OptIn(ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.core.ProjectActions
import io.github.wufei.yiqi.core.ProjectMath
import io.github.wufei.yiqi.core.Reminds
import io.github.wufei.yiqi.core.TaskActions
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Projects
import io.github.wufei.yiqi.db.SchemaMigrations
import io.github.wufei.yiqi.db.Subs
import io.github.wufei.yiqi.db.Tasks
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

/**
 * Phase 6.1 性能基准与深树回归：
 * - 大规模合成数据集（50 项目 / 5,000 待办 / 20,000 级联子任务 / 500 记事 / 多媒体附件 / 500 活跃提醒 + 1,500 墓碑或失效提醒）；
 * - 500 层深嵌套子任务链全迭代路径零 StackOverflowError；
 * - DesktopDataCache 后台 preload、版本防回退与多 Db 实例隔离。
 * 所有数据库均为 Files.createTempDirectory("yiqi-p6-...") 隔离临时文件，结束即删除；
 * 绝不触碰真实 %APPDATA%\yiqi\tasks.db 或 settings.properties。
 */
class Phase6PerformanceTest {

    private val zone = TimeZone.of("Asia/Shanghai")
    private val now = 1_800_000_000_000L

    private fun fmt(ms: Double): String = String.format("%.3f", ms)

    private fun <T> measure(block: () -> T): Pair<T, Double> {
        val start = System.nanoTime()
        val value = block()
        val ms = (System.nanoTime() - start) / 1_000_000.0
        return value to ms
    }

    private fun assertFiniteNonNegative(layout: GraphLayoutResult, label: String) {
        assertTrue(layout.canvasWidth.isFinite() && layout.canvasWidth > 0f, "$label canvasWidth")
        assertTrue(layout.canvasHeight.isFinite() && layout.canvasHeight > 0f, "$label canvasHeight")
        for (n in layout.nodes) {
            assertTrue(n.x.isFinite() && n.y.isFinite(), "$label node ${n.id} NaN/Inf")
            assertTrue(n.x >= 0f && n.y >= 0f, "$label node ${n.id} negative coord (${n.x},${n.y})")
            assertTrue(n.width.isFinite() && n.height.isFinite() && n.width > 0f && n.height > 0f, "$label node ${n.id} size")
        }
        for (e in layout.edges) {
            val coords = listOf(e.x1, e.y1, e.cx1, e.cy1, e.cx2, e.cy2, e.x2, e.y2)
            assertTrue(coords.all { it.isFinite() }, "$label edge ${e.fromId}->${e.toId} NaN/Inf")
            assertTrue(coords.all { it >= 0f }, "$label edge ${e.fromId}->${e.toId} negative coord")
        }
    }

    // ------------------------------------------------------------------
    // 测试 1：6.1 大规模合成数据集性能基准
    // ------------------------------------------------------------------

    @Test
    fun `大规模合成数据集性能基准冷缓存项目切换详情搜索批量编辑与提醒巡检达标`() {
        val dir = Files.createTempDirectory("yiqi-p6-perf-").toFile()
        val driver = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "perf.db").absolutePath)
        try {
            val database = SchemaMigrations.openAndMigrate(driver, now, runDataMigration = true)
            val projectIds = LongArray(50)
            val taskIds = LongArray(5000)
            val activeReminderTaskIds = HashSet<Long>()
            val mediaDir = File(dir, "media").apply { mkdirs() }
            val imgBytes = "png-perf-image".toByteArray()
            val audioBytes = "m4a-perf-audio".toByteArray()
            val videoBytes = "mp4-perf-video".toByteArray()
            File(mediaDir, "perf.png").writeBytes(imgBytes)
            File(mediaDir, "perf.m4a").writeBytes(audioBytes)
            File(mediaDir, "perf.mp4").writeBytes(videoBytes)

            database.yiqi.transaction {
                database.yiqi.listsQueries.insertList("性能资料", 1L, 0L, 2L, "list-perf", now)
                val listId = database.yiqi.listsQueries.selectListIdByUuid("list-perf").executeAsOne()
                for (p in 0 until 50) {
                    database.yiqi.projectsQueries.insertProject(
                        title = "性能项目-$p",
                        description = if (p % 10 == 0) "性能基准项目描述" else "合成项目",
                        color = 0xFF4477AA + p,
                        icon = 0L,
                        target_date = null,
                        status = ProjectMath.ProjectStatus.ACTIVE,
                        pin = 0L,
                        sort = p.toLong(),
                        created = now,
                        uuid = "p-perf-$p",
                        updated_at = now,
                    )
                    projectIds[p] = database.yiqi.projectsQueries.selectProjectIdByUuid("p-perf-$p").executeAsOne()
                }
                for (ti in 0 until 5000) {
                    val projectId = projectIds[ti % 50]
                    val title = if (ti % 100 == 0 || ti % 251 == 0) "性能基准任务-$ti" else "合成任务-$ti"
                    val due = when {
                        ti < 1500 -> now + 3_600_000L
                        ti % 3 == 0 -> null
                        else -> now + 3_600_000L + ti * 1000L
                    }
                    val priority = when (ti % 3) {
                        0 -> 3L
                        1 -> 2L
                        else -> 0L
                    }
                    database.yiqi.tasksQueries.insertProjectTask(
                        title = title,
                        note = "合成备注-$ti",
                        priority = priority,
                        created = now,
                        due = due,
                        end = null,
                        project_id = projectId,
                        sort = ti.toLong(),
                        uuid = "t-perf-$ti",
                        updated_at = now,
                    )
                    val taskId = database.yiqi.tasksQueries.selectTaskIdByUuid("t-perf-$ti").executeAsOne()
                    taskIds[ti] = taskId
                    if (ti in 500 until 1000) {
                        database.yiqi.tasksQueries.markCompleted(now, now, taskId)
                    }
                }
                for (ti in 0 until 5000) {
                    val taskId = taskIds[ti]
                    var parentId: Long? = null
                    for (level in 1..4) {
                        val title = if (ti % 97 == 0 && level == 3) "性能基准子任务-$ti-$level" else "子任务-$ti-$level"
                        database.yiqi.subsQueries.insertSubTree(
                            task = taskId,
                            parent_id = parentId,
                            title = title,
                            done = if (level == 4) 1L else 0L,
                            priority = when (level % 3) {
                                0 -> 3L
                                1 -> 2L
                                else -> 0L
                            },
                            sort = level.toLong(),
                            deleted = 0L,
                            uuid = "s-perf-$ti-$level",
                            updated_at = now,
                        )
                        val sid = database.yiqi.subsQueries.selectSubIdByUuid("s-perf-$ti-$level").executeAsOne()
                        parentId = sid
                    }
                }
                for (ni in 0 until 500) {
                    val title = if (ni % 50 == 0) "性能基准记事-$ni" else "合成记事-$ni"
                    val body = if (ni % 70 == 0) "正文包含性能基准检索关键词" else "普通正文-$ni"
                    database.yiqi.notesQueries.insertNote(listId, title, body, null, now, now, "n-perf-$ni", now)
                }
                val note0 = database.yiqi.notesQueries.selectNoteIdByUuid("n-perf-0").executeAsOne()
                database.yiqi.attachmentsQueries.insertNoteAttachment(
                    note0, "perf.png", "image/png", imgBytes.size.toLong(), 0L, 0L,
                    NoteUtils.sha256(imgBytes), "att-perf-img", now,
                )
                database.yiqi.attachmentsQueries.insertNoteAttachment(
                    note0, "perf.m4a", "audio/mp4", audioBytes.size.toLong(), 1200L, 1L,
                    NoteUtils.sha256(audioBytes), "att-perf-audio", now,
                )
                database.yiqi.attachmentsQueries.insertNoteAttachment(
                    note0, "perf.mp4", "video/mp4", videoBytes.size.toLong(), 2400L, 2L,
                    NoteUtils.sha256(videoBytes), "att-perf-video", now,
                )
                for (ti in 0 until 1500) {
                    val taskId = taskIds[ti]
                    when {
                        ti < 500 -> {
                            database.yiqi.remindersQueries.insertReminderFull(
                                taskId, if (ti % 2 == 0) 15L else 30L, null, 0L, "r-alive-$ti", now,
                            )
                            activeReminderTaskIds += taskId
                        }
                        ti < 1000 -> database.yiqi.remindersQueries.insertReminderFull(
                            taskId, 5L, null, 0L, "r-done-$ti", now,
                        )
                        else -> database.yiqi.remindersQueries.insertReminderFull(
                            taskId, 5L, null, now, "r-tombstone-$ti", now,
                        )
                    }
                }
            }

            // 轻量预热
            database.yiqi.tasksQueries.countAliveTasks().executeAsOne()
            DesktopDataCache.clear()

            val (cold, coldMs) = measure { DesktopDataCache.getOrLoad(database, 1L) }
            assertEquals(50, cold.aliveProjects.size)
            assertEquals(5000, cold.aliveTasks.size)
            assertEquals(20_000, cold.aliveSubs.size)
            assertEquals(1000, cold.remindersByTask.values.sumOf { it.size })
            val (hit, hitMs) = measure { DesktopDataCache.getOrLoad(database, 1L) }
            assertSame(cold, hit)
            assertTrue(hitMs < 5.0, "缓存命中应 < 5ms，实际 ${fmt(hitMs)}ms")

            val (summaries, switchMs) = measure {
                val list = ExplicitProjectModel.summarizeProjects(cold.allProjects, cold.aliveTasks, cold.aliveSubs, zone, now)
                val target = list.first { it.summary.project._id == projectIds[0] }
                val trees = target.allTasks.map { ms -> ProjectTaskModel.buildSubTree(target.subsByTask[ms.task._id].orEmpty()) }
                assertEquals(100, trees.size)
                list
            }
            val targetSummary = summaries.first { it.summary.project._id == projectIds[0] }
            assertEquals(100, targetSummary.allTasks.size)
            assertEquals(400, targetSummary.allTasks.sumOf { it.totalSubs })
            assertTrue(switchMs < 200.0, "项目切换构树应 < 200ms，实际 ${fmt(switchMs)}ms")

            val detailTaskId = taskIds[0]
            val (detailResult, detailMs) = measure {
                val task = database.yiqi.tasksQueries.selectTaskById(detailTaskId).executeAsOneOrNull()
                val subs = database.yiqi.subsQueries.selectForTask(detailTaskId).executeAsList()
                val reminders = Reminds.load(database, detailTaskId)
                val drafts = subs.map { s ->
                    SubDraft(
                        key = "sub-${s._id}",
                        existingId = s._id,
                        parentKey = s.parent_id?.let { "sub-$it" },
                        title = s.title,
                        done = s.done != 0L,
                        priority = s.priority,
                    )
                }
                val ordered = orderedDraftTree(drafts)
                Triple(task, reminders, ordered)
            }
            assertNotNull(detailResult.first)
            assertEquals(listOf(15), detailResult.second)
            assertEquals(4, detailResult.third.size)
            assertTrue(detailMs < 150.0, "任务详情打开应 < 150ms，实际 ${fmt(detailMs)}ms")

            val keyword = "性能基准"
            val (searchInfo, searchMs) = measure {
                val res = NoteUtils.searchAcrossDomains(database, keyword, 20)
                val matchedIds = res.tasks.map { it._id }
                val subCounts = if (matchedIds.isEmpty()) emptyMap() else {
                    database.yiqi.subsQueries.selectAliveSubsForTasks(matchedIds).executeAsList()
                        .groupBy { it.task }
                        .mapValues { (_, list) -> list.count { it.done != 0L } to list.size }
                }
                val projects = database.yiqi.projectsQueries.selectAliveProjects().executeAsList().filter { p ->
                    p.title.contains(keyword, ignoreCase = true) || p.description.contains(keyword, ignoreCase = true)
                }.let { ProjectMath.sortProjects(it) }
                Triple(res, subCounts, projects)
            }
            assertTrue(searchInfo.first.tasks.isNotEmpty(), "全局搜索应命中任务（含子任务匹配）")
            assertTrue(searchInfo.first.notes.isNotEmpty(), "全局搜索应命中记事")
            assertTrue(searchInfo.third.isNotEmpty(), "全局搜索应命中项目")
            assertTrue(searchMs < 300.0, "常规全局搜索应 < 300ms，实际 ${fmt(searchMs)}ms")

            val batchIds = (2000 until 2100).map { taskIds[it] }
            val (batchCounts, batchMs) = measure {
                val (prioUpdated, prioUndo) = TaskActions.setTasksPriority(database, batchIds, 3L, now + 1000)
                val (reschedUpdated, reschedUndo) = TaskActions.rescheduleTasksToDateWithUndo(
                    database, batchIds, LocalDate(2026, 12, 20), zone, now + 2000,
                )
                val restoredResched = TaskActions.undoBatchAction(database, reschedUndo, now + 3000)
                val restoredPrio = TaskActions.undoBatchAction(database, prioUndo, now + 4000)
                listOf(prioUpdated, reschedUpdated, restoredResched, restoredPrio)
            }
            assertEquals(listOf(100, 100, 100, 100), batchCounts)
            assertTrue(batchMs < 1500.0, "100 条批量编辑与撤销应 < 1500ms，实际 ${fmt(batchMs)}ms")

            val (activeRows, reminderMs) = measure {
                database.yiqi.remindersQueries.selectActiveRemindersWithTask().executeAsList()
            }
            assertEquals(500, activeRows.size)
            assertEquals(activeReminderTaskIds, activeRows.map { it.task }.toSet())
            assertTrue(activeRows.all { it.deleted == 0L && it.task_deleted == 0L && it.task_done == 0L && it.task_due != null })
            assertTrue(reminderMs < 50.0, "提醒巡检单 JOIN 应 < 50ms，实际 ${fmt(reminderMs)}ms")

            println("P6_PERF_DATASET projects=50 tasks=5000 subs=20000 notes=500 attachments=3 reminders_total=1500 reminders_active=500 reminders_filtered=1000")
            println("P6_PERF_MS cache_cold=${fmt(coldMs)} cache_hit=${fmt(hitMs)} project_switch=${fmt(switchMs)} task_detail=${fmt(detailMs)} global_search=${fmt(searchMs)} batch_100=${fmt(batchMs)} reminder_tick=${fmt(reminderMs)}")
        } finally {
            DesktopDataCache.clear()
            runCatching { driver.close() }
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------------------------
    // 测试 2：500 层深嵌套子任务链防栈溢出与布局回归
    // ------------------------------------------------------------------

    @Test
    fun `500层深嵌套子任务链全迭代构树展平草稿与布局零栈溢出零NaN零负坐标`() {
        val depthCount = 500
        val subs = (1..depthCount).map { i ->
            Subs(
                _id = i.toLong(),
                task = 1L,
                parent_id = if (i == 1) null else (i - 1).toLong(),
                title = "深层子任务-$i",
                done = if (i % 7 == 0) 1L else 0L,
                priority = when (i % 3) {
                    0 -> 3L
                    1 -> 2L
                    else -> 0L
                },
                sort = i.toLong(),
                deleted = 0L,
                uuid = "s-deep-$i",
                updated_at = now,
            )
        }
        val drafts = (1..depthCount).map { i ->
            SubDraft(
                key = "k-$i",
                existingId = i.toLong(),
                parentKey = if (i == 1) null else "k-${i - 1}",
                title = "深层子任务-$i",
                done = i % 7 == 0,
                priority = 0L,
            )
        }
        val task = Tasks(
            _id = 1L,
            title = "深层主任务",
            done = 0L,
            created = now,
            due = now + 3_600_000L,
            remind = null,
            note = "",
            priority = 2L,
            private_ = 0L,
            series = null,
            slot = null,
            completed = null,
            list_id = null,
            end = null,
            deleted = 0L,
            project_id = 1L,
            sort = 0L,
            uuid = "t-deep",
            updated_at = now,
            exec_status = 0L,
            follow_up_date = null,
        )
        val project = Projects(
            _id = 1L,
            title = "深层项目",
            description = "",
            color = 1L,
            icon = 0L,
            target_date = null,
            status = ProjectMath.ProjectStatus.ACTIVE,
            pin = 0L,
            sort = 0L,
            created = now,
            deleted = 0L,
            uuid = "p-deep",
            updated_at = now,
            default_view = ProjectMath.ProjectView.LIST,
        )

        val (tree, buildMs) = measure { ProjectTaskModel.buildSubTree(subs) }
        assertEquals(1, tree.size)
        assertEquals(0, tree.single().depth)
        assertEquals(depthCount - 1, tree.single().descendantCount)
        var totalNodes = 0
        var maxDepth = 0
        val nodeStack = ArrayDeque<SubtaskNode>()
        tree.forEach { nodeStack.addLast(it) }
        while (nodeStack.isNotEmpty()) {
            val n = nodeStack.removeLast()
            totalNodes++
            if (n.depth > maxDepth) maxDepth = n.depth
            n.children.forEach { nodeStack.addLast(it) }
        }
        assertEquals(depthCount, totalNodes)
        assertEquals(depthCount - 1, maxDepth)

        val (flat, flattenMs) = measure { ProjectTaskModel.flattenVisibleSubTree(tree, emptySet()) }
        assertEquals(depthCount, flat.size)
        assertEquals(depthCount - 1, flat.maxOf { it.depth })
        assertEquals(1L, flat.first().sub._id)
        assertEquals(depthCount.toLong(), flat.last().sub._id)
        val collapsedMid = ProjectTaskModel.flattenVisibleSubTree(tree, setOf(250L))
        assertEquals(250, collapsedMid.size)

        val (ordered, orderedMs) = measure { orderedDraftTree(drafts) }
        assertEquals(depthCount, ordered.size)
        assertEquals(0, ordered.first().second)
        assertEquals(depthCount - 1, ordered.last().second)
        assertEquals("k-1", ordered.first().first.key)
        assertEquals("k-$depthCount", ordered.last().first.key)

        val item = ProjectTaskModel.collect(listOf(task), subs, zone, now).single()
        val (layout, graphMs) = measure {
            ProjectGraphLayout.compute(listOf(item), emptySet(), focusedProjectTaskId = null)
        }
        assertEquals(depthCount, layout.nodes.count { it.kind == GraphNodeKind.SUBTASK })
        assertTrue(layout.nodes.any { it.kind == GraphNodeKind.ROOT })
        assertTrue(layout.nodes.any { it.kind == GraphNodeKind.PROJECT })
        assertTrue(layout.nodes.any { it.kind == GraphNodeKind.ADD_SUBTASK })
        assertEquals(depthCount + 3, layout.nodes.size)
        assertFiniteNonNegative(layout, "compute(500)")

        val summaries = ExplicitProjectModel.summarizeProjects(listOf(project), listOf(task), subs, zone, now)
        assertEquals(1, summaries.size)
        val (projectLayout, projectGraphMs) = measure {
            ProjectGraphLayout.computeForProjects(summaries, emptySet(), focusedProjectId = project._id)
        }
        assertEquals(depthCount, projectLayout.nodes.count { it.kind == GraphNodeKind.SUBTASK })
        assertTrue(projectLayout.nodes.any { it.kind == GraphNodeKind.PROJECT_GROUP })
        assertTrue(projectLayout.nodes.any { it.kind == GraphNodeKind.TASK })
        assertTrue(projectLayout.nodes.none { it.kind == GraphNodeKind.ADD_SUBTASK })
        assertEquals(depthCount + 2, projectLayout.nodes.size)
        assertFiniteNonNegative(projectLayout, "computeForProjects(500)")

        val projectLayoutWithAdd = ProjectGraphLayout.computeForProjects(
            summaries,
            emptySet(),
            focusedProjectId = project._id,
            addingUnderNodeId = "task-${task._id}",
        )
        assertTrue(projectLayoutWithAdd.nodes.any { it.kind == GraphNodeKind.ADD_SUBTASK })
        assertEquals(depthCount + 3, projectLayoutWithAdd.nodes.size)
        assertFiniteNonNegative(projectLayoutWithAdd, "computeForProjects(500, adding)")

        assertTrue(buildMs < 3000.0, "500 层构树耗时过长 ${fmt(buildMs)}ms")
        assertTrue(flattenMs < 1000.0, "500 层展平耗时过长 ${fmt(flattenMs)}ms")
        assertTrue(orderedMs < 1000.0, "500 层草稿树耗时过长 ${fmt(orderedMs)}ms")
        assertTrue(graphMs < 3000.0, "500 层 compute 耗时过长 ${fmt(graphMs)}ms")
        assertTrue(projectGraphMs < 3000.0, "500 层 computeForProjects 耗时过长 ${fmt(projectGraphMs)}ms")

        println("P6_PERF_DEEP_TREE depth=499 build_ms=${fmt(buildMs)} flatten_ms=${fmt(flattenMs)} ordered_draft_ms=${fmt(orderedMs)} graph_ms=${fmt(graphMs)} project_graph_ms=${fmt(projectGraphMs)}")
    }

    // ------------------------------------------------------------------
    // 测试 3：DesktopDataCache.preload 与版本防回退/多实例隔离
    // ------------------------------------------------------------------

    @Test
    fun `DesktopDataCache多个Db实例隔离后台预加载下一版本命中零SQL且版本不回退`() {
        val dir = Files.createTempDirectory("yiqi-p6-cache-").toFile()
        val driverA = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "a.db").absolutePath)
        val driverB = JdbcSqliteDriver("jdbc:sqlite:" + File(dir, "b.db").absolutePath)
        val dbA = SchemaMigrations.openAndMigrate(driverA, now)
        val dbB = SchemaMigrations.openAndMigrate(driverB, now)
        try {
            DesktopDataCache.clear()
            val pA = ProjectActions.createProject(dbA, "A项目", color = 1L, nowMillis = now, uuid = "p-a")!!
            ProjectActions.addMainTask(dbA, pA, "A任务", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-a")
            val pB = ProjectActions.createProject(dbB, "B项目", color = 2L, nowMillis = now, uuid = "p-b")!!
            ProjectActions.addMainTask(dbB, pB, "B任务", due = now + 3_600_000L, nowMillis = now + 1, uuid = "t-b")

            val a1 = DesktopDataCache.getOrLoad(dbA, 1L)
            val b1 = DesktopDataCache.getOrLoad(dbB, 1L)
            assertEquals(listOf("A项目"), a1.aliveProjects.map { it.title })
            assertEquals(listOf("A任务"), a1.aliveTasks.map { it.title })
            assertEquals(listOf("B项目"), b1.aliveProjects.map { it.title })
            assertEquals(listOf("B任务"), b1.aliveTasks.map { it.title })
            assertNotSame(a1, b1)
            assertSame(a1, DesktopDataCache.getOrLoad(dbA, 1L))
            assertSame(b1, DesktopDataCache.getOrLoad(dbB, 1L))

            // 数据变更 → 版本 2；后台线程预加载 nextVersion
            ProjectActions.addMainTask(dbA, pA, "A新任务", due = now + 7_200_000L, nowMillis = now + 2, uuid = "t-a2")
            val preloadedRef = AtomicReference<DesktopTaskDataSnapshot?>()
            val (_, preloadMs) = measure {
                val t = Thread { preloadedRef.set(DesktopDataCache.preload(dbA, 2L)) }
                t.start()
                t.join()
            }
            val preloaded = preloadedRef.get()
            assertNotNull(preloaded)
            assertEquals(2L, preloaded!!.version)
            assertTrue(preloaded.aliveTasks.any { it.title == "A新任务" })
            assertNotSame(a1, preloaded)

            val (readBack, readMs) = measure { DesktopDataCache.getOrLoad(dbA, 2L) }
            assertSame(preloaded, readBack, "读取线程必须直接命中预加载的同一快照对象（零 SQL）")
            assertTrue(readMs < 5.0, "预加载命中读取应 < 5ms，实际 ${fmt(readMs)}ms")
            assertEquals(2L, DesktopDataCache.peek(dbA)?.version)
            assertEquals(listOf("B任务"), DesktopDataCache.getOrLoad(dbB, 1L).aliveTasks.map { it.title })

            // 旧版本预加载不得覆盖 / 回退新版本缓存
            val stale = DesktopDataCache.preload(dbA, 1L)
            assertSame(preloaded, stale)
            assertEquals(2L, DesktopDataCache.peek(dbA)?.version)

            // 再次本地变更 → 版本 3 必须重新加载最新数据
            ProjectActions.addMainTask(dbA, pA, "A第三任务", due = now + 10_800_000L, nowMillis = now + 3, uuid = "t-a3")
            val v3 = DesktopDataCache.getOrLoad(dbA, 3L)
            assertEquals(3L, v3.version)
            assertTrue(v3.aliveTasks.any { it.title == "A第三任务" })
            assertNotSame(preloaded, v3)
            assertEquals(listOf("B任务"), DesktopDataCache.getOrLoad(dbB, 1L).aliveTasks.map { it.title })

            println("P6_PERF_CACHE preload_ms=${fmt(preloadMs)} preloaded_hit_ms=${fmt(readMs)}")
        } finally {
            DesktopDataCache.clear()
            runCatching { driverA.close() }
            runCatching { driverB.close() }
            dir.deleteRecursively()
        }
    }
}
