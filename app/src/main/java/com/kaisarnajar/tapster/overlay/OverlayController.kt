package com.kaisarnajar.tapster.overlay

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.kaisarnajar.tapster.agent.AgentRunner
import com.kaisarnajar.tapster.agent.AgentState
import com.kaisarnajar.tapster.agent.RunStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The floating bubble: shows the current step and a Stop button while a task runs, asks
 * Allow / Deny for risky actions, and shows how the run ended. Drawn as an accessibility
 * overlay, so it needs no "draw over other apps" permission and stays out of the tree the agent reads.
 */
class OverlayController(
    private val service: AccessibilityService,
    private val runner: AgentRunner,
    private val bridge: com.kaisarnajar.tapster.a11y.AccessibilityBridge
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var buttons: LinearLayout
    private var params: WindowManager.LayoutParams? = null
    private var autoHide: Job? = null

    private val hider: suspend (Boolean) -> Unit = { hide ->
        withContext(Dispatchers.Main) {
            val v = root
            val lp = params
            if (v != null && lp != null) {
                // Invisible and untouchable, so injected touches reach the app underneath.
                lp.alpha = if (hide) 0f else 1f
                lp.flags = if (hide) lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    else lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { wm.updateViewLayout(v, lp) }
            }
        }
        if (hide) delay(80)
    }

    fun start() {
        runner.overlayHider = hider
        bridge.overlayHider = hider
        scope.launch { runner.state.collect(::render) }
    }

    fun stop() {
        runner.overlayHider = null
        bridge.overlayHider = null
        remove()
        scope.cancel()
    }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    private fun ensureView(): LinearLayout {
        root?.let { return it }
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.parseColor("#EE1F3A5F")) }
            elevation = dp(6).toFloat()
        }
        title = TextView(service).apply { setTextColor(Color.parseColor("#BFD9F2")); textSize = 12f }
        body = TextView(service).apply { setTextColor(Color.WHITE); textSize = 14f; maxLines = 4 }
        buttons = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        card.addView(title); card.addView(body); card.addView(buttons)
        val lp = WindowManager.LayoutParams(
            (service.resources.displayMetrics.widthPixels * 0.78).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (service.resources.displayMetrics.heightPixels * 0.38).toInt()
        }
        makeDraggable(card, lp)
        wm.addView(card, lp)
        root = card
        params = lp
        return card
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeDraggable(view: View, lp: WindowManager.LayoutParams) {
        var startY = 0f
        var startParamY = 0
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; startParamY = lp.y; true }
                MotionEvent.ACTION_MOVE -> { lp.y = startParamY + (e.rawY - startY).toInt(); wm.updateViewLayout(v, lp); true }
                else -> false
            }
        }
    }

    private fun remove() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
    }

    private fun button(text: String, primary: Boolean, onClick: () -> Unit) = Button(service).apply {
        this.text = text
        isAllCaps = false
        setTextColor(if (primary) Color.parseColor("#0B1E33") else Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(if (primary) Color.parseColor("#BFD9F2") else Color.parseColor("#33FFFFFF"))
        }
        minHeight = dp(36); minimumHeight = dp(36)
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginStart = dp(8); topMargin = dp(8) }
    }

    private fun render(state: AgentState) {
        autoHide?.cancel()
        when (state) {
            AgentState.Idle -> remove()
            is AgentState.Running -> {
                ensureView()
                title.text = if (state.step == 0) "Tapster" else "Tapster · step ${state.step} of ${state.maxSteps}"
                body.text = state.status
                buttons.removeAllViews()
                buttons.addView(button("Stop", primary = false) { runner.stop() })
            }
            is AgentState.AwaitingConfirm -> {
                ensureView()
                title.text = "Tapster wants to ${state.request.reason}"
                body.text = state.request.action
                buttons.removeAllViews()
                buttons.addView(button("Deny", primary = false) { runner.answer(false) })
                buttons.addView(button("Allow", primary = true) { runner.answer(true) })
            }
            is AgentState.Finished -> {
                ensureView()
                val r = state.result
                title.text = when (r.status) {
                    RunStatus.SUCCESS -> "Done in ${r.steps} steps"
                    RunStatus.NEEDS_USER -> "Your turn"
                    RunStatus.STOPPED -> "Stopped"
                    RunStatus.DENIED -> "Stopped: you said no"
                    RunStatus.STEP_LIMIT -> "Ran out of steps"
                    else -> "Couldn't finish"
                }
                body.text = r.summary
                buttons.removeAllViews()
                buttons.addView(button("OK", primary = true) { runner.dismiss() })
                if (r.status == RunStatus.SUCCESS || r.status == RunStatus.STOPPED) {
                    autoHide = scope.launch { delay(5000); runner.dismiss() }
                }
            }
        }
    }
}
