package dev.omalauncher.system.devicecontrol

import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class DeviceControlSessionTest {
    @Test
    fun specTimingsMatchDesignContract() {
        assertEquals(25_000L, DeviceControlSession.LONG_POLL_MS)
        assertEquals(180_000L, DeviceControlSession.APPROVAL_TIMEOUT_MS)
        assertEquals(180_000L, DeviceControlSession.IDLE_TIMEOUT_MS)
        assertEquals(30_000L, DeviceControlSession.STALE_RECLAIM_MS)
        assertEquals(3, DeviceControlSession.STUCK_THRESHOLD)
    }

    @Test
    fun apiGateSelectsVirtualOn33MainOn30UnsupportedOn29() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val settings = newSettings()

                val backend29 = FakeSessionBackend(sdkInt = 29, shizukuReady = true, accessibilityReady = true)
                val s29 = DeviceControlSession(backend29, settings, scope)
                val r29 = s29.start("p1", "buy milk", DisplayMode.Auto)
                assertFalse(r29.ok)
                assertEquals("unsupported_api", JSONObject(r29.jsonPayload).getString("status"))

                val backendNoA11y = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = false)
                val sNoA11y = DeviceControlSession(backendNoA11y, settings, scope)
                val rNoA11y = sNoA11y.start("p1", "buy milk", DisplayMode.Auto)
                assertFalse(rNoA11y.ok)
                assertEquals("accessibility_disabled", JSONObject(rNoA11y.jsonPayload).getString("status"))

                val backend35ShizukuOn = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val s35On = DeviceControlSession(backend35ShizukuOn, settings, scope)
                val r35On = s35On.start("p1", "buy milk", DisplayMode.Auto)
                assertTrue(r35On.ok)
                val j35On = JSONObject(r35On.jsonPayload)
                assertEquals("virtual", j35On.getString("mode"))
                assertEquals(7, j35On.getInt("display_id"))
                s35On.finish(j35On.getString("session_id"), "done", "ok", keepAppOnMain = false)

                val backend35ShizukuOff = FakeSessionBackend(sdkInt = 35, shizukuReady = false, accessibilityReady = true)
                val s35Off = DeviceControlSession(backend35ShizukuOff, settings, scope)
                val r35ExplicitVd = s35Off.start("p1", "buy milk", DisplayMode.Virtual)
                assertFalse(r35ExplicitVd.ok)
                assertEquals("shizuku_unavailable", JSONObject(r35ExplicitVd.jsonPayload).getString("status"))

                val r35AutoFallback = s35Off.start("p1", "buy milk", DisplayMode.Auto)
                assertTrue(r35AutoFallback.ok)
                val j35Fallback = JSONObject(r35AutoFallback.jsonPayload)
                assertEquals("main", j35Fallback.getString("mode"))
                s35Off.finish(j35Fallback.getString("session_id"), "done", "ok", keepAppOnMain = false)

                val backend31 = FakeSessionBackend(sdkInt = 31, shizukuReady = true, accessibilityReady = true)
                val s31 = DeviceControlSession(backend31, settings, scope)
                val r31ExplicitVd = s31.start("p1", "buy milk", DisplayMode.Virtual)
                assertFalse(r31ExplicitVd.ok)
                assertEquals("unsupported_api", JSONObject(r31ExplicitVd.jsonPayload).getString("status"))

                val r31Auto = s31.start("p1", "buy milk", DisplayMode.Auto)
                assertTrue(r31Auto.ok)
                val j31Auto = JSONObject(r31Auto.jsonPayload)
                assertEquals("main", j31Auto.getString("mode"))
                s31.finish(j31Auto.getString("session_id"), "done", "ok", keepAppOnMain = false)

                val mainOnlySettings = newSettings().apply { displayMode = DisplayMode.Main }
                val sMainSetting = DeviceControlSession(backend35ShizukuOn, mainOnlySettings, scope)
                val rMainSetting = sMainSetting.start("p1", "buy milk", DisplayMode.Auto)
                assertTrue(rMainSetting.ok)
                val jMainSetting = JSONObject(rMainSetting.jsonPayload)
                assertEquals("main", jMainSetting.getString("mode"))
                sMainSetting.finish(jMainSetting.getString("session_id"), "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun paymentTapParksIn25sWaitThenResolvesAllowHandOffOrDeny() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 1_000L
                val timings = SessionTimings(longPollMs = 40L, approvalTimeoutMs = 180_000L, idleTimeoutMs = 180_000L)
                val payNode = UiNode("pay", "Button", "Оплатить 349 ₽", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)

                val backendAllow = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backendAllow.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "h1", lumaByte = 40)
                val sessionAllow = DeviceControlSession(backendAllow, newSettings(), scope, nowMs = { clock }, timings = timings)
                val sidAllow = startVirtual(sessionAllow)
                sessionAllow.observe(sidAllow, forceGrid = false)

                val parkedAllow = sessionAllow.tap(sidAllow, index = 1, text = null, x = null, y = null, reason = "pay")
                assertTrue(parkedAllow.ok)
                val parkedJson = JSONObject(parkedAllow.jsonPayload)
                assertEquals("waiting_user", parkedJson.getString("status"))
                assertEquals("approval", parkedJson.getString("reason"))
                val waitIdAllow = parkedJson.getString("wait_id")
                assertEquals(OverlayPhase.AwaitingUser, sessionAllow.uiState.value.phase)
                assertEquals(waitIdAllow, sessionAllow.uiState.value.pendingApproval?.waitId)
                assertTrue(sessionAllow.uiState.value.pendingApproval!!.isVirtual)
                assertEquals(0, backendAllow.tapCalls)

                clock += 25_000L
                val waitDeferred = async { sessionAllow.waitForUser(sidAllow, waitIdAllow) }
                awaitUntil { sessionAllow.hasActiveWaiter() }
                sessionAllow.onUserApproval(ApprovalOutcome.Allow)
                val allowedReply = waitDeferred.await()
                assertTrue(allowedReply.ok)
                assertEquals("ok", JSONObject(allowedReply.jsonPayload).getString("status"))
                assertEquals(1, backendAllow.tapCalls)
                assertEquals(1, sessionAllow.uiState.value.step)
                assertEquals(OverlayPhase.Processing, sessionAllow.uiState.value.phase)
                assertNull(sessionAllow.uiState.value.pendingApproval)
                sessionAllow.finish(sidAllow, "done", "paid", keepAppOnMain = false)

                val backendHandOff = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backendHandOff.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "h1", lumaByte = 40)
                val sessionHandOff = DeviceControlSession(backendHandOff, newSettings(), scope, nowMs = { clock }, timings = timings)
                val sidHandOff = startVirtual(sessionHandOff)
                sessionHandOff.observe(sidHandOff, forceGrid = false)

                val handOffDeferred = async { sessionHandOff.tap(sidHandOff, index = 1, text = null, x = null, y = null, reason = "pay") }
                awaitUntil { sessionHandOff.hasActiveWaiter() }
                sessionHandOff.onUserApproval(ApprovalOutcome.HandOffToMain)
                val handOffReply = handOffDeferred.await()
                assertTrue(handOffReply.ok)
                val handOffJson = JSONObject(handOffReply.jsonPayload)
                assertEquals("handed_off_to_user", handOffJson.getString("status"))
                assertTrue(handOffJson.getBoolean("evacuated"))
                assertEquals(0, backendHandOff.tapCalls)
                assertEquals(listOf(true), backendHandOff.teardowns)
                assertFalse(sessionHandOff.uiState.value.active)

                val backendDeny = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backendDeny.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "h1", lumaByte = 40)
                val sessionDeny = DeviceControlSession(backendDeny, newSettings(), scope, nowMs = { clock }, timings = timings)
                val sidDeny = startVirtual(sessionDeny)
                sessionDeny.observe(sidDeny, forceGrid = false)

                val denyDeferred = async { sessionDeny.tap(sidDeny, index = 1, text = null, x = null, y = null, reason = "pay") }
                awaitUntil { sessionDeny.hasActiveWaiter() }
                sessionDeny.onUserApproval(ApprovalOutcome.Deny)
                val denyReply = denyDeferred.await()
                assertTrue(denyReply.ok)
                assertEquals("approval_denied", JSONObject(denyReply.jsonPayload).getString("status"))
                assertEquals(0, backendDeny.tapCalls)
                assertTrue(backendDeny.teardowns.isEmpty())
                assertTrue(sessionDeny.uiState.value.active)
                assertEquals(OverlayPhase.Processing, sessionDeny.uiState.value.phase)
                assertNull(sessionDeny.uiState.value.pendingApproval)
                val fin = sessionDeny.finish(sidDeny, "cancelled", "kept cart", keepAppOnMain = true)
                assertTrue(fin.ok)
                assertEquals(listOf(true), backendDeny.teardowns)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun approvalTimeoutAfter180sReturnsApprovalTimeoutAndKeepsSessionAlive() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 10_000L
                val timings = SessionTimings(longPollMs = 30L, approvalTimeoutMs = 180_000L, idleTimeoutMs = 180_000L)
                val payNode = UiNode("pay", "Button", "Buy now", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "h1", lumaByte = 40)

                val session = DeviceControlSession(backend, newSettings(), scope, nowMs = { clock }, timings = timings)
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val first = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "buy")
                val waitId = JSONObject(first.jsonPayload).getString("wait_id")

                clock += 180_000L
                val timedOut = session.waitForUser(sid, waitId)
                assertFalse(timedOut.ok)
                assertEquals("approval_timeout", JSONObject(timedOut.jsonPayload).getString("status"))
                assertTrue(session.uiState.value.active)
                assertEquals(OverlayPhase.Processing, session.uiState.value.phase)
                assertNull(session.uiState.value.pendingApproval)
                assertEquals(0, backend.tapCalls)
                assertTrue(backend.teardowns.isEmpty())

                session.finish(sid, "timeout", "user did not confirm", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun doublePaymentTapBlockedUntilScreenChanges() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val payNode = UiNode("pay", "Button", "Оплатить", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val settings = newSettings().apply { confirmSensitive = false }
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "cart-1", lumaByte = 30)

                val session = DeviceControlSession(backend, settings, scope)
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val firstPay = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay")
                assertTrue(firstPay.ok)
                assertEquals(1, backend.tapCalls)

                val immediateRepeat = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay again")
                assertFalse(immediateRepeat.ok)
                assertEquals("repeated_payment_blocked", JSONObject(immediateRepeat.jsonPayload).getString("status"))
                assertEquals(1, backend.tapCalls)

                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "cart-1", lumaByte = 31)
                val sameObs = session.observe(sid, forceGrid = false)
                assertFalse(JSONObject(sameObs.jsonPayload).getBoolean("screen_changed"))

                val repeatAfterUnchangedObserve = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay again")
                assertFalse(repeatAfterUnchangedObserve.ok)
                assertEquals("repeated_payment_blocked", JSONObject(repeatAfterUnchangedObserve.jsonPayload).getString("status"))
                assertEquals(1, backend.tapCalls)

                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "cart-1", lumaByte = 190)
                val lumaChangedObs = session.observe(sid, forceGrid = false)
                assertTrue(JSONObject(lumaChangedObs.jsonPayload).getBoolean("screen_changed"))

                val allowedAfterChange = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay next step")
                assertTrue(allowedAfterChange.ok)
                assertEquals(2, backend.tapCalls)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun coordinateTapBlockedOnLabeledScreenAndTypeChecksOnlyTargetNodeLabel() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val searchBox = UiNode("search", "EditText", "Поиск", null, "com.app:id/search_input", ScreenBounds(40, 100, 900, 120), true, true, false, false)
                val confirmBox = UiNode("del", "EditText", null, "Подтвердить удаление", "com.app:id/confirm_delete", ScreenBounds(40, 300, 900, 120), true, true, false, false)
                val payBtn = UiNode("pay", "Button", "Оплатить", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = mapOf(1 to searchBox, 2 to confirmBox, 3 to payBtn),
                        hash = "search-screen",
                        lumaByte = 80,
                        blindTree = false,
                        scale = 0.5f,
                    )
                val timings = SessionTimings(longPollMs = 30L)
                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val coordTap = session.tap(sid, index = null, text = null, x = 250, y = 930, reason = "bypass")
                assertFalse(coordTap.ok)
                assertEquals("coordinate_tap_disallowed", JSONObject(coordTap.jsonPayload).getString("status"))
                assertEquals(0, backend.tapCalls)

                val safeType = session.type(sid, text = "купить молоко", index = 1, submit = true)
                assertTrue(safeType.ok)
                assertEquals("ok", JSONObject(safeType.jsonPayload).getString("status"))
                assertEquals(1, backend.typeCalls)

                val sensitiveType = session.type(sid, text = "ДА", index = 2, submit = false)
                assertTrue(sensitiveType.ok)
                assertEquals("waiting_user", JSONObject(sensitiveType.jsonPayload).getString("status"))
                assertEquals("approval", JSONObject(sensitiveType.jsonPayload).getString("reason"))
                assertEquals(1, backend.typeCalls)
                session.onUserApproval(ApprovalOutcome.Deny)
                val denyWait = session.waitForUser(sid, JSONObject(sensitiveType.jsonPayload).getString("wait_id"))
                assertEquals("approval_denied", JSONObject(denyWait.jsonPayload).getString("status"))

                val sensitiveSwipe = session.swipe(sid, direction = null, strength = null, coords = intArrayOf(250, 930, 250, 400))
                assertTrue(sensitiveSwipe.ok)
                assertEquals("waiting_user", JSONObject(sensitiveSwipe.jsonPayload).getString("status"))
                assertEquals("approval", JSONObject(sensitiveSwipe.jsonPayload).getString("reason"))
                assertEquals(0, backend.swipeCalls.size)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun secondStartReturnsBusyWhenFreshAndReclaimsWhenStale30s() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 1_000L
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val timings = SessionTimings(longPollMs = 30L)
                val session = DeviceControlSession(backend, newSettings(), scope, nowMs = { clock }, timings = timings)

                val first = session.start("pid-1", "task 1", DisplayMode.Main)
                assertTrue(first.ok)
                val sid1 = JSONObject(first.jsonPayload).getString("session_id")

                clock += 5_000L
                val busyFresh = session.start("pid-2", "task 2", DisplayMode.Main)
                assertFalse(busyFresh.ok)
                assertEquals("busy", JSONObject(busyFresh.jsonPayload).getString("status"))

                val askParked = session.askUser(sid1, "Which brand?")
                assertEquals("waiting_user", JSONObject(askParked.jsonPayload).getString("status"))
                clock += 35_000L
                val busyAwaitingUser = session.start("pid-2", "task 2", DisplayMode.Main)
                assertFalse(busyAwaitingUser.ok)
                assertEquals("busy", JSONObject(busyAwaitingUser.jsonPayload).getString("status"))

                session.onUserAnswer("Domik")
                val answered = session.waitForUser(sid1, JSONObject(askParked.jsonPayload).getString("wait_id"))
                assertTrue(answered.ok)
                assertEquals("Domik", JSONObject(answered.jsonPayload).getString("answer"))

                clock += 35_000L
                val reclaimed = session.start("pid-2", "task 2", DisplayMode.Main)
                assertTrue(reclaimed.ok)
                val sid2 = JSONObject(reclaimed.jsonPayload).getString("session_id")
                assertNotEquals(sid1, sid2)
                assertEquals(listOf(false), backend.teardowns)

                val staleCall = session.observe(sid1, forceGrid = false)
                assertFalse(staleCall.ok)
                assertEquals("unknown_session", JSONObject(staleCall.jsonPayload).getString("status"))

                session.finish(sid2, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun multiVirtualDisplaysAllowSixParallelSessionsWithIndependentControlsAndConflictWarning() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 1_000L
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val timings = SessionTimings(longPollMs = 30L)
                val session = DeviceControlSession(backend, newSettings(), scope, nowMs = { clock }, timings = timings)

                val goals = listOf("Samokat", "Ozon", "Yandex", "Wildberries", "Avito", "Maps")
                val started =
                    goals.mapIndexed { index, goal ->
                        val reply = session.start("pid-${index + 1}", goal, DisplayMode.Virtual)
                        assertTrue(reply.jsonPayload, reply.ok)
                        JSONObject(reply.jsonPayload)
                    }
                val ids = started.map { it.getString("session_id") }
                val (sid1, sid2, sid3) = ids
                assertEquals(6, ids.toSet().size)
                assertEquals(6, started.map { it.getInt("display_id") }.toSet().size)
                assertEquals(ids.toSet(), session.sessionsState.value.virtualSessions.map { it.sessionId }.toSet())

                clock += 5_000L
                val seventh = session.start("pid-7", "Calendar", DisplayMode.Virtual)
                assertFalse(seventh.ok)
                assertEquals("busy", JSONObject(seventh.jsonPayload).getString("status"))
                assertEquals(ids.toSet(), session.sessionsState.value.virtualSessions.map { it.sessionId }.toSet())

                val open1 = session.open(sid1, app = "ru.samokat.app", url = null)
                assertTrue(open1.ok)
                assertFalse(JSONObject(open1.jsonPayload).has("warning"))

                val open2Conflict = session.open(sid2, app = "ru.samokat.app", url = null)
                assertTrue(open2Conflict.ok)
                assertEquals("package_active_on_another_virtual_display", JSONObject(open2Conflict.jsonPayload).getString("warning"))

                session.onUserPause(sid1)
                assertTrue(session.sessionsState.value.sessions.first { it.sessionId == sid1 }.paused)
                assertFalse(session.sessionsState.value.sessions.first { it.sessionId == sid2 }.paused)

                session.focusSession(sid2)
                assertEquals(sid2, session.sessionsState.value.focusedSessionId)

                session.onClientClosed("pid-3")
                assertEquals(5, session.sessionsState.value.virtualSessions.size)
                assertTrue(session.sessionsState.value.sessions.none { it.sessionId == sid3 })

                val replacement = session.start("pid-7", "Calendar", DisplayMode.Virtual)
                assertTrue(replacement.ok)
                val updated = ids.toSet() - sid3 + JSONObject(replacement.jsonPayload).getString("session_id")
                assertEquals(updated, session.sessionsState.value.virtualSessions.map { it.sessionId }.toSet())

                clock += 35_000L
                val reclaim = session.start("pid-8", "Notes", DisplayMode.Virtual)
                assertTrue(reclaim.ok)
                assertEquals(6, session.sessionsState.value.virtualSessions.size)
                assertTrue(session.sessionsState.value.sessions.any { it.sessionId == sid1 })

                session.cancelActiveSession()
                awaitUntil { !session.hasActiveSession() && session.sessionsState.value.sessions.isEmpty() }
                assertTrue(session.sessionsState.value.sessions.isEmpty())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun mcpEofAndCancelImmediatelyTeardownAndWakePendingWait() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid1 = JSONObject(session.start("pid-100", "goal", DisplayMode.Auto).jsonPayload).getString("session_id")

                val waitEof = async { session.askUser(sid1, "Confirm address?") }
                awaitUntil { session.uiState.value.pendingQuestion != null }

                session.onClientClosed("pid-other")
                assertTrue(session.uiState.value.active)
                assertTrue(backend.teardowns.isEmpty())

                session.onClientClosed("pid-100")
                val eofReply = waitEof.await()
                assertFalse(eofReply.ok)
                assertEquals("stopped_by_user", JSONObject(eofReply.jsonPayload).getString("status"))
                assertEquals(listOf(false), backend.teardowns)
                assertFalse(session.uiState.value.active)

                val sid2 = JSONObject(session.start("pid-200", "goal 2", DisplayMode.Auto).jsonPayload).getString("session_id")
                val waitCancel = async { session.askUser(sid2, "Enter code?") }
                awaitUntil { session.hasActiveWaiter() }

                session.cancelActiveSession()
                val cancelReply = waitCancel.await()
                assertFalse(cancelReply.ok)
                assertEquals("stopped_by_user", JSONObject(cancelReply.jsonPayload).getString("status"))
                awaitUntil { backend.teardowns.size == 2 && !session.uiState.value.active }
                assertEquals(listOf(false, false), backend.teardowns)
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun manualPauseParksActionNotifiesBackendAndReportsUserIntervenedOnce() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val timings = SessionTimings(longPollMs = 30L)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = false, accessibilityReady = true)
                val safeNode = UiNode("n1", "Button", "Молоко", null, null, ScreenBounds(40, 400, 400, 120), true, false, false, false)
                backend.nextObservation = sampleObservation(DisplayMode.Main, mapOf(1 to safeNode), hash = "m1", lumaByte = 50)

                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val sid = JSONObject(session.start("p1", "milk", DisplayMode.Main).jsonPayload).getString("session_id")
                session.observe(sid, forceGrid = false)

                session.onUserPause()
                assertEquals(OverlayPhase.Manual, session.uiState.value.phase)
                assertTrue(session.uiState.value.paused)
                assertEquals(listOf(DisplayMode.Main to true), backend.pauseEvents)

                val parked = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pick milk")
                assertTrue(parked.ok)
                val parkedJson = JSONObject(parked.jsonPayload)
                assertEquals("waiting_user", parkedJson.getString("status"))
                assertEquals("paused", parkedJson.getString("reason"))
                val waitId = parkedJson.getString("wait_id")
                assertEquals(0, backend.tapCalls)

                val waitJob = async { session.waitForUser(sid, waitId) }
                awaitUntil { session.hasActiveWaiter() }
                session.onUserResume()
                val resumedReply = waitJob.await()
                assertTrue(resumedReply.ok)
                assertEquals("ok", JSONObject(resumedReply.jsonPayload).getString("status"))
                assertEquals(1, backend.tapCalls)
                assertEquals(OverlayPhase.Processing, session.uiState.value.phase)
                assertFalse(session.uiState.value.paused)
                assertEquals(listOf(DisplayMode.Main to true, DisplayMode.Main to false), backend.pauseEvents)

                val obs1 = session.observe(sid, forceGrid = false)
                assertTrue(JSONObject(obs1.jsonPayload).getBoolean("user_intervened"))

                val obs2 = session.observe(sid, forceGrid = false)
                assertFalse(JSONObject(obs2.jsonPayload).getBoolean("user_intervened"))

                session.onUserPause()
                val stopWait = async { session.tap(sid, index = 1, text = null, x = null, y = null, reason = "again") }
                awaitUntil { session.hasActiveWaiter() }
                session.onUserStop()
                val stopped = stopWait.await()
                assertFalse(stopped.ok)
                assertEquals("stopped_by_user", JSONObject(stopped.jsonPayload).getString("status"))
                awaitUntil { backend.teardowns.isNotEmpty() && !session.uiState.value.active }
                assertEquals(listOf(false), backend.teardowns)
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun consecutiveBlackFramesReturnSecureBlackFrame() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid = startVirtual(session)

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "b1",
                        lumaByte = 0,
                        secureBlackFrame = false,
                        consecutiveBlackFrames = 1,
                    )
                val first = session.observe(sid, forceGrid = false)
                assertTrue(first.ok)
                assertEquals("ok", JSONObject(first.jsonPayload).getString("status"))
                assertNotNull(first.imageBase64)

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "b1",
                        lumaByte = 0,
                        secureBlackFrame = true,
                        consecutiveBlackFrames = 2,
                    )
                val second = session.observe(sid, forceGrid = false)
                assertFalse(second.ok)
                assertEquals("secure_black_frame", JSONObject(second.jsonPayload).getString("status"))
                assertNull(second.imageBase64)

                session.finish(sid, "blocked", "flag secure", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun screenOffStopsMainModeButNotVirtualMode() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var mainStarts = 0
                var mainEnds = 0
                var virtualStarts = 0
                var sessionEnds = 0

                val mainBackend = FakeSessionBackend(sdkInt = 35, shizukuReady = false, accessibilityReady = true)
                val mainSession =
                    DeviceControlSession(
                        backend = mainBackend,
                        settings = newSettings(),
                        scope = scope,
                        onMainSessionStart = { mainStarts++ },
                        onMainSessionEnd = { mainEnds++ },
                        onVirtualSessionStart = { virtualStarts++ },
                        onSessionEnd = { sessionEnds++ },
                    )
                val mainSid = JSONObject(mainSession.start("p1", "main task", DisplayMode.Main).jsonPayload).getString("session_id")
                assertEquals(1, mainStarts)
                val mainWait = async { mainSession.askUser(mainSid, "Wait?") }
                awaitUntil { mainSession.hasActiveWaiter() }

                mainSession.onScreenOff()
                val mainWaitReply = mainWait.await()
                assertFalse(mainWaitReply.ok)
                assertEquals("stopped_by_user", JSONObject(mainWaitReply.jsonPayload).getString("status"))
                awaitUntil { mainBackend.teardowns.isNotEmpty() && !mainSession.uiState.value.active && sessionEnds == 1 }
                assertEquals(listOf(false), mainBackend.teardowns)
                assertEquals(1, mainEnds)
                assertEquals(1, sessionEnds)
                assertFalse(mainSession.uiState.value.active)

                val vdBackend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val vdSession =
                    DeviceControlSession(
                        backend = vdBackend,
                        settings = newSettings(),
                        scope = scope,
                        onMainSessionStart = { mainStarts++ },
                        onMainSessionEnd = { mainEnds++ },
                        onVirtualSessionStart = { virtualStarts++ },
                        onSessionEnd = { sessionEnds++ },
                    )
                val vdSid = startVirtual(vdSession)
                assertEquals(1, virtualStarts)
                vdSession.onScreenOff()
                assertTrue(vdSession.uiState.value.active)
                assertTrue(vdBackend.teardowns.isEmpty())

                val obsAfterScreenOff = vdSession.observe(vdSid, forceGrid = false)
                assertTrue(obsAfterScreenOff.ok)
                vdSession.finish(vdSid, "done", "ok", keepAppOnMain = false)
                assertEquals(2, sessionEnds)
                assertEquals(1, mainEnds)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun stuckDetectionSwipeEscalationMaxStepsAndIdleWatchdogWork() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val settings = newSettings().apply { maxSteps = 10 }
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val node = UiNode("n1", "Button", "Item", null, null, ScreenBounds(40, 400, 300, 100), true, false, false, false)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to node), hash = "same", lumaByte = 60)

                val session = DeviceControlSession(backend, settings, scope)
                val sid = startVirtual(session)

                val o1 = JSONObject(session.observe(sid, forceGrid = false).jsonPayload)
                assertTrue(o1.getBoolean("screen_changed"))
                assertEquals(0, o1.getInt("stuck_count"))

                val s1 = session.swipe(sid, direction = "down", strength = "medium", coords = null)
                assertTrue(s1.ok)
                assertEquals(false, backend.swipeCalls.last())

                val o2 = JSONObject(session.observe(sid, forceGrid = false).jsonPayload)
                assertFalse(o2.getBoolean("screen_changed"))
                assertEquals(1, o2.getInt("stuck_count"))

                val s2 = session.swipe(sid, direction = "down", strength = "medium", coords = null)
                assertTrue(s2.ok)
                assertEquals(true, backend.swipeCalls.last())

                val o3 = JSONObject(session.observe(sid, forceGrid = false).jsonPayload)
                assertEquals(2, o3.getInt("stuck_count"))
                val o4 = JSONObject(session.observe(sid, forceGrid = false).jsonPayload)
                assertEquals(3, o4.getInt("stuck_count"))
                assertTrue(o4.getBoolean("stuck"))

                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to node), hash = "changed", lumaByte = 120)
                val o5 = JSONObject(session.observe(sid, forceGrid = false).jsonPayload)
                assertTrue(o5.getBoolean("screen_changed"))
                assertEquals(0, o5.getInt("stuck_count"))

                val s3 = session.swipe(sid, direction = "down", strength = "medium", coords = null)
                assertTrue(s3.ok)
                assertEquals(false, backend.swipeCalls.last())

                repeat(7) {
                    assertTrue(session.key(sid, "back").ok)
                }
                val overLimit = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "11th step")
                assertFalse(overLimit.ok)
                assertEquals("max_steps_reached", JSONObject(overLimit.jsonPayload).getString("status"))

                val fin = session.finish(sid, "limit", "hit max steps", keepAppOnMain = false)
                assertTrue(fin.ok)

                var idleEnds = 0
                val idleBackend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val idleSession =
                    DeviceControlSession(
                        backend = idleBackend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(idleTimeoutMs = 50L),
                        onSessionEnd = { idleEnds++ },
                    )
                val idleSid = startVirtual(idleSession)
                assertTrue(idleSession.uiState.value.active)
                awaitUntil(timeoutMs = 1_500L) { !idleSession.uiState.value.active && idleBackend.teardowns.isNotEmpty() }
                assertEquals(listOf(false), idleBackend.teardowns)
                assertEquals(1, idleEnds)
                assertEquals("unknown_session", JSONObject(idleSession.observe(idleSid, false).jsonPayload).getString("status"))
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun unknownSessionHandOffBetweenPollsNullIndexTypeAndAutoVirtualFallbackWork() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val timings = SessionTimings(longPollMs = 30L)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val dispatcher: DeviceMcpDispatcher = session

                val badCalls =
                    listOf(
                        dispatcher.observe("missing", false),
                        dispatcher.tap("missing", 1, null, null, null, null),
                        dispatcher.type("missing", "hi", null, false),
                        dispatcher.swipe("missing", "down", null, null),
                        dispatcher.key("missing", "back"),
                        dispatcher.open("missing", "ru.samokat.app", null),
                        dispatcher.askUser("missing", "q"),
                        dispatcher.waitForUser("missing", "w-1"),
                        dispatcher.finish("missing", "done", "sum", false),
                    )
                for (reply in badCalls) {
                    assertFalse(reply.ok)
                    assertEquals("unknown_session", JSONObject(reply.jsonPayload).getString("status"))
                }

                val payNode = UiNode("pay", "Button", "Checkout", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val searchNode = UiNode("search", "EditText", "Search", null, null, ScreenBounds(40, 100, 800, 100), true, true, false, false)
                backend.nextObservation =
                    sampleObservation(DisplayMode.Virtual, mapOf(1 to searchNode, 2 to payNode), hash = "h1", lumaByte = 70)
                        .copy(focusedInput = "Search")
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val nullIndexSearch = session.type(sid, text = "купить молоко", index = null, submit = true)
                assertTrue(nullIndexSearch.ok)
                assertEquals(1, backend.typeCalls)

                val askDismiss = async { session.askUser(sid, "Any preference?") }
                awaitUntil { session.uiState.value.pendingQuestion != null }
                session.onUserAnswer(null)
                val dismissed = askDismiss.await()
                assertTrue(dismissed.ok)
                assertEquals("question_dismissed", JSONObject(dismissed.jsonPayload).getString("status"))
                assertFalse(JSONObject(dismissed.jsonPayload).getBoolean("answered"))

                val parked = session.tap(sid, index = 2, text = null, x = null, y = null, reason = "checkout")
                val waitId = JSONObject(parked.jsonPayload).getString("wait_id")
                session.onUserApproval(ApprovalOutcome.HandOffToMain)
                val pollAfterHandOff = session.waitForUser(sid, waitId)
                assertTrue(pollAfterHandOff.ok)
                assertEquals("handed_off_to_user", JSONObject(pollAfterHandOff.jsonPayload).getString("status"))
                assertTrue(JSONObject(pollAfterHandOff.jsonPayload).getBoolean("evacuated"))
                assertEquals(listOf(true), backend.teardowns)
                assertFalse(session.uiState.value.active)

                backend.failVirtualStart = true
                val fallbackStart = session.start("pid-fb", "auto fallback", DisplayMode.Auto)
                assertTrue(fallbackStart.ok)
                val fbJson = JSONObject(fallbackStart.jsonPayload)
                assertEquals("main", fbJson.getString("mode"))
                session.finish(fbJson.getString("session_id"), "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun detachedSuspendingTeardownCompletesBeforeSubsequentStart() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid1 = startVirtual(session)

                val teardownStarted = CompletableDeferred<Unit>()
                val teardownGate = CompletableDeferred<Unit>()
                backend.teardownStarted = teardownStarted
                backend.teardownGate = teardownGate

                session.onUserStop()
                teardownStarted.await()

                val nextStart = async { session.start("pid-2", "second goal", DisplayMode.Auto) }
                delay(30L)
                assertFalse(nextStart.isCompleted)
                assertEquals(listOf("start:$sid1", "teardown_enter:$sid1"), backend.lifecycleEvents.toList())

                teardownGate.complete(Unit)
                val startedReply = nextStart.await()
                assertTrue(startedReply.ok)
                val sid2 = JSONObject(startedReply.jsonPayload).getString("session_id")
                assertNotEquals(sid1, sid2)
                assertTrue(session.uiState.value.active)
                assertEquals(
                    listOf("start:$sid1", "teardown_enter:$sid1", "teardown_exit:$sid1", "start:$sid2"),
                    backend.lifecycleEvents.toList(),
                )

                backend.teardownStarted = null
                backend.teardownGate = null
                session.finish(sid2, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun concurrentWaitForUserOnSameWaitIdExecutesPaymentStrictlyOnce() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val timings = SessionTimings(longPollMs = 30L)
                val payNode = UiNode("pay", "Button", "Оплатить", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "p1", lumaByte = 40)

                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val parked = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay")
                val waitId = JSONObject(parked.jsonPayload).getString("wait_id")

                val waiter1 = async { session.waitForUser(sid, waitId) }
                awaitUntil { session.hasActiveWaiter() }
                val duplicateWhileWaiting = session.waitForUser(sid, waitId)
                assertFalse(duplicateWhileWaiting.ok)
                assertEquals("wait_already_in_progress", JSONObject(duplicateWhileWaiting.jsonPayload).getString("status"))

                session.onUserApproval(ApprovalOutcome.Allow)
                val r1 = waiter1.await()
                assertTrue(r1.ok)
                assertEquals("ok", JSONObject(r1.jsonPayload).getString("status"))
                assertEquals(1, backend.tapCalls)

                val staleWaitAgain = session.waitForUser(sid, waitId)
                assertFalse(staleWaitAgain.ok)
                assertEquals(1, backend.tapCalls)

                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "p2", lumaByte = 150)
                session.observe(sid, forceGrid = false)

                val parked2 = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "pay 2")
                val waitId2 = JSONObject(parked2.jsonPayload).getString("wait_id")
                session.onUserApproval(ApprovalOutcome.Allow)

                val raceA = async(Dispatchers.Default) { session.waitForUser(sid, waitId2) }
                val raceB = async(Dispatchers.Default) { session.waitForUser(sid, waitId2) }
                val results = listOf(raceA.await(), raceB.await())
                assertEquals(1, results.count { it.ok })
                assertEquals(1, results.count { !it.ok })
                assertEquals(2, backend.tapCalls)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun cancelledFinishCompletesTeardownAndUserDecisionBeatsExpiryRace() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var ends = 0
                var clock = 5_000L
                val timings = SessionTimings(longPollMs = 30L, approvalTimeoutMs = 180_000L)
                val payNode = UiNode("pay", "Button", "Buy now", null, null, ScreenBounds(40, 1800, 920, 120), true, false, false, false)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), hash = "r1", lumaByte = 40)

                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        nowMs = { clock },
                        timings = timings,
                        onSessionEnd = { ends++ },
                    )
                val sid = startVirtual(session)
                session.observe(sid, forceGrid = false)

                val parked = session.tap(sid, index = 1, text = null, x = null, y = null, reason = "buy")
                val waitId = JSONObject(parked.jsonPayload).getString("wait_id")
                session.onUserApproval(ApprovalOutcome.Allow)
                clock += 200_000L
                val resolved = session.waitForUser(sid, waitId)
                assertTrue(resolved.ok)
                assertEquals("ok", JSONObject(resolved.jsonPayload).getString("status"))
                assertEquals(1, backend.tapCalls)

                val teardownStarted = CompletableDeferred<Unit>()
                val teardownGate = CompletableDeferred<Unit>()
                backend.teardownStarted = teardownStarted
                backend.teardownGate = teardownGate

                val callerJob =
                    launch(Dispatchers.Default) {
                        session.finish(sid, "done", "cancelled caller", keepAppOnMain = true)
                    }
                teardownStarted.await()
                callerJob.cancel()
                delay(20L)
                teardownGate.complete(Unit)
                callerJob.join()

                assertEquals(listOf(true), backend.teardowns)
                assertEquals(1, ends)
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun handOffToMainWithoutPendingApprovalEvacuatesVirtualDisplay() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(idleTimeoutMs = 0L),
                    )
                startVirtual(session)
                assertTrue(session.hasActiveSession())

                session.onUserHandOffToMain()
                awaitUntil { backend.teardowns.size == 1 && !session.uiState.value.active }

                assertEquals(listOf(true), backend.teardowns)
                assertFalse(session.hasActiveSession())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun handOffToMainWhileWaitingQuestionReturnsHandedOffReplyAndEvacuates() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(longPollMs = 5_000L, approvalTimeoutMs = 15_000L, idleTimeoutMs = 0L),
                    )
                val sid = startVirtual(session)

                val askDeferred = async { session.askUser(sid, "Confirm delivery address?") }
                awaitUntil { session.uiState.value.pendingQuestion != null && session.hasActiveWaiter() }

                session.onUserHandOffToMain()
                val reply = askDeferred.await()

                assertTrue(reply.ok)
                val json = JSONObject(reply.jsonPayload)
                assertEquals("handed_off_to_user", json.getString("status"))
                assertTrue(json.getBoolean("evacuated"))
                assertEquals(listOf(true), backend.teardowns)
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun handOffToMainAndAwaitSuspendsUntilEvacuationCompletes() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val teardownStarted = CompletableDeferred<Unit>()
                val teardownGate = CompletableDeferred<Unit>()
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.teardownStarted = teardownStarted
                backend.teardownGate = teardownGate
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(idleTimeoutMs = 0L),
                    )
                startVirtual(session)

                val handOffJob = launch(Dispatchers.Default) { session.handOffToMainAndAwait() }
                teardownStarted.await()
                delay(20L)
                assertTrue(handOffJob.isActive)

                teardownGate.complete(Unit)
                handOffJob.join()

                assertEquals(listOf(true), backend.teardowns)
                assertFalse(session.hasActiveSession())
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun handOffToMainAndAwaitAtomicallyResolvesPendingApprovalAndEvacuates() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val payNode =
                    UiNode(
                        id = "n1",
                        role = "button",
                        text = "Pay 500 RUB",
                        desc = null,
                        viewId = "btn_pay",
                        bounds = ScreenBounds(100, 1600, 800, 140),
                        clickable = true,
                        editable = false,
                        scrollable = false,
                        isPassword = false,
                    )
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to payNode), "h-pay", 42)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(longPollMs = 5_000L, approvalTimeoutMs = 15_000L, idleTimeoutMs = 0L),
                    )
                val sid = startVirtual(session)
                assertTrue(session.observe(sid, false).ok)

                val tapDeferred = async { session.tap(sid, index = 1, text = null, x = null, y = null, reason = "checkout") }
                awaitUntil { session.uiState.value.pendingApproval != null && session.hasActiveWaiter() }

                session.handOffToMainAndAwait()
                val tapReply = tapDeferred.await()

                assertTrue(tapReply.ok)
                val json = JSONObject(tapReply.jsonPayload)
                assertEquals("handed_off_to_user", json.getString("status"))
                assertTrue(json.getBoolean("evacuated"))
                assertEquals(listOf(true), backend.teardowns)
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun preObserveCoordinateTapReturnsObserveRequired() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "blind-1",
                        lumaByte = 60,
                        blindTree = true,
                        scale = 0.5f,
                    )
                val session = DeviceControlSession(backend, newSettings(), scope, timings = SessionTimings(idleTimeoutMs = 0L))
                val sid = startVirtual(session)

                val preObserveTap = session.tap(sid, index = null, text = null, x = 250, y = 500, reason = "pre-observe blind tap")
                assertFalse(preObserveTap.ok)
                assertEquals("observe_required", JSONObject(preObserveTap.jsonPayload).getString("status"))
                assertEquals(0, backend.tapCalls)
                assertEquals(0, session.uiState.value.step)

                val observed = session.observe(sid, forceGrid = false)
                assertTrue(observed.ok)

                val postObserveTap = session.tap(sid, index = null, text = null, x = 250, y = 500, reason = "blind tap after observe")
                assertTrue(postObserveTap.ok)
                assertEquals(1, backend.tapCalls)
                assertEquals(true, backend.lastConfirmSensitive)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun refreshPaletteUpdatesUiStatePaletteLiveMidSession() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val prefs = SessionTestPrefs()
                val settings = DeviceControlSettings(prefs)
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, settings, scope, timings = SessionTimings(idleTimeoutMs = 0L))
                val listener =
                    SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                        if (key == null || key == DeviceControlSettings.KEY_OVERLAY_PALETTE) {
                            session.refreshPalette()
                        }
                    }
                settings.registerOnChangeListener(listener)
                try {
                    val sid = startVirtual(session)
                    assertEquals(OverlayPalette.Aurora, session.uiState.value.palette)
                    val v0 = session.uiState.value.paletteVersion

                    settings.overlayPalette = OverlayPalette.Theme
                    assertTrue(session.uiState.value.active)
                    assertEquals(OverlayPalette.Theme, session.uiState.value.palette)
                    val v1 = session.uiState.value.paletteVersion
                    assertTrue(v1 > v0)

                    session.refreshPalette()
                    assertEquals(OverlayPalette.Theme, session.uiState.value.palette)
                    val v2 = session.uiState.value.paletteVersion
                    assertTrue(v2 > v1)

                    settings.overlayPalette = OverlayPalette.Aurora
                    assertTrue(session.uiState.value.active)
                    assertEquals(OverlayPalette.Aurora, session.uiState.value.palette)
                    val v3 = session.uiState.value.paletteVersion
                    assertTrue(v3 > v2)

                    session.refreshPalette()
                    assertEquals(v3, session.uiState.value.paletteVersion)

                    settings.unregisterOnChangeListener(listener)
                    settings.overlayPalette = OverlayPalette.Theme
                    assertEquals(OverlayPalette.Aurora, session.uiState.value.palette)
                    session.refreshPalette()
                    assertEquals(OverlayPalette.Theme, session.uiState.value.palette)

                    session.finish(sid, "done", "ok", keepAppOnMain = false)
                } finally {
                    settings.unregisterOnChangeListener(listener)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun holdKeepsVirtualSessionAliveAcrossClientExitAndResumesWithNewClient() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 10_000L
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        nowMs = { clock },
                        timings = SessionTimings(idleTimeoutMs = 180_000L, heldIdleTimeoutMs = 600_000L),
                    )
                val start1 = session.start("pid-1", "Купить молоко", DisplayMode.Auto)
                val startJson1 = JSONObject(start1.jsonPayload)
                val sid = startJson1.getString("session_id")
                assertFalse(startJson1.getBoolean("resumed"))

                session.observe(sid, forceGrid = false)
                session.open(sid, app = "ru.samokat.app", url = null)
                assertEquals(1, session.uiState.value.step)

                val held = session.hold(sid, reason = "choice", question = "Какое молоко выбрать?")
                assertTrue(held.ok)
                val heldJson = JSONObject(held.jsonPayload)
                assertEquals("held", heldJson.getString("status"))
                assertEquals(600L, heldJson.getLong("ttl_seconds"))
                assertTrue(session.uiState.value.heldForChat)
                assertEquals("Какое молоко выбрать?", session.uiState.value.heldQuestion)
                assertEquals(OverlayPhase.AwaitingUser, session.uiState.value.phase)

                session.onClientClosed("pid-1")
                assertTrue(session.hasActiveSession())
                assertTrue(backend.teardowns.isEmpty())

                clock += 90_000L
                val start2 = session.start("pid-2", "Взять Домик в деревне 3.2%", DisplayMode.Auto)
                assertTrue(start2.ok)
                val startJson2 = JSONObject(start2.jsonPayload)
                assertEquals(sid, startJson2.getString("session_id"))
                assertTrue(startJson2.getBoolean("resumed"))
                assertEquals("ru.samokat.app", startJson2.getString("current_package"))
                assertFalse(session.uiState.value.heldForChat)
                assertEquals(0, session.uiState.value.step)
                assertEquals(1, backend.lifecycleEvents.count { it.startsWith("start") })

                session.onClientClosed("pid-2")
                assertFalse(session.hasActiveSession())
                assertEquals(listOf(false), backend.teardowns)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun finishNeedsUserSafeguardHoldsVirtualAndAllowsCancelOrMainSwitch() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        timings = SessionTimings(idleTimeoutMs = 0L, heldIdleTimeoutMs = 0L),
                    )
                val sid = startVirtual(session)
                val safeguard = session.finish(sid, status = "needs_user", summary = "Выбери вкус", keepAppOnMain = false)
                assertTrue(safeguard.ok)
                val json = JSONObject(safeguard.jsonPayload)
                assertEquals("held", json.getString("status"))
                assertTrue(json.getBoolean("kept_alive"))
                assertTrue(session.hasActiveSession())
                assertTrue(session.uiState.value.heldForChat)
                assertTrue(backend.teardowns.isEmpty())

                val mainStart = session.start("pid-main", "На основном", DisplayMode.Main)
                assertTrue(mainStart.ok)
                val mainJson = JSONObject(mainStart.jsonPayload)
                assertEquals("main", mainJson.getString("mode"))
                assertEquals(listOf(false), backend.teardowns)

                val mainSid = mainJson.getString("session_id")
                val mainHold = session.hold(mainSid, "ask", "?")
                assertFalse(mainHold.ok)
                assertEquals("not_supported_on_main", JSONObject(mainHold.jsonPayload).getString("status"))

                assertTrue(session.finish(mainSid, "done", "ok", keepAppOnMain = false).ok)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun heldSessionExpiresAfterHeldIdleTimeoutAndStopsOnExplicitCancel() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 1_000L
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        nowMs = { clock },
                        timings = SessionTimings(idleTimeoutMs = 5_000L, heldIdleTimeoutMs = 60L),
                    )
                val sid = startVirtual(session)
                assertTrue(session.hold(sid, "wait", "Уточни адрес").ok)
                session.onClientClosed("pid-1")
                assertTrue(session.hasActiveSession())

                clock += 100L
                awaitUntil { !session.hasActiveSession() && backend.teardowns.size == 1 }
                assertEquals(listOf(false), backend.teardowns)

                val sid2 = startVirtual(session)
                assertTrue(session.hold(sid2, "wait", "Уточни адрес").ok)
                session.onUserStop()
                awaitUntil { !session.hasActiveSession() && backend.teardowns.size == 2 }
                assertEquals(listOf(false, false), backend.teardowns)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun onlyAUserStopReachesTheMatchingTaskAcrossParallelScreens() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stopped = mutableListOf<String>()
            var deckStops = 0
            val session = DeviceControlSession(
                backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true),
                settings = newSettings(), scope = scope,
                onTaskStoppedByUser = { stopped.add(it) },
                onAllVirtualSessionsStoppedByUser = { deckStops++ },
            )
            suspend fun start(id: String) = JSONObject(
                session.start(taskDeviceClient(id), "App", DisplayMode.Virtual).jsonPayload
            ).getString("session_id")
            val a = start("first")
            val b = start("second")
            assertEquals("first", session.sessionsState.value.actionTarget(a)?.taskId)
            session.onUserStop(a)
            session.onUserStop(a)
            session.stopAllByUser(setOf(a))
            assertEquals(listOf("first"), stopped)
            assertEquals("second", session.sessionsState.value.actionTarget(b)?.taskId)
            session.onClientClosed(taskDeviceClient("second"))
            assertEquals(listOf("first"), stopped)
            val c = start("third")
            session.stopAllByUser(setOf(c))
            assertEquals(listOf("first", "third"), stopped)
            assertEquals(0, deckStops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun userStopBlocksSameClientRestartReturnsStoppedByUserAndFiresAllVirtualStoppedCallback() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                var clock = 10_000L
                var allStoppedCalls = 0
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session =
                    DeviceControlSession(
                        backend = backend,
                        settings = newSettings(),
                        scope = scope,
                        nowMs = { clock },
                        timings = SessionTimings(longPollMs = 30L, userStopBlockMs = 15_000L),
                        onAllVirtualSessionsStoppedByUser = { allStoppedCalls++ },
                    )

                val sid1 = JSONObject(session.start("pid-1", "Samokat", DisplayMode.Virtual).jsonPayload).getString("session_id")
                val sid2 = JSONObject(session.start("pid-2", "Ozon", DisplayMode.Virtual).jsonPayload).getString("session_id")

                session.onUserStop(sid1)
                assertEquals(0, allStoppedCalls)

                val lateObs = session.observe(sid1, forceGrid = false)
                assertFalse(lateObs.ok)
                assertEquals("stopped_by_user", JSONObject(lateObs.jsonPayload).getString("status"))

                val blockedRestart = session.start("pid-1", "Samokat retry", DisplayMode.Virtual)
                assertFalse(blockedRestart.ok)
                assertEquals("stopped_by_user", JSONObject(blockedRestart.jsonPayload).getString("status"))

                session.onUserStop(sid2)
                assertEquals(1, allStoppedCalls)
                awaitUntil { !session.hasActiveSession() && backend.teardowns.size == 2 }
                assertTrue(session.sessionsState.value.sessions.isEmpty())

                session.clearUserStopGuard()
                val fresh = session.start("pid-1", "New prompt task", DisplayMode.Virtual)
                assertTrue(fresh.ok)
                val sid3 = JSONObject(fresh.jsonPayload).getString("session_id")
                session.stopAllByUser(setOf(sid2))
                assertTrue(session.hasActiveSession())
                assertEquals(1, allStoppedCalls)
                session.stopAllByUser(setOf(sid3))
                assertEquals(2, allStoppedCalls)
                val lateFinish = session.finish(sid3, "done", "ok", keepAppOnMain = false)
                assertFalse(lateFinish.ok)
                assertEquals("stopped_by_user", JSONObject(lateFinish.jsonPayload).getString("status"))
                awaitUntil { !session.hasActiveSession() && backend.teardowns.size == 3 }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun actionTargetsCaptureSafeTypedTextSwipeDirectionKeyAndUrlHost() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val searchField = UiNode("f1", "EditText", null, "Поиск", null, ScreenBounds(40, 200, 900, 120), true, true, false, false)
                val passField = UiNode("f2", "EditText", null, "Пароль", null, ScreenBounds(40, 400, 900, 120), true, true, false, true)
                backend.nextObservation = sampleObservation(DisplayMode.Virtual, mapOf(1 to searchField, 2 to passField), hash = "h1", lumaByte = 40)

                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid = startVirtual(session)
                assertTrue(session.observe(sid, forceGrid = false).ok)

                assertTrue(session.type(sid, "молоко 3.2%", index = 1, submit = false).ok)
                assertEquals(DeviceActionKind.Typing, session.uiState.value.actionKind)
                assertEquals("молоко 3.2%", session.uiState.value.actionTarget)

                assertTrue(session.type(sid, "my-secret-pass", index = 2, submit = false).ok)
                assertEquals(DeviceActionKind.Typing, session.uiState.value.actionKind)
                assertEquals("", session.uiState.value.actionTarget)

                assertTrue(session.type(sid, "482910", index = 1, submit = false).ok)
                assertEquals("", session.uiState.value.actionTarget)

                assertTrue(session.swipe(sid, direction = "down", strength = "normal", coords = null).ok)
                assertEquals(DeviceActionKind.Swiping, session.uiState.value.actionKind)
                assertEquals("down", session.uiState.value.actionTarget)

                assertTrue(session.swipe(sid, direction = null, strength = null, coords = intArrayOf(500, 400, 500, 1200)).ok)
                assertEquals("up", session.uiState.value.actionTarget)

                assertTrue(session.key(sid, "back").ok)
                assertEquals(DeviceActionKind.KeyPress, session.uiState.value.actionKind)
                assertEquals("back", session.uiState.value.actionTarget)

                assertTrue(session.open(sid, app = null, url = "https://user:pass@shop.example.com/cart?token=secret#top").ok)
                assertEquals(DeviceActionKind.Opening, session.uiState.value.actionKind)
                assertEquals("shop.example.com", session.uiState.value.actionTarget)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    private suspend fun startVirtual(
        session: DeviceControlSession,
        clientPid: String = "pid-1",
    ): String {
        val reply = session.start(clientPid, "test goal", DisplayMode.Auto)
        assertTrue(reply.ok)
        val json = JSONObject(reply.jsonPayload)
        assertEquals("virtual", json.getString("mode"))
        return json.getString("session_id")
    }

    private suspend fun awaitUntil(
        timeoutMs: Long = 1_000L,
        predicate: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(5L)
        }
        assertTrue("condition not met within ${timeoutMs}ms", predicate())
    }

    private fun newSettings(): DeviceControlSettings = DeviceControlSettings(SessionTestPrefs())

    private fun sampleObservation(
        mode: DisplayMode,
        nodes: Map<Int, UiNode>,
        hash: String,
        lumaByte: Int,
        blindTree: Boolean = false,
        scale: Float = 0.5f,
        secureBlackFrame: Boolean = false,
        consecutiveBlackFrames: Int = 0,
        authPromptVisible: Boolean = false,
        a11yEmptyWhileLocked: Boolean = false,
    ): CapturedObservation {
        val argb = (0xFF shl 24) or (lumaByte shl 16) or (lumaByte shl 8) or lumaByte
        val luma = LumaSignature.fromArgb(IntArray(16 * 16) { argb }, 16, 16)
        return CapturedObservation(
            mode = mode,
            packageName = "ru.samokat.app",
            screenWidth = 1000,
            screenHeight = 2000,
            modelWidth = 500,
            modelHeight = 1000,
            scale = scale,
            nodes = nodes,
            nodesText = ScreenScale.formatTree(nodes, scale, 1000L * 2000L),
            treeHash = hash,
            blindTree = blindTree,
            hasWebView = blindTree,
            gridDrawn = blindTree,
            keyboardVisible = false,
            focusedInput = null,
            luma = luma,
            shotFile = File("/tmp/obs-1.jpg"),
            imageBytes = byteArrayOf(1, 2, 3, 4),
            secureBlackFrame = secureBlackFrame,
            consecutiveBlackFrames = consecutiveBlackFrames,
            authPromptVisible = authPromptVisible,
            a11yEmptyWhileLocked = a11yEmptyWhileLocked,
            error = null,
        )
    }

    @Test
    fun screenOffStopsVirtualOnlyWhenRequestedAndSafetyPauseReleasesAndRestoresKeepAwake() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid = startVirtual(session)
                val displayId = session.uiState.value.displayId!!

                session.onScreenOff(stopVirtual = false)
                assertTrue(session.uiState.value.active)

                session.onLockedSafetyPause("thermal_severe")
                assertTrue(session.uiState.value.paused)
                assertEquals(OverlayPhase.Manual, session.uiState.value.phase)
                assertEquals("thermal_severe", session.uiState.value.thought)
                awaitUntil { (displayId to false) in backend.keepAwakeEvents }

                session.onUserResume(sid)
                assertFalse(session.uiState.value.paused)
                assertEquals(OverlayPhase.Processing, session.uiState.value.phase)
                awaitUntil { (displayId to true) in backend.keepAwakeEvents }

                session.onScreenOff(stopVirtual = true)
                awaitUntil { !session.uiState.value.active && backend.teardowns.isNotEmpty() }
                assertFalse(session.uiState.value.active)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun lockedSecureBlackFrameAndAuthPromptPauseSessionAndExposeRequiresUnlock() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.screenLocked = true
                val session = DeviceControlSession(backend, newSettings(), scope)
                val sid = startVirtual(session)
                val displayId = session.uiState.value.displayId!!

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "sec",
                        lumaByte = 0,
                        secureBlackFrame = true,
                        consecutiveBlackFrames = 3,
                    )
                val secReply = session.observe(sid, forceGrid = false)
                assertFalse(secReply.ok)
                val secJson = JSONObject(secReply.jsonPayload)
                assertEquals("secure_black_frame", secJson.getString("status"))
                assertTrue(secJson.getBoolean("requires_unlock"))
                assertTrue(session.uiState.value.paused)
                assertEquals(OverlayPhase.AwaitingUser, session.uiState.value.phase)
                assertNotNull(session.uiState.value.pendingQuestion)
                assertTrue((displayId to false) in backend.keepAwakeEvents)

                session.onUserResume(sid)
                assertFalse(session.uiState.value.paused)
                assertNull(session.uiState.value.pendingQuestion)
                awaitUntil { (displayId to true) in backend.keepAwakeEvents }

                backend.keepAwakeEvents.clear()
                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "bio",
                        lumaByte = 40,
                        authPromptVisible = true,
                    )
                val authReply = session.observe(sid, forceGrid = false)
                assertFalse(authReply.ok)
                val authJson = JSONObject(authReply.jsonPayload)
                assertEquals("auth_prompt_requires_unlock", authJson.getString("status"))
                assertTrue(authJson.getBoolean("requires_unlock"))
                assertTrue(session.uiState.value.paused)
                assertEquals(OverlayPhase.AwaitingUser, session.uiState.value.phase)
                assertNotNull(session.uiState.value.pendingQuestion)
                assertTrue((displayId to false) in backend.keepAwakeEvents)

                session.onUserResume(sid)
                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "ok-locked",
                        lumaByte = 80,
                        blindTree = true,
                        a11yEmptyWhileLocked = true,
                    )
                val normalLocked = session.observe(sid, forceGrid = false)
                assertTrue(normalLocked.ok)
                val normalJson = JSONObject(normalLocked.jsonPayload)
                assertTrue(normalJson.getBoolean("a11y_empty_while_locked"))
                assertTrue("ru.samokat.app" in backend.dozeWhitelistGrants)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun lockedWaitUsesExtendedTimeoutAndTogglesKeepAwakeAroundUserAnswer() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.screenLocked = true
                val timings = SessionTimings(approvalTimeoutMs = 80L, lockedWaitTimeoutMs = 500L)
                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val sid = startVirtual(session)
                val displayId = session.uiState.value.displayId!!

                val waitDeferred = async { session.askUser(sid, "Какой адрес доставки?") }
                awaitUntil { session.hasActiveWaiter() }
                awaitUntil { (displayId to false) in backend.keepAwakeEvents }

                delay(160L)
                assertTrue(session.hasActiveWaiter())
                assertFalse(waitDeferred.isCompleted)

                session.onUserAnswer("Тверская 1", sid)
                val reply = waitDeferred.await()
                assertTrue(reply.ok)
                assertEquals("Тверская 1", JSONObject(reply.jsonPayload).getString("answer"))
                awaitUntil { (displayId to true) in backend.keepAwakeEvents }

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun multiCountSwipeExecutesSeriesAsSingleStepAndStopsOnPause() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                val timings = SessionTimings(repeatSwipeGapMs = 1L)
                val session = DeviceControlSession(backend, newSettings(), scope, timings = timings)
                val sid = startVirtual(session)

                val multiReply = session.swipe(sid, direction = "down", strength = "long", coords = null, count = 3)
                assertTrue(multiReply.ok)
                val multiJson = JSONObject(multiReply.jsonPayload)
                assertEquals(1, multiJson.getInt("step"))
                assertEquals(3, multiJson.getInt("swipes_performed"))
                assertEquals(3, backend.swipeCalls.size)

                session.finish(sid, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun lockedAutoNeverFallsBackToMainAndColdStartWakesAndWhitelists() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val noShizuku = FakeSessionBackend(sdkInt = 35, shizukuReady = false, accessibilityReady = true)
                noShizuku.screenLocked = true
                val sNoShizuku = DeviceControlSession(noShizuku, newSettings(), scope)
                val rNoShizuku = sNoShizuku.start("p1", "check delivery", DisplayMode.Auto)
                assertFalse(rNoShizuku.ok)
                assertEquals("shizuku_unavailable", JSONObject(rNoShizuku.jsonPayload).getString("status"))

                val vdFail = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                vdFail.screenLocked = true
                vdFail.failVirtualStart = true
                val sVdFail = DeviceControlSession(vdFail, newSettings(), scope)
                val rVdFail = sVdFail.start("p1", "check delivery", DisplayMode.Auto)
                assertFalse(rVdFail.ok)
                assertEquals("start_failed", JSONObject(rVdFail.jsonPayload).getString("status"))
                assertTrue(vdFail.lifecycleEvents.isEmpty())

                val mainLocked = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                mainLocked.screenLocked = true
                val sMainLocked = DeviceControlSession(mainLocked, newSettings(), scope)
                val rMainLocked = sMainLocked.start("p1", "open app", DisplayMode.Main)
                assertFalse(rMainLocked.ok)
                assertEquals("screen_locked", JSONObject(rMainLocked.jsonPayload).getString("status"))

                val disabledLockedSettings = newSettings().apply { allowLockedVirtualScreen = false }
                val sDisabledLocked = DeviceControlSession(mainLocked, disabledLockedSettings, scope)
                val rDisabledAuto = sDisabledLocked.start("p1", "check delivery", DisplayMode.Auto)
                assertFalse(rDisabledAuto.ok)
                assertEquals("screen_locked", JSONObject(rDisabledAuto.jsonPayload).getString("status"))
                val rDisabledVirtual = sDisabledLocked.start("p1", "check delivery", DisplayMode.Virtual)
                assertFalse(rDisabledVirtual.ok)
                assertEquals("screen_locked", JSONObject(rDisabledVirtual.jsonPayload).getString("status"))

                val okBackend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                okBackend.screenLocked = true
                val sOk = DeviceControlSession(okBackend, newSettings(), scope)
                val rOk = sOk.start("p1", "check delivery", DisplayMode.Auto)
                assertTrue(rOk.ok)
                val okJson = JSONObject(rOk.jsonPayload)
                assertEquals("virtual", okJson.getString("mode"))
                val displayId = okJson.getInt("display_id")
                assertTrue(displayId in okBackend.ensureAwakeCalls)
                assertEquals(1, okBackend.selfDozeWhitelistGrants)
                sOk.finish(okJson.getString("session_id"), "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun userUnlockAutoResumesLockPauseAndPreservesManualAndSafetyPauses() =
        runBlocking<Unit> {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val backend = FakeSessionBackend(sdkInt = 35, shizukuReady = true, accessibilityReady = true)
                backend.screenLocked = true
                val session = DeviceControlSession(backend, newSettings(), scope)

                val sidHeld = startVirtual(session, clientPid = "p-held")
                val heldDisplayId = session.displayIdForSession(sidHeld)!!
                val sidBlocked = startVirtual(session, clientPid = "p-blocked")
                val blockedDisplayId = session.displayIdForSession(sidBlocked)!!
                val sidManual = startVirtual(session, clientPid = "p-manual")
                val sidSafety = startVirtual(session, clientPid = "p-safety")

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "sec",
                        lumaByte = 0,
                        secureBlackFrame = true,
                        consecutiveBlackFrames = 3,
                    )
                val secReply = session.observe(sidHeld, forceGrid = false)
                assertEquals("secure_black_frame", JSONObject(secReply.jsonPayload).getString("status"))
                assertTrue(session.sessionsState.value.sessions.first { it.sessionId == sidHeld }.paused)

                val holdReply = session.hold(sidHeld, "needs unlock", "Unlock phone")
                assertEquals("held", JSONObject(holdReply.jsonPayload).getString("status"))

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "bio",
                        lumaByte = 30,
                        authPromptVisible = true,
                    )
                val authReply = session.observe(sidBlocked, forceGrid = false)
                assertEquals("auth_prompt_requires_unlock", JSONObject(authReply.jsonPayload).getString("status"))

                session.onUserPause(sidManual)
                session.onLockedSafetyPause("thermal_severe")

                backend.nextObservation =
                    sampleObservation(
                        mode = DisplayMode.Virtual,
                        nodes = emptyMap(),
                        hash = "ok-after-unlock",
                        lumaByte = 90,
                    )
                val blockedObserve = async { session.observe(sidBlocked, forceGrid = false) }
                awaitUntil { session.hasActiveWaiter() }

                backend.keepAwakeEvents.clear()
                backend.blackFrameResets.clear()
                backend.screenLocked = false
                session.onUserUnlocked()

                val unblockedReply = blockedObserve.await()
                assertTrue(unblockedReply.ok)
                assertEquals("ok", JSONObject(unblockedReply.jsonPayload).getString("status"))
                assertTrue(blockedDisplayId in backend.blackFrameResets)
                assertTrue(heldDisplayId in backend.blackFrameResets)
                awaitUntil { (blockedDisplayId to true) in backend.keepAwakeEvents }

                val heldUiAfterUnlock = session.sessionsState.value.sessions.first { it.sessionId == sidHeld }
                assertFalse(heldUiAfterUnlock.paused)
                assertTrue(heldUiAfterUnlock.heldForChat)
                assertEquals(OverlayPhase.AwaitingUser, heldUiAfterUnlock.phase)
                assertNull(heldUiAfterUnlock.pendingQuestion)

                val manualUi = session.sessionsState.value.sessions.first { it.sessionId == sidManual }
                assertTrue(manualUi.paused)
                val safetyUi = session.sessionsState.value.sessions.first { it.sessionId == sidSafety }
                assertTrue(safetyUi.paused)

                backend.keepAwakeEvents.clear()
                val resumed = session.start("p-held", "continue after unlock", DisplayMode.Auto)
                assertTrue(resumed.ok)
                assertTrue(JSONObject(resumed.jsonPayload).getBoolean("resumed"))
                assertTrue((heldDisplayId to true) in backend.keepAwakeEvents)
                val resumedObserve = session.observe(sidHeld, forceGrid = false)
                assertTrue(resumedObserve.ok)

                session.finish(sidHeld, "done", "ok", keepAppOnMain = false)
                session.finish(sidBlocked, "done", "ok", keepAppOnMain = false)
                session.finish(sidManual, "done", "ok", keepAppOnMain = false)
                session.finish(sidSafety, "done", "ok", keepAppOnMain = false)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun checkLockedVirtualScreenReadinessAwaitsShizukuAndReenablesAccessibility() =
        runBlocking<Unit> {
            assertFalse(
                checkLockedVirtualScreenReadiness(
                    allowLocked = false,
                    sdkInt = 35,
                    displayMode = DisplayMode.Auto,
                    userUnlocked = true,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = { true },
                    enableAccessibilityViaShizuku = { true },
                ),
            )
            assertFalse(
                checkLockedVirtualScreenReadiness(
                    allowLocked = true,
                    sdkInt = 35,
                    displayMode = DisplayMode.Main,
                    userUnlocked = true,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = { true },
                    enableAccessibilityViaShizuku = { true },
                ),
            )
            assertFalse(
                checkLockedVirtualScreenReadiness(
                    allowLocked = true,
                    sdkInt = 35,
                    displayMode = DisplayMode.Auto,
                    userUnlocked = false,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = { true },
                    enableAccessibilityViaShizuku = { true },
                ),
            )

            var enableCalls = 0
            assertTrue(
                checkLockedVirtualScreenReadiness(
                    allowLocked = true,
                    sdkInt = 35,
                    displayMode = DisplayMode.Auto,
                    userUnlocked = true,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = { true },
                    enableAccessibilityViaShizuku = {
                        enableCalls++
                        true
                    },
                ),
            )
            assertEquals(0, enableCalls)

            var a11yChecks = 0
            var sleeps = 0
            assertTrue(
                checkLockedVirtualScreenReadiness(
                    allowLocked = true,
                    sdkInt = 35,
                    displayMode = DisplayMode.Auto,
                    userUnlocked = true,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = {
                        a11yChecks++
                        a11yChecks >= 4
                    },
                    enableAccessibilityViaShizuku = {
                        enableCalls++
                        true
                    },
                    a11yPollAttempts = 5,
                    a11yPollDelayMs = 1L,
                    sleep = { sleeps++ },
                ),
            )
            assertEquals(1, enableCalls)
            assertEquals(2, sleeps)

            assertFalse(
                checkLockedVirtualScreenReadiness(
                    allowLocked = true,
                    sdkInt = 35,
                    displayMode = DisplayMode.Auto,
                    userUnlocked = true,
                    awaitShizukuReady = { true },
                    isAccessibilityReady = { false },
                    enableAccessibilityViaShizuku = { false },
                    a11yPollAttempts = 2,
                    a11yPollDelayMs = 1L,
                    sleep = {},
                ),
            )
        }
}

private class FakeSessionBackend(
    override val sdkInt: Int,
    var shizukuReady: Boolean,
    var accessibilityReady: Boolean,
) : SessionBackend {
    var nextObservation: CapturedObservation =
        CapturedObservation(
            mode = DisplayMode.Virtual,
            packageName = "com.example.app",
            screenWidth = 1000,
            screenHeight = 2000,
            modelWidth = 500,
            modelHeight = 1000,
            scale = 0.5f,
            nodes = emptyMap(),
            nodesText = "",
            treeHash = "init",
            blindTree = true,
            hasWebView = false,
            gridDrawn = true,
            keyboardVisible = false,
            focusedInput = null,
            luma = LumaSignature.fromArgb(IntArray(16 * 16) { 0xFF404040.toInt() }, 16, 16),
            shotFile = File("/tmp/obs-0.jpg"),
            imageBytes = byteArrayOf(9, 8, 7),
        )
    var tapCalls = 0
    var lastConfirmSensitive: Boolean? = null
    var typeCalls = 0
    var failVirtualStart = false
    var nextVirtualDisplayId = 7
    var teardownStarted: CompletableDeferred<Unit>? = null
    var teardownGate: CompletableDeferred<Unit>? = null
    val lifecycleEvents = CopyOnWriteArrayList<String>()
    val swipeCalls = CopyOnWriteArrayList<Boolean>()
    val teardowns = CopyOnWriteArrayList<Boolean>()
    val pauseEvents = CopyOnWriteArrayList<Pair<DisplayMode, Boolean>>()
    var screenLocked = false
    val keepAwakeEvents = CopyOnWriteArrayList<Pair<Int?, Boolean>>()
    val ensureAwakeCalls = CopyOnWriteArrayList<Int?>()
    val dozeWhitelistGrants = CopyOnWriteArrayList<String>()
    var selfDozeWhitelistGrants = 0
    val blackFrameResets = CopyOnWriteArrayList<Int?>()

    override fun isScreenLocked(): Boolean = screenLocked

    override suspend fun setDisplayKeepAwake(
        displayId: Int?,
        awake: Boolean,
    ) {
        keepAwakeEvents.add(displayId to awake)
    }

    override suspend fun ensureDisplayAwake(displayId: Int?) {
        ensureAwakeCalls.add(displayId)
    }

    override suspend fun grantTempDozeWhitelist(packageName: String) {
        dozeWhitelistGrants.add(packageName)
    }

    override suspend fun grantSelfDozeWhitelist() {
        selfDozeWhitelistGrants++
    }

    override fun resetBlackFrameCounter(displayId: Int?) {
        blackFrameResets.add(displayId)
    }

    override suspend fun isShizukuReady(): Boolean = shizukuReady

    override fun isAccessibilityReady(): Boolean = accessibilityReady

    override fun listInstalledApps(limit: Int): List<InstalledAppSummary> =
        listOf(InstalledAppSummary("Samokat", "ru.samokat.app")).take(limit)

    override suspend fun startSession(
        sessionId: String,
        mode: DisplayMode,
    ): SessionStartResult {
        if (mode == DisplayMode.Virtual && failVirtualStart) {
            return SessionStartResult(ok = false, error = "vd bind failed")
        }
        lifecycleEvents.add("start:$sessionId")
        val assignedDisplayId = if (mode == DisplayMode.Virtual) nextVirtualDisplayId++ else null
        return SessionStartResult(
            ok = true,
            displayId = assignedDisplayId,
            screenWidth = 1000,
            screenHeight = 2000,
        )
    }

    override suspend fun observe(
        mode: DisplayMode,
        forceGrid: Boolean,
        seq: Int,
    ): CapturedObservation = nextObservation.copy(mode = mode)

    override fun guestScreenshotPath(shotFile: File?): String? =
        shotFile?.let { "/run/user/0/phone/shots/${it.name}" }

    override suspend fun tap(
        mode: DisplayMode,
        index: Int?,
        text: String?,
        x: Int?,
        y: Int?,
        scale: Float,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
        confirmSensitive: Boolean,
    ): ActResult {
        tapCalls++
        lastConfirmSensitive = confirmSensitive
        val target = index?.let { cachedNodes[it] }
        val isPay = SensitiveActionGuard.isPaymentLabel(text) || SensitiveActionGuard.isPaymentLabel(target?.text)
        return ActResult(
            ok = true,
            summary = "tapped",
            tappedAt = (target?.bounds?.centerX ?: x ?: 100) to (target?.bounds?.centerY ?: y ?: 100),
            paymentClicked = isPay,
        )
    }

    override suspend fun type(
        mode: DisplayMode,
        text: String,
        index: Int?,
        submit: Boolean,
        cachedNodes: Map<Int, UiNode>,
        screenWidth: Int,
        screenHeight: Int,
    ): ActResult {
        typeCalls++
        return ActResult(ok = true, summary = "typed")
    }

    override suspend fun swipe(
        mode: DisplayMode,
        direction: String?,
        strength: String?,
        coords: IntArray?,
        scale: Float,
        screenWidth: Int,
        screenHeight: Int,
        escalateScroll: Boolean,
    ): ActResult {
        swipeCalls.add(escalateScroll)
        return ActResult(
            ok = true,
            summary = "swiped",
            swipePoints = coords ?: intArrayOf(500, 1500, 500, 500),
        )
    }

    override suspend fun key(
        mode: DisplayMode,
        key: String,
    ): ActResult = ActResult(ok = true, summary = "key $key")

    override suspend fun open(
        mode: DisplayMode,
        app: String?,
        url: String?,
    ): ActResult = ActResult(ok = true, summary = "opened")

    override fun onManualPauseChanged(
        mode: DisplayMode,
        paused: Boolean,
    ) {
        pauseEvents.add(mode to paused)
    }

    override suspend fun teardown(
        sessionId: String,
        mode: DisplayMode,
        evacuate: Boolean,
    ) {
        lifecycleEvents.add("teardown_enter:$sessionId")
        teardownStarted?.complete(Unit)
        teardownGate?.await()
        teardowns.add(evacuate)
        lifecycleEvents.add("teardown_exit:$sessionId")
    }
}

private class SessionTestPrefs : SharedPreferences {
    private val store = linkedMapOf<String, Any?>()
    private val listeners = linkedSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = store.toMutableMap()

    override fun getString(key: String?, defValue: String?): String? = (store[key] as? String) ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues

    override fun getInt(key: String?, defValue: Int): Int = (store[key] as? Int) ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = (store[key] as? Long) ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = (store[key] as? Float) ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (store[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = store.containsKey(key)

    override fun edit(): SharedPreferences.Editor =
        object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = null }

            override fun clear(): SharedPreferences.Editor = apply { clear = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clear) store.clear()
                for ((k, v) in pending) {
                    if (v == null) store.remove(k) else store[k] = v
                }
                val snapshot = listeners.toList()
                if (clear) {
                    snapshot.forEach { it.onSharedPreferenceChanged(this@SessionTestPrefs, null) }
                }
                for (k in pending.keys) {
                    snapshot.forEach { it.onSharedPreferenceChanged(this@SessionTestPrefs, k) }
                }
            }
        }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) listeners.remove(listener)
    }
}
