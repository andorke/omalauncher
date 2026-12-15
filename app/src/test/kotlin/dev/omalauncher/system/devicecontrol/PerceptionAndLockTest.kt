package dev.omalauncher.system.devicecontrol

import android.content.ContextWrapper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.omalauncher.linux.PhoneBridge
import dev.omalauncher.system.PhoneControlHost
import dev.omalauncher.system.PhoneControlService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.math.hypot

class PerceptionAndLockTest {
    @Test
    fun sixVirtualOwnersCanRunAndReleaseSlotsIndependently() {
        val lock = MultiSessionLock()
        for (i in 1..6) assertTrue(lock.acquire("owner-$i"))
        assertTrue(lock.acquire("owner-6"))
        assertFalse(lock.acquire("owner-7"))
        assertTrue(lock.release("owner-4"))
        assertTrue(lock.acquire("owner-7"))
        assertEquals(6, lock.activeCount())
        assertFalse(lock.acquire("owner-4"))
    }

    @Test
    fun sessionLockBlocksConcurrentLegacyUiMutations() {
        val lock = SessionLock()
        assertFalse(lock.acquire("   "))
        assertTrue(lock.acquire("s1"))
        assertTrue(lock.acquire("s1"))
        assertEquals("s1", lock.currentOwner())
        assertFalse(lock.acquire("s2"))
        assertTrue(lock.isLocked())
        lock.release("s2")
        assertTrue(lock.isLocked())
        lock.release("s1")
        assertFalse(lock.isLocked())
        assertEquals(null, lock.currentOwner())
    }

    @Test
    fun vdWindowTreeDetectsSystemUiBiometricAndSettingsCredentialPrompts() {
        val biometricRoot =
            RawA11yNode(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                text = null,
                desc = null,
                viewId = "com.android.systemui:id/biometric_prompt_dialog",
                bounds = ScreenBounds(0, 0, 1000, 2000),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
            )
        val biometricTree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(
                            layer = 10,
                            root = biometricRoot,
                            type = AccessibilityWindowInfo.TYPE_SYSTEM,
                            isActive = true,
                            isFocused = true,
                        ),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = null,
            )
        assertTrue(biometricTree.authPromptVisible)

        val settingsPinRoot =
            RawA11yNode(
                packageName = "com.android.settings",
                className = "com.android.settings.password.ConfirmLockPassword",
                text = "Confirm your PIN",
                desc = null,
                viewId = "com.android.settings:id/password_entry",
                bounds = ScreenBounds(0, 0, 1000, 2000),
                clickable = false,
                editable = true,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = true,
                visibleToUser = true,
            )
        val pinTree =
            VdWindowTree.build(
                windows = listOf(RawA11yWindow(layer = 5, root = settingsPinRoot)),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = true,
                focusedNode = null,
            )
        assertTrue(pinTree.authPromptVisible)
    }

    @Test
    fun phoneControlHostRejectsNonTreeActionsWhileSessionLockHeld() =
        runBlocking {
            val host = PhoneControlHost(ContextWrapper(null))
            PhoneControlService.sessionLock.forceRelease()
            assertTrue(PhoneControlService.acquireSessionLock("session-1"))
            try {
                val blockedCommands =
                    listOf(
                        listOf("tap", "100", "200"),
                        listOf("click", "Confirm"),
                        listOf("text", "hello"),
                        listOf("swipe", "10", "20", "30", "40"),
                        listOf("key", "back"),
                        listOf("wait", "Ready"),
                    )
                for (cmd in blockedCommands) {
                    val answer = host.handle(cmd)
                    assertTrue(answer is PhoneBridge.Answer.Error)
                    assertEquals("error: busy: active device control session", answer.text)
                }

                val treeAnswer = host.handle(listOf("tree"))
                assertFalse(treeAnswer is PhoneBridge.Answer.Error && treeAnswer.text == "error: busy: active device control session")
                assertTrue(treeAnswer is PhoneBridge.Answer.Denied)
            } finally {
                PhoneControlService.releaseSessionLock("session-1")
            }

            val afterRelease = host.handle(listOf("tap", "100", "200"))
            assertTrue(afterRelease is PhoneBridge.Answer.Denied)
        }

    @Test
    fun shotRetentionKeepsOnlyLatestThreeFiles() {
        val dir = createTempDirectory("shots").toFile()
        try {
            (1..5).forEach { i -> File(dir, "obs-$i.jpg").writeBytes(byteArrayOf(i.toByte())) }
            ShotRetention.prune(dir, keep = 3)
            assertEquals(listOf("obs-3.jpg", "obs-4.jpg", "obs-5.jpg"), dir.listFiles()!!.map { it.name }.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun shotRetentionSortsNumericSuffixesBeyondNineAndFallsBackToLastModified() {
        val dir = createTempDirectory("shots-num").toFile()
        try {
            val fixedTime = 1_700_000_000_000L
            listOf(8, 9, 10, 11).forEach { n ->
                File(dir, "obs-$n.jpg").apply {
                    writeBytes(byteArrayOf(n.toByte()))
                    setLastModified(fixedTime)
                }
            }
            ShotRetention.prune(dir, keep = 3)
            assertEquals(
                setOf("obs-9.jpg", "obs-10.jpg", "obs-11.jpg"),
                dir.listFiles()!!.map { it.name }.toSet(),
            )
        } finally {
            dir.deleteRecursively()
        }

        val fallbackDir = createTempDirectory("shots-ts").toFile()
        try {
            val names = listOf("zeta.jpg", "alpha.jpg", "beta.jpg", "gamma.jpg")
            names.forEachIndexed { idx, name ->
                File(fallbackDir, name).apply {
                    writeBytes(byteArrayOf(idx.toByte()))
                    setLastModified(1_700_000_000_000L + idx * 10_000L)
                }
            }
            ShotRetention.prune(fallbackDir, keep = 2)
            assertEquals(
                setOf("beta.jpg", "gamma.jpg"),
                fallbackDir.listFiles()!!.map { it.name }.toSet(),
            )
        } finally {
            fallbackDir.deleteRecursively()
        }
    }

    @Test
    fun vdWindowTreeSortsByLayerAssignsIdsRedactsPasswordsAndFlagsLargeContainers() {
        val bgRoot =
            RawA11yNode(
                packageName = "com.background.app",
                className = "android.widget.FrameLayout",
                text = null,
                desc = null,
                viewId = null,
                bounds = ScreenBounds(0, 0, 1000, 2000),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
                children =
                    listOf(
                        RawA11yNode(
                            packageName = "com.background.app",
                            className = "android.widget.FrameLayout",
                            text = "Hero Banner",
                            desc = null,
                            viewId = "com.background.app:id/hero",
                            bounds = ScreenBounds(0, 0, 1000, 1400),
                            clickable = true,
                            editable = false,
                            scrollable = false,
                            checkable = false,
                            checked = null,
                            isPassword = false,
                            visibleToUser = true,
                        ),
                    ),
            )

        val fgRoot =
            RawA11yNode(
                packageName = "com.shop.app",
                className = "android.widget.LinearLayout",
                text = null,
                desc = null,
                viewId = null,
                bounds = ScreenBounds(0, 0, 1000, 2000),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
                children =
                    listOf(
                        RawA11yNode(
                            packageName = "com.shop.app",
                            className = "android.widget.EditText",
                            text = "SuperSecret42",
                            desc = "Password SuperSecret42",
                            viewId = "com.shop.app:id/pwd",
                            bounds = ScreenBounds(50, 200, 900, 120),
                            clickable = true,
                            editable = true,
                            scrollable = false,
                            checkable = false,
                            checked = null,
                            isPassword = true,
                            visibleToUser = true,
                        ),
                        RawA11yNode(
                            packageName = "com.shop.app",
                            className = "android.widget.Button",
                            text = "Sign in",
                            desc = null,
                            viewId = "com.shop.app:id/login",
                            bounds = ScreenBounds(50, 400, 900, 120),
                            clickable = true,
                            editable = false,
                            scrollable = false,
                            checkable = false,
                            checked = null,
                            isPassword = false,
                            visibleToUser = true,
                        ),
                        RawA11yNode(
                            packageName = "com.shop.app",
                            className = "android.widget.Button",
                            text = "Hidden",
                            desc = null,
                            viewId = null,
                            bounds = ScreenBounds(50, 600, 200, 80),
                            clickable = true,
                            editable = false,
                            scrollable = false,
                            checkable = false,
                            checked = null,
                            isPassword = false,
                            visibleToUser = false,
                        ),
                    ),
            )

        val focusedPassword = fgRoot.children[0]
        val tree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(layer = 1, root = bgRoot),
                        RawA11yWindow(layer = 5, root = fgRoot),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = true,
                focusedNode = focusedPassword,
            )

        assertEquals("com.shop.app", tree.packageName)
        assertEquals("•••", tree.focusedInput)
        assertTrue(tree.keyboardVisible)
        assertEquals(3, tree.nodes.size)
        assertEquals("w0_n_0", tree.nodes[1]?.id)
        assertEquals("w0_n_1", tree.nodes[2]?.id)
        assertEquals("w1_n_0", tree.nodes[3]?.id)
        assertEquals("•••", tree.nodes[1]?.text)
        assertEquals("•••", tree.nodes[1]?.desc)
        assertFalse(tree.nodes.values.any { it.text?.contains("SuperSecret42") == true })
        assertFalse(tree.nodes.values.any { it.desc?.contains("SuperSecret42") == true })
        assertTrue("w1_n_0" in tree.largeContainerIds)
        assertFalse("w0_n_1" in tree.largeContainerIds)
        assertTrue(tree.blindTree)

        val fiveButtons =
            (0 until 5).map { idx ->
                RawA11yNode(
                    packageName = "com.shop.app",
                    className = "android.widget.Button",
                    text = "Item $idx",
                    desc = null,
                    viewId = null,
                    bounds = ScreenBounds(20, idx * 120, 300, 100),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    checkable = false,
                    checked = null,
                    isPassword = false,
                    visibleToUser = true,
                )
            }
        val richTree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(
                            layer = 1,
                            root =
                                RawA11yNode(
                                    packageName = "com.shop.app",
                                    className = "android.widget.LinearLayout",
                                    text = null,
                                    desc = null,
                                    viewId = null,
                                    bounds = ScreenBounds(0, 0, 1000, 2000),
                                    clickable = false,
                                    editable = false,
                                    scrollable = false,
                                    checkable = false,
                                    checked = null,
                                    isPassword = false,
                                    visibleToUser = true,
                                    children = fiveButtons,
                                ),
                        ),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = null,
            )
        assertFalse(richTree.blindTree)

        val webViewTree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(
                            layer = 1,
                            root =
                                RawA11yNode(
                                    packageName = "com.shop.app",
                                    className = "android.webkit.WebView",
                                    text = null,
                                    desc = null,
                                    viewId = null,
                                    bounds = ScreenBounds(0, 0, 1000, 2000),
                                    clickable = false,
                                    editable = false,
                                    scrollable = false,
                                    checkable = false,
                                    checked = null,
                                    isPassword = false,
                                    visibleToUser = true,
                                    children = fiveButtons,
                                ),
                        ),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = null,
            )
        assertTrue(webViewTree.hasWebView)
        assertTrue(webViewTree.blindTree)
    }

    @Test
    fun blackFrameTrackerDetectsTwoConsecutiveBlackFramesAndResets() {
        val tracker = BlackFrameTracker()
        assertFalse(tracker.record(isBlack = true))
        assertEquals(1, tracker.consecutiveCount)
        assertTrue(tracker.record(isBlack = true))
        assertEquals(2, tracker.consecutiveCount)
        assertFalse(tracker.record(isBlack = false))
        assertEquals(0, tracker.consecutiveCount)
        assertFalse(tracker.record(isBlack = true))
        tracker.reset()
        assertEquals(0, tracker.consecutiveCount)
        assertFalse(tracker.record(isBlack = true))
        assertTrue(tracker.record(isBlack = true))

        tracker.reset()
        assertFalse(tracker.record(isBlack = true, effectiveThreshold = ScreenPerception.LOCKED_BLACK_FRAME_THRESHOLD))
        assertFalse(tracker.record(isBlack = true, effectiveThreshold = ScreenPerception.LOCKED_BLACK_FRAME_THRESHOLD))
        assertTrue(tracker.record(isBlack = true, effectiveThreshold = ScreenPerception.LOCKED_BLACK_FRAME_THRESHOLD))
        assertEquals(3, tracker.consecutiveCount)
    }

    @Test
    fun recoverBlackVirtualFrameWakesOnceAndRecoversTransientBlackFrame() =
        runBlocking {
            var wakes = 0
            var sleeps = 0
            val alreadyLit =
                recoverBlackVirtualFrame(
                    initialFrame = "lit",
                    isBlack = { it == "black" },
                    wakeDisplay = { wakes++ },
                    readLatest = { "lit" },
                    sleep = { sleeps++ },
                )
            assertEquals("lit", alreadyLit)
            assertEquals(0, wakes)
            assertEquals(0, sleeps)

            val transientSeq = ArrayDeque(listOf("black", "lit-recovered", "lit-later"))
            val recovered =
                recoverBlackVirtualFrame(
                    initialFrame = "black",
                    isBlack = { it == "black" },
                    retries = 4,
                    delayMs = 10L,
                    wakeDisplay = { wakes++ },
                    readLatest = { transientSeq.removeFirstOrNull() },
                    sleep = { sleeps++ },
                )
            assertEquals("lit-recovered", recovered)
            assertEquals(1, wakes)
            assertEquals(2, sleeps)

            wakes = 0
            sleeps = 0
            val persistent =
                recoverBlackVirtualFrame(
                    initialFrame = "black-0",
                    isBlack = { it.startsWith("black") },
                    retries = 3,
                    delayMs = 10L,
                    wakeDisplay = { wakes++ },
                    readLatest = { "black-next" },
                    sleep = { sleeps++ },
                )
            assertEquals("black-next", persistent)
            assertEquals(1, wakes)
            assertEquals(3, sleeps)
        }

    @Test
    fun swipeGeometryAndGridOverlaySpecMatchContract() {
        val down = SwipeGeometry.directional("down", "medium", 1000, 2000)!!
        assertTrue(down[1] > down[3])
        assertEquals(down[0], down[2])

        val up = SwipeGeometry.directional("up", "medium", 1000, 2000)!!
        assertTrue(up[1] < up[3])

        val left = SwipeGeometry.directional("left", "medium", 1000, 2000)!!
        assertTrue(left[0] > left[2])
        assertEquals(left[1], left[3])

        val right = SwipeGeometry.directional("right", "medium", 1000, 2000)!!
        assertTrue(right[0] < right[2])

        val (cx, cy) = SwipeGeometry.curvedControlPoint(500f, 1500f, 500f, 500f)
        val mx = 500f
        val my = 1000f
        val dist = hypot((cx - mx).toDouble(), (cy - my).toDouble())
        assertEquals(1000.0 * 0.06, dist, 0.5)
        assertEquals(0.0, abs((cy - my).toDouble()), 0.5)

        val (clampedX, clampedY) = SwipeGeometry.curvedControlPoint(0f, 0f, 0f, 1000f)
        assertTrue(clampedX >= 0f)
        assertTrue(clampedY >= 0f)

        val grid = GridOverlaySpec.compute(width = 700, height = 1400, divisions = 10)
        assertEquals(9, grid.verticalX.size)
        assertEquals(9, grid.horizontalY.size)
        assertEquals(70, grid.verticalX.first())
        assertEquals(630, grid.verticalX.last())
        assertEquals(140, grid.horizontalY.first())
        assertEquals(1260, grid.horizontalY.last())

        assertEquals(70, ScreenPerception.JPEG_QUALITY)
        assertEquals(3, ScreenPerception.MAX_RETAINED_SHOTS)
        assertEquals(280L, DeviceActuator.VERIFY_CLICK_DELAY_MS)
        assertEquals(260L, SwipeGeometry.CURVED_SWIPE_DURATION_MS)
        assertEquals(0.06f, SwipeGeometry.CURVED_SWIPE_ARC_FACTOR, 0.0001f)
    }

    @Test
    fun actuatorTapPrefersLiveGestureFallsBackToActionClickAndNeverRetriesOrStaleTapsPayments() =
        runBlocking {
            val milkNode = UiNode("w0_n_0", "Button", "Молоко", null, null, ScreenBounds(100, 200, 200, 100), true, false, false, false)
            val payNode = UiNode("w0_n_1", "Button", "Оплатить 349 ₽", null, null, ScreenBounds(100, 1800, 800, 120), true, false, false, false)

            val fake = FakeActuatorPlatform()
            fake.liveTree = treeWith("h1", mapOf(1 to milkNode, 2 to payNode))
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            val liveTap = actuator.tap(DisplayMode.Virtual, index = null, text = "молоко", x = null, y = null, scale = 1f, cachedNodes = emptyMap(), screenWidth = 1000, screenHeight = 2000)
            assertTrue(liveTap.ok)
            assertEquals(200 to 250, liveTap.tappedAt)
            assertFalse(liveTap.paymentClicked)
            assertEquals(listOf(200 to 250), fake.taps)
            assertEquals(0, fake.actionClicks)

            fake.taps.clear()
            fake.tapResults.addLast(false)
            fake.tapResults.addLast(true)
            fake.actionClickResult = true
            val nonPayRetry = actuator.tap(DisplayMode.Main, index = 1, text = null, x = null, y = null, scale = 1f, cachedNodes = mapOf(1 to milkNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(nonPayRetry.ok)
            assertEquals(1, fake.actionClicks)
            assertEquals(2, fake.taps.size)

            fake.taps.clear()
            fake.actionClicks = 0
            fake.tapResults.clear()
            fake.tapResults.addLast(false)
            fake.tapResults.addLast(true)
            fake.actionClickResult = true
            val payNoRetry = actuator.tap(DisplayMode.Virtual, index = 2, text = null, x = null, y = null, scale = 1f, cachedNodes = mapOf(2 to payNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(payNoRetry.ok)
            assertTrue(payNoRetry.paymentClicked)
            assertEquals(1, fake.actionClicks)
            assertEquals(1, fake.taps.size)

            fake.taps.clear()
            fake.actionClicks = 0
            fake.tapResults.clear()
            fake.tapResults.addLast(false)
            fake.actionClickResult = true
            fake.onActionClick = {
                fake.liveTree = treeWith("h2-changed", mapOf(1 to milkNode))
            }
            val changedNoRetry = actuator.tap(DisplayMode.Main, index = 1, text = null, x = null, y = null, scale = 1f, cachedNodes = mapOf(1 to milkNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(changedNoRetry.ok)
            assertEquals(1, fake.actionClicks)
            assertEquals(1, fake.taps.size)
            fake.onActionClick = null
            fake.liveTree = treeWith("h1", mapOf(1 to milkNode, 2 to payNode))

            fake.taps.clear()
            fake.tapResults.clear()
            val coordPay = actuator.tap(DisplayMode.Virtual, index = null, text = null, x = 250, y = 930, scale = 0.5f, cachedNodes = mapOf(2 to payNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(coordPay.ok)
            assertEquals(500 to 1860, coordPay.tappedAt)
            assertTrue(coordPay.paymentClicked)

            fake.taps.clear()
            fake.tapResults.clear()
            fake.liveTree = treeWith("empty", emptyMap())
            val staleSafe = actuator.tap(DisplayMode.Main, index = 1, text = null, x = null, y = null, scale = 1f, cachedNodes = mapOf(1 to milkNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(staleSafe.ok)
            assertEquals(listOf(200 to 250), fake.taps)

            fake.taps.clear()
            val stalePay = actuator.tap(DisplayMode.Main, index = 2, text = null, x = null, y = null, scale = 1f, cachedNodes = mapOf(2 to payNode), screenWidth = 1000, screenHeight = 2000)
            assertFalse(stalePay.ok)
            assertFalse(stalePay.paymentClicked)
            assertTrue(fake.taps.isEmpty())
        }

    @Test
    fun actuatorTypeRunsVirtualChainWithVerificationAndSubmitFallback() =
        runBlocking {
            val inputNode = UiNode("w0_n_0", "EditText", null, "Search", "com.app:id/search", ScreenBounds(40, 100, 900, 100), true, true, false, false)
            val fake = FakeActuatorPlatform()
            fake.liveTree = treeWith("h1", mapOf(1 to inputNode))
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            fake.setTextBehavior = { txt ->
                fake.focusedState = FocusedTextState(rawText = txt, isPassword = false, length = txt.length)
                true
            }
            fake.imeEnterResult = false
            val direct = actuator.type(DisplayMode.Virtual, text = "молоко", index = 1, submit = true, cachedNodes = mapOf(1 to inputNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(direct.ok)
            assertEquals(0, fake.clipboardSets.size)
            assertEquals(0, fake.actionPastes)
            assertEquals(listOf(KeyEvent.KEYCODE_ENTER), fake.keys)

            fake.resetCalls()
            fake.focusedState = FocusedTextState(rawText = "", isPassword = false, length = 0)
            fake.setTextBehavior = { true }
            fake.actionPasteBehavior = {
                fake.focusedState = FocusedTextState(rawText = fake.clipboardSets.last(), isPassword = false, length = fake.clipboardSets.last().length)
                true
            }
            val viaActionPaste = actuator.type(DisplayMode.Virtual, text = "кефир", index = 1, submit = false, cachedNodes = mapOf(1 to inputNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(viaActionPaste.ok)
            assertEquals(listOf("кефир"), fake.clipboardSets)
            assertEquals(1, fake.actionPastes)
            assertFalse(KeyEvent.KEYCODE_PASTE in fake.keys)

            fake.resetCalls()
            fake.focusedState = FocusedTextState(rawText = "", isPassword = false, length = 0)
            fake.setTextBehavior = { false }
            fake.actionPasteBehavior = { false }
            fake.keyBehavior = { code ->
                if (code == KeyEvent.KEYCODE_PASTE) {
                    fake.focusedState = FocusedTextState(rawText = "хлеб", isPassword = false, length = 4)
                }
                true
            }
            val viaKeyPaste = actuator.type(DisplayMode.Virtual, text = "хлеб", index = 1, submit = false, cachedNodes = mapOf(1 to inputNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(viaKeyPaste.ok)
            assertEquals(listOf("хлеб"), fake.clipboardSets)
            assertTrue(KeyEvent.KEYCODE_PASTE in fake.keys)

            fake.resetCalls()
            fake.setTextBehavior = { txt ->
                fake.focusedState = FocusedTextState(rawText = txt, isPassword = false, length = txt.length)
                true
            }
            val mainType = actuator.type(DisplayMode.Main, text = "сыр", index = 1, submit = false, cachedNodes = mapOf(1 to inputNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(mainType.ok)
            assertTrue(fake.softKeyboardHiddenCalls.contains(true))
            assertEquals(1, fake.taps.size)

            fake.resetCalls()
            fake.focusedState = FocusedTextState(rawText = "", isPassword = false, length = 0)
            fake.setTextBehavior = { false }
            fake.actionPasteBehavior = { false }
            fake.typeVirtualBehavior = { txt ->
                fake.focusedState = FocusedTextState(rawText = txt, isPassword = false, length = txt.length)
                true
            }
            val viaKeyEvents = actuator.type(DisplayMode.Virtual, text = "Bluetooth", index = 1, submit = false, cachedNodes = mapOf(1 to inputNode), screenWidth = 1000, screenHeight = 2000)
            assertTrue(viaKeyEvents.ok)
            assertEquals("typed via key events", viaKeyEvents.summary)
            assertEquals(listOf("Bluetooth"), fake.typedVirtualTexts)
        }

    @Test
    fun actuatorSwipeEscalatesScrollAndOpenInvalidatesVirtualPump() =
        runBlocking {
            val fake = FakeActuatorPlatform()
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            val mainSwipe = actuator.swipe(DisplayMode.Main, direction = "down", strength = "medium", coords = null, scale = 1f, screenWidth = 1000, screenHeight = 2000, escalateScroll = false)
            assertTrue(mainSwipe.ok)
            assertEquals(1, fake.curvedSwipes.size)
            assertEquals(260L, fake.curvedSwipes.first().durationMs)
            val points = mainSwipe.swipePoints
            assertNotNull(points)
            assertTrue(points!![1] > points[3])

            val escalatedDown = actuator.swipe(DisplayMode.Virtual, direction = "down", strength = "medium", coords = null, scale = 1f, screenWidth = 1000, screenHeight = 2000, escalateScroll = true)
            assertTrue(escalatedDown.ok)
            assertEquals(listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD), fake.scrollActions)

            val escalatedUp = actuator.swipe(DisplayMode.Virtual, direction = "up", strength = "medium", coords = null, scale = 1f, screenWidth = 1000, screenHeight = 2000, escalateScroll = true)
            assertTrue(escalatedUp.ok)
            assertEquals(
                listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD),
                fake.scrollActions,
            )

            val openVd = actuator.open(DisplayMode.Virtual, app = "com.example.shop", url = null)
            assertTrue(openVd.ok)
            assertEquals(listOf("com.example.shop"), fake.launchedVdApps)
            assertEquals(1, fake.pumpInvalidations)

            val backVd = actuator.key(DisplayMode.Virtual, "back")
            assertTrue(backVd.ok)
            assertTrue(KeyEvent.KEYCODE_BACK in fake.keys)

            val badKey = actuator.key(DisplayMode.Main, "power_off")
            assertFalse(badKey.ok)

            val mainBack = actuator.key(DisplayMode.Main, "back")
            assertTrue(mainBack.ok)
            assertEquals(listOf("back"), fake.mainGlobalKeys)
        }

    @Test
    fun windowFilterExcludesPassiveSystemBarsButIncludesActiveSystemDialogsAndAppPackage() {
        assertTrue(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_APPLICATION, isActive = false, isFocused = false))
        assertFalse(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_SYSTEM, isActive = false, isFocused = false))
        assertTrue(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_SYSTEM, isActive = true, isFocused = false))
        assertTrue(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_SYSTEM, isActive = false, isFocused = true))
        assertFalse(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_INPUT_METHOD, isActive = true, isFocused = true))
        assertFalse(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, isActive = true, isFocused = true))
        assertFalse(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER, isActive = true, isFocused = true))
        assertFalse(WindowFilter.shouldIncludeWindow(AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY, isActive = true, isFocused = true))

        val statusBarRoot =
            RawA11yNode(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                text = "12:00",
                desc = "Status bar",
                viewId = "com.android.systemui:id/clock",
                bounds = ScreenBounds(0, 0, 1000, 80),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
            )
        val navBarRoot =
            RawA11yNode(
                packageName = "com.android.systemui",
                className = "android.widget.FrameLayout",
                text = "Home",
                desc = "Navigation bar",
                viewId = "com.android.systemui:id/home",
                bounds = ScreenBounds(0, 1920, 1000, 80),
                clickable = true,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
            )
        val appRoot =
            RawA11yNode(
                packageName = "com.shop.app",
                className = "android.widget.LinearLayout",
                text = null,
                desc = null,
                viewId = null,
                bounds = ScreenBounds(0, 80, 1000, 1840),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
                children =
                    listOf(
                        RawA11yNode(
                            packageName = "com.shop.app",
                            className = "android.widget.Button",
                            text = "Catalog",
                            desc = null,
                            viewId = null,
                            bounds = ScreenBounds(40, 200, 400, 100),
                            clickable = true,
                            editable = false,
                            scrollable = false,
                            checkable = false,
                            checked = null,
                            isPassword = false,
                            visibleToUser = true,
                        ),
                    ),
            )

        val nonEditableFocused =
            RawA11yNode(
                packageName = "com.shop.app",
                className = "android.widget.FrameLayout",
                text = "Container",
                desc = null,
                viewId = null,
                bounds = ScreenBounds(0, 80, 1000, 1840),
                clickable = false,
                editable = false,
                scrollable = true,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
            )

        val mainTree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(layer = 161_000, root = statusBarRoot, type = AccessibilityWindowInfo.TYPE_SYSTEM, isActive = false, isFocused = false),
                        RawA11yWindow(layer = 161_001, root = navBarRoot, type = AccessibilityWindowInfo.TYPE_SYSTEM, isActive = false, isFocused = false),
                        RawA11yWindow(layer = 1, root = appRoot, type = AccessibilityWindowInfo.TYPE_APPLICATION, isActive = true, isFocused = true),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = nonEditableFocused,
            )

        assertEquals("com.shop.app", mainTree.packageName)
        assertEquals(1, mainTree.nodes.size)
        assertEquals("Catalog", mainTree.nodes[1]?.text)
        assertEquals(null, mainTree.focusedInput)

        val permDialogRoot =
            RawA11yNode(
                packageName = "com.android.permissioncontroller",
                className = "android.widget.Button",
                text = "Allow",
                desc = null,
                viewId = null,
                bounds = ScreenBounds(200, 1100, 600, 120),
                clickable = true,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = true,
            )
        val dialogTree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(layer = 161_000, root = statusBarRoot, type = AccessibilityWindowInfo.TYPE_SYSTEM, isActive = false, isFocused = false),
                        RawA11yWindow(layer = 10, root = permDialogRoot, type = AccessibilityWindowInfo.TYPE_SYSTEM, isActive = true, isFocused = true),
                        RawA11yWindow(layer = 1, root = appRoot, type = AccessibilityWindowInfo.TYPE_APPLICATION, isActive = false, isFocused = false),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = null,
            )
        assertEquals("com.android.permissioncontroller", dialogTree.packageName)
        assertEquals(2, dialogTree.nodes.size)
        assertEquals("Allow", dialogTree.nodes[1]?.text)
        assertEquals("Catalog", dialogTree.nodes[2]?.text)
    }

    @Test
    fun hiddenWebViewDoesNotTriggerBlindTree() {
        val visibleButtons =
            (0 until 5).map { idx ->
                RawA11yNode(
                    packageName = "com.shop.app",
                    className = "android.widget.Button",
                    text = "Action $idx",
                    desc = null,
                    viewId = null,
                    bounds = ScreenBounds(20, idx * 140, 400, 100),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    checkable = false,
                    checked = null,
                    isPassword = false,
                    visibleToUser = true,
                )
            }
        val hiddenWebView =
            RawA11yNode(
                packageName = "com.shop.app",
                className = "android.webkit.WebView",
                text = null,
                desc = null,
                viewId = null,
                bounds = ScreenBounds(0, 0, 1000, 2000),
                clickable = false,
                editable = false,
                scrollable = false,
                checkable = false,
                checked = null,
                isPassword = false,
                visibleToUser = false,
            )
        val tree =
            VdWindowTree.build(
                windows =
                    listOf(
                        RawA11yWindow(
                            layer = 1,
                            root =
                                RawA11yNode(
                                    packageName = "com.shop.app",
                                    className = "android.widget.FrameLayout",
                                    text = null,
                                    desc = null,
                                    viewId = null,
                                    bounds = ScreenBounds(0, 0, 1000, 2000),
                                    clickable = false,
                                    editable = false,
                                    scrollable = false,
                                    checkable = false,
                                    checked = null,
                                    isPassword = false,
                                    visibleToUser = true,
                                    children = visibleButtons + hiddenWebView,
                                ),
                        ),
                    ),
                screenWidth = 1000,
                screenHeight = 2000,
                keyboardVisible = false,
                focusedNode = null,
            )
        assertFalse(tree.hasWebView)
        assertFalse(tree.blindTree)
    }

    @Test
    fun actuatorTypePrefersFocusedEditableInputOverNonEditableSearchBarTrigger() =
        runBlocking {
            val searchTrigger =
                UiNode(
                    id = "w0_n_0",
                    role = "TextView",
                    text = "Найти в Самокате",
                    desc = null,
                    viewId = "com.shop:id/search_bar_trigger",
                    bounds = ScreenBounds(40, 120, 920, 110),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val fake = FakeActuatorPlatform()
            fake.liveTree = treeWith("h1", mapOf(1 to searchTrigger))
            fake.setTextBehavior = { txt ->
                fake.focusedState = FocusedTextState(rawText = txt, isPassword = false, length = txt.length)
                true
            }
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            val res =
                actuator.type(
                    mode = DisplayMode.Virtual,
                    text = "молоко",
                    index = 1,
                    submit = false,
                    cachedNodes = mapOf(1 to searchTrigger),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertTrue(res.ok)
            assertEquals(listOf(500 to 175), fake.taps)
            assertEquals(listOf<UiNode?>(null), fake.focusTargets)
            assertEquals(listOf<UiNode?>(null), fake.setTextTargets)

            val editableTarget =
                UiNode(
                    id = "w0_n_1",
                    role = "EditText",
                    text = null,
                    desc = "Search",
                    viewId = "com.shop:id/search_input",
                    bounds = ScreenBounds(40, 120, 920, 110),
                    clickable = true,
                    editable = true,
                    scrollable = false,
                    isPassword = false,
                )
            val nonEditableScore =
                NodeMatchScoring.score(
                    visibleToUser = true,
                    editable = false,
                    bounds = editableTarget.bounds,
                    viewId = editableTarget.viewId,
                    text = null,
                    desc = "Search",
                    role = "FrameLayout",
                    target = editableTarget,
                    requireEditable = true,
                )
            val editableScore =
                NodeMatchScoring.score(
                    visibleToUser = true,
                    editable = true,
                    bounds = editableTarget.bounds,
                    viewId = editableTarget.viewId,
                    text = null,
                    desc = "Search",
                    role = "EditText",
                    target = editableTarget,
                    requireEditable = true,
                )
            assertEquals(0, nonEditableScore)
            assertTrue(editableScore > 0)
        }

    @Test
    fun staleTapRefusesWhenPaymentNodeMovedIntoStaleCoordinatesAndIndexResolveStaysStrict() =
        runBlocking {
            val cachedContinue =
                UiNode(
                    id = "w0_n_0",
                    role = "Button",
                    text = "Продолжить",
                    desc = null,
                    viewId = "com.shop:id/continue_btn",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val livePayAtSameCoords =
                UiNode(
                    id = "w0_n_9",
                    role = "Button",
                    text = "Оплатить 349 ₽",
                    desc = null,
                    viewId = "com.shop:id/pay_btn",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val fake = FakeActuatorPlatform()
            fake.liveTree = treeWith("checkout", mapOf(1 to livePayAtSameCoords))
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            val refused =
                actuator.tap(
                    mode = DisplayMode.Main,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedContinue),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(refused.ok)
            assertFalse(refused.paymentClicked)
            assertTrue(fake.taps.isEmpty())

            val cachedCart =
                UiNode(
                    id = "w0_n_2",
                    role = "Button",
                    text = "Корзина",
                    desc = null,
                    viewId = null,
                    bounds = ScreenBounds(50, 300, 200, 80),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val liveSubstringOnly =
                UiNode(
                    id = "w0_n_3",
                    role = "Button",
                    text = "Добавить в корзину",
                    desc = null,
                    viewId = null,
                    bounds = ScreenBounds(500, 900, 400, 100),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            fake.taps.clear()
            fake.liveTree = treeWith("catalog", mapOf(1 to liveSubstringOnly))
            val strictIndex =
                actuator.tap(
                    mode = DisplayMode.Main,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedCart),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertTrue(strictIndex.ok)
            assertEquals(150 to 340, strictIndex.tappedAt)
        }

    @Test
    fun rawCoordinateTapBlocksWhenSensitiveOrPaymentNodeAppearsInLiveTree() =
        runBlocking {
            val payNode =
                UiNode(
                    id = "w0_n_1",
                    role = "Button",
                    text = "Оплатить 349 ₽",
                    desc = null,
                    viewId = "com.shop:id/pay_btn",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val deleteNode =
                UiNode(
                    id = "w0_n_2",
                    role = "Button",
                    text = "Удалить",
                    desc = null,
                    viewId = "com.shop:id/delete_btn",
                    bounds = ScreenBounds(100, 800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val fake = FakeActuatorPlatform()
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            fake.liveTree = treeWith("live-pay", mapOf(1 to payNode))
            val blockedPay =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = null,
                    text = null,
                    x = 250,
                    y = 930,
                    scale = 0.5f,
                    cachedNodes = emptyMap(),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(blockedPay.ok)
            assertFalse(blockedPay.paymentClicked)
            assertTrue(fake.taps.isEmpty())
            assertTrue(blockedPay.summary.contains("re-observe"))

            fake.liveTree = treeWith("live-delete", mapOf(1 to deleteNode))
            val blockedDelete =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = null,
                    text = null,
                    x = 250,
                    y = 430,
                    scale = 0.5f,
                    cachedNodes = emptyMap(),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(blockedDelete.ok)
            assertFalse(blockedDelete.paymentClicked)
            assertTrue(fake.taps.isEmpty())
            assertTrue(blockedDelete.summary.contains("re-observe"))

            fake.liveTree = treeWith("live-pay", mapOf(1 to payNode))
            val allowedWhenUnconfirmed =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = null,
                    text = null,
                    x = 250,
                    y = 930,
                    scale = 0.5f,
                    cachedNodes = emptyMap(),
                    screenWidth = 1000,
                    screenHeight = 2000,
                    confirmSensitive = false,
                )
            assertTrue(allowedWhenUnconfirmed.ok)
            assertTrue(allowedWhenUnconfirmed.paymentClicked)
            assertEquals(listOf(500 to 1860), fake.taps)
        }

    @Test
    fun liveNodeLabelFlipToSensitiveRefusesTapWhenConfirmSensitiveEnabled() =
        runBlocking {
            val cachedAction =
                UiNode(
                    id = "w0_n_1",
                    role = "Button",
                    text = null,
                    desc = "Далее",
                    viewId = "com.shop:id/primary_action",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val liveFlippedDelete =
                cachedAction.copy(
                    id = "w0_n_5",
                    desc = "Удалить",
                )
            val liveFlippedPay =
                cachedAction.copy(
                    id = "w0_n_6",
                    desc = "Оплатить",
                )
            val fake = FakeActuatorPlatform()
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            fake.liveTree = treeWith("flipped-delete", mapOf(1 to liveFlippedDelete))
            val refusedDelete =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedAction),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(refusedDelete.ok)
            assertFalse(refusedDelete.paymentClicked)
            assertTrue(fake.taps.isEmpty())
            assertEquals(0, fake.actionClicks)
            assertTrue(refusedDelete.summary.contains("re-observe"))

            fake.liveTree = treeWith("flipped-pay", mapOf(1 to liveFlippedPay))
            val refusedPay =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedAction),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(refusedPay.ok)
            assertFalse(refusedPay.paymentClicked)
            assertTrue(fake.taps.isEmpty())
            assertEquals(0, fake.actionClicks)
            assertTrue(refusedPay.summary.contains("re-observe"))

            val allowedWhenUnconfirmed =
                actuator.tap(
                    mode = DisplayMode.Virtual,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedAction),
                    screenWidth = 1000,
                    screenHeight = 2000,
                    confirmSensitive = false,
                )
            assertTrue(allowedWhenUnconfirmed.ok)
            assertTrue(allowedWhenUnconfirmed.paymentClicked)
            assertEquals(listOf(500 to 1860), fake.taps)
        }

    @Test
    fun staleTapRefusesWhenNonPaymentSensitiveNodeMovesUnderStaleCoordinates() =
        runBlocking {
            val cachedContinue =
                UiNode(
                    id = "w0_n_0",
                    role = "Button",
                    text = "Продолжить",
                    desc = null,
                    viewId = "com.shop:id/continue_btn",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val liveDeleteAtSameCoords =
                UiNode(
                    id = "w0_n_9",
                    role = "Button",
                    text = "Удалить",
                    desc = null,
                    viewId = "com.shop:id/delete_btn",
                    bounds = ScreenBounds(100, 1800, 800, 120),
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    isPassword = false,
                )
            val fake = FakeActuatorPlatform()
            fake.liveTree = treeWith("delete-confirm", mapOf(1 to liveDeleteAtSameCoords))
            val actuator = DeviceActuator(fake, verifyDelayMs = 0L, typeSettleMs = 0L)

            val refused =
                actuator.tap(
                    mode = DisplayMode.Main,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedContinue),
                    screenWidth = 1000,
                    screenHeight = 2000,
                )
            assertFalse(refused.ok)
            assertFalse(refused.paymentClicked)
            assertTrue(fake.taps.isEmpty())

            val allowedWhenUnconfirmed =
                actuator.tap(
                    mode = DisplayMode.Main,
                    index = 1,
                    text = null,
                    x = null,
                    y = null,
                    scale = 1f,
                    cachedNodes = mapOf(1 to cachedContinue),
                    screenWidth = 1000,
                    screenHeight = 2000,
                    confirmSensitive = false,
                )
            assertTrue(allowedWhenUnconfirmed.ok)
            assertFalse(allowedWhenUnconfirmed.paymentClicked)
            assertEquals(listOf(500 to 1860), fake.taps)
        }

    private fun treeWith(
        hash: String,
        nodes: Map<Int, UiNode>,
    ): CapturedTree =
        CapturedTree(
            packageName = "com.shop.app",
            nodes = nodes,
            hasWebView = false,
            interactiveCount = nodes.values.count { it.clickable || it.editable || it.scrollable },
            largeContainerIds = emptySet(),
            focusedInput = null,
            keyboardVisible = false,
            treeHash = hash,
        )

    private data class RecordedSwipe(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val durationMs: Long,
    )

    private class FakeActuatorPlatform : ActuatorPlatform {
        var liveTree: CapturedTree =
            CapturedTree(
                packageName = "",
                nodes = emptyMap(),
                hasWebView = false,
                interactiveCount = 0,
                largeContainerIds = emptySet(),
                focusedInput = null,
                keyboardVisible = false,
                treeHash = "init",
            )
        val taps = mutableListOf<Pair<Int, Int>>()
        val tapResults = ArrayDeque<Boolean>()
        var actionClickResult = true
        var actionClicks = 0
        var onActionClick: (() -> Unit)? = null
        val mainGlobalKeys = mutableListOf<String>()
        val focusTargets = mutableListOf<UiNode?>()
        val setTextTargets = mutableListOf<UiNode?>()
        var setTextBehavior: (String) -> Boolean = { true }
        var actionPasteBehavior: () -> Boolean = { true }
        var typeVirtualBehavior: ((String) -> Boolean)? = null
        var imeEnterResult = true
        var keyBehavior: (Int) -> Boolean = { true }
        var focusedState: FocusedTextState? = null
        val clipboardSets = mutableListOf<String>()
        val typedVirtualTexts = mutableListOf<String>()
        var actionPastes = 0
        val keys = mutableListOf<Int>()
        val softKeyboardHiddenCalls = mutableListOf<Boolean>()
        val curvedSwipes = mutableListOf<RecordedSwipe>()
        val vdSwipes = mutableListOf<RecordedSwipe>()
        val scrollActions = mutableListOf<Int>()
        val launchedVdApps = mutableListOf<String>()
        val launchedVdUrls = mutableListOf<String>()
        val launchedMainApps = mutableListOf<String>()
        val launchedMainUrls = mutableListOf<String>()
        var pumpInvalidations = 0

        fun resetCalls() {
            taps.clear()
            tapResults.clear()
            actionClicks = 0
            clipboardSets.clear()
            typedVirtualTexts.clear()
            actionPastes = 0
            keys.clear()
            softKeyboardHiddenCalls.clear()
            curvedSwipes.clear()
            vdSwipes.clear()
            scrollActions.clear()
            launchedVdApps.clear()
            launchedVdUrls.clear()
            launchedMainApps.clear()
            launchedMainUrls.clear()
            pumpInvalidations = 0
            focusTargets.clear()
            setTextTargets.clear()
        }

        override fun captureLiveTree(
            mode: DisplayMode,
            screenWidth: Int,
            screenHeight: Int,
        ): CapturedTree = liveTree

        override suspend fun tapPoint(
            mode: DisplayMode,
            x: Int,
            y: Int,
        ): Boolean {
            taps += x to y
            return if (tapResults.isEmpty()) true else tapResults.removeFirst()
        }

        override fun performActionClick(
            mode: DisplayMode,
            node: UiNode,
        ): Boolean {
            actionClicks++
            onActionClick?.invoke()
            return actionClickResult
        }

        override fun focusEditableNode(
            mode: DisplayMode,
            target: UiNode?,
        ): Boolean {
            focusTargets += target
            return true
        }

        override fun performSetText(
            mode: DisplayMode,
            target: UiNode?,
            text: String,
        ): Boolean {
            setTextTargets += target
            return setTextBehavior(text)
        }

        override suspend fun setVirtualClipboard(text: String): Boolean {
            clipboardSets += text
            return true
        }

        override suspend fun typeVirtualText(text: String): Boolean? {
            val behavior = typeVirtualBehavior ?: return null
            typedVirtualTexts += text
            return behavior(text)
        }

        override fun performActionPaste(
            mode: DisplayMode,
            target: UiNode?,
        ): Boolean {
            actionPastes++
            return actionPasteBehavior()
        }

        override fun readFocusedText(
            mode: DisplayMode,
            target: UiNode?,
        ): FocusedTextState? = focusedState

        override fun performImeEnter(
            mode: DisplayMode,
            target: UiNode?,
        ): Boolean = imeEnterResult

        override suspend fun sendKey(
            mode: DisplayMode,
            keyCode: Int,
        ): Boolean {
            keys += keyCode
            return keyBehavior(keyCode)
        }

        override fun sendMainGlobalKey(name: String): Boolean {
            mainGlobalKeys += name
            return true
        }

        override fun setMainSoftKeyboardHidden(hidden: Boolean) {
            softKeyboardHiddenCalls += hidden
        }

        override fun isKeyboardVisible(mode: DisplayMode): Boolean = false

        override suspend fun performCurvedSwipe(
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            durationMs: Long,
        ): Boolean {
            curvedSwipes += RecordedSwipe(x1.toInt(), y1.toInt(), x2.toInt(), y2.toInt(), durationMs)
            return true
        }

        override suspend fun performVirtualSwipe(
            x1: Int,
            y1: Int,
            x2: Int,
            y2: Int,
            durationMs: Long,
        ): Boolean {
            vdSwipes += RecordedSwipe(x1, y1, x2, y2, durationMs)
            return true
        }

        override fun performScrollAction(
            mode: DisplayMode,
            action: Int,
        ): Boolean {
            scrollActions += action
            return true
        }

        override suspend fun launchVirtualApp(packageName: String): Result<String> {
            launchedVdApps += packageName
            return Result.success("started")
        }

        override suspend fun launchVirtualUrl(url: String): Result<String> {
            launchedVdUrls += url
            return Result.success("started")
        }

        override fun invalidateVirtualFramePump() {
            pumpInvalidations++
        }

        override fun launchMainApp(packageName: String): Result<String> {
            launchedMainApps += packageName
            return Result.success("started")
        }

        override fun launchMainUrl(url: String): Result<String> {
            launchedMainUrls += url
            return Result.success("started")
        }
    }
}
