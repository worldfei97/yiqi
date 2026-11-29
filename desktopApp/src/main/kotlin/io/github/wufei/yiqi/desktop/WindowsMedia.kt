package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import io.github.wufei.yiqi.db.Db
import io.github.wufei.yiqi.notes.NoteUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import java.io.FilenameFilter
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO

data class StagedDesktopMedia(
    val path: String,
    val mime: String,
    val size: Long,
    val duration: Long = 0L,
    val sha256: String = "",
)

/**
 * Windows 原生媒体与文件辅助：
 * 1. 通过 Shell32 IShellItemImageFactory 提取视频真实封面帧（零外部依赖，结果持久化缓存到 thumbs/）；
 * 2. 图片后台异步缩略图解码与有界 LRU 内存缓存；
 * 3. Windows 原生 FileDialog 文件打开/保存对话框；
 * 4. 在资源管理器中定位文件/打开文件夹、剪贴板导入、安全清理无引用磁盘媒体。
 */
object WindowsMedia {
    private val thumbDir = File(DesktopApp.dataDir, "thumbs").apply { mkdirs() }
    private val memCache = ConcurrentHashMap<String, ImageBitmap>()
    private val imageThumbCache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 96
        },
    )

    /** COM STA 专用单线程，避免在非 STA 线程调用 Shell 接口导致异常。 */
    private val comExecutor = Executors.newSingleThreadExecutor { r ->
        Thread({
            Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED)
            try {
                r.run()
            } finally {
                Ole32.INSTANCE.CoUninitialize()
            }
        }, "yiqi-shell-thumbs").apply { isDaemon = true }
    }
    private val comDispatcher = comExecutor.asCoroutineDispatcher()

    private interface Shell32Ext : StdCallLibrary {
        fun SHCreateItemFromParsingName(
            pszPath: WString,
            pbc: Pointer?,
            riid: Guid.REFIID,
            ppv: PointerByReference,
        ): WinNT.HRESULT

        companion object {
            val INSTANCE: Shell32Ext = Native.load("shell32", Shell32Ext::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    private val IID_ISHELLITEMIMAGEFACTORY = Guid.REFIID(Guid.IID("{bcc18b79-ba16-442f-80c4-8a59c30c463b}"))

    /** 后台异步解码并按需等比缩小图片缩略图（带 LRU 缓存，避免多图卡顿）。 */
    suspend fun loadImageThumb(file: File, maxDim: Int = 640): ImageBitmap? {
        if (!file.isFile) return null
        val cacheKey = "${file.name}_${file.length()}_${file.lastModified()}_$maxDim"
        imageThumbCache[cacheKey]?.let { return it }

        return withContext(Dispatchers.IO) {
            val decoded = runCatching {
                val bi = ImageIO.read(file)
                if (bi != null) {
                    val w = bi.width
                    val h = bi.height
                    val longest = maxOf(w, h)
                    val target = if (longest > maxDim && longest > 0) {
                        val scale = maxDim.toDouble() / longest.toDouble()
                        val nw = (w * scale).toInt().coerceAtLeast(1)
                        val nh = (h * scale).toInt().coerceAtLeast(1)
                        BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB).also { scaled ->
                            val g = scaled.createGraphics()
                            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                            g.drawImage(bi, 0, 0, nw, nh, null)
                            g.dispose()
                        }
                    } else {
                        bi
                    }
                    target.toComposeImageBitmap()
                } else {
                    file.readBytes().decodeToImageBitmap()
                }
            }.getOrNull()
            if (decoded != null) {
                imageThumbCache[cacheKey] = decoded
            }
            decoded
        }
    }

    /** 后台异步解码原图（灯箱全屏预览使用）。 */
    suspend fun loadFullImage(file: File): ImageBitmap? {
        if (!file.isFile) return null
        return withContext(Dispatchers.IO) {
            runCatching { file.readBytes().decodeToImageBitmap() }.getOrNull()
        }
    }

    /** 驱逐指定文件名的内存缓存（文件被删时调用）。 */
    fun evictMediaCache(relPath: String) {
        val prefix = "${File(relPath).name}_"
        synchronized(imageThumbCache) {
            val it = imageThumbCache.keys.iterator()
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove()
            }
        }
        memCache.keys.removeIf { it.startsWith(prefix) }
    }

    /**
     * 安全删除 mediaDir 下不再被任何附件记录（含回收站/软删墓碑行）引用的磁盘媒体文件。
     * 调用方应在数据库记录删除后调用，确保共享同一文件名的其他记事/想法及回收站恢复不受影响。
     */
    fun deleteUnusedMediaFiles(db: Db, candidatePaths: Collection<String>, mediaDir: File = DesktopApp.mediaDir) {
        if (candidatePaths.isEmpty()) return
        val stillReferenced = db.yiqi.attachmentsQueries.selectAllAttachments().executeAsList()
            .mapTo(HashSet()) { it.path }
        for (path in candidatePaths.distinct()) {
            if (path.isNotBlank() && path !in stillReferenced) {
                val file = mediaDir.resolve(path)
                // 删除前先停掉可能正在播放的同一音频，避免 Windows 文件句柄被占用或播放器继续读到已删文件
                DesktopAudioPlayer.stopIfMatches(file)
                runCatching { file.delete() }
                evictMediaCache(path)
            }
        }
    }

    /** 使用 Windows 原生 FileDialog 选择一个或多个文件。必须在 Swing/AWT EDT 调用。 */
    fun pickOpenFiles(
        title: String,
        extensions: List<String>? = null,
        multiSelect: Boolean = true,
    ): List<File> {
        val owner = Frame.getFrames().firstOrNull { it.isShowing }
        val dialog = FileDialog(owner, title, FileDialog.LOAD).apply {
            isMultipleMode = multiSelect
            if (!extensions.isNullOrEmpty()) {
                // Windows FileDialog 原生过滤器格式：*.png;*.jpg;*.webp
                file = extensions.joinToString(";") { "*.${it.trimStart('.')}" }
                filenameFilter = FilenameFilter { _, name ->
                    val ext = name.substringAfterLast('.', "").lowercase()
                    ext in extensions.map { it.lowercase().trimStart('.') }
                }
            }
        }
        dialog.isVisible = true
        val files = dialog.files?.filter { it.isFile }.orEmpty()
        if (files.isNotEmpty()) return files
        val singleDir = dialog.directory
        val singleFile = dialog.file
        return if (singleDir != null && singleFile != null) {
            listOf(File(singleDir, singleFile)).filter { it.isFile }
        } else {
            emptyList()
        }
    }

    /** 使用 Windows 原生 FileDialog 选择保存路径。必须在 Swing/AWT EDT 调用。 */
    fun pickSaveFile(
        title: String,
        defaultFileName: String,
        extension: String? = null,
    ): File? {
        val owner = Frame.getFrames().firstOrNull { it.isShowing }
        val dialog = FileDialog(owner, title, FileDialog.SAVE).apply {
            file = defaultFileName
        }
        dialog.isVisible = true
        val dir = dialog.directory ?: return null
        val name = dialog.file ?: return null
        val picked = File(dir, name)
        val ext = extension?.trimStart('.')
        return if (!ext.isNullOrBlank() && !picked.name.endsWith(".$ext", ignoreCase = true)) {
            File(picked.absolutePath + ".$ext")
        } else {
            picked
        }
    }

    suspend fun loadThumbnail(file: File, width: Int = 440, height: Int = 248): ImageBitmap? {
        if (!file.isFile) return null
        val cacheKey = "${file.name}_${file.length()}_${file.lastModified()}"
        memCache[cacheKey]?.let { return it }

        val thumbFile = File(thumbDir, "${cacheKey.hashCode().toUInt()}.png")
        if (thumbFile.isFile) {
            val cached = withContext(Dispatchers.IO) {
                runCatching { ImageIO.read(thumbFile)?.toComposeImageBitmap() }.getOrNull()
            }
            if (cached != null) {
                memCache[cacheKey] = cached
                return cached
            }
        }

        return withContext(comDispatcher) {
            val img = extractShellThumbnail(file, width, height) ?: return@withContext null
            runCatching { ImageIO.write(img, "png", thumbFile) }
            val composeBmp = img.toComposeImageBitmap()
            memCache[cacheKey] = composeBmp
            composeBmp
        }
    }

    private fun extractShellThumbnail(file: File, width: Int, height: Int): BufferedImage? {
        val ppv = PointerByReference()
        val hr = runCatching {
            Shell32Ext.INSTANCE.SHCreateItemFromParsingName(
                WString(file.absolutePath),
                null,
                IID_ISHELLITEMIMAGEFACTORY,
                ppv,
            )
        }.getOrNull() ?: return null
        if (hr.toInt() < 0) return null

        val factoryPtr = ppv.value ?: return null
        try {
            val vtable = factoryPtr.getPointer(0) ?: return null
            val getImageFn = Function.getFunction(vtable.getPointer(3L * Native.POINTER_SIZE), Function.ALT_CONVENTION)
            val packedSize = (height.toLong() shl 32) or (width.toLong() and 0xFFFFFFFFL)
            val phbm = PointerByReference()
            val res = getImageFn.invokeInt(arrayOf(factoryPtr, packedSize, 0x09, phbm))
            val hbmPtr = if (res >= 0) phbm.value else null
            if (hbmPtr == null) return null
            val hbm = WinDef.HBITMAP(hbmPtr)
            return try {
                hbitmapToBufferedImage(hbm)
            } finally {
                GDI32.INSTANCE.DeleteObject(hbm)
            }
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching {
                val vtable = factoryPtr.getPointer(0)
                if (vtable != null) {
                    val releaseFn = Function.getFunction(vtable.getPointer(2L * Native.POINTER_SIZE), Function.ALT_CONVENTION)
                    releaseFn.invokeInt(arrayOf(factoryPtr))
                }
            }
        }
    }

    private fun hbitmapToBufferedImage(hbm: WinDef.HBITMAP): BufferedImage? {
        val bm = WinGDI.BITMAP()
        if (GDI32.INSTANCE.GetObject(hbm, bm.size(), bm.pointer) == 0) return null
        bm.read()
        val w = bm.bmWidth.toInt()
        val h = bm.bmHeight.toInt()
        if (w <= 0 || h <= 0) return null

        val bmi = WinGDI.BITMAPINFO()
        bmi.bmiHeader.biSize = bmi.bmiHeader.size()
        bmi.bmiHeader.biWidth = w
        bmi.bmiHeader.biHeight = -h
        bmi.bmiHeader.biPlanes = 1
        bmi.bmiHeader.biBitCount = 32
        bmi.bmiHeader.biCompression = WinGDI.BI_RGB

        val pixels = IntArray(w * h)
        val mem = com.sun.jna.Memory(w.toLong() * h.toLong() * 4L)
        val hdc = User32.INSTANCE.GetDC(null)
        return try {
            val lines = GDI32.INSTANCE.GetDIBits(hdc, hbm, 0, h, mem, bmi, WinGDI.DIB_RGB_COLORS)
            if (lines == 0) return null
            mem.read(0, pixels, 0, pixels.size)
            var hasAlpha = false
            for (p in pixels) {
                if ((p ushr 24) != 0) {
                    hasAlpha = true
                    break
                }
            }
            if (!hasAlpha) {
                for (i in pixels.indices) pixels[i] = pixels[i] or (0xFF shl 24)
            }
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
            img.setRGB(0, 0, w, h, pixels, 0, w)
            img
        } finally {
            User32.INSTANCE.ReleaseDC(null, hdc)
        }
    }

    fun revealInExplorer(relPath: String) {
        val file = DesktopApp.mediaDir.resolve(relPath)
        if (!file.exists()) return
        runCatching {
            // 路径含空格时不能把 "/select,C:\..." 拼成一个参数（ProcessBuilder 会整体加引号），
            // 拆成两个参数让 explorer 自己拼接。
            ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
        }
    }

    fun openFolder(dir: File) {
        dir.mkdirs()
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(dir)
            else ProcessBuilder("explorer.exe", dir.absolutePath).start()
        }
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    }

    /** 检查系统剪贴板是否包含可直接粘贴为附件的文件列表或位图截图。 */
    fun hasClipboardMedia(): Boolean = try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val t = cb.getContents(null)
        t != null && (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor) || t.isDataFlavorSupported(DataFlavor.imageFlavor))
    } catch (_: Throwable) {
        false
    }

    fun hasClipboardText(): Boolean = try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        cb.getContents(null)?.isDataFlavorSupported(DataFlavor.stringFlavor) == true
    } catch (_: Throwable) {
        false
    }

    fun readClipboardText(): String? = try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val t = cb.getContents(null)
        if (t?.isDataFlavorSupported(DataFlavor.stringFlavor) == true) {
            t.getTransferData(DataFlavor.stringFlavor) as? String
        } else null
    } catch (_: Throwable) {
        null
    }

    /**
     * Ctrl+V 同时命中文本与图片时的取舍：
     * - 带文件列表：始终按附件；
     * - 单行 URL/图片文件名：多为图片自身附带的文本，仍按图片；
     * - 其他非空文本：优先文本（避免 Word/浏览器富文本被吞）。
     * 用户仍可用 Ctrl+Shift+V 强制粘贴纯文本。
     */
    fun preferClipboardText(): Boolean {
        if (!hasClipboardText() || !hasClipboardMedia()) return false
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val t = cb.getContents(null) ?: return false
        if (t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
        if (!t.isDataFlavorSupported(DataFlavor.imageFlavor)) return false
        val text = readClipboardText()?.trim().orEmpty()
        if (text.isBlank()) return false
        val singleLine = text.lineSequence().count { it.isNotBlank() } == 1
        val urlLike = singleLine && (
            text.startsWith("http://", ignoreCase = true) ||
                text.startsWith("https://", ignoreCase = true) ||
                text.matches(Regex(".*\\.(png|jpe?g|gif|webp|bmp)$", RegexOption.IGNORE_CASE))
            )
        if (urlLike) return false
        return true
    }

    /** 从系统剪贴板导入文件列表或截图到 mediaDir，返回携带 SHA-256 与音频时长的 [StagedDesktopMedia] 列表。 */
    fun importClipboardMediaWithMeta(): List<StagedDesktopMedia> = try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val t = cb.getContents(null)
        when {
            t == null -> emptyList()
            t.isDataFlavorSupported(DataFlavor.javaFileListFlavor) -> {
                @Suppress("UNCHECKED_CAST")
                val files = (t.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>).orEmpty()
                files.filter { it.isFile }.map { f -> importMediaWithMeta(f) }
            }
            t.isDataFlavorSupported(DataFlavor.imageFlavor) -> {
                val img = t.getTransferData(DataFlavor.imageFlavor) as? Image
                if (img == null) emptyList() else {
                    val buffered = if (img is BufferedImage) img else {
                        val w = img.getWidth(null).coerceAtLeast(1)
                        val h = img.getHeight(null).coerceAtLeast(1)
                        BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { bi ->
                            val g = bi.createGraphics()
                            g.drawImage(img, 0, 0, null)
                            g.dispose()
                        }
                    }
                    val stamp = LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss"))
                    val name = DesktopApp.nextUniqueMediaName("截图-$stamp.png")
                    val dest = DesktopApp.mediaDir.resolve(name)
                    ImageIO.write(buffered, "png", dest)
                    val hash = runCatching { NoteUtils.sha256(dest) }.getOrDefault("")
                    listOf(StagedDesktopMedia(name, "image/png", dest.length(), 0L, hash))
                }
            }
            else -> emptyList()
        }
    } catch (_: Throwable) {
        emptyList()
    }

    /** 导入媒体文件到 mediaDir，同时计算 SHA-256 与音频时长（ms）。 */
    fun importMediaWithMeta(source: File): StagedDesktopMedia {
        val (name, mime) = DesktopApp.importMediaFile(source)
        val dest = DesktopApp.mediaDir.resolve(name)
        val size = dest.takeIf { it.isFile }?.length() ?: source.length()
        val sha256 = runCatching { NoteUtils.sha256(dest) }.getOrDefault("")
        val duration = if (mime.startsWith("audio/")) {
            runCatching { WindowsAudio.probeDurationMs(dest) }.getOrDefault(0L)
        } else 0L
        return StagedDesktopMedia(name, mime, size, duration, sha256)
    }

    /** 从系统剪贴板导入文件列表或截图到 mediaDir，返回 (relPath, mime, size) 列表。 */
    fun importClipboardMedia(): List<Triple<String, String, Long>> =
        importClipboardMediaWithMeta().map { Triple(it.path, it.mime, it.size) }

    /** 清理缩略图缓存目录（清空回收站时调用）。 */
    fun clearThumbCache() {
        memCache.clear()
        synchronized(imageThumbCache) { imageThumbCache.clear() }
        runCatching { thumbDir.listFiles()?.forEach { it.delete() } }
    }
}
