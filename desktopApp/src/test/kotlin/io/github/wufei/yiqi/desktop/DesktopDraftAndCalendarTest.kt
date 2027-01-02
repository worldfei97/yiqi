@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.github.wufei.yiqi.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.SchemaMigrations
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import java.awt.Canvas
import java.awt.event.KeyEvent
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopDraftAndCalendarTest {
    private val day = LocalDate(2026, 12, 20)
    private val now = day.atTime(14, 0).toInstant(desktopZone).toEpochMilliseconds()

    private fun withTask(test: (Db, Long) -> Unit) {
        val previous = runCatching { DesktopApp.db }.getOrNull()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            val db = SchemaMigrations.openAndMigrate(driver, now)
            DesktopApp.db = db
            db.yiqi.tasksQueries.insertOneOff("专项讨论", "", 0L, 0L, now, now, null, null, "task", now)
            val id = db.yiqi.tasksQueries.selectTaskIdByUuid("task").executeAsOne()
            db.yiqi.subsQueries.insertSubFull(id, "提前预约会议室和预订一系列的下午茶以及午餐", 0, 0, 0, "parent", now)
            test(db, id)
        } finally {
            if (previous != null) DesktopApp.db = previous
            driver.close()
        }
    }

    // 固定 320dp 抽屉和 1x 密度，使用单线程调度器串行驱动 Compose 场景，避免 Unconfined 跨线程竞态。
    private class Editor(id: Long) : AutoCloseable {
        val draft = DesktopApp.taskDraft
        @Volatile var closed = false
        private val dispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "compose-test-scene").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        private val scene: ImageComposeScene
        private var tick = 0L

        init {
            scene = runBlocking(dispatcher) {
                ImageComposeScene(
                    width = 520, height = 820, density = Density(1f), coroutineContext = dispatcher,
                ) {
                    MaterialTheme(colorScheme = Pal.colorScheme(false)) {
                        EditorDialog(
                            taskId = id, prefillDue = null, drawer = true, drawerWidth = 320.dp,
                            draftController = draft, onClose = { closed = true },
                        )
                    }
                }.also { created ->
                    repeat(12) {
                        yield()
                        tick += 200_000_000L
                        created.render(tick).close()
                    }
                }
            }
        }

        private suspend fun renderSuspended() {
            repeat(12) {
                yield()
                tick += 200_000_000L
                scene.render(tick).close()
            }
        }

        fun click(x: Int, y: Int) = runBlocking(dispatcher) {
            val point = Offset(x.toFloat(), y.toFloat())
            scene.sendPointerEvent(PointerEventType.Press, point)
            scene.sendPointerEvent(PointerEventType.Release, point)
            renderSuspended()
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        fun type(text: String) = runBlocking(dispatcher) {
            val source = Canvas()
            for (c in text) {
                val event = KeyEvent(source, KeyEvent.KEY_TYPED, 0, 0, KeyEvent.VK_UNDEFINED, c)
                scene.sendKeyEvent(ComposeKeyEvent(Key.Unknown, KeyEventType.Unknown, c.code, nativeEvent = event))
                renderSuspended()
            }
        }

        override fun close() {
            try {
                runBlocking(dispatcher) { scene.close() }
            } finally {
                dispatcher.close()
            }
        }
    }

    @Test
    fun pendingChildIsDirtyAndSavedUnderItsParent() = withTask { db, id ->
        Editor(id).use { editor ->
            editor.click(473, 420) // 子任务菜单
            editor.click(361, 503) // 添加下级子任务
            editor.click(308, 468)
            editor.type("child")
            assertTrue(editor.draft.hasChanges)
            editor.click(461, 764) // 不按回车，直接保存整个待办
            assertTrue(editor.closed)
            val subs = db.yiqi.subsQueries.selectForTask(id).executeAsList()
            assertEquals(2, subs.size)
            assertEquals(subs.single { it.uuid == "parent" }._id, subs.single { it.title == "child" }.parent_id)
        }
    }

    @Test
    fun returnToIdeasRequiresChoiceAndUsesNewTitle() = withTask { db, id ->
        Editor(id).use { editor ->
            editor.click(351, 100)
            editor.type("newtitle")
            editor.click(281, 765)
            assertFalse(editor.closed)
            assertTrue(db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().isEmpty())
            editor.click(155, 456) // 继续编辑
            assertTrue(editor.draft.hasChanges)
            editor.click(281, 765)
            editor.click(384, 456) // 保存并退回
            assertTrue(editor.closed)
            val idea = db.yiqi.ideasQueries.selectAliveIdeas().executeAsList().single()
            assertTrue(idea.content.startsWith("专项讨论newtitle"))
            assertTrue(idea.content.contains("提前预约会议室"))
        }
    }

    @Test
    fun exitDetectsTaskAloneAndAlongsideNoteAndCanSave() = withTask { db, id ->
        Editor(id).use { editor ->
            editor.click(351, 100)
            editor.type("draft")
            assertTrue(DesktopApp.hasUnsavedDrafts())
            val note = NoteEditorController().apply { hasChanges = true }
            NoteDraftRegistry.register(note)
            try {
                assertTrue(DesktopApp.hasUnsavedDrafts())
                assertNotNull(editor.draft.commitSave).invoke()
                assertEquals("专项讨论draft", db.yiqi.tasksQueries.selectTaskById(id).executeAsOne().title)
            } finally {
                NoteDraftRegistry.unregister(note)
            }
        }
        assertFalse(DesktopApp.taskDraft.hasChanges)
        assertNull(DesktopApp.taskDraft.commitSave)
    }

    @Test
    fun calendarGroupsBySimultaneousLanesAndKeepsEveryTask() = withTask { db, id ->
        val task = db.yiqi.tasksQueries.selectTaskById(id).executeAsOne()
        val dense = List(14) { task.copy(_id = it.toLong(), due = now + it * 60_000L) }
        assertEquals(dense, layoutBlocks(dense, day, 4).single().groupedTasks)
        val chain = List(8) { task.copy(_id = it.toLong(), due = now + it * 30 * 60_000L) }
        assertEquals(8, layoutBlocks(chain, day, 2).size)
        assertEquals(chain, layoutBlocks(chain, day, 1).single().groupedTasks)
    }

    @Test
    fun noteTimeUsesLocalCalendarDays() {
        assertEquals("今天 14:00", noteCardTime(now, now))
        assertEquals("昨天", noteCardTime(now - 86_400_000L, now))
        assertEquals("12月18日", noteCardTime(now - 2 * 86_400_000L, now))
    }
}
