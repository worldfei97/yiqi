package io.github.wufei.yiqi.desktop

/**
 * 当前所有仍存活的记事编辑器控制器。
 *
 * 宽屏常驻面板、窄屏弹窗、全局搜索直达弹窗都可能同时持有未保存草稿；
 * 退出应用或跨域导航时统一从这里查询，避免只拦住某一个入口。
 */
object NoteDraftRegistry {
    private val controllers = LinkedHashSet<NoteEditorController>()

    @Synchronized
    fun register(controller: NoteEditorController) {
        controllers.add(controller)
    }

    @Synchronized
    fun unregister(controller: NoteEditorController) {
        controllers.remove(controller)
    }

    @Synchronized
    fun changedControllers(): List<NoteEditorController> =
        controllers.filter { it.hasChanges }.toList()

    fun anyChanges(): Boolean = changedControllers().isNotEmpty()
}
