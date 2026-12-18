package io.github.wufei.yiqi.core

import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.db.Subs
import java.util.UUID

data class SubtaskRow(
    val id: Long,
    val parentId: Long?,
    val title: String,
    val done: Boolean,
    val priority: Long,
    val sort: Long,
    val uuid: String? = null,
)

/** 编辑器打开时的子任务快照（不可变），保存时只写用户真正改过/删除的行。 */
data class SubtaskBaseline(val rows: Map<Long, SubtaskRow>)

/**
 * 子任务草稿：`key` 为本轮编辑器内的稳定临时键；`parentKey` 可指向本轮新行或既有行（Windows）。
 * `parentId` 为既有数据库主键（Android 重开草稿时父级仍为已落库 ID）。
 */
data class SubtaskEdit(
    val key: String = "",
    val parentKey: String? = null,
    val existingId: Long? = null,
    val title: String,
    val done: Boolean = false,
    val priority: Long = 0L,
    val parentId: Long? = null,
)

data class SubtaskSaveResult(
    val inserted: Int,
    val updated: Int,
    val deleted: Int,
    val skipped: Int,
    val conflicts: Int,
)

/**
 * 双端共用子任务增量保存：
 * - 只对用户实际改过的字段写库；编辑期间其他设备改过的字段保持远端值；
 * - 只有「打开时快照中存在、且用户从编辑器移除」的旧行才软删；并发新增行绝不删除；
 * - 新增行支持按临时键建立任意层父子（先序插入并把新 ID 回填到临时键）；
 * - 旧版无 ID / 无基线草稿走保守合并：绝不删除现有行，按精确标题认领未占用行（保留 UUID/父子/优先级/排序），
 *   无法认领的用户输入作为新行追加一次，重复恢复幂等；
 * - 仅编辑主任务时所有字段与快照一致，不产生任何写入。
 */
object SubtaskEditing {

    fun capture(db: Db, taskId: Long): SubtaskBaseline {
        val rows = db.yiqi.subsQueries.selectForTask(taskId).executeAsList().associate { s ->
            s._id to s.toRow()
        }
        return SubtaskBaseline(rows)
    }

    private fun Subs.toRow(): SubtaskRow = SubtaskRow(
        id = _id,
        parentId = parent_id,
        title = title,
        done = done != 0L,
        priority = priority,
        sort = sort,
        uuid = uuid,
    )

    /** 仅供持有完整编辑起点、完整当前列表的编辑器调用。局部提交和旧调用方不推断删除。 */
    fun saveEditor(
        db: Db, taskId: Long, baseline: SubtaskBaseline?, edits: List<SubtaskEdit>, nowMillis: Long,
    ): SubtaskSaveResult {
        val removed = baseline?.rows?.keys.orEmpty() - edits.mapNotNull { it.existingId }.toSet()
        return save(db, taskId, baseline, edits, nowMillis, removedIds = removed)
    }

    /** 只有明确提交的删除 ID 且仍与基线匹配才能软删。旧草稿始终禁止删除。 */
    @JvmOverloads
    fun save(
        db: Db,
        taskId: Long,
        baseline: SubtaskBaseline?,
        edits: List<SubtaskEdit>,
        nowMillis: Long,
        legacyDraft: Boolean = false,
        removedIds: Set<Long> = emptySet(),
    ): SubtaskSaveResult {
        return if (legacyDraft) saveLegacy(db, taskId, baseline, edits, nowMillis)
        else saveDiff(db, taskId, baseline, edits, nowMillis, removedIds)
    }

    private fun saveLegacy(
        db: Db,
        taskId: Long,
        baseline: SubtaskBaseline?,
        edits: List<SubtaskEdit>,
        nowMillis: Long,
    ): SubtaskSaveResult {
        val current = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
        val baseRows = baseline?.rows ?: current.associate { it._id to it.toRow() }
        val claimed = HashSet<Long>()
        var updated = 0
        var inserted = 0
        val keyToDbId = HashMap<String, Long>()

        for ((index, edit) in edits.withIndex()) {
            val cleanTitle = edit.title.trim()
            if (cleanTitle.isEmpty()) continue
            val key = edit.key.ifBlank { "legacy-$index" }
            val match = current.firstOrNull { row ->
                row._id !in claimed && row.deleted == 0L && row.title.trim() == cleanTitle
            }
            if (match != null) {
                claimed += match._id
                keyToDbId[key] = match._id
                val base = baseRows[match._id]
                // 兼容仅有勾选信息的旧调用方，不能用草稿的默认 false 撤销已完成步骤。
                val userChangedDone = edit.done && base?.done == false
                if (userChangedDone && (match.done != 0L) != edit.done) {
                    db.yiqi.subsQueries.toggleSubDone(if (edit.done) 1L else 0L, nowMillis, match._id)
                    updated++
                }
            } else {
                // 无法认领的用户输入作为新行追加一次；下次恢复可按精确标题认领保持幂等
                val parent = edit.parentId?.takeIf { id -> current.any { it._id == id && it.deleted == 0L } }
                val uuid = UUID.randomUUID().toString()
                val sort = nextSort(db, taskId, parent)
                db.yiqi.subsQueries.insertSubTree(
                    task = taskId,
                    parent_id = parent,
                    title = cleanTitle,
                    done = if (edit.done) 1L else 0L,
                    priority = ProjectActions.normalizeSubPriority(edit.priority),
                    sort = sort,
                    deleted = 0L,
                    uuid = uuid,
                    updated_at = nowMillis,
                )
                val newId = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
                keyToDbId[key] = newId
                inserted++
            }
        }
        return SubtaskSaveResult(inserted, updated, 0, 0, 0)
    }

    private fun saveDiff(
        db: Db,
        taskId: Long,
        baseline: SubtaskBaseline?,
        edits: List<SubtaskEdit>,
        nowMillis: Long,
        removedIds: Set<Long>,
    ): SubtaskSaveResult {
        val current = db.yiqi.subsQueries.selectForTask(taskId).executeAsList()
        val currentById = current.associateBy { it._id }
        val base = baseline?.rows
        val ordered = orderEdits(edits)

        val keptExisting = ordered.mapNotNullTo(HashSet()) { it.existingId }
        var deleted = 0
        if (base != null) {
            for (row in base.values) {
                val currentRow = currentById[row.id] ?: continue
                if (row.uuid != null && currentRow.uuid != row.uuid) continue
                if (row.id in removedIds && row.id !in keptExisting) {
                    db.yiqi.subsQueries.softDeleteSub(nowMillis, nowMillis, row.id)
                    deleted++
                }
            }
        }

        var inserted = 0
        var updated = 0
        var skipped = 0
        var conflicts = 0
        val keyToDbId = HashMap<String, Long>()
        val parentResolved = HashMap<String, Long?>()
        val sortDirtyKeys = HashSet<String>()

        // 临时键 → 既有行 ID（先注册所有已有 ID 的行，便于新行子级指向稍后出现的父级）
        for ((index, edit) in ordered.withIndex()) {
            val key = edit.key.ifBlank { "e-$index" }
            edit.existingId?.let { if (currentById.containsKey(it)) keyToDbId[key] = it }
        }

        // 第一遍：更新已有行（字段级差异，仅写用户改过的字段），计算父级
        val effectiveParentByKey = HashMap<String, Long?>()
        for ((index, edit) in ordered.withIndex()) {
            val key = edit.key.ifBlank { "e-$index" }
            val existingId = edit.existingId
            if (existingId == null) continue
            val currentRow = currentById[existingId]
            if (currentRow == null) {
                conflicts++
                continue
            }
            val baseRow = base?.get(existingId)
            if (baseRow?.uuid != null && baseRow.uuid != currentRow.uuid) {
                conflicts++
                continue
            }
            if (base != null && baseRow == null) {
                // 不在打开快照中的行（保存期间远端新增/替换）：不覆盖
                skipped++
                continue
            }
            val cleanTitle = edit.title.trim()
            if (cleanTitle.isEmpty()) continue
            var wrote = false
            if ((baseRow == null || baseRow.title != cleanTitle) && currentRow.title != cleanTitle) {
                db.yiqi.subsQueries.updateSubTitle(cleanTitle, nowMillis, existingId)
                wrote = true
            }
            if ((baseRow == null || baseRow.done != edit.done) && (currentRow.done != 0L) != edit.done) {
                db.yiqi.subsQueries.toggleSubDone(if (edit.done) 1L else 0L, nowMillis, existingId)
                wrote = true
            }
            val priority = ProjectActions.normalizeSubPriority(edit.priority)
            if ((baseRow == null || baseRow.priority != priority) && currentRow.priority != priority) {
                db.yiqi.subsQueries.updateSubPriority(priority, nowMillis, existingId)
                wrote = true
            }
            val resolvedParent = resolveParent(edit, keyToDbId, currentById)
            effectiveParentByKey[key] = resolvedParent
            if ((baseRow == null || baseRow.parentId != resolvedParent) && currentRow.parent_id != resolvedParent) {
                db.yiqi.subsQueries.updateSubParent(resolvedParent, nowMillis, existingId)
                wrote = true
            }
            if (wrote) updated++
        }

        // 第二遍：按先序插入新行（父级可能是本轮新行，按临时键回填真实 ID）
        for ((index, edit) in ordered.withIndex()) {
            val key = edit.key.ifBlank { "e-$index" }
            if (edit.existingId != null) continue
            val cleanTitle = edit.title.trim()
            if (cleanTitle.isEmpty()) continue
            val parentId = resolveParent(edit, keyToDbId, currentById)
            val uuid = UUID.randomUUID().toString()
            val sort = nextSort(db, taskId, parentId)
            db.yiqi.subsQueries.insertSubTree(
                task = taskId,
                parent_id = parentId,
                title = cleanTitle,
                done = if (edit.done) 1L else 0L,
                priority = ProjectActions.normalizeSubPriority(edit.priority),
                sort = sort,
                deleted = 0L,
                uuid = uuid,
                updated_at = nowMillis,
            )
            val newId = db.yiqi.subsQueries.selectSubIdByUuid(uuid).executeAsOne()
            keyToDbId[key] = newId
            if (edit.key.isNotBlank()) parentResolved[edit.key] = parentId
            inserted++
        }

        // 第三遍：仅当用户确实改变了同级既有行顺序时重排 sort（保留未改动行的 sort）
        if (base != null) {
            val groups = LinkedHashMap<Long?, MutableList<Pair<String, SubtaskEdit>>>()
            for ((index, edit) in ordered.withIndex()) {
                val key = edit.key.ifBlank { "e-$index" }
                val parent = if (edit.existingId != null) {
                    effectiveParentByKey[key] ?: edit.parentId?.takeIf { currentById.containsKey(it) }
                } else {
                    parentResolved[key] ?: resolveParent(edit, keyToDbId, currentById)
                }
                groups.getOrPut(parent) { ArrayList() }.add(key to edit)
            }
            for ((parent, group) in groups) {
                val baseExisting = base.values
                    .filter { row ->
                        row.id in currentById && currentById[row.id]?.parent_id == parent &&
                            group.any { it.second.existingId == row.id }
                    }
                    .sortedWith(compareBy({ it.sort }, { it.id }))
                    .map { it.id }
                val draftExisting = group.mapNotNull { it.second.existingId }
                    .filter { it in currentById }
                if (draftExisting != baseExisting) {
                    // 顺序改变：按草稿顺序重排该组所有存活子项
                    var sort = 0L
                    for ((key, edit) in group) {
                        val id = edit.existingId ?: keyToDbId[key] ?: continue
                        val row = db.yiqi.subsQueries.selectSubById(id).executeAsOneOrNull() ?: continue
                        if (row.deleted != 0L) continue
                        if (baseExisting.isNotEmpty() || row.sort != sort) {
                            // 新行已在插入时获得 sort；统一按用户顺序重写，已有行才计 updated
                            if (edit.existingId != null && row.sort != sort) {
                                db.yiqi.subsQueries.updateSubSort(sort, nowMillis, id)
                                updated++
                            } else if (edit.existingId == null && row.sort != sort) {
                                db.yiqi.subsQueries.updateSubSort(sort, nowMillis, id)
                            }
                        }
                        sort++
                    }
                }
            }
        }
        return SubtaskSaveResult(inserted, updated, deleted, skipped, conflicts)
    }

    private fun resolveParent(
        edit: SubtaskEdit,
        keyToDbId: Map<String, Long>,
        currentById: Map<Long, Subs>,
    ): Long? {
        val key = edit.parentKey
        if (!key.isNullOrBlank()) {
            keyToDbId[key]?.let { return it }
        }
        val direct = edit.parentId ?: return null
        // parentId 必须指向当前存活行；不能指向自身（由调用处无 self 场景，保守校验存在）
        return if (currentById.containsKey(direct) && direct != edit.existingId) direct else null
    }

    private fun nextSort(db: Db, taskId: Long, parentId: Long?): Long {
        val max = if (parentId == null) {
            db.yiqi.subsQueries.selectMaxSortForRoot(taskId).executeAsOneOrNull()?.MAX
        } else {
            db.yiqi.subsQueries.selectMaxSortForParent(taskId, parentId).executeAsOneOrNull()?.MAX
        }
        return (max ?: 0L) + 1L
    }

    /** 按草稿顺序整理成先序：保证父行排在其子行之前（同层保持输入顺序）。 */
    private fun orderEdits(edits: List<SubtaskEdit>): List<SubtaskEdit> {
        if (edits.size <= 1) return edits
        val keyed = edits.mapIndexed { index, e -> e.key.ifBlank { "e-$index" } to e }
        val byKey = keyed.toMap()
        val children = LinkedHashMap<String?, MutableList<Pair<String, SubtaskEdit>>>()
        for ((key, e) in keyed) {
            val parent = e.parentKey?.takeIf { it != key && it in byKey }
            children.getOrPut(parent) { ArrayList() }.add(key to e)
        }
        val out = ArrayList<SubtaskEdit>(edits.size)
        val visited = HashSet<String>()
        fun walk(parent: String?) {
            for ((key, e) in children[parent].orEmpty()) {
                if (!visited.add(key)) continue
                out += e
                walk(key)
            }
        }
        walk(null)
        // 环路/悬空父级兜底：保持输入顺序追加
        for ((key, e) in keyed) if (visited.add(key)) out += e
        return out
    }
}
