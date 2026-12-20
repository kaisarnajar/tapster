package com.kaisarnajar.tapster.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaisarnajar.tapster.a11y.AccessibilityBridge
import com.kaisarnajar.tapster.agent.AgentRunner
import com.kaisarnajar.tapster.agent.AgentState
import com.kaisarnajar.tapster.llm.ProviderRegistry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUi(
    val serviceOn: Boolean = false,
    /** Null when the chosen model is ready, else what to do. */
    val modelProblem: String? = null,
    val providerName: String = "",
    val agent: AgentState = AgentState.Idle,
    val error: String? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    bridge: AccessibilityBridge,
    private val runner: AgentRunner,
    private val providers: ProviderRegistry
) : ViewModel() {

    private val readiness = MutableStateFlow<Pair<String, String?>>("" to null)
    private val error = MutableStateFlow<String?>(null)

    val ui: StateFlow<HomeUi> = combine(bridge.connected, readiness, runner.state, error) { on, (name, problem), agent, err ->
        HomeUi(serviceOn = on, modelProblem = problem, providerName = name, agent = agent, error = err)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUi())

    private val _task = MutableStateFlow("")
    val task: StateFlow<String> = _task.asStateFlow()

    fun setTask(t: String) { _task.value = t; error.value = null }

    /** Re-checks the model; call when the screen comes back into view. */
    fun refresh() {
        viewModelScope.launch {
            val p = providers.current()
            readiness.value = p.displayName to p.readiness()
        }
    }

    fun run(t: String = _task.value) {
        viewModelScope.launch { error.value = runner.start(t.trim()) }
    }

    fun stop() = runner.stop()
    fun answer(allow: Boolean) = runner.answer(allow)
    fun dismiss() = runner.dismiss()
}
