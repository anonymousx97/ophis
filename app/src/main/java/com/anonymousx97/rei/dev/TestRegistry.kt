package com.anonymousx97.rei.dev

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.anonymousx97.rei.ReiApp
import com.anonymousx97.rei.py.ActionRateLimiter
import com.anonymousx97.rei.service.OverlayPlacement
import com.anonymousx97.rei.service.OverlayToast
import com.anonymousx97.rei.service.OverlayVAlign
import com.anonymousx97.rei.service.PromptStyle
import com.anonymousx97.rei.service.SnapshotBounds
import com.anonymousx97.rei.service.overlay.ActionDrawerOverlay
import com.anonymousx97.rei.service.overlay.DrawerAction
import org.json.JSONArray
import org.json.JSONObject

internal data class TestArgSpec(
    val type: String, // "bool" | "int" | "str" | "choice"
    val label: String,
    val defaultValue: Any?,
    val choices: List<String> = emptyList()
)

internal data class RegisteredTestMeta(
    val id: String,
    val source: String, // "kotlin" | "python"
    val group: String,
    val title: String,
    val args: Map<String, TestArgSpec>
)

internal data class RegisteredKotlinTest(
    val meta: RegisteredTestMeta,
    val run: (context: Context, app: ReiApp, args: JSONObject) -> String
)

/**
 * Manual-only self-registering test harness for Kotlin subsystems.
 *
 * Tests registered here never run automatically on boot or reload — they execute only when
 * triggered manually from Settings → Developer → Developer Tester.
 */
internal object TestRegistry {
    private val lock = Any()
    private val tests = LinkedHashMap<String, RegisteredKotlinTest>()

    init {
        registerBuiltIns()
    }

    fun register(
        id: String,
        group: String,
        title: String,
        args: Map<String, TestArgSpec> = emptyMap(),
        run: (context: Context, app: ReiApp, args: JSONObject) -> String
    ) {
        val meta = RegisteredTestMeta(
            id = id,
            source = "kotlin",
            group = group,
            title = title,
            args = args
        )
        synchronized(lock) {
            tests[id] = RegisteredKotlinTest(meta, run)
        }
    }

    fun list(): List<RegisteredTestMeta> = synchronized(lock) {
        tests.values.map { it.meta }
    }

    fun run(context: Context, app: ReiApp, testId: String, args: JSONObject): String {
        val entry = synchronized(lock) { tests[testId] }
            ?: return JSONObject().put("ok", false).put("error", "Unknown test: $testId").toString()
        return try {
            entry.run(context, app, args)
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("id", testId)
                .put("error", "${e.javaClass.simpleName}: ${e.message ?: "failed"}")
                .toString()
        }
    }

    fun parsePythonTestsJson(raw: String?): List<RegisteredTestMeta> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("tests") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    if (id.isEmpty()) continue
                    val argsObj = obj.optJSONObject("args")
                    val argsMap = LinkedHashMap<String, TestArgSpec>()
                    if (argsObj != null) {
                        val keys = argsObj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val spec = argsObj.optJSONObject(key) ?: continue
                            val choicesArr = spec.optJSONArray("choices")
                            val choices = if (choicesArr != null) {
                                List(choicesArr.length()) { idx -> choicesArr.optString(idx) }
                            } else {
                                emptyList()
                            }
                            argsMap[key] = TestArgSpec(
                                type = spec.optString("type", "str"),
                                label = spec.optString("label", key),
                                defaultValue = if (spec.isNull("default")) null else spec.opt("default"),
                                choices = choices
                            )
                        }
                    }
                    add(
                        RegisteredTestMeta(
                            id = id,
                            source = obj.optString("source", "python"),
                            group = obj.optString("group", "General"),
                            title = obj.optString("title", id),
                            args = argsMap
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun registerBuiltIns() {
        register(
            id = "kt.overlay_toast",
            group = "KT Overlay",
            title = "Overlay toast w/ dummy input rect",
            args = linkedMapOf(
                "text" to TestArgSpec("str", "Text", "Dummy anchor test"),
                "v_align" to TestArgSpec(
                    "choice",
                    "v_align",
                    "above_input",
                    listOf("top", "center", "bottom", "input", "above_input", "below_input")
                ),
                "fake_input_rect" to TestArgSpec(
                    "choice",
                    "Input preset",
                    "above_ime",
                    listOf("none", "mid_screen", "above_ime")
                ),
                "simulate_no_overlay" to TestArgSpec("bool", "Simulate overlay OFF (system Toast)", false)
            )
        ) { context, _, args ->
            val text = args.optString("text", "Dummy anchor test")
            val vAlignName = args.optString("v_align", "above_input")
            val preset = args.optString("fake_input_rect", "above_ime")
            val simulateOff = args.optBoolean("simulate_no_overlay", false)
            val main = Handler(Looper.getMainLooper())
            if (simulateOff) {
                main.post { Toast.makeText(context, "[sim overlay=off] $text", Toast.LENGTH_SHORT).show() }
                JSONObject().put("ok", true).put("mode", "system_toast").toString()
            } else {
                val dm = context.resources.displayMetrics
                val w = dm.widthPixels.coerceAtLeast(320)
                val h = dm.heightPixels.coerceAtLeast(640)
                val inputRect = when (preset) {
                    "mid_screen" -> SnapshotBounds(w / 10, (h * 0.45f).toInt(), (w * 0.9f).toInt(), (h * 0.52f).toInt())
                    "above_ime" -> SnapshotBounds(w / 16, (h * 0.56f).toInt(), (w * 0.94f).toInt(), (h * 0.63f).toInt())
                    else -> null
                }
                val vAlign = when (vAlignName) {
                    "top" -> OverlayVAlign.TOP
                    "center" -> OverlayVAlign.CENTER
                    "bottom" -> OverlayVAlign.BOTTOM
                    "input" -> OverlayVAlign.INPUT
                    "below_input" -> OverlayVAlign.INPUT_BELOW
                    else -> OverlayVAlign.INPUT_ABOVE
                }
                val anchor = inputRect?.let {
                    PromptStyle.PromptAnchor(
                        input = it,
                        window = SnapshotBounds(0, 0, w, h),
                        isFloating = false
                    )
                }
                main.post {
                    OverlayToast(context, main).show(text, anchor = anchor, placement = OverlayPlacement(vAlign = vAlign))
                }
                JSONObject()
                    .put("ok", true)
                    .put("v_align", vAlignName)
                    .put("input_preset", preset)
                    .toString()
            }
        }

        register(
            id = "kt.action_drawer",
            group = "KT Overlay",
            title = "Preview bottom ActionDrawerOverlay",
            args = linkedMapOf(
                "title" to TestArgSpec("str", "Title", "Drawer Preview")
            )
        ) { context, app, args ->
            val title = args.optString("title", "Drawer Preview")
            var shown = false
            val latch = java.util.concurrent.CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                shown = ActionDrawerOverlay.show(
                    context = app,
                    title = title,
                    subtitle = "Manual Developer Tester preview",
                    actions = listOf(
                        DrawerAction("Primary action", primary = true) {
                            Toast.makeText(app, "Primary clicked", Toast.LENGTH_SHORT).show()
                        },
                        DrawerAction("Secondary action", primary = false) {
                            Toast.makeText(app, "Secondary clicked", Toast.LENGTH_SHORT).show()
                        }
                    )
                )
                latch.countDown()
            }
            latch.await(1, java.util.concurrent.TimeUnit.SECONDS)
            JSONObject()
                .put("ok", true)
                .put("shown_overlay", shown)
                .put("note", if (shown) "Shown via TYPE_APPLICATION_OVERLAY" else "Overlay permission off (fallback would show AlertDialog)")
                .toString()
        }

        register(
            id = "kt.mem_breakdown",
            group = "KT Memory",
            title = "Inspect MemStore breakdown"
        ) { _, app, _ ->
            val breakdown = app.memStore.breakdownByModule()
            val obj = JSONObject()
            for ((k, v) in breakdown) obj.put(k, v)
            JSONObject()
                .put("ok", true)
                .put("total_bytes", app.memStore.totalBytes())
                .put("managed_ram_bytes", app.currentManagedRamBytes())
                .put("by_module", obj)
                .toString()
        }

        register(
            id = "kt.rate_limiter",
            group = "KT Security",
            title = "Test ActionRateLimiter window",
            args = linkedMapOf(
                "limit" to TestArgSpec("int", "Limit/min", 3),
                "attempts" to TestArgSpec("int", "Attempts", 5)
            )
        ) { _, _, args ->
            val limit = args.optInt("limit", 3).coerceIn(0, 100)
            val attempts = args.optInt("attempts", 5).coerceIn(1, 200)
            val limiter = ActionRateLimiter(maxActions = limit, clockMs = { 1000L })
            val results = JSONArray()
            var allowed = 0
            var denied = 0
            for (i in 0 until attempts) {
                val ok = limiter.allow("dev_test")
                if (ok) allowed++ else denied++
                results.put(ok)
            }
            JSONObject()
                .put("ok", true)
                .put("limit", limit)
                .put("attempts", attempts)
                .put("allowed", allowed)
                .put("denied", denied)
                .put("trace", results)
                .toString()
        }
    }
}
