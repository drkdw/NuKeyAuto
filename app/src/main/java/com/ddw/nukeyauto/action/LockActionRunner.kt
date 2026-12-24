package com.ddw.nukeyauto.action

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.ddw.nukeyauto.data.repo.NukiRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs a lock action independently of the screen it was tapped on. The open delay exists to
 * walk from the car to the door: it has to go on, and the door has to open, after the car is
 * switched off or the phone app is closed.
 */
@Singleton
class LockActionRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: NukiRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    /** Start an action; ignored while another one is still running. Call on the main thread. */
    fun start(shouldLock: Boolean) {
        if (job?.isActive == true) return
        val started = scope.launch { repository.performLockAction(shouldLock) }
        job = started
        // Already over when nothing could be sent, e.g. without credentials
        if (!started.isActive) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, LockActionService::class.java))
        } catch (e: IllegalStateException) {
            // Not allowed from the background. The action runs anyway, only without the
            // guarantee that Android keeps the app awake until it is done.
            Log.e(TAG, "Could not start the foreground service: ${e.message}", e)
        }
    }

    suspend fun awaitFinished() {
        job?.join()
    }

    private companion object {
        const val TAG = "LockActionRunner"
    }
}
