package com.kaisarnajar.tapster.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.kaisarnajar.tapster.agent.AgentRunner
import com.kaisarnajar.tapster.data.settings.SettingsRepository
import com.kaisarnajar.tapster.llm.local.ModelCatalog
import com.kaisarnajar.tapster.llm.local.download.ModelDownloads
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Debug builds only. Drives Tapster from adb; only the shell (which holds DUMP) can send it.
 *
 *   adb shell am broadcast -a com.kaisarnajar.tapster.debug.COMMAND --es cmd run --es task "open the clock app"
 *   cmd = run | stop | allow | deny | dump | download | provider (--es id local|claude|gemini)
 *         scroll (--es dir down|up|left|right) | steps (--el runId N) | mark (--el runId N --es evalId X --es batch B --ez passed true|false --es note T)
 *
 * Results are written to logcat under the tag TapsterDebug.
 */
@AndroidEntryPoint
class DebugCommandReceiver : BroadcastReceiver() {

    @Inject lateinit var runner: AgentRunner
    @Inject lateinit var downloads: ModelDownloads
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var bridge: com.kaisarnajar.tapster.a11y.AccessibilityBridge
    @Inject lateinit var dao: com.kaisarnajar.tapster.data.db.RunDao

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd").orEmpty()
        Log.i(TAG, "command: $cmd")
        when (cmd) {
            "run" -> {
                val task = intent.getStringExtra("task").orEmpty()
                val pending = goAsync()
                scope.launch {
                    try {
                        val error = runner.start(task) { runId, r ->
                            Log.i(TAG, "RESULT run=$runId status=${r.status} steps=${r.steps} cost=${r.costUsd} ms=${r.durationMs} summary=${r.summary}")
                        }
                        Log.i(TAG, if (error == null) "STARTED $task" else "REFUSED $error")
                    } finally {
                        pending.finish()
                    }
                }
            }
            "dump" -> {
                val captured = bridge.capture()
                if (captured == null) Log.w(TAG, "DUMP service off") else {
                    val parsed = com.kaisarnajar.tapster.screen.ScreenParser().parse(captured.snapshot)
                    parsed.text.lines().forEach { Log.i(TAG, "DUMP $it") }
                    Log.i(TAG, "DUMP needsScreenshot=${parsed.needsScreenshot} fingerprint=${parsed.fingerprint}")
                }
            }
            "scroll" -> {
                val dir = com.kaisarnajar.tapster.a11y.Direction.valueOf(intent.getStringExtra("dir")?.uppercase() ?: "DOWN")
                val pending = goAsync()
                scope.launch {
                    try {
                        val before = bridge.capture() ?: return@launch
                        val target = before.snapshot.mainScrollable()
                        Log.i(TAG, "SCROLL target=${target?.className} ${target?.bounds}")
                        val r = bridge.perform(com.kaisarnajar.tapster.a11y.DeviceCommand.Scroll(null, dir), before)
                        kotlinx.coroutines.delay(800)
                        val p = com.kaisarnajar.tapster.screen.ScreenParser()
                        val changed = p.parse(before.snapshot).fingerprint != p.parse(bridge.capture()!!.snapshot).fingerprint
                        Log.i(TAG, "SCROLL ${r.message} changed=$changed")
                    } finally { pending.finish() }
                }
            }
            // Taps the first element whose label is exactly --es label, for eval setup and teardown.
            "tap" -> {
                val label = intent.getStringExtra("label").orEmpty()
                val pending = goAsync()
                scope.launch {
                    try {
                        val screen = bridge.capture() ?: return@launch
                        val el = com.kaisarnajar.tapster.screen.ScreenParser().parse(screen.snapshot).elements
                            .firstOrNull { it.label.equals(label, ignoreCase = true) }
                        val r = el?.let { bridge.perform(com.kaisarnajar.tapster.a11y.DeviceCommand.Tap(it.key), screen) }
                        Log.i(TAG, "TAP \"$label\" " + (r?.message ?: "not on screen"))
                    } finally { pending.finish() }
                }
            }
            "steps" -> {
                val runId = intent.getLongExtra("runId", -1)
                val pending = goAsync()
                scope.launch {
                    try {
                        val screens = intent.getBooleanExtra("screens", false)
                        dao.stepsOnce(runId).forEach { st ->
                            Log.i(TAG, "STEPLOG ${st.number} | ${st.action} | ${st.gate} | ${st.result.replace('\n', ' ')}")
                            if (screens) {
                                st.screenText.lines().forEach { Log.i(TAG, "STEPLOG     $it") }
                                Log.i(TAG, "STEPLOG     reply: ${st.modelReply.replace('\n', ' ').take(400)}")
                            }
                        }
                        Log.i(TAG, "STEPLOG end")
                    } finally { pending.finish() }
                }
            }
            "mark" -> {
                val runId = intent.getLongExtra("runId", -1)
                val pending = goAsync()
                scope.launch {
                    try {
                        dao.markEval(runId, intent.getStringExtra("evalId").orEmpty(), intent.getStringExtra("batch").orEmpty(),
                            intent.getBooleanExtra("passed", false), intent.getStringExtra("note"))
                        Log.i(TAG, "MARKED $runId")
                    } finally { pending.finish() }
                }
            }
            "stop" -> runner.stop()
            "allow" -> runner.answer(true)
            "deny" -> runner.answer(false)
            "download" -> {
                val model = ModelCatalog.byId(intent.getStringExtra("id").orEmpty()) ?: ModelCatalog.GEMMA_4_E2B
                downloads.start(model, allowMobileData = false)
                Log.i(TAG, "DOWNLOAD started ${model.id}")
            }
            "provider" -> {
                val id = intent.getStringExtra("id").orEmpty()
                val pending = goAsync()
                scope.launch { try { settings.setProvider(id); Log.i(TAG, "PROVIDER $id") } finally { pending.finish() } }
            }
            else -> Log.w(TAG, "unknown command: $cmd")
        }
    }

    companion object { const val TAG = "TapsterDebug" }
}
