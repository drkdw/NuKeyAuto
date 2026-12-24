package com.ddw.nukeyauto.action

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import com.ddw.nukeyauto.MainActivity
import com.ddw.nukeyauto.R
import com.ddw.nukeyauto.data.repo.NukiRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the app awake and unfrozen while [LockActionRunner] runs an action, also with the
 * screen off and the car gone. Holds no logic of its own: the action does not depend on it.
 */
@AndroidEntryPoint
class LockActionService : Service() {

    @Inject lateinit var repository: NukiRepository
    @Inject lateinit var runner: LockActionRunner

    private val scope = MainScope()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService<NotificationManager>()!!
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, ContextCompat.getString(this, R.string.action_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        // The timeout is only a safety net; onDestroy releases it when the action is done
        wakeLock = getSystemService<PowerManager>()!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NuKeyAuto:action")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        scope.launch {
            repository.uiState.map { it.countdownSeconds }.distinctUntilChanged()
                .collect { manager.notify(NOTIFICATION_ID, buildNotification(it)) }
        }
    }

    @SuppressLint("InlinedApi") // ServiceCompat drops the type on Android 13 and lower
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) repository.cancelOpen()
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(repository.uiState.value.countdownSeconds),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            )
        } catch (e: IllegalStateException) {
            Log.e(TAG, "startForeground refused: ${e.message}", e)
        }
        scope.launch {
            runner.awaitFinished()
            stopSelf(startId)
        }
        // Never restart by itself: a restarted service must not open the door again
        return START_NOT_STICKY
    }

    /** Android 14+: a short service gets about 3 minutes, far more than an action takes. */
    override fun onTimeout(startId: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        // An update that crossed the stop would otherwise stay behind as a loose notification
        getSystemService<NotificationManager>()!!.cancel(NOTIFICATION_ID)
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun buildNotification(countdownSeconds: Int): Notification {
        val texts = ContextCompat.getContextForLanguage(this) // the language chosen in the app
        val counting = countdownSeconds > 0
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_door_open)
            .setContentTitle(texts.getString(R.string.app_name))
            .setContentText(
                if (counting) texts.getString(R.string.status_countdown, countdownSeconds)
                else texts.getString(R.string.action_in_progress)
            )
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .apply {
                if (counting) {
                    val cancel = Intent(this@LockActionService, LockActionService::class.java).setAction(ACTION_CANCEL)
                    addAction(
                        0, texts.getString(R.string.btn_cancel),
                        PendingIntent.getService(this@LockActionService, 0, cancel, PendingIntent.FLAG_IMMUTABLE)
                    )
                }
            }
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private companion object {
        const val TAG = "LockActionService"
        const val CHANNEL_ID = "lock_action"
        const val NOTIFICATION_ID = 1
        const val ACTION_CANCEL = "com.ddw.nukeyauto.CANCEL_OPEN"
        const val WAKE_LOCK_TIMEOUT_MS = 120_000L
    }
}
