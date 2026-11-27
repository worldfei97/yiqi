package io.github.wufei.yiqi.db

/**
 * M1 兼容桥：供 M2/M3 迁移前的 desktopApp `NoteEditorPanel.kt` 旧版 9 参 `Attachments(...)` 调用保持源码兼容。
 */
@Deprecated("Use 12-argument Attachments constructor with idea, sha256, deleted")
@Suppress("FunctionName")
fun Attachments(
    _id: Long,
    note: Long,
    path: String,
    mime: String,
    size: Long,
    duration: Long,
    sort: Long,
    uuid: String?,
    updated_at: Long,
): Attachments = Attachments(
    _id = _id,
    note = note,
    idea = null,
    path = path,
    mime = mime,
    size = size,
    duration = duration,
    sort = sort,
    sha256 = "",
    deleted = 0L,
    uuid = uuid,
    updated_at = updated_at,
)
