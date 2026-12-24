package com.ddw.nukeyauto.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ddw.nukeyauto.action.LockActionRunner
import com.ddw.nukeyauto.data.repo.NukiRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Phone-side ViewModel. Lock actions run in [LockActionRunner], so they outlive the screen.
 * The Android Auto screen talks to the same singleton repository directly.
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val repository: NukiRepository,
    private val actions: LockActionRunner
) : ViewModel() {

    val uiState = repository.uiState


    /**
     * Refresh the lock state from the API.
     * Called from MainActivity.onResume; the car screen refreshes on its own.
     */
    fun refresh() {
        Log.d(TAG, "refresh()")
        viewModelScope.launch { repository.fetchState() }
    }

    /** Unlatch the door (action 3, physically open). */
    fun openDoor() = actions.start(shouldLock = false)

    /** Abort the open-delay countdown. */
    fun cancelOpen() = repository.cancelOpen()

    /** Lock the door (action 2). */
    fun lockDoor() = actions.start(shouldLock = true)

    /** Switch to the simulated lock, e.g. from the welcome screen. */
    fun startDemo() {
        repository.setDemoMode(true)
        refresh()
    }

    suspend fun refreshWhileUnsettled() = repository.refreshWhileUnsettled()

    fun isDemoMode(): Boolean = repository.isDemoMode()

    /** Whether the user wants a confirmation dialog before door actions. */
    fun isConfirmationEnabled(): Boolean = repository.isConfirmationEnabled()

    private companion object {
        const val TAG = "MainViewModel"
    }
}
