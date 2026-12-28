package com.anonymousx97.ophis.ui.processtext

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.StatsManager
import com.anonymousx97.ophis.model.Command
import com.anonymousx97.ophis.model.CommandType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState {
    /** Commands are still being read off disk. */
    data object Initializing : UiState
    data class CommandList(val commands: List<Command>) : UiState
    data class Preview(val result: String, val canInsert: Boolean) : UiState
}

/**
 * Turns a tapped local text-replacer command into UI state for ACTION_PROCESS_TEXT.
 */
class ProcessTextViewModel(
    app: Application,
    private val selection: Selection
) : AndroidViewModel(app) {

    private companion object {
        const val TAG = "ProcessTextViewModel"
    }

    private val commandManager by lazy { CommandManager(app) }
    private val statsManager by lazy { StatsManager(app) }

    private val _uiState = MutableStateFlow<UiState>(UiState.Initializing)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /** Loaded once; the picker returns to this list rather than re-reading it from disk. */
    private var commands: List<Command> = emptyList()

    init {
        viewModelScope.launch {
            commands = try {
                withContext(Dispatchers.IO) {
                    commandManager.getCommands().filter {
                        !it.isBuiltIn && it.type == CommandType.TEXT_REPLACER
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "loading commands failed", e)
                emptyList()
            }
            _uiState.value = UiState.CommandList(commands)
        }
    }

    fun run(command: Command) {
        if (command.type != CommandType.TEXT_REPLACER) return
        _uiState.value = UiState.Preview(command.prompt, canInsert = !selection.readOnly)
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { statsManager.recordUsage(command.trigger) } }
            catch (e: Exception) { Log.w(TAG, "recording usage failed", e) }
        }
    }

    /** Returns to the picker, e.g. to apply a different command to the same selection. */
    fun backToCommands() {
        _uiState.value = UiState.CommandList(commands)
    }
}
