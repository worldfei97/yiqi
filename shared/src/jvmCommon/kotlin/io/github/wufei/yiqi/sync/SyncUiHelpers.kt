package io.github.wufei.yiqi.sync

import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.serialization.SerializationException

/**
 * 同步服务器地址的格式校验（Android / Windows 共用）。
 *
 * 只接受 `http://` 或 `https://` 开头的绝对地址，允许带端口与路径前缀；
 * 拒绝空值、空格、账号密码、查询参数与非法端口，避免把明显的输入错误直接发到网络上。
 */
object SyncServerUrl {
    /** 返回可直接展示的中文错误；地址合法时返回 null。 */
    fun validationError(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "请填写同步服务器地址"
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return "服务器地址需以 http:// 或 https:// 开头"
        }
        if (trimmed.any { it.isWhitespace() }) return "服务器地址不能包含空格"
        val authority = trimmed.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isBlank()) return "服务器地址缺少主机名，例如 http://192.168.1.10:8742"
        val uri = runCatching { URI(trimmed.trimEnd('/')) }.getOrNull()
            ?: return "服务器地址格式不正确，请检查后重试"
        if (uri.scheme.isNullOrBlank() || uri.host.isNullOrBlank()) {
            return "服务器地址缺少主机名，例如 http://192.168.1.10:8742"
        }
        if (uri.port !in -1..65535) return "端口号需在 1–65535 之间"
        if (uri.userInfo != null) return "服务器地址中请不要包含用户名或密码"
        if (uri.query != null || uri.fragment != null) {
            return "服务器地址不要包含 ? 或 # 参数"
        }
        return null
    }

    /** 去掉首尾空白与末尾斜杠，保持与 SyncEngine 的请求拼接方式一致。 */
    fun normalize(raw: String): String = raw.trim().trimEnd('/')
}

/**
 * 把同步底层异常映射为面向用户的中文提示，避免把 IOException / HTTP 英文原文直接透传。
 * 服务端返回的中文业务提示会原样保留。
 */
object SyncErrorText {
    /** 登录 / 注册场景。 */
    fun login(error: Throwable): String = friendly(error, auth = true)

    /** 同步、设备管理等已登录场景。 */
    fun sync(error: Throwable): String = friendly(error, auth = false)

    private fun friendly(error: Throwable, auth: Boolean): String {
        val chain = generateSequence(error) { it.cause }.toList()
        chain.firstOrNull { it is SyncException }?.let { return mapSyncException(it as SyncException, auth) }
        mapNetworkError(chain)?.let { return it }
        val fallback = error.message?.trim().orEmpty()
        return if (fallback.containsCjk()) {
            fallback
        } else {
            "请稍后重试"
        }
    }

    private fun mapSyncException(e: SyncException, auth: Boolean): String {
        val serverMessage = e.message?.trim().orEmpty()
        return when {
            e.code == "invalid_server" || e.status == 0 ->
                serverMessage.ifBlank { "服务器地址无效，请检查后重试" }
            e.code == "email_exists" -> "该邮箱已注册，请直接登录"
            e.code == "not_logged_in" -> "请先登录账号"
            e.code == "device_revoked" -> "此设备已被远程注销，请重新登录"
            e.code == "unauthorized" && auth -> "邮箱或密码不正确，请检查后重试"
            e.code == "unauthorized" -> "登录状态已失效，请重新登录"
            serverMessage.containsCjk() -> serverMessage
            e.status == 400 && serverMessage.contains("password", ignoreCase = true) -> "密码至少需要 6 位"
            e.status == 400 && serverMessage.contains("email", ignoreCase = true) -> "邮箱格式不正确"
            e.status == 401 && auth -> "邮箱或密码不正确，请检查后重试"
            e.status == 401 -> "登录状态已失效，请重新登录"
            e.status == 403 -> "当前账号无权执行此操作"
            e.status == 404 || e.code == "not_found" -> "未找到同步服务，请检查服务器地址与端口"
            e.status == 409 -> "服务器上已存在相同数据，请刷新后重试"
            e.status == 413 || e.code == "payload_too_large" -> "上传内容过大，服务器拒绝接收"
            e.status == 429 -> "请求过于频繁，请稍后再试"
            e.status in 500..599 -> "同步服务器暂时不可用，请稍后重试"
            else -> "服务器返回 HTTP ${e.status}，请稍后重试"
        }
    }

    private fun mapNetworkError(chain: List<Throwable>): String? {
        if (chain.any { it is UnknownHostException }) return "找不到同步服务器，请检查地址是否正确"
        if (chain.any { it is ConnectException }) return "无法连接同步服务器，请检查地址、端口与网络"
        if (chain.any { it is SocketTimeoutException }) return "连接同步服务器超时，请检查网络或服务器状态"
        if (chain.any { it is SSLException }) return "安全连接失败，请检查服务器的 HTTPS 证书"
        if (chain.any { it is MalformedURLException }) return "服务器地址格式不正确，请检查后重试"
        if (chain.any { it is SerializationException }) return "服务器返回了无法识别的数据，请确认地址指向 yiqi-sync 服务"
        if (chain.any { it is IOException }) return "网络连接异常，请稍后重试"
        return null
    }

    private fun String.containsCjk(): Boolean = any { it in '\u4e00'..'\u9fa5' }
}

/**
 * 自动同步失败退避阶梯：第 1 次失败仍按基础 5 分钟重试，之后 10 / 30 / 60 分钟封顶。
 * 成功同步会把连续失败次数清零，自动恢复基础间隔。
 */
object SyncBackoff {
    private const val BASE_INTERVAL_MS = 5 * 60_000L
    private val STEP_MS = longArrayOf(10 * 60_000L, 30 * 60_000L, 60 * 60_000L)

    fun delayMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 1) return BASE_INTERVAL_MS
        return STEP_MS[(consecutiveFailures - 2).coerceAtMost(STEP_MS.lastIndex)]
    }
}
