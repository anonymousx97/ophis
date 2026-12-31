package com.anonymousx97.rei.py

import android.app.Service
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Binder
import android.os.IBinder
import android.os.Process
import com.anonymousx97.rei.backgroundThreadFactory
import com.anonymousx97.rei.py.PyRpcChannel.Companion.decodeArgList
import com.anonymousx97.rei.py.PyRpcChannel.Companion.optBool
import com.anonymousx97.rei.py.PyRpcChannel.Companion.optInt
import com.anonymousx97.rei.py.PyRpcChannel.Companion.optString
import org.json.JSONArray
import org.json.JSONObject

/**
 * Isolated `:python` worker [Service] hosting the single Chaquopy CPython 3.13 interpreter.
 * Connects back to the main process (`p1`) over an abstract Unix [LocalSocket], verifies peer
 * UID, forwards [RemoteHostBridge] calls and logs to `p1`, and can be hard-killed on pause/restart
 * without disturbing `AssistantService` or the UI.
 */
class PythonWorkerService : Service() {

    companion object {
        const val EXTRA_SOCKET_NAME = "extra_socket_name"
    }

    private val localBinder = Binder()
    private val lock = Any()
    private var channel: PyRpcChannel? = null
    private lateinit var host: PythonHost
    private var remoteBridge: RemoteHostBridge? = null

    override fun onCreate() {
        super.onCreate()
        host = PythonHost(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder {
        val socketName = intent?.getStringExtra(EXTRA_SOCKET_NAME)?.takeIf { it.isNotBlank() }
        if (socketName != null) {
            backgroundThreadFactory("ReiPyConnect").newThread { connect(socketName) }.start()
        }
        return localBinder
    }

    override fun onDestroy() {
        val old = synchronized(lock) {
            channel.also { channel = null }
        }
        old?.close()
        super.onDestroy()
    }

    private fun connect(socketName: String) {
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
            if (socket.peerCredentials?.uid != Process.myUid()) {
                socket.close()
                return
            }
            lateinit var rpc: PyRpcChannel
            rpc = PyRpcChannel(
                socket = socket,
                threadPrefix = "ReiPyW",
                onRequest = { method, args -> handleRpc(method, args) },
                onClosed = {
                    synchronized(lock) {
                        if (channel === rpc) channel = null
                    }
                }
            )
            host.logSink = { tag, msg, verbose ->
                rpc.callNoWait("log", JSONArray().put(tag).put(msg).put(verbose))
            }
            val bridge = RemoteHostBridge(rpc)
            synchronized(lock) {
                channel?.close()
                channel = rpc
                remoteBridge = bridge
            }
            rpc.start()
            rpc.callNoWait("hello", JSONArray().put(Process.myPid()))
        } catch (_: Throwable) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return List(arr.length()) { arr.optString(it, "") }.filter { it.isNotEmpty() }
    }

    private fun handleRpc(method: String, a: JSONArray): Any? {
        val bridge = synchronized(lock) { remoteBridge }
            ?: return JSONObject().put("ok", false).put("e", "bridge_unavailable")
        return when (method) {
            "bootstrap_sdk" -> {
                val diverged = stringList(a.optJSONArray(0))
                val initialPaused = optBool(a, 1, false)
                bridge.setPausedCache(initialPaused)
                val ok = host.bootstrapSdk(bridge, diverged)
                if (ok) host.setPaused(initialPaused)
                JSONObject().put("ok", ok).put("fallback", host.isUsingFallbackSdk())
            }
            "reload_sdk" -> {
                val diverged = stringList(a.optJSONArray(0))
                val initialPaused = optBool(a, 1, false)
                bridge.setPausedCache(initialPaused)
                val ok = host.reloadSdk(bridge, diverged)
                if (ok) host.setPaused(initialPaused)
                JSONObject().put("ok", ok).put("fallback", host.isUsingFallbackSdk())
            }
            "set_paused" -> {
                val paused = optBool(a, 0, false)
                bridge.setPausedCache(paused)
                host.setPaused(paused)
                true
            }
            "reload_all" -> host.reloadAll(optString(a, 0, "."))
            "reload_scope" -> host.reloadScope(optString(a, 0, "all"), optString(a, 1, "."))
            "read_meta" -> host.readMeta(optString(a, 0))
            "dispatch_command" -> host.dispatchCommand(optString(a, 0), optString(a, 1))
            "dispatch_event" -> host.dispatchEvent(optString(a, 0), optString(a, 1), optString(a, 2))
            "dispatch_notification_callback" ->
                host.dispatchNotificationCallback(optInt(a, 0), optString(a, 1), optString(a, 2))
            "run_task" -> host.runTask(optString(a, 0), optString(a, 1), optString(a, 2, "[]"), optString(a, 3, "{}"))
            "call_adapter" -> {
                val extra = a.optJSONArray(2)?.let { decodeArgList(it) } ?: emptyArray()
                host.callAdapter(optString(a, 0), optString(a, 1), *extra)
            }
            "call_sdk" -> {
                val extra = a.optJSONArray(2)?.let { decodeArgList(it) } ?: emptyArray()
                host.callSdk(optString(a, 0), optString(a, 1), *extra)
            }
            "eval_repl" -> {
                val (ok, text) = host.evalRepl(optString(a, 0))
                JSONObject().put("ok", ok).put("text", text)
            }
            "preview_reqs" -> host.previewReqs(stringList(a.optJSONArray(0)))
            "install_reqs" -> host.installReqs(stringList(a.optJSONArray(0)))
            "collect_garbage" -> {
                host.collectGarbage()
                true
            }
            else -> null
        }
    }
}
