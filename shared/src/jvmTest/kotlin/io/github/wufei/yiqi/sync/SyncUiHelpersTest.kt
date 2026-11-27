package io.github.wufei.yiqi.sync

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SyncUiHelpersTest {

    @Test
    fun `服务器地址校验覆盖空值与常见格式错误`() {
        assertEquals("请填写同步服务器地址", SyncServerUrl.validationError("   "))
        assertEquals("服务器地址需以 http:// 或 https:// 开头", SyncServerUrl.validationError("127.0.0.1:8742"))
        assertEquals("服务器地址不能包含空格", SyncServerUrl.validationError("http://127.0.0.1:8742/ yiqi"))
        assertEquals("服务器地址缺少主机名，例如 http://192.168.1.10:8742", SyncServerUrl.validationError("http://"))
        assertEquals("服务器地址不要包含 ? 或 # 参数", SyncServerUrl.validationError("http://127.0.0.1:8742/?x=1"))
    }

    @Test
    fun `服务器地址校验接受局域网与带路径的合法地址`() {
        assertNull(SyncServerUrl.validationError("http://127.0.0.1:8742"))
        assertNull(SyncServerUrl.validationError("https://sync.example.com/yiqi"))
        assertNull(SyncServerUrl.validationError(" http://192.168.1.10:8742/ "))
        assertEquals("http://127.0.0.1:8742", SyncServerUrl.normalize(" http://127.0.0.1:8742/ "))
    }

    @Test
    fun `登录错误映射为友好中文且不泄露服务端英文原文`() {
        assertEquals(
            "该邮箱已注册，请直接登录",
            SyncErrorText.login(SyncException(409, "email_exists", "Email is already registered")),
        )
        assertEquals(
            "邮箱或密码不正确，请检查后重试",
            SyncErrorText.login(SyncException(401, "unauthorized", "Invalid email or password")),
        )
        assertEquals(
            "服务器返回 HTTP 418，请稍后重试",
            SyncErrorText.login(SyncException(418, "teapot", "I am a teapot")),
        )
    }

    @Test
    fun `同步与网络错误映射为中文提示`() {
        assertEquals(
            "登录状态已失效，请重新登录",
            SyncErrorText.sync(SyncException(401, "unauthorized", "Invalid or expired access token")),
        )
        assertEquals(
            "找不到同步服务器，请检查地址是否正确",
            SyncErrorText.sync(UnknownHostException("sync.local")),
        )
        assertEquals(
            "无法连接同步服务器，请检查地址、端口与网络",
            SyncErrorText.sync(ConnectException("Connection refused")),
        )
        assertEquals(
            "连接同步服务器超时，请检查网络或服务器状态",
            SyncErrorText.sync(SocketTimeoutException("timeout")),
        )
        assertEquals(
            "网络连接异常，请稍后重试",
            SyncErrorText.sync(IOException("socket closed")),
        )
    }

    @Test
    fun `服务端中文提示原样保留`() {
        assertEquals(
            "服务器维护中，请稍后再试",
            SyncErrorText.sync(SyncException(503, "maintenance", "服务器维护中，请稍后再试")),
        )
    }
}
