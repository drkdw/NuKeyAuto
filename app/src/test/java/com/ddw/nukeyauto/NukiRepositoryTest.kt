package com.ddw.nukeyauto

import android.content.SharedPreferences
import com.ddw.nukeyauto.data.PrefKeys
import com.ddw.nukeyauto.data.api.NukiApiService
import com.ddw.nukeyauto.data.demo.DemoLock
import com.ddw.nukeyauto.data.model.ActionRequest
import com.ddw.nukeyauto.data.model.DoorState
import com.ddw.nukeyauto.data.model.LockState
import com.ddw.nukeyauto.data.model.LockStateResponse
import com.ddw.nukeyauto.data.model.NukiError
import com.ddw.nukeyauto.data.model.SmartLockResponse
import com.ddw.nukeyauto.data.repo.NukiRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
class NukiRepositoryTest {

    private lateinit var api: NukiApiService
    private lateinit var prefs: SharedPreferences
    private lateinit var repository: NukiRepository

    /** Helper: mock both prefs keys (nuki_id and nuki_token) at once. */
    private fun mockCredentials(id: String = "123456789", token: String = "test-token") {
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenReturn(id)
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn(token)
    }

    /** Helper: create a standard SmartLockResponse. */
    private fun mockResponse(state: Int, battery: Int = 70) = SmartLockResponse(
        state = LockStateResponse(state = state, batteryCharge = battery)
    )

    @Before
    fun setup() {
        api = mock()
        prefs = mock()
        repository = NukiRepository(api, prefs, DemoLock())
    }

    // --- fetchState tests ---

    @Test
    fun `fetchState without credentials sets NoCredentials error`() = runTest {
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenReturn("")
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn("")

        repository.fetchState()

        assertTrue(repository.uiState.value.error is NukiError.NoCredentials)
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `fetchState without token sets NoCredentials error`() = runTest {
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenReturn("123456789")
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn("")

        repository.fetchState()

        assertTrue(repository.uiState.value.error is NukiError.NoCredentials)
    }

    @Test
    fun `fetchState with invalid ID sets InvalidSmartLockId error`() = runTest {
        mockCredentials(id = "not-a-number", token = "test-token")

        repository.fetchState()

        assertTrue(repository.uiState.value.error is NukiError.InvalidSmartLockId)
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `fetchState with valid ID and locked state sets LockState Locked`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1, battery = 85))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.Locked, state.lockState)
        assertEquals(85, state.battery)
        assertNull(state.error)
        assertEquals(false, state.isLoading)
    }

    @Test
    fun `fetchState with state 3 sets LockState Unlocked`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3, battery = 42))

        repository.fetchState()

        assertEquals(LockState.Unlocked, repository.uiState.value.lockState)
        assertEquals(42, repository.uiState.value.battery)
    }

    @Test
    fun `fetchState with state 5 sets LockState Unlatched`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 5))

        repository.fetchState()

        assertEquals(LockState.Unlatched, repository.uiState.value.lockState)
    }

    @Test
    fun `fetchState with state 6 maps lock n go to Unlocked`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 6, battery = 55))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.Unlocked, state.lockState)
        assertEquals(55, state.battery)
        assertNull(state.error)
    }

    @Test
    fun `fetchState with state 253 sets LockState BootRun without error`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 253))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.BootRun, state.lockState)
        assertNull(state.error)
    }

    @Test
    fun `fetchState with state 254 sets LockState MotorBlocked`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 254, battery = 68))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.MotorBlocked, state.lockState)
        assertEquals(68, state.battery)
        assertNull(state.error)
    }

    @Test
    fun `fetchState with unknown state sets UnknownLockState error`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 99))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.Unknown, state.lockState)
        val error = state.error as NukiError.UnknownLockState
        assertEquals(99, error.stateCode)
    }

    @Test
    fun `fetchState on API exception sets ApiException error`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(any())).thenThrow(RuntimeException("Network timeout"))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.ApiException)
    }

    @Test
    fun `fetchState on HttpException sets HttpError with status code`() = runTest {
        mockCredentials()
        val response = Response.error<SmartLockResponse>(401, "Unauthorized".toResponseBody())
        whenever(api.getSmartLockState(any())).thenThrow(HttpException(response))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.HttpError)
        assertEquals(401, (state.error as NukiError.HttpError).code)
    }

    @Test
    fun `fetchState on HttpException 500 sets HttpError with server code`() = runTest {
        mockCredentials()
        val response = Response.error<SmartLockResponse>(500, "Server Error".toResponseBody())
        whenever(api.getSmartLockState(any())).thenThrow(HttpException(response))

        repository.fetchState()

        val state = repository.uiState.value
        assertTrue(state.error is NukiError.HttpError)
        assertEquals(500, (state.error as NukiError.HttpError).code)
    }

    @Test
    fun `fetchState on IOException sets ConnectionFailed error`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(any())).thenAnswer { throw java.io.IOException("Socket timeout") }

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.ConnectionFailed)
    }

    @Test
    fun `fetchState on prefs exception sets ApiException error`() = runTest {
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenThrow(SecurityException("KeyStore corrupted"))

        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.ApiException)
    }

    // --- performLockAction tests ---

    @Test
    fun `performLockAction with shouldLock=false sends action 3 (unlatch)`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        repository.performLockAction(shouldLock = false)

        verify(api).performAction(123456789L, ActionRequest(3))
    }

    @Test
    fun `performLockAction with shouldLock=true sends action 2 (lock)`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        repository.performLockAction(shouldLock = true)

        verify(api).performAction(123456789L, ActionRequest(2))
    }

    @Test
    fun `performLockAction without credentials does nothing`() = runTest {
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenReturn("")
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn("")

        repository.performLockAction(shouldLock = true)

        verify(api, never()).performAction(any(), any())
    }

    @Test
    fun `performLockAction with invalid ID does nothing`() = runTest {
        mockCredentials(id = "abc", token = "test-token")

        repository.performLockAction(shouldLock = true)

        verify(api, never()).performAction(any(), any())
    }

    @Test
    fun `performLockAction on RuntimeException sets ApiException error`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any())).thenThrow(RuntimeException("Unexpected error"))

        repository.performLockAction(shouldLock = false)

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.ApiException)
    }

    @Test
    fun `performLockAction without any connection says that nothing was sent`() = runTest {
        mockCredentials()
        repository.clock = { testScheduler.currentTime }
        whenever(api.performAction(any(), any())).thenAnswer { throw java.net.ConnectException("Connection refused") }

        repository.performLockAction(shouldLock = false)

        val state = repository.uiState.value
        assertEquals(false, state.isLoading)
        assertTrue(state.error is NukiError.ActionExpired)
    }

    @Test
    fun `performLockAction counts down before sending the action`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(2)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        val countdowns = mutableListOf<Int>()
        backgroundScope.launch {
            repository.uiState.collect { countdowns.add(it.countdownSeconds) }
        }

        repository.performLockAction(shouldLock = false)

        verify(api).performAction(123456789L, ActionRequest(3))
        assertTrue(countdowns.contains(2))
        assertEquals(0, repository.uiState.value.countdownSeconds)
    }

    @Test
    fun `performLockAction clears a previous error before counting down`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(3)
        // First call fails (leaves an error in the state), every later call succeeds
        whenever(api.getSmartLockState(123456789L))
            .thenAnswer { throw java.io.IOException("Connection refused") }
            .thenReturn(mockResponse(state = 3))

        repository.fetchState()
        assertTrue(repository.uiState.value.error is NukiError.ConnectionFailed)

        // Every countdown tick emits a new state, none of them may carry the old error,
        // otherwise the UI shows one Snackbar/CarToast per second.
        val errorsDuringCountdown = mutableListOf<NukiError?>()
        backgroundScope.launch {
            repository.uiState.collect {
                if (it.countdownSeconds > 0) errorsDuringCountdown.add(it.error)
            }
        }

        repository.performLockAction(shouldLock = false)

        assertTrue(errorsDuringCountdown.isNotEmpty())
        assertTrue(errorsDuringCountdown.all { it == null })
    }

    @Test
    fun `cancelOpen during the countdown never sends the action`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        repository.cancelOpen()
        job.join()

        verify(api, never()).performAction(any(), any())
        assertEquals(0, repository.uiState.value.countdownSeconds)
        assertEquals(false, repository.uiState.value.isLoading)
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `a refresh during the countdown keeps the loading state`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        repository.fetchState()

        // Otherwise the phone re-enables "Lock door" while the open is still pending
        assertTrue(repository.uiState.value.countdownSeconds > 0)
        assertEquals(true, repository.uiState.value.isLoading)

        repository.cancelOpen()
        job.join()
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `fetchState keeps battery null when the lock only reports batteryCritical`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(
            SmartLockResponse(LockStateResponse(state = 1, batteryCharge = null, batteryCritical = true))
        )

        repository.fetchState()

        assertNull(repository.uiState.value.battery)
        assertEquals(true, repository.uiState.value.batteryCritical)
    }

    @Test
    fun `cancelling the scope mid-countdown clears the countdown without an error`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        job.cancel()
        job.join()

        verify(api, never()).performAction(any(), any())
        assertEquals(0, repository.uiState.value.countdownSeconds)
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `performLockAction keeps polling while the lock is still moving`() = runTest {
        mockCredentials()
        // Lock never leaves the "locking" transition state
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 4))

        repository.performLockAction(shouldLock = true)

        // One fetch after the movement delay + MAX_POLL_ATTEMPTS follow-up polls
        verify(api, times(6)).getSmartLockState(123456789L)
    }

    @Test
    fun `performLockAction stops polling once the lock settles`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        repository.performLockAction(shouldLock = true)

        verify(api, times(1)).getSmartLockState(123456789L)
        assertEquals(LockState.Locked, repository.uiState.value.lockState)
    }

    // --- reliability: single action, expected result, timeouts, revoked token ---

    @Test
    fun `a second action while one is running is ignored`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        val first = launch { repository.performLockAction(shouldLock = true) }
        testScheduler.advanceTimeBy(500) // first action is waiting for the lock to move
        repository.performLockAction(shouldLock = true)
        first.join()

        verify(api, times(1)).performAction(any(), any())
    }

    @Test
    fun `a refresh during a lock action keeps the loading state`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        val job = launch { repository.performLockAction(shouldLock = true) }
        testScheduler.advanceTimeBy(500)
        repository.fetchState()

        assertEquals(true, repository.uiState.value.isLoading)
        job.join()
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `lock keeps polling while the cloud still reports the old state`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L))
            .thenReturn(mockResponse(state = 3), mockResponse(state = 3), mockResponse(state = 1))

        repository.performLockAction(shouldLock = true)

        verify(api, times(3)).getSmartLockState(123456789L)
        assertEquals(LockState.Locked, repository.uiState.value.lockState)
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `lock that never reports Locked ends with ActionNotConfirmed`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        repository.performLockAction(shouldLock = true)

        verify(api, times(6)).getSmartLockState(123456789L)
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `polling stops on a motor blocked lock without an extra error`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 254))

        repository.performLockAction(shouldLock = true)

        verify(api, times(1)).getSmartLockState(123456789L)
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `open accepts Unlocked as the settled result`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))

        repository.performLockAction(shouldLock = false)

        verify(api, times(1)).getSmartLockState(123456789L)
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `timeout after sending refetches the state and asks the user to check`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any())).thenAnswer { throw java.net.SocketTimeoutException("timeout") }
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 5))

        repository.performLockAction(shouldLock = false)

        verify(api, times(1)).getSmartLockState(123456789L)
        val state = repository.uiState.value
        assertEquals(LockState.Unlatched, state.lockState)
        assertTrue(state.error is NukiError.ActionNotConfirmed)
        assertEquals(false, state.isLoading)
    }

    @Test
    fun `a failed action releases the lock for the next action`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any()))
            .thenThrow(RuntimeException("broken"))
            .thenReturn(Unit)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        repository.performLockAction(shouldLock = true)
        repository.performLockAction(shouldLock = true)

        verify(api, times(2)).performAction(any(), any())
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `a cancelled countdown releases the lock for the next action`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(3)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        repository.cancelOpen()
        job.join()
        repository.performLockAction(shouldLock = true)

        verify(api, times(1)).performAction(123456789L, ActionRequest(2))
    }

    @Test
    fun `revoked token clears the last known lock state`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))
        repository.fetchState()

        val response = Response.error<SmartLockResponse>(401, "Unauthorized".toResponseBody())
        whenever(api.getSmartLockState(any())).thenThrow(HttpException(response))
        repository.fetchState()

        val state = repository.uiState.value
        assertEquals(LockState.Unknown, state.lockState)
        assertNull(state.battery)
        assertTrue(state.error is NukiError.HttpError)
    }

    @Test
    fun `server error keeps the last known lock state`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))
        repository.fetchState()

        val response = Response.error<SmartLockResponse>(503, "Down".toResponseBody())
        whenever(api.getSmartLockState(any())).thenThrow(HttpException(response))
        repository.fetchState()

        assertEquals(LockState.Locked, repository.uiState.value.lockState)
    }

    @Test
    fun `a failing fetch right after the action never leaves the screen on Opening`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenAnswer { throw java.io.IOException("offline") }

        repository.performLockAction(shouldLock = false)

        val state = repository.uiState.value
        assertEquals(LockState.Unknown, state.lockState)
        assertTrue(state.error is NukiError.ActionNotConfirmed)
        assertEquals(false, state.isLoading)
    }

    @Test
    fun `cancelling the scope after sending marks the action unconfirmed`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        val job = launch { repository.performLockAction(shouldLock = true) }
        testScheduler.advanceTimeBy(1000) // sent, waiting for the lock to move
        job.cancel()
        job.join()

        val state = repository.uiState.value
        assertEquals(LockState.Unknown, state.lockState)
        assertTrue(state.error is NukiError.ActionNotConfirmed)
    }

    @Test
    fun `after HTTP 429 the API is left alone until the wait is over`() = runTest {
        mockCredentials()
        val response = Response.error<SmartLockResponse>(429, "Too many".toResponseBody())
        whenever(api.getSmartLockState(any())).thenThrow(HttpException(response))

        repository.fetchState()
        repository.fetchState()

        verify(api, times(1)).getSmartLockState(any())
        assertEquals(429, (repository.uiState.value.error as NukiError.HttpError).code)
    }

    @Test
    fun `a 429 on the real lock does not block the demo or new credentials`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()
        whenever(api.getSmartLockState(any()))
            .thenThrow(HttpException(Response.error<SmartLockResponse>(429, "Too many".toResponseBody())))
        repository.fetchState()

        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)
        repository.fetchState()
        assertNull(repository.uiState.value.error)
        assertEquals(LockState.Locked, repository.uiState.value.lockState)

        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(false)
        repository.saveCredentials("other-token", "42")
        mockCredentials(id = "42", token = "other-token")
        repository.fetchState()
        verify(api).getSmartLockState(42L)
    }

    @Test
    fun `a lock Nuki cannot reach is offline, not its last known state`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1).copy(serverState = 4))

        repository.fetchState()

        assertEquals(LockState.Undefined, repository.uiState.value.lockState)
    }

    @Test
    fun `no connection yet is retried, the door still opens`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any()))
            .thenAnswer { throw java.net.ConnectException("switching from car Wi-Fi") }
            .thenAnswer { throw java.net.ConnectException("still switching") }
            .thenReturn(Unit)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 5))

        repository.performLockAction(shouldLock = false)

        verify(api, times(3)).performAction(123456789L, ActionRequest(3))
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `no connection for 30 seconds gives up`() = runTest {
        mockCredentials()
        repository.clock = { testScheduler.currentTime }
        whenever(api.performAction(any(), any())).thenAnswer { throw java.net.ConnectException("offline") }

        repository.performLockAction(shouldLock = false)

        assertTrue(testScheduler.currentTime in 25_000..32_000)
        assertTrue(repository.uiState.value.error is NukiError.ActionExpired)
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `a countdown that Android paused for hours never opens the door`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(10)
        var asleep = 0L
        repository.clock = { testScheduler.currentTime + asleep }

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(3_000)
        asleep = 2 * 3_600_000L
        job.join()

        verify(api, never()).performAction(any(), any())
        assertTrue(repository.uiState.value.error is NukiError.ActionExpired)
        assertEquals(false, repository.uiState.value.isLoading)
        assertEquals(0, repository.uiState.value.countdownSeconds)
    }

    @Test
    fun `a phone that sleeps between two connection attempts does not try again hours later`() = runTest {
        mockCredentials()
        var asleep = 0L
        repository.clock = { testScheduler.currentTime + asleep }
        whenever(api.performAction(any(), any())).thenAnswer {
            asleep = 2 * 3_600_000L
            throw java.net.ConnectException("offline")
        }

        repository.performLockAction(shouldLock = false)

        verify(api, times(1)).performAction(any(), any())
        assertTrue(repository.uiState.value.error is NukiError.ActionExpired)
    }

    @Test
    fun `a request that may have arrived is never sent again`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any())).thenAnswer { throw java.io.IOException("connection reset") }
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        repository.performLockAction(shouldLock = false)

        verify(api, times(1)).performAction(any(), any())
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)
    }

    @Test
    fun `a gateway error on the action asks the user to check`() = runTest {
        mockCredentials()
        whenever(api.performAction(any(), any()))
            .thenThrow(HttpException(Response.error<Unit>(504, "Gateway".toResponseBody())))
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        repository.performLockAction(shouldLock = false)

        verify(api, times(1)).performAction(any(), any())
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)
    }

    @Test
    fun `the fault from before the action is not taken as its result`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L))
            .thenReturn(mockResponse(state = 254), mockResponse(state = 254), mockResponse(state = 5))
        repository.fetchState()

        repository.performLockAction(shouldLock = false)
        assertEquals(LockState.Unlatched, repository.uiState.value.lockState)
        assertNull(repository.uiState.value.error)

        // Still blocked after every poll: say that the action was not confirmed
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 254))
        repository.fetchState()
        repository.performLockAction(shouldLock = false)
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)
    }

    @Test
    fun `cancel shows at once but keeps the buttons blocked until the tick is over`() = runTest {
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        repository.cancelOpen()

        assertEquals(0, repository.uiState.value.countdownSeconds)
        assertEquals(true, repository.uiState.value.isLoading)
        job.join()
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `other credentials cancel a countdown and forget the old lock`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))
        repository.fetchState()

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        repository.saveCredentials("test-token", "42")
        assertEquals(LockState.Unknown, repository.uiState.value.lockState)
        job.join()

        verify(api, never()).performAction(any(), any())
    }

    @Test
    fun `saving the same credentials keeps the known state`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))
        repository.fetchState()

        repository.saveCredentials("test-token", "123456789")

        assertEquals(LockState.Locked, repository.uiState.value.lockState)
    }

    @Test
    fun `a late answer from the real lock never shows up in the demo`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()
        val slow = object : NukiApiService {
            override suspend fun getSmartLockState(smartlockId: Long): SmartLockResponse {
                kotlinx.coroutines.delay(5_000)
                return mockResponse(state = 254)
            }
            override suspend fun performAction(smartlockId: Long, actionRequest: ActionRequest) = Unit
        }
        repository = NukiRepository(slow, prefs, DemoLock())
        val job = launch { repository.fetchState() }
        testScheduler.advanceTimeBy(1000)

        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)
        repository.setDemoMode(true)
        repository.fetchState()
        job.join()

        assertEquals(LockState.Locked, repository.uiState.value.lockState)
    }

    @Test
    fun `turning demo off after a demo action reports nothing about the real lock`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1000) // demo action sent, waiting for the movement
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(false)
        repository.setDemoMode(false)
        repository.fetchState()
        job.join()

        assertEquals(LockState.Locked, repository.uiState.value.lockState)
        assertNull(repository.uiState.value.error)
        assertEquals(false, repository.uiState.value.isLoading)
    }

    @Test
    fun `background refreshes keep a known error instead of raising it again`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L))
            .thenReturn(doorResponse(3, 3))
            .thenAnswer { throw java.io.IOException("offline") }
        repository.fetchState()

        val errors = mutableListOf<NukiError?>()
        backgroundScope.launch { repository.uiState.collect { errors += it.error } }
        repository.refreshWhileUnsettled()

        // One change from no error to an error, not 24
        assertEquals(1, errors.zipWithNext().count { (a, b) -> a != b })
    }

    @Test
    fun `a lock moved by someone else is followed until it settles`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 2), mockResponse(state = 3))
        repository.fetchState()

        repository.refreshWhileUnsettled()

        assertEquals(LockState.Unlocked, repository.uiState.value.lockState)
    }

    // --- door sensor ---

    private fun doorResponse(lock: Int, door: Int?) =
        SmartLockResponse(LockStateResponse(state = lock, batteryCharge = 70, doorState = door))

    @Test
    fun `door state maps sensor codes and hides locks without a sensor`() = runTest {
        mockCredentials()
        val expected = mapOf(
            null to DoorState.None, 0 to DoorState.None, 1 to DoorState.None, 240 to DoorState.None,
            2 to DoorState.Closed, 3 to DoorState.Open,
            4 to DoorState.Unknown, 5 to DoorState.Unknown, 16 to DoorState.Unknown, 255 to DoorState.Unknown
        )
        for ((code, door) in expected) {
            whenever(api.getSmartLockState(123456789L)).thenReturn(doorResponse(1, code))
            repository.fetchState()
            assertEquals("doorState=$code", door, repository.uiState.value.doorState)
        }
    }

    @Test
    fun `locked with an open door is flagged`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(doorResponse(1, 3))

        repository.fetchState()

        assertTrue(repository.uiState.value.lockedButDoorOpen)
    }

    @Test
    fun `an open door is refreshed until it closes`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L))
            .thenReturn(doorResponse(3, 3), doorResponse(3, 3), doorResponse(3, 2))
        repository.fetchState()

        repository.refreshWhileUnsettled()

        verify(api, times(3)).getSmartLockState(123456789L)
        assertEquals(DoorState.Closed, repository.uiState.value.doorState)
    }

    @Test
    fun `a door left open stops being refreshed after the limit`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(doorResponse(3, 3))
        repository.fetchState()

        repository.refreshWhileUnsettled()

        verify(api, times(1 + 24)).getSmartLockState(123456789L)
    }

    // --- demo mode ---

    @Test
    fun `turning demo off during a demo countdown never opens the real door`() = runTest {
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(3)
        whenever(prefs.edit()).thenReturn(mock())
        mockCredentials()

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1500)
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(false)
        repository.setDemoMode(false)
        job.join()

        verify(api, never()).performAction(any(), any())
    }

    @Test
    fun `demo mode needs no credentials and never calls the real API`() = runTest {
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)

        repository.fetchState()
        repository.performLockAction(shouldLock = false)

        verify(api, never()).getSmartLockState(any())
        verify(api, never()).performAction(any(), any())
        val state = repository.uiState.value
        assertTrue(state.lockState == LockState.Unlatched || state.lockState == LockState.Unlocked)
        assertNull(state.error)
    }

    // --- saveCredentials tests ---

    @Test
    fun `saveCredentials stores token and id in prefs`() {
        val editor: SharedPreferences.Editor = mock()
        whenever(prefs.edit()).thenReturn(editor)
        whenever(editor.putString(any(), any())).thenReturn(editor)

        repository.saveCredentials("my-token-123", "987654321")

        verify(editor).putString(PrefKeys.NUKI_TOKEN, "my-token-123")
        verify(editor).putString(PrefKeys.NUKI_ID, "987654321")
        verify(editor).apply()
    }

    // --- getOpenDelaySeconds tests ---

    @Test
    fun `getOpenDelaySeconds returns stored value`() {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)

        assertEquals(5, repository.getOpenDelaySeconds())
    }

    @Test
    fun `getOpenDelaySeconds returns 0 when not set`() {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(0)

        assertEquals(0, repository.getOpenDelaySeconds())
    }

    @Test
    fun `getOpenDelaySeconds returns 0 on prefs exception`() {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenThrow(SecurityException("KeyStore failure"))

        assertEquals(0, repository.getOpenDelaySeconds())
    }

    // --- isConfirmationEnabled tests ---

    @Test
    fun `isConfirmationEnabled returns true by default`() {
        whenever(prefs.getBoolean(PrefKeys.CONFIRM_ACTION, true)).thenReturn(true)

        assertTrue(repository.isConfirmationEnabled())
    }

    @Test
    fun `isConfirmationEnabled returns false when disabled`() {
        whenever(prefs.getBoolean(PrefKeys.CONFIRM_ACTION, true)).thenReturn(false)

        assertTrue(!repository.isConfirmationEnabled())
    }

    @Test
    fun `isConfirmationEnabled returns true on prefs exception`() {
        whenever(prefs.getBoolean(PrefKeys.CONFIRM_ACTION, true)).thenThrow(SecurityException("KeyStore failure"))

        assertTrue(repository.isConfirmationEnabled())
    }

    /** The real client connects for [connectMs] first and only then asks whether it may still send. */
    private fun slowApi(connectMs: Long, sentAt: MutableList<Long>, now: () -> Long, connects: Boolean = true) =
        object : NukiApiService {
            override suspend fun getSmartLockState(smartlockId: Long) = mockResponse(state = 5)
            override suspend fun performAction(smartlockId: Long, actionRequest: ActionRequest) {
                delay(connectMs)
                if (!connects || !actionRequest.maySend()) throw java.net.ConnectException("never sent")
                sentAt += now()
            }
        }

    private fun TestScope.slowRepository(connectMs: Long, sentAt: MutableList<Long>, connects: Boolean = true): NukiRepository {
        mockCredentials()
        return NukiRepository(slowApi(connectMs, sentAt, { testScheduler.currentTime }, connects), prefs, DemoLock())
            .also { it.clock = { testScheduler.currentTime } }
    }

    @Test
    fun `cancel or a switch to the demo while still connecting keeps the real door closed`() = runTest {
        whenever(prefs.edit()).thenReturn(mock())
        for (stop in listOf<(NukiRepository) -> Unit>({ it.cancelOpen() }, { it.setDemoMode(true) })) {
            val sentAt = mutableListOf<Long>()
            val slow = slowRepository(connectMs = 9_000, sentAt)
            val job = launch { slow.performLockAction(shouldLock = false) }
            testScheduler.advanceTimeBy(1_000)
            stop(slow)
            job.join()
            assertEquals(emptyList<Long>(), sentAt)
            assertNull(slow.uiState.value.error)
            assertEquals(false, slow.uiState.value.isLoading)
        }
    }

    @Test
    fun `slow connection attempts never open the door more than 30 seconds late`() = runTest {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)
        val sentAt = mutableListOf<Long>()
        val slow = slowRepository(connectMs = 31_000, sentAt)

        slow.performLockAction(shouldLock = false)

        assertEquals(emptyList<Long>(), sentAt)
        assertTrue(slow.uiState.value.error is NukiError.ActionExpired)
    }

    @Test
    fun `waiting for a connection can be cancelled`() = runTest {
        val slow = slowRepository(connectMs = 100, mutableListOf(), connects = false)
        val job = launch { slow.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1_000)
        assertTrue(slow.uiState.value.waitingForConnection)
        assertTrue("Cancel is on screen", slow.uiState.value.countdownSeconds > 0)

        slow.cancelOpen()
        job.join()

        assertTrue(testScheduler.currentTime < 5_000)
        assertNull(slow.uiState.value.error)
        assertEquals(false, slow.uiState.value.waitingForConnection)
    }

    @Test
    fun `cancel at the very end of a tick still blocks the buttons for a second`() = runTest {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(5)
        val slow = slowRepository(connectMs = 0, mutableListOf())
        val job = launch { slow.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1_950)
        slow.cancelOpen()
        testScheduler.advanceTimeBy(900)
        assertTrue(slow.uiState.value.isLoading)
        job.join()
        assertEquals(false, slow.uiState.value.isLoading)
    }

    @Test
    fun `another delay chosen during the countdown counts for the next time`() = runTest {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(40)
        val sentAt = mutableListOf<Long>()
        val slow = slowRepository(connectMs = 0, sentAt)
        val job = launch { slow.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1_500)
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(0)
        job.join()
        assertEquals(listOf(40_000L), sentAt)
    }

    @Test
    fun `opening the app keeps the warning that the door may not have opened`() = runTest {
        mockCredentials()
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 1))
        repository.performLockAction(shouldLock = false)
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)

        repository.fetchState() // screen becomes visible
        assertTrue(repository.uiState.value.error is NukiError.ActionNotConfirmed)

        repository.refresh() // asked for by the user
        assertNull(repository.uiState.value.error)

        repository.performLockAction(shouldLock = false)
        whenever(api.getSmartLockState(123456789L)).thenReturn(mockResponse(state = 3))
        repository.fetchState() // the lock did move
        assertNull(repository.uiState.value.error)
    }

    @Test
    fun `a refresh while the action waits for a connection does not report a failure`() = runTest {
        mockCredentials()
        repository.clock = { testScheduler.currentTime }
        whenever(api.performAction(any(), any())).thenAnswer { throw java.net.ConnectException("offline") }
        whenever(api.getSmartLockState(any())).thenAnswer { throw java.io.IOException("offline") }

        val job = launch { repository.performLockAction(shouldLock = false) }
        testScheduler.advanceTimeBy(1_000)
        repository.refresh()

        assertNull(repository.uiState.value.error)
        assertTrue(repository.uiState.value.waitingForConnection)
        job.cancel()
        job.join()
    }
}
