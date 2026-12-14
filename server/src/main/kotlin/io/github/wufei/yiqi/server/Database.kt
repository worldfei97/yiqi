package io.github.wufei.yiqi.server

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class ServerDatabase(dataDir: Path) : AutoCloseable {
    private val dbFile: Path = dataDir.resolve("yiqi-server.db")
    private val jdbcUrl: String
    private val writeLock = ReentrantLock(true)
    private val writeConn: Connection
    private val readPool = ConcurrentLinkedQueue<Connection>()
    @Volatile
    private var closed = false

    init {
        Files.createDirectories(dataDir)
        jdbcUrl = "jdbc:sqlite:${dbFile.toAbsolutePath()}"
        writeConn = openConnection()
        initSchema()
    }

    private fun openConnection(): Connection {
        val conn = DriverManager.getConnection(jdbcUrl)
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA synchronous=NORMAL")
            st.execute("PRAGMA foreign_keys=ON")
            st.execute("PRAGMA busy_timeout=10000")
        }
        return conn
    }

    private fun initSchema() {
        inWriteTx { conn ->
            conn.createStatement().use { st ->
                for (ddl in DDL_STATEMENTS) {
                    st.execute(ddl)
                }
            }
            // 存量库升级：CREATE TABLE IF NOT EXISTS 不会给已有 yiqi-server.db 补列，
            // 用 PRAGMA table_info(...) 检测后幂等执行 ALTER TABLE。
            val projectColumns = conn.createStatement().use { st ->
                st.executeQuery("PRAGMA table_info(projects)").use { rs ->
                    val cols = HashSet<String>()
                    while (rs.next()) cols += rs.getString(2)
                    cols
                }
            }
            if ("default_view" !in projectColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE projects ADD COLUMN default_view TEXT NOT NULL DEFAULT 'list'") }
            }
            val taskColumns = conn.createStatement().use { st ->
                st.executeQuery("PRAGMA table_info(tasks)").use { rs ->
                    val cols = HashSet<String>()
                    while (rs.next()) cols += rs.getString(2)
                    cols
                }
            }
            if ("project_uuid" !in taskColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE tasks ADD COLUMN project_uuid TEXT") }
            }
            if ("sort" !in taskColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE tasks ADD COLUMN sort INTEGER NOT NULL DEFAULT 0") }
            }
            val addedExecStatus = "exec_status" !in taskColumns
            if (addedExecStatus) {
                conn.createStatement().use { it.execute("ALTER TABLE tasks ADD COLUMN exec_status INTEGER NOT NULL DEFAULT 0") }
            }
            if ("follow_up_date" !in taskColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE tasks ADD COLUMN follow_up_date INTEGER") }
            }
            if (addedExecStatus) {
                conn.createStatement().use { it.execute("UPDATE tasks SET exec_status = 3 WHERE done <> 0 AND exec_status = 0") }
            }
            val subColumns = conn.createStatement().use { st ->
                st.executeQuery("PRAGMA table_info(subs)").use { rs ->
                    val cols = HashSet<String>()
                    while (rs.next()) cols += rs.getString(2)
                    cols
                }
            }
            if ("parent_uuid" !in subColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE subs ADD COLUMN parent_uuid TEXT") }
            }
            if ("priority" !in subColumns) {
                conn.createStatement().use { it.execute("ALTER TABLE subs ADD COLUMN priority INTEGER NOT NULL DEFAULT 0") }
            }
        }
    }

    fun <T> inWriteTx(block: (Connection) -> T): T {
        if (closed) throw IllegalStateException("Database is closed")
        return writeLock.withLock {
            if (closed) throw IllegalStateException("Database is closed")
            writeConn.createStatement().use { it.execute("BEGIN IMMEDIATE") }
            try {
                val result = block(writeConn)
                writeConn.createStatement().use { it.execute("COMMIT") }
                result
            } catch (t: Throwable) {
                try {
                    writeConn.createStatement().use { it.execute("ROLLBACK") }
                } catch (_: Throwable) {
                }
                throw t
            }
        }
    }

    fun <T> inRead(block: (Connection) -> T): T {
        if (closed) throw IllegalStateException("Database is closed")
        val conn = borrowReadConn()
        return try {
            block(conn)
        } finally {
            if (closed || conn.isClosed) {
                try { conn.close() } catch (_: Throwable) {}
            } else {
                readPool.offer(conn)
            }
        }
    }

    private fun borrowReadConn(): Connection {
        while (true) {
            val candidate = readPool.poll() ?: return openConnection()
            if (!candidate.isClosed) return candidate
        }
    }

    fun healthCheck(): Boolean {
        if (closed) return false
        return try {
            inRead { conn ->
                conn.createStatement().use { st ->
                    st.executeQuery("SELECT 1").use { rs ->
                        rs.next() && rs.getInt(1) == 1
                    }
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun nextSeq(conn: Connection, accountId: String): Long {
        conn.prepareStatement(
            "INSERT OR IGNORE INTO seq_counter(account_id, last_seq) VALUES (?, 0)"
        ).use { ps ->
            ps.setString(1, accountId)
            ps.executeUpdate()
        }
        conn.prepareStatement(
            "UPDATE seq_counter SET last_seq = last_seq + 1 WHERE account_id = ?"
        ).use { ps ->
            ps.setString(1, accountId)
            ps.executeUpdate()
        }
        return getLastSeq(conn, accountId)
    }

    fun getLastSeq(conn: Connection, accountId: String): Long {
        conn.prepareStatement("SELECT last_seq FROM seq_counter WHERE account_id = ?").use { ps ->
            ps.setString(1, accountId)
            ps.executeQuery().use { rs ->
                return if (rs.next()) rs.getLong(1) else 0L
            }
        }
    }

    override fun close() {
        closed = true
        writeLock.withLock {
            try { writeConn.close() } catch (_: Throwable) {}
        }
        while (true) {
            val conn = readPool.poll() ?: break
            try { conn.close() } catch (_: Throwable) {}
        }
    }

    companion object {
        private val DDL_STATEMENTS = listOf(
            """
            CREATE TABLE IF NOT EXISTS accounts (
              id TEXT PRIMARY KEY,
              email TEXT NOT NULL UNIQUE,
              password_hash TEXT NOT NULL,
              created_at INTEGER NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS devices (
              account_id TEXT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
              device_id TEXT NOT NULL,
              device_name TEXT NOT NULL DEFAULT '',
              refresh_token_hash TEXT NOT NULL DEFAULT '',
              refresh_expires_at INTEGER NOT NULL DEFAULT 0,
              last_sync_at INTEGER NOT NULL DEFAULT 0,
              last_seen_at INTEGER NOT NULL DEFAULT 0,
              created_at INTEGER NOT NULL,
              revoked_at INTEGER,
              PRIMARY KEY (account_id, device_id)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_devices_refresh ON devices(refresh_token_hash)",
            """
            CREATE TABLE IF NOT EXISTS seq_counter (
              account_id TEXT PRIMARY KEY,
              last_seq INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS media_blobs (
              account_id TEXT NOT NULL,
              sha256 TEXT NOT NULL,
              size INTEGER NOT NULL,
              created_at INTEGER NOT NULL,
              PRIMARY KEY (account_id, sha256)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS lists (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              name TEXT NOT NULL,
              color INTEGER NOT NULL,
              icon INTEGER NOT NULL DEFAULT 0,
              grp TEXT NOT NULL DEFAULT '',
              sort INTEGER NOT NULL DEFAULT 0,
              pin INTEGER NOT NULL DEFAULT 0,
              default_kind INTEGER NOT NULL DEFAULT 0,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_lists_seq ON lists(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS ideas (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              content TEXT NOT NULL DEFAULT '',
              created INTEGER NOT NULL,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_ideas_seq ON ideas(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS projects (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              title TEXT NOT NULL,
              description TEXT NOT NULL DEFAULT '',
              color INTEGER NOT NULL,
              icon INTEGER NOT NULL DEFAULT 0,
              target_date INTEGER,
              status INTEGER NOT NULL DEFAULT 0,
              pin INTEGER NOT NULL DEFAULT 0,
              sort INTEGER NOT NULL DEFAULT 0,
              created INTEGER NOT NULL,
              default_view TEXT NOT NULL DEFAULT 'list',
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_projects_seq ON projects(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS tasks (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              title TEXT NOT NULL,
              done INTEGER NOT NULL DEFAULT 0,
              created INTEGER NOT NULL,
              due INTEGER,
              "end" INTEGER,
              note TEXT NOT NULL DEFAULT '',
              priority INTEGER NOT NULL DEFAULT 0,
              completed INTEGER,
              list_uuid TEXT,
              remind INTEGER,
              private INTEGER NOT NULL DEFAULT 0,
              project_uuid TEXT,
              sort INTEGER NOT NULL DEFAULT 0,
              exec_status INTEGER NOT NULL DEFAULT 0,
              follow_up_date INTEGER,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_tasks_seq ON tasks(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS reminders (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              task_uuid TEXT NOT NULL,
              minutes INTEGER NOT NULL,
              snooze INTEGER,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_reminders_seq ON reminders(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS subs (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              task_uuid TEXT NOT NULL,
              parent_uuid TEXT,
              title TEXT NOT NULL,
              done INTEGER NOT NULL DEFAULT 0,
              priority INTEGER NOT NULL DEFAULT 0,
              sort INTEGER NOT NULL DEFAULT 0,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_subs_seq ON subs(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS habits (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              title TEXT NOT NULL,
              description TEXT NOT NULL DEFAULT '',
              icon INTEGER NOT NULL DEFAULT 0,
              color INTEGER NOT NULL,
              period_tag INTEGER NOT NULL DEFAULT 0,
              freq_type INTEGER NOT NULL DEFAULT 1,
              freq_value INTEGER NOT NULL DEFAULT 1,
              target_count INTEGER NOT NULL DEFAULT 1,
              unit TEXT NOT NULL DEFAULT '次',
              remind_time INTEGER,
              start_date INTEGER NOT NULL,
              archived INTEGER NOT NULL DEFAULT 0,
              sort INTEGER NOT NULL DEFAULT 0,
              created INTEGER NOT NULL,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_habits_seq ON habits(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS habit_logs (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              habit_uuid TEXT NOT NULL DEFAULT '',
              log_date INTEGER NOT NULL,
              count INTEGER NOT NULL DEFAULT 0,
              memo TEXT NOT NULL DEFAULT '',
              created INTEGER NOT NULL,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_habit_logs_logical ON habit_logs(account_id, habit_uuid, log_date)",
            "CREATE INDEX IF NOT EXISTS idx_habit_logs_seq ON habit_logs(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS notes (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              list_uuid TEXT,
              title TEXT NOT NULL DEFAULT '',
              body TEXT NOT NULL DEFAULT '',
              url TEXT,
              created INTEGER NOT NULL,
              updated INTEGER NOT NULL,
              body_format TEXT NOT NULL DEFAULT 'plain',
              pin INTEGER NOT NULL DEFAULT 0,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_notes_seq ON notes(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS attachments (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              note_uuid TEXT,
              idea_uuid TEXT,
              path TEXT NOT NULL,
              mime TEXT NOT NULL,
              size INTEGER NOT NULL DEFAULT 0,
              duration INTEGER NOT NULL DEFAULT 0,
              sort INTEGER NOT NULL DEFAULT 0,
              sha256 TEXT NOT NULL DEFAULT '',
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_attachments_seq ON attachments(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS project_notes (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              project_uuid TEXT NOT NULL,
              note_uuid TEXT NOT NULL,
              created INTEGER NOT NULL,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_project_notes_seq ON project_notes(account_id, server_seq)",
            """
            CREATE TABLE IF NOT EXISTS project_templates (
              account_id TEXT NOT NULL,
              uuid TEXT NOT NULL,
              server_seq INTEGER NOT NULL,
              updated_at INTEGER NOT NULL DEFAULT 0,
              deleted INTEGER NOT NULL DEFAULT 0,
              title TEXT NOT NULL,
              description TEXT NOT NULL DEFAULT '',
              color INTEGER NOT NULL,
              icon INTEGER NOT NULL DEFAULT 0,
              payload_json TEXT NOT NULL DEFAULT '{}',
              created INTEGER NOT NULL,
              PRIMARY KEY (account_id, uuid)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS idx_project_templates_seq ON project_templates(account_id, server_seq)",
        )
    }
}
