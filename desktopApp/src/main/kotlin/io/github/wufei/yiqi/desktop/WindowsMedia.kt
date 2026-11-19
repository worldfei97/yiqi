package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.ImageBitmap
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
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * Windows 原生媒体辅助：
 * 1. 通过 Shell32 IShellItemImageFactory 提取视频真实封面帧（零外部依赖，结果持久化缓存到 thumbs/）；
 * 2. 支持在 Windows 资源管理器中定位选中文件；
 * 3. 友好的文件大小格式化。
 */
object WindowsMedia {
    private val thumbDir = File(DesktopApp.dataDir, "thumbs").apply { mkdirs() }
    private val memCache = ConcurrentHashMap<String, ImageBitmap>()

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

    suspend fun loadThumbnail(file: File, width: Int = 440, height: Int = 248): ImageBitmap? {
        if (!file.isFile) return null
        val cacheKey = "${file.name}_${file.length()}_${file.lastModified()}"
        memCache[cacheKey]?.let { return it }

        val thumbFile = File(thumbDir, "${cacheKey.hashCode().toUInt()}.png")
        if (thumbFile.isFile) {
            val cached = runCatching { ImageIO.read(thumbFile)?.toComposeImageBitmap() }.getOrNull()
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
            // IShellItemImageFactory::GetImage 在 vtable 第 3 槽（0:QI 1:AddRef 2:Release 3:GetImage）
            val getImageFn = Function.getFunction(vtable.getPointer(3L * Native.POINTER_SIZE), Function.ALT_CONVENTION)
            // x64 Windows 按值传递 8 字节 SIZE{cx, cy} 等价于单 64-bit 参数 (cy<<32 | cx)
            val packedSize = (height.toLong() shl 32) or (width.toLong() and 0xFFFFFFFFL)
            val phbm = PointerByReference()
            // 优先 SIIGBF_THUMBNAILONLY (0x08) | SIIGBF_BIGGERSIZEOK (0x01)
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
        bmi.bmiHeader.biHeight = -h // top-down DIB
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
            // 确保 Alpha 通道不透明（部分视频缩略图 alpha 字节为 0）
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
            ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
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

    /** 从系统剪贴板导入文件列表或截图到 mediaDir，返回 (relPath, mime, size) 列表。 */
    fun importClipboardMedia(): List<Triple<String, String, Long>> = try {
        val cb = Toolkit.getDefaultToolkit().systemClipboard
        val t = cb.getContents(null)
        when {
            t == null -> emptyList()
            t.isDataFlavorSupported(DataFlavor.javaFileListFlavor) -> {
                @Suppress("UNCHECKED_CAST")
                val files = (t.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>).orEmpty()
                files.filter { it.isFile }.map { f ->
                    val (name, mime) = DesktopApp.importMediaFile(f)
                    Triple(name, mime, f.length())
                }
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
                    listOf(Triple(name, "image/png", dest.length()))
                }
            }
            else -> emptyList()
        }
    } catch (_: Throwable) {
        emptyList()
    }

    /** 清理缩略图缓存目录（清空回收站时调用）。 */
    fun clearThumbCache() {
        memCache.clear()
        runCatching { thumbDir.listFiles()?.forEach { it.delete() } }
    }
}
