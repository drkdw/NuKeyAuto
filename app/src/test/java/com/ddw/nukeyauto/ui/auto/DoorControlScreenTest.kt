package com.ddw.nukeyauto.ui.auto

import android.app.Application
import android.content.SharedPreferences
import android.os.Looper
import androidx.car.app.OnDoneCallback
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.ddw.nukeyauto.action.LockActionRunner
import com.ddw.nukeyauto.data.PrefKeys
import com.ddw.nukeyauto.data.api.NukiApiService
import com.ddw.nukeyauto.data.demo.DemoLock
import com.ddw.nukeyauto.data.model.ActionRequest
import com.ddw.nukeyauto.data.model.LockStateResponse
import com.ddw.nukeyauto.data.model.SmartLockResponse
import com.ddw.nukeyauto.data.repo.NukiRepository
import java.time.Duration
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android Auto screen: what the car head unit is asked to draw, without a car or emulator. */
@RunWith(RobolectricTestRunner::class)
// Plain Application: the real one starts Hilt and the Android Keystore
@Config(application = Application::class, sdk = [35])
class DoorControlScreenTest {

    private lateinit var api: NukiApiService
    private lateinit var prefs: SharedPreferences
    private lateinit var carContext: TestCarContext

    @Before
    fun setup() {
        api = mock()
        prefs = mock()
        whenever(prefs.getString(PrefKeys.NUKI_ID, "")).thenReturn("123")
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn("test-token")
        runBlocking {
            whenever(api.getSmartLockState(any())).thenReturn(SmartLockResponse(LockStateResponse(state = 1, batteryCharge = 70)))
        }
        carContext = TestCarContext.createCarContext(ApplicationProvider.getApplicationContext())
    }

    private fun startScreen(): Pair<DoorControlScreen, ScreenController> {
        val repository = NukiRepository(api, prefs, DemoLock())
        val actions = LockActionRunner(ApplicationProvider.getApplicationContext(), repository)
        val screen = DoorControlScreen(carContext, repository, actions)
        val controller = ScreenController(screen)
        controller.moveToState(Lifecycle.State.RESUMED)
        shadowOf(Looper.getMainLooper()).idle()
        return screen to controller
    }

    private fun DoorControlScreen.pane(): Pane = (onGetTemplate() as PaneTemplate).pane

    private fun Pane.actionTitles() = actions.map { it.title.toString() }

    @Test
    fun `locked lock shows one status row with battery and an Open door action`() {
        val (screen, _) = startScreen()

        val pane = screen.pane()
        assertEquals(false, pane.isLoading)
        assertEquals(1, pane.rows.size)
        assertEquals("Smart lock", pane.rows[0].title.toString())
        assertEquals("Locked · 70%", pane.rows[0].texts[0].toString())
        assertEquals(1, pane.rows[0].texts.size)
        assertEquals(listOf("Open door"), pane.actionTitles())
    }

    @Test
    fun `screen refreshes every time it becomes visible again`() = runBlocking<Unit> {
        val (_, controller) = startScreen()
        verify(api, times(1)).getSmartLockState(123L)

        controller.moveToState(Lifecycle.State.CREATED) // car app sent to the background
        controller.moveToState(Lifecycle.State.RESUMED)
        shadowOf(Looper.getMainLooper()).idle()

        verify(api, times(2)).getSmartLockState(123L)
    }

    @Test
    fun `with confirmation on, the first tap only asks for confirmation`() = runBlocking<Unit> {
        whenever(prefs.getBoolean(PrefKeys.CONFIRM_ACTION, true)).thenReturn(true)
        val (screen, _) = startScreen()

        screen.pane().actions.first().onClickDelegate!!.sendClick(mock<OnDoneCallback>())
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("Open door?"), screen.pane().actionTitles().take(1))
        verify(api, times(0)).performAction(any(), any())
    }

    @Test
    fun `a closed door gets its own row, battery stays a quiet line`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any()))
            .thenReturn(SmartLockResponse(LockStateResponse(state = 1, batteryCharge = 70, doorState = 2)))
        val (screen, _) = startScreen()

        val rows = screen.pane().rows
        assertEquals(2, rows.size)
        assertEquals("Smart lock", rows[0].title.toString())
        assertEquals("Door", rows[1].title.toString())
        assertEquals("Closed", rows[1].texts[0].toString())
    }

    @Test
    fun `an unsure door sensor shows no door row`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any()))
            .thenReturn(SmartLockResponse(LockStateResponse(state = 1, batteryCharge = 70, doorState = 5)))
        val (screen, _) = startScreen()

        assertEquals(1, screen.pane().rows.size)
    }

    @Test
    fun `a low battery says so under the lock status`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any()))
            .thenReturn(SmartLockResponse(LockStateResponse(state = 1, batteryCharge = 12, batteryCritical = true)))
        val (screen, _) = startScreen()

        assertEquals("Low battery, charge soon", screen.pane().rows[0].texts[1].toString())
    }

    @Test
    fun `an open door gets a door row with the instruction and hides Open and Lock`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any()))
            .thenReturn(SmartLockResponse(LockStateResponse(state = 3, batteryCharge = 70, doorState = 3)))
        val (screen, _) = startScreen()

        val pane = screen.pane()
        // Two rows with two lines each: still no scrolling on a small car screen
        assertEquals(2, pane.rows.size)
        assertEquals("Close the door to lock", pane.rows[1].texts[1].toString())
        assertTrue(pane.actions.isEmpty())
    }

    @Test
    fun `a closed door keeps the normal actions`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any()))
            .thenReturn(SmartLockResponse(LockStateResponse(state = 3, batteryCharge = 70, doorState = 2)))
        val (screen, _) = startScreen()

        assertEquals(listOf("Open door", "Lock door"), screen.pane().actionTitles())
    }

    @Test
    fun `demo mode is named in the car title and works without credentials`() {
        whenever(prefs.getBoolean(PrefKeys.DEMO_MODE, false)).thenReturn(true)
        whenever(prefs.getString(PrefKeys.NUKI_TOKEN, "")).thenReturn("")
        val (screen, _) = startScreen()

        val template = screen.onGetTemplate() as PaneTemplate
        assertEquals("NuKey Auto demo", template.header!!.title.toString())
        assertTrue(template.pane.isLoading || template.pane.rows.isNotEmpty())
    }

    private fun DoorControlScreen.tap(title: String) {
        pane().actions.first { it.title.toString() == title }.onClickDelegate!!.sendClick(mock<OnDoneCallback>())
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun passSeconds(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    @Test
    fun `switching the car off after one second still counts down and opens the door`() = runBlocking<Unit> {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(10)
        val (screen, controller) = startScreen()

        screen.tap("Open door")
        passSeconds(1)
        controller.moveToState(Lifecycle.State.DESTROYED) // car off, session gone

        passSeconds(7)
        verify(api, times(0)).performAction(any(), any())
        passSeconds(3)
        verify(api, times(1)).performAction(123L, ActionRequest(3))
    }

    @Test
    fun `an action asks Android to keep the app awake`() {
        val (screen, _) = startScreen()

        screen.tap("Open door")

        val app = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(
            "com.ddw.nukeyauto.action.LockActionService",
            shadowOf(app).nextStartedService.component!!.className
        )
    }

    @Test
    fun `cancel in the car keeps the door closed`() = runBlocking<Unit> {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(10)
        val (screen, _) = startScreen()

        screen.tap("Open door")
        passSeconds(2)
        screen.tap("Cancel")
        passSeconds(20)

        verify(api, times(0)).performAction(any(), any())
        assertEquals(listOf("Open door"), screen.pane().actionTitles())
    }

    @Test
    fun `row titles stay the same during a countdown, so it costs no template steps`() {
        whenever(prefs.getInt(PrefKeys.OPEN_DELAY_SECONDS, 0)).thenReturn(10)
        val (screen, _) = startScreen()
        val before = screen.pane().rows.map { it.title.toString() }

        screen.tap("Open door")
        passSeconds(1)

        assertEquals(before, screen.pane().rows.map { it.title.toString() })
    }

    @Test
    fun `an unanswered question is gone when the driver comes back`() {
        whenever(prefs.getBoolean(PrefKeys.CONFIRM_ACTION, true)).thenReturn(true)
        val (screen, controller) = startScreen()
        screen.tap("Open door")
        assertEquals(listOf("Open door?"), screen.pane().actionTitles())

        controller.moveToState(Lifecycle.State.CREATED)
        controller.moveToState(Lifecycle.State.RESUMED)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("Open door"), screen.pane().actionTitles())
    }

    @Test
    fun `a failed refresh stays visible next to the old status`() = runBlocking<Unit> {
        val (screen, controller) = startScreen()
        whenever(api.getSmartLockState(any())).thenAnswer { throw java.io.IOException("offline") }

        controller.moveToState(Lifecycle.State.CREATED)
        controller.moveToState(Lifecycle.State.RESUMED)
        shadowOf(Looper.getMainLooper()).idle()

        val row = screen.pane().rows[0]
        assertEquals("Locked · 70%", row.texts[0].toString())
        assertEquals(2, row.texts.size)
    }

    @Test
    fun `a revoked token sends the driver to the phone only when it is safe`() = runBlocking<Unit> {
        whenever(api.getSmartLockState(any())).thenThrow(
            retrofit2.HttpException(retrofit2.Response.error<Unit>(401, okhttp3.ResponseBody.create(null, "")))
        )
        val (screen, _) = startScreen()

        assertEquals("Fix this on your phone when it is safe to do so.", screen.pane().rows[0].texts[1].toString())
        assertTrue(screen.pane().actions.isEmpty())
    }

    @Test
    fun `the language chosen in the app also counts in the car`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val locales = app.getSystemService(android.app.LocaleManager::class.java)
        val (screen, _) = startScreen()
        assertEquals(listOf("Open door"), screen.pane().actionTitles())

        locales.applicationLocales = android.os.LocaleList.forLanguageTags("nl")

        assertEquals(listOf("Deur openen"), screen.pane().actionTitles())
    }

    @Test
    fun `retry keeps the rows, so the car never runs out of template steps`() = runBlocking<Unit> {
        var offline = true
        whenever(api.getSmartLockState(any())).doSuspendableAnswer {
            if (offline) throw java.io.IOException("offline")
            awaitCancellation() // never answers: the screen stays in its loading state
        }
        val (screen, _) = startScreen()
        assertEquals(listOf("Retry"), screen.pane().actionTitles())

        offline = false
        screen.pane().actions.first().onClickDelegate!!.sendClick(mock<OnDoneCallback>())
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(false, screen.pane().isLoading)
        assertEquals("Smart lock", screen.pane().rows[0].title.toString())
    }
}
