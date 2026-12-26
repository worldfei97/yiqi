package io.github.wufei.yiqi.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import io.github.wufei.yiqi.notes.IdeaActions
import io.github.wufei.yiqi.notes.NoteUtils
import java.io.File

/** 外部系统分享（`ACTION_SEND` / `ACTION_SEND_MULTIPLE`）提取后的载荷。 */
internal data class SharedIdeaPayload(
    val text: String,
    val imageUris: List<Uri>,
) {
    val isEmpty: Boolean get() = text.isBlank() && imageUris.isEmpty()
}

internal object ShareIntake {

    fun extractPayload(intent: Intent?): SharedIdeaPayload? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null

        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val text = listOf(subject, body)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")

        val uris = ArrayList<Uri>()
        when (action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (uri != null) uris += uri
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (list != null) uris += list.filterNotNull()
            }
        }
        val payload = SharedIdeaPayload(text = text, imageUris = uris.distinct())
        return payload.takeUnless { it.isEmpty }
    }

    /** 清理已消费的分享 Intent，避免旋转屏幕或深浅切换时重复写入。 */
    fun clearIntent(intent: Intent) {
        intent.action = Intent.ACTION_MAIN
        intent.type = null
        intent.removeExtra(Intent.EXTRA_TEXT)
        intent.removeExtra(Intent.EXTRA_SUBJECT)
        intent.removeExtra(Intent.EXTRA_STREAM)
    }

    /** 在 IO 线程复制分享图片、计算 SHA-256 并写入 `ideas` 表。 */
    fun commitSharedIdea(context: Context, app: App, payload: SharedIdeaPayload): Long? {
        val attachments = payload.imageUris.mapNotNull { uri ->
            val staged = importIdeaImageUri(context, app, uri) ?: return@mapNotNull null
            val file = File(app.mediaDir, staged.name)
            if (!file.isFile) return@mapNotNull null
            IdeaActions.IdeaAttachmentInput(
                path = staged.name,
                mime = staged.mime,
                size = file.length(),
                duration = staged.duration,
                sha256 = NoteUtils.sha256(file),
            )
        }
        if (payload.text.isBlank() && attachments.isEmpty()) return null
        val created = IdeaActions.createIdea(app.db, payload.text, attachments, System.currentTimeMillis())
        if (created == null && attachments.isNotEmpty()) {
            NoteUtils.deleteUnusedMediaFiles(app.db, app.mediaDir, attachments.map { it.path })
        }
        return created
    }
}
