package com.ddw.nukeyauto.data.model

import com.ddw.nukeyauto.R

/**
 * UI state shared between the mobile and Android Auto surfaces.
 * Emitted by [com.ddw.nukeyauto.data.repo.NukiRepository] via a StateFlow.
 */
data class UiState(
    val lockState: LockState = LockState.Unknown,
    /** Charge in percent, or null when the lock only reports [batteryCritical]. */
    val battery: Int? = null,
    val batteryCritical: Boolean = false,
    val isLoading: Boolean = false,
    val error: NukiError? = null,
    /** Above 0 for as long as the action can still be cancelled. */
    val countdownSeconds: Int = 0,
    /** The countdown is over, but the phone has no connection yet to send the action. */
    val waitingForConnection: Boolean = false,
    val doorState: DoorState = DoorState.None,
    val doorSensorBatteryCritical: Boolean = false
) {
    /** Text during the countdown; takes [countdownSeconds] as its argument. */
    val countdownRes: Int
        get() = if (waitingForConnection) R.string.status_waiting_connection else R.string.status_countdown

    /**
     * Status text for the lock. After an unlatch the lock reports "door open"; with a door
     * sensor the door has its own line, so the lock itself just reads "Unlocked".
     */
    val lockStatusRes: Int
        get() = if (lockState == LockState.Unlatched && doorState.doorLabelRes != null) {
            R.string.status_unlocked
        } else {
            lockState.statusRes
        }

    /** Will change by itself soon (door open, lock moving): worth refreshing while visible. */
    val isUnsettled: Boolean
        get() = doorState == DoorState.Open || lockState.isTransition || lockState == LockState.Unlatched

    /** Low enough to tell the user, by the lock's own warning or by the percentage. */
    val batteryLow: Boolean
        get() = batteryCritical || (battery != null && battery < 20)

    /** The bolt is thrown but the door is ajar: the house is not actually locked. */
    val lockedButDoorOpen: Boolean
        get() = lockState == LockState.Locked && doorState == DoorState.Open
}
