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
import java.awt.geom.AffineTransform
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

    /** 视频封面内存缓存（有界 LRU，与图片缩略图缓存一致，避免长期驻留无上限增长）。 */
    private val memCache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 64
        },
    )

    /** thumbs/ 磁盘缓存文件名（与旧版 32-bit hashCode 命名保持兼容）。 */
    private fun thumbFileName(cacheKey: String): String = "${cacheKey.hashCode().toUInt()}.png"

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

    /** 后台异步解码并按需等比缩小图片缩略图（带 LRU 缓存，避免多图卡顿；JPEG 自动按 EXIF 方向转正）。 */
    suspend fun loadImageThumb(file: File, maxDim: Int = 640): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val cacheKey = "${file.name}_${file.length()}_${file.lastModified()}_$maxDim"
        imageThumbCache[cacheKey]?.let { return@withContext it }

        val decoded = runCatching {
            val bi = readImageHonoringExif(file, maxDim = maxDim)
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

    private val fullImageCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(12, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 10
        },
    )

    /** 后台异步解码原图（灯箱全屏预览使用；JPEG 自动按 EXIF 方向转正，带小型 LRU 缓存）。 */
    suspend fun loadFullImage(file: File): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val key = "${file.name}_${file.length()}_${file.lastModified()}"
        fullImageCache[key]?.let { return@withContext it }
        val bmp = runCatching {
            // Android 竖拍 JPEG 的 EXIF Orientation 会被 Skia 默认忽略，先走 ImageIO 转正；
            // 其他格式（webp 等）保持原有 Skia 解码路径。
            readImageHonoringExif(file, maxDim = null)?.toComposeImageBitmap()
                ?: file.readBytes().decodeToImageBitmap()
        }.getOrNull()
        if (bmp != null) fullImageCache[key] = bmp
        bmp
    }

    /**
     * 仅读取 JPEG 前 64KB 头部解析 EXIF Orientation，避免二次读取整个多 MB 原文件；
     * 提供 [maxDim] 时启用 ImageReader 子采样解码降低内存占用。
     */
    private fun readImageHonoringExif(file: File, maxDim: Int? = null): BufferedImage? {
        val bi = runCatching {
            if (maxDim != null && maxDim > 0) {
                ImageIO.createImageInputStream(file)?.use { iis ->
                    val readers = ImageIO.getImageReaders(iis)
                    if (readers.hasNext()) {
                        val reader = readers.next()
                        try {
                            reader.input = iis
                            val w = reader.getWidth(0)
                            val h = reader.getHeight(0)
                            val longest = maxOf(w, h)
                            val subsample = (longest / (maxDim * 2)).coerceAtLeast(1)
                            val param = reader.defaultReadParam
                            if (subsample > 1) param.setSourceSubsampling(subsample, subsample, 0, 0)
                            reader.read(0, param)
                        } finally {
                            reader.dispose()
                        }
                    } else null
                }
            } else {
                ImageIO.read(file)
            }
        }.getOrNull() ?: return null
        val ext = file.extension.lowercase()
        if (ext != "jpg" && ext != "jpeg") return bi
        val header = runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(65_536)
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                if (total == buf.size) buf else buf.copyOf(total)
            }
        }.getOrNull() ?: return bi
        val orientation = runCatching { jpegExifOrientation(header) }.getOrDefault(1)
        if (orientation !in 2..8) return bi
        return runCatching { applyExifOrientation(bi, orientation) }.getOrNull() ?: bi
    }

    /** 解析 JPEG APP1/Exif 段中的 IFD0 Orientation（1..8），非 JPEG、无 Exif 或解析失败返回 1。 */
    internal fun jpegExifOrientation(bytes: ByteArray): Int {
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return 1
        var i = 2
        while (i + 4 <= bytes.size) {
            if (bytes[i] != 0xFF.toByte()) return 1
            val marker = bytes[i + 1].toInt() and 0xFF
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                i += 2
                continue
            }
            if (marker == 0xDA || marker == 0xD9) return 1 // 进入扫描数据也没找到 APP1
            val len = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
            if (len < 2) return 1
            if (marker == 0xE1 && i + 4 + 6 <= bytes.size) {
                val seg = bytes.copyOfRange(i + 4, minOf(i + 2 + len, bytes.size))
                val o = parseExifOrientationSegment(seg)
                if (o != null) return o
            }
            i += 2 + len
        }
        return 1
    }

    private fun parseExifOrientationSegment(seg: ByteArray): Int? {
        if (seg.size < 8) return null
        if (seg[0] != 'E'.code.toByte() || seg[1] != 'x'.code.toByte() ||
            seg[2] != 'i'.code.toByte() || seg[3] != 'f'.code.toByte() ||
            seg[4] != 0.toByte() || seg[5] != 0.toByte()
        ) {
            return null
        }
        val tiff = 6
        val bigEndian = when (seg[tiff]) {
            'M'.code.toByte() -> true
            'I'.code.toByte() -> false
            else -> return null
        }
        fun u16(off: Int): Int {
            val b0 = seg[off].toInt() and 0xFF
            val b1 = seg[off + 1].toInt() and 0xFF
            return if (bigEndian) (b0 shl 8) or b1 else (b1 shl 8) or b0
        }
        fun u32(off: Int): Int {
            val parts = IntArray(4) { k -> seg[off + k].toInt() and 0xFF }
            return if (bigEndian) {
                (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
            } else {
                (parts[3] shl 24) or (parts[2] shl 16) or (parts[1] shl 8) or parts[0]
            }
        }
        if (u16(tiff + 2) != 42) return null
        val ifd0 = tiff + u32(tiff + 4)
        if (ifd0 < 0 || ifd0 + 2 > seg.size) return null
        val count = u16(ifd0)
        for (k in 0 until count) {
            val entry = ifd0 + 2 + k * 12
            if (entry + 12 > seg.size) break
            if (u16(entry) == 0x0112) {
                return u16(entry + 8).takeIf { it in 1..8 }
            }
        }
        return null
    }

    /** 按 EXIF Orientation 1..8 仿射变换转正（5–8 为需要交换宽高的旋转/翻转组合）。 */
    internal fun applyExifOrientation(img: BufferedImage, orientation: Int): BufferedImage {
        val w = img.width
        val h = img.height
        val (transform, outW, outH) = when (orientation) {
            2 -> Triple(AffineTransform(-1.0, 0.0, 0.0, 1.0, w.toDouble(), 0.0), w, h)
            3 -> Triple(AffineTransform(-1.0, 0.0, 0.0, -1.0, w.toDouble(), h.toDouble()), w, h)
            4 -> Triple(AffineTransform(1.0, 0.0, 0.0, -1.0, 0.0, h.toDouble()), w, h)
            5 -> Triple(AffineTransform(0.0, 1.0, 1.0, 0.0, 0.0, 0.0), h, w)
            6 -> Triple(AffineTransform(0.0, 1.0, -1.0, 0.0, h.toDouble(), 0.0), h, w)
            7 -> Triple(AffineTransform(0.0, -1.0, -1.0, 0.0, h.toDouble(), w.toDouble()), h, w)
            8 -> Triple(AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, w.toDouble()), h, w)
            else -> return img
        }
        val out = BufferedImage(
            outW,
            outH,
            if (img.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB,
        )
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.transform(transform)
        g.drawImage(img, 0, 0, null)
        g.dispose()
        return out
    }

    /** 驱逐指定文件名的内存与磁盘缩略图缓存（文件被删时调用）。 */
    fun evictMediaCache(relPath: String) {
        val prefix = "${File(relPath).name}_"
        synchronized(imageThumbCache) {
            val it = imageThumbCache.keys.iterator()
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove()
            }
        }
        synchronized(fullImageCache) {
            val it = fullImageCache.keys.iterator()
            while (it.hasNext()) {
                if (it.next().startsWith(prefix)) it.remove()
            }
        }
        synchronized(memCache) {
            memCache.keys.removeIf { key ->
                val matches = key.startsWith(prefix)
                if (matches) runCatching { File(thumbDir, thumbFileName(key)).delete() }
                matches
            }
        }
        WindowsAudio.evictWaveformCache(relPath)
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
        val owner = Frame.getFrames().firstOrNull { it.isActive && it.isShowing }
            ?: Frame.getFrames().firstOrNull { it.isShowing && it.title.startsWith("意栖") }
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
        return try {
            dialog.isVisible = true
            val files = dialog.files?.filter { it.isFile }.orEmpty()
            if (files.isNotEmpty()) files
            else {
                val singleDir = dialog.directory
                val singleFile = dialog.file
                if (singleDir != null && singleFile != null) {
                    listOf(File(singleDir, singleFile)).filter { it.isFile }
                } else {
                    emptyList()
                }
            }
        } finally {
            dialog.dispose()
        }
    }

    /** 使用 Windows 原生 FileDialog 选择保存路径。必须在 Swing/AWT EDT 调用。 */
    fun pickSaveFile(
        title: String,
        defaultFileName: String,
        extension: String? = null,
    ): File? {
        val owner = Frame.getFrames().firstOrNull { it.isActive && it.isShowing }
            ?: Frame.getFrames().firstOrNull { it.isShowing && it.title.startsWith("意栖") }
        val dialog = FileDialog(owner, title, FileDialog.SAVE).apply {
            file = defaultFileName
        }
        return try {
            dialog.isVisible = true
            val dir = dialog.directory ?: return null
            val name = dialog.file ?: return null
            val picked = File(dir, name)
            val ext = extension?.trimStart('.')
            if (!ext.isNullOrBlank() && !picked.name.endsWith(".$ext", ignoreCase = true)) {
                File(picked.absolutePath + ".$ext")
            } else {
                picked
            }
        } finally {
            dialog.dispose()
        }
    }

    suspend fun loadThumbnail(file: File, width: Int = 440, height: Int = 248): ImageBitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val cacheKey = "${file.name}_${file.length()}_${file.lastModified()}_${width}x$height"
        memCache[cacheKey]?.let { return@withContext it }

        val thumbFile = File(thumbDir, thumbFileName(cacheKey))
        if (thumbFile.isFile) {
            val cached = runCatching { ImageIO.read(thumbFile)?.toComposeImageBitmap() }.getOrNull()
            if (cached != null) {
                memCache[cacheKey] = cached
                return@withContext cached
            }
        }

        return@withContext withContext(comDispatcher) {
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
        val t = try {
            Toolkit.getDefaultToolkit().systemClipboard.getContents(null)
        } catch (_: Throwable) {
            return false
        } ?: return false
        val hasText = try {
            t.isDataFlavorSupported(DataFlavor.stringFlavor)
        } catch (_: Throwable) {
            false
        }
        if (!hasText) return false
        val hasFiles = try {
            t.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
        } catch (_: Throwable) {
            false
        }
        if (hasFiles) return false
        val hasImage = try {
            t.isDataFlavorSupported(DataFlavor.imageFlavor)
        } catch (_: Throwable) {
            false
        }
        if (!hasImage) return false
        val text = try {
            (t.getTransferData(DataFlavor.stringFlavor) as? String)?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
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
                        val trackerCanvas = java.awt.Canvas()
                        runCatching {
                            val tracker = java.awt.MediaTracker(trackerCanvas)
                            tracker.addImage(img, 0)
                            tracker.waitForID(0, 3000L)
                        }
                        val w = img.getWidth(trackerCanvas)
                        val h = img.getHeight(trackerCanvas)
                        if (w <= 0 || h <= 0) return emptyList()
                        BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { bi ->
                            val g = bi.createGraphics()
                            g.drawImage(img, 0, 0, null)
                            g.dispose()
                        }
                    }
                    val stamp = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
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
