package io.github.wufei.yiqi.core

import kotlinx.serialization.json.*
import java.util.UUID

/** Android 编辑器的 JSON 恢复入口。没有编辑起点的旧草稿先与当前步骤合并，再允许差分保存。 */
class TaskDraftRecovery private constructor(
    val baseline: SubtaskBaseline,
    val edits: List<SubtaskEdit>,
    private val json: JsonObject,
) {
    /** 字段缺失才回退。显式 null 表示草稿清除了排期或项目。 */
    fun nullableLong(key: String, fallback: Long?): Long? =
        if (key in json) json[key]?.jsonPrimitive?.longOrNull else fallback

    companion object {
        fun restore(raw: String, live: SubtaskBaseline): TaskDraftRecovery {
            val json = Json.parseToJsonElement(raw).jsonObject
            val saved = json["subs"] as? JsonArray
            val base = json["subsBase"] as? JsonArray
            val items = saved.orEmpty().map { value ->
                val row = value.jsonObject
                SubtaskEdit(
                    key = row.string("uid") ?: row.string("uuid") ?: UUID.randomUUID().toString(),
                    parentKey = row.string("parentKey"),
                    existingId = row.id("existingId"),
                    title = row.string("title").orEmpty(),
                    done = row["done"]?.jsonPrimitive?.booleanOrNull ?: false,
                    priority = row["priority"]?.jsonPrimitive?.longOrNull ?: 0L,
                    parentId = row.id("parentId"),
                )
            }
            if (base != null && saved != null) {
                val rows = base.map { value ->
                    val row = value.jsonObject
                    val id = row.id("id") ?: return@map null
                    SubtaskRow(
                        id, row.id("parentId"), row.string("title").orEmpty(),
                        row["done"]?.jsonPrimitive?.booleanOrNull ?: false,
                        row["priority"]?.jsonPrimitive?.longOrNull ?: 0L,
                        row["sort"]?.jsonPrimitive?.longOrNull ?: 0L,
                        row.string("uuid"),
                    )
                }.filterNotNull().associateBy { it.id }
                if (rows.size == base.size && rows.values.all { row ->
                        row.uuid == null || live.rows[row.id]?.let { it.uuid == row.uuid } != false
                    }) {
                    return TaskDraftRecovery(SubtaskBaseline(rows), items, json)
                }
            }

            // 老草稿的空数组、缺项和完成状态都不是操作记录。先完整展示当前数据库，
            // 仅补回无法匹配的新输入。重开后可正常编辑，自动保存也有了真实起点。
            val result = live.rows.values.mapTo(mutableListOf()) {
                SubtaskEdit(
                    key = it.uuid ?: "sub-${it.id}", existingId = it.id, title = it.title,
                    done = it.done, priority = it.priority, parentId = it.parentId,
                )
            }
            val claimed = items.mapNotNullTo(hashSetOf()) { it.existingId }
            for (entry in items) {
                if (entry.existingId != null || entry.title.isBlank()) continue
                val match = live.rows.values.firstOrNull {
                    it.id !in claimed && it.title.trim() == entry.title.trim() &&
                        (entry.parentId == null || it.parentId == entry.parentId)
                }
                if (match != null) claimed += match.id
                else result += entry.copy(parentId = entry.parentId?.takeIf { it in live.rows })
            }
            return TaskDraftRecovery(live, result, json)
        }

        private fun JsonObject.id(key: String) = this[key]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
        private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    }
}
