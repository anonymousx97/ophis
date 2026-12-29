package com.anonymousx97.ophis.dev

import com.anonymousx97.ophis.module.ModuleConfig
import com.anonymousx97.ophis.module.ModuleInstallResult
import com.anonymousx97.ophis.service.GestureSpec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.Socket

@RunWith(RobolectricTestRunner::class)
class DevModeServerTest {

    @Test
    fun enforcesLoopbackAndBearerTokenAcrossCommands() {
        var token = DevModeConfig.generateToken()
        assertEquals(64, token.length)
        var reloadedId: String? = "unset"
        var toggled: Pair<String, Boolean>? = null

        val server = DevModeServer(
            port = 0,
            tokenProvider = { token },
            handler = object : DevModeHandler {
                override fun eval(code: String) = true to "eval:$code"
                override fun dump() = Triple(true, 2, "{}")
                override fun pushModule(fileName: String, bytes: ByteArray) =
                    ModuleInstallResult.Success(ModuleConfig("demo"))
                override fun onModuleInstalled(moduleId: String) {}
                override fun reload(moduleId: String?) { reloadedId = moduleId }
                override fun toggle(moduleId: String, enabled: Boolean): Boolean {
                    toggled = moduleId to enabled
                    return true
                }
                override fun logs(clear: Boolean) = 1 to "line1"
                override fun execGlobalAction(actionId: Int) = actionId == 1
                override fun execNodeAction(ref: Int, actionId: Int, args: Map<String, Any?>?) = true
                override fun execGesture(spec: GestureSpec) = spec.strokes.isNotEmpty()
            }
        )
        assertTrue(server.start())
        try {
            fun send(json: String): JSONObject {
                Socket(InetAddress.getLoopbackAddress(), server.boundPort).use { sock ->
                    sock.soTimeout = 3_000
                    sock.getOutputStream().write((json + "\n").toByteArray(Charsets.UTF_8))
                    sock.getOutputStream().flush()
                    val resp = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).readLine()
                    return JSONObject(resp)
                }
            }

            // Wrong token rejected
            val bad = send(JSONObject().put("token", "wrong").put("cmd", "logs").toString())
            assertFalse(bad.getBoolean("ok"))
            assertEquals("unauthorized", bad.getString("error"))

            // Valid commands accepted
            val evalRes = send(JSONObject().put("token", token).put("cmd", "eval").put("code", "1+1").toString())
            assertTrue(evalRes.getBoolean("ok"))
            assertEquals("eval:1+1", evalRes.getString("result"))

            val logsRes = send(JSONObject().put("token", token).put("cmd", "logs").toString())
            assertTrue(logsRes.getBoolean("ok"))
            assertEquals("line1", logsRes.getString("logs"))

            val toggleRes = send(JSONObject().put("token", token).put("cmd", "toggle").put("id", "demo").put("enabled", false).toString())
            assertTrue(toggleRes.getBoolean("ok"))
            assertEquals("demo" to false, toggled)

            val reloadRes = send(JSONObject().put("token", token).put("cmd", "reload").toString())
            assertTrue(reloadRes.getBoolean("ok"))
            assertEquals(null, reloadedId)

            val pushRes = send(JSONObject().put("token", token).put("cmd", "push_module").put("name", "demo.py").put("content", "ID = \"demo\"").toString())
            assertTrue(pushRes.getBoolean("ok"))
            assertEquals("demo", pushRes.getString("id"))

            val actRes = send(JSONObject().put("token", token).put("cmd", "exec_action").put("type", "global").put("action_id", 1).toString())
            assertTrue(actRes.getBoolean("ok"))

            // Regenerated token invalidates the old one
            val oldToken = token
            token = DevModeConfig.generateToken()
            val staleRes = send(JSONObject().put("token", oldToken).put("cmd", "logs").toString())
            assertFalse(staleRes.getBoolean("ok"))
            assertEquals("unauthorized", staleRes.getString("error"))
        } finally {
            server.close()
        }
    }
}
