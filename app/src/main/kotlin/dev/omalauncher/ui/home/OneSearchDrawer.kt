package dev.omalauncher.ui.home

import android.view.View
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.OfferedShortcut
import dev.omalauncher.ui.Display
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalNothingSurfaceColors
import dev.omalauncher.ui.LocalReduceMotion
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import dev.omalauncher.ui.MotionSpecs
import dev.omalauncher.ui.NothingTokens
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.tactilePress
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class QsTileKind(
    val id: String,
    @StringRes val labelRes: Int,
    val panelKey: String?,
    val aliases: List<String>,
) {
    Torch("torch", R.string.qs_torch, null, listOf("torch", "flashlight", "flash", "light", "фон", "фонарик", "фонарь", "свет")),
    Wifi("wifi", R.string.qs_wifi, "wifi", listOf("wifi", "wi-fi", "internet", "net", "вайфай", "вай-фай", "интернет", "сеть")),
    Bluetooth("bluetooth", R.string.qs_bluetooth, "bluetooth", listOf("bluetooth", "bt", "airpods", "headphones", "блютуз", "наушники", "бт")),
    Volume("volume", R.string.qs_volume, "volume", listOf("volume", "sound", "audio", "mute", "звук", "громкость", "тихо")),
    Dnd("dnd", R.string.qs_dnd, "dnd", listOf("dnd", "silent", "do not disturb", "не беспокоить", "тишина")),
    Dark("dark", R.string.qs_dark, "dark", listOf("dark", "theme", "night", "темная", "тёмная", "тема", "ночь")),
    Battery("battery", R.string.qs_battery, "battery", listOf("battery", "power", "saver", "батарея", "заряд", "энергия")),
    DisplaySettings("display", R.string.qs_display, "display", listOf("display", "brightness", "screen", "экран", "яркость")),
    Nfc("nfc", R.string.qs_nfc, "nfc", listOf("nfc", "pay", "оплата", "нфс")),
    Location("location", R.string.qs_location, "location", listOf("location", "gps", "гео", "локация")),
    Settings("settings", R.string.qs_settings, null, listOf("settings", "launcher", "style", "настройки", "стиль")),
}

internal fun matchQsTiles(query: String): List<QsTileKind> {
    val q = query.trim().lowercase(Locale.getDefault())
    if (q.length < 2) return emptyList()
    return QsTileKind.entries.filter { tile ->
        tile.aliases.any { alias -> alias.contains(q) || q.contains(alias) }
    }.take(4)
}

private class SimpleMathParser(private val input: String) {
    private var pos = 0

    fun parse(): Double? {
        val value = parseExpr() ?: return null
        return if (pos == input.length && value.isFinite()) value else null
    }

    private fun peek(): Char? = if (pos < input.length) input[pos] else null

    private fun parseExpr(): Double? {
        var value = parseTerm() ?: return null
        while (true) {
            when (peek()) {
                '+' -> {
                    pos++
                    val rhs = parseTerm() ?: return null
                    value += rhs
                }
                '-' -> {
                    pos++
                    val rhs = parseTerm() ?: return null
                    value -= rhs
                }
                else -> return value
            }
        }
    }

    private fun parseTerm(): Double? {
        var value = parseFactor() ?: return null
        while (true) {
            when (peek()) {
                '*' -> {
                    pos++
                    val rhs = parseFactor() ?: return null
                    value *= rhs
                }
                '/' -> {
                    pos++
                    val rhs = parseFactor() ?: return null
                    if (abs(rhs) < 1e-12) return null
                    value /= rhs
                }
                else -> return value
            }
        }
    }

    private fun parseFactor(): Double? {
        return when (peek()) {
            '+' -> {
                pos++
                parseFactor()
            }
            '-' -> {
                pos++
                parseFactor()?.let { -it }
            }
            '(' -> {
                pos++
                val inner = parseExpr() ?: return null
                if (peek() != ')') return null
                pos++
                inner
            }
            else -> {
                val start = pos
                var dots = 0
                while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) {
                    if (input[pos] == '.') dots++
                    pos++
                }
                if (pos == start || dots > 1) return null
                input.substring(start, pos).toDoubleOrNull()
            }
        }
    }
}

internal fun evaluateSimpleMath(raw: String): String? {
    val cleaned = raw.trim().replace(" ", "").replace(',', '.').replace('×', '*').replace('÷', '/')
    if (cleaned.length < 3) return null
    if (!cleaned.any { it == '+' || it == '-' || it == '*' || it == '/' }) return null
    if (cleaned.any { it !in "0123456789.+-*/()" }) return null
    val result = SimpleMathParser(cleaned).parse() ?: return null
    val rounded = result.toLong()
    return if (abs(result - rounded.toDouble()) < 1e-9) {
        DecimalFormat("#,###", DecimalFormatSymbols(Locale.US)).format(rounded).replace(',', ' ')
    } else {
        DecimalFormat("#,###.####", DecimalFormatSymbols(Locale.US)).format(result).replace(',', ' ')
    }
}

internal fun rankSearchApps(
    query: String,
    apps: List<AppHit>,
    recentKeys: List<String>,
): List<AppHit> {
    val q = query.trim().lowercase(Locale.getDefault())
    if (q.isEmpty()) return apps
    val recentRank = recentKeys.withIndex().associate { (i, k) -> k to i }
    return apps
        .mapNotNull { hit ->
            val label = hit.label.lowercase(Locale.getDefault())
            val alias = hit.alias?.lowercase(Locale.getDefault()).orEmpty()
            val tier =
                when {
                    label == q -> 0
                    label.startsWith(q) -> 1
                    label.split(' ', '-', '_').any { it.startsWith(q) } -> 2
                    label.contains(q) -> 3
                    alias.contains(q) -> 4
                    else -> return@mapNotNull null
                }
            Triple(hit, tier, recentRank[hit.key] ?: Int.MAX_VALUE)
        }
        .sortedWith(compareBy({ it.second }, { it.third }, { it.first.label.lowercase(Locale.getDefault()) }))
        .map { it.first }
}

@Composable
internal fun OneSearchDrawer(
    runtime: Runtime,
    state: LauncherState,
    handlers: AppHandlers,
    hidden: () -> Boolean,
    onAskDeck: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val pull = rememberDrawerPull(state)
    val modes = runtime.widgets.services.modes
    val panels = runtime.widgets.services.panels
    var modesObj by remember(modes) { mutableStateOf<Obj?>(null) }
    val torchOn = (modesObj?.fields?.get("torch") as? Bool)?.v == true
    val wifiOn = (modesObj?.fields?.get("wifi") as? Bool)?.v == true
    val btOn = (modesObj?.fields?.get("bluetooth") as? Bool)?.v == true
    val dndOn = (modesObj?.fields?.get("dnd") as? Bool)?.v == true

    var workTab by remember { mutableStateOf(false) }
    var menuHit by remember { mutableStateOf<AppHit?>(null) }
    LaunchedEffect(modes) {
        modesObj = withContext(Dispatchers.IO) { modes.value() as? Obj }
    }
    LaunchedEffect(modes, hidden) {
        snapshotFlow { !hidden() }.collectLatest { visible ->
            if (!visible) {
                menuHit = null
            } else {
                modesObj = withContext(Dispatchers.IO) { modes.value() as? Obj }
                modes.updates().collect { v -> modesObj = v as? Obj }
            }
        }
    }
    val apps by remember(runtime) { derivedStateOf(structuralEqualityPolicy()) { allApps(runtime) } }
    val hasWork = remember(apps) { apps.any { it.profileKind == "work" } }
    val query = state.query
    val searching = query.isNotBlank()
    val mathResult = remember(query) { evaluateSimpleMath(query) }
    val matchedQs = remember(query) { matchQsTiles(query) }
    val recentKeys = runtime.usage.recent
    val filtered =
        remember(query, apps, recentKeys, workTab, hasWork) {
            if (searching) {
                rankSearchApps(query, apps, recentKeys)
            } else {
                apps.filter { if (hasWork) (it.profileKind == "work") == workTab else true }
                    .sortedBy { it.label.lowercase(Locale.getDefault()) }
            }
        }
    val predicted =
        remember(apps, recentKeys, workTab, hasWork) {
            val byKey = apps.associateBy { it.key }
            recentKeys
                .mapNotNull { byKey[it] }
                .filter { if (hasWork) (it.profileKind == "work") == workTab else true }
                .take(5)
        }
    val appRows = remember(filtered, searching) { if (searching) emptyList() else filtered.chunked(4) }
    val topAndroid = (filtered.firstOrNull() as? AppHit.Android)?.app
    val topShortcuts by produceState<List<OfferedShortcut>>(emptyList(), topAndroid, searching) {
        value =
            if (searching && topAndroid != null && runtime.androidApps.listsShortcuts) {
                withContext(Dispatchers.IO) { runtime.androidApps.offered(topAndroid) }
            } else {
                emptyList()
            }
    }

    fun launchHit(
        hit: AppHit,
        bounds: android.graphics.Rect?,
    ) {
        state.query = ""
        state.closeNow()
        hit.open(runtime, anchorView = view, sourceBounds = bounds)
    }

    fun triggerQs(tile: QsTileKind) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (tile) {
            QsTileKind.Torch -> modes.torch(Str("toggle"))
            QsTileKind.Dnd -> {
                if (!modes.dnd(Str("toggle")) {}) panels.open("dnd")
            }
            QsTileKind.Settings -> {
                state.close()
                state.show(SettingsPage.Settings)
            }
            else -> tile.panelKey?.let { panels.open(it) }
        }
    }

    fun isTileOn(tile: QsTileKind): Boolean =
        when (tile) {
            QsTileKind.Torch -> torchOn
            QsTileKind.Wifi -> wifiOn
            QsTileKind.Bluetooth -> btOn
            QsTileKind.Dnd -> dndOn
            else -> false
        }

    val surfaces = LocalNothingSurfaceColors.current
    val fadeBg = surfaces.drawerBg
    val staggerKey = query.trim().lowercase(Locale.ROOT)
    Column(
        modifier
            .fillMaxSize()
            .nestedScroll(pull)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.primary))
                BasicText(
                    stringResource(if (searching) R.string.onesearch_title else R.string.onesearch_all_apps),
                    style = Display.copy(color = scheme.onSurface, fontSize = 12.sp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasWork && !searching) {
                    DrawerPillChip(
                        label = stringResource(R.string.onesearch_personal),
                        active = !workTab,
                        onClick = { workTab = false },
                    )
                    DrawerPillChip(
                        label = stringResource(R.string.onesearch_work),
                        active = workTab,
                        onClick = { workTab = true },
                    )
                }
                DrawerPillChip(
                    label = stringResource(R.string.qs_settings),
                    active = false,
                    onClick = {
                        state.close()
                        state.show(SettingsPage.Settings)
                    },
                )
            }
        }

        LazyColumn(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .drawWithContent {
                        drawContent()
                        val fadeH = 32.dp.toPx().coerceAtMost(size.height * 0.25f)
                        drawRect(
                            brush =
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to fadeBg,
                                    startY = size.height - fadeH,
                                    endY = size.height,
                                ),
                            topLeft = Offset(0f, size.height - fadeH),
                            size = Size(size.width, fadeH),
                        )
                    },
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!searching) {
                if (predicted.isNotEmpty()) {
                    item(key = "predicted") {
                        Surface(
                            shape = RoundedCornerShape(NothingTokens.CardRadius),
                            color = surfaces.cardFill,
                            border = BorderStroke(1.dp, surfaces.border),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.Top,
                            ) {
                                predicted.forEachIndexed { idx, hit ->
                                    OneSearchAppCell(
                                        runtime = runtime,
                                        hit = hit,
                                        halo = idx < 2,
                                        view = view,
                                        onTap = { bounds -> launchHit(hit, bounds) },
                                        onLongPress = { menuHit = hit },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "qs-strip") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        for (tile in listOf(QsTileKind.Torch, QsTileKind.Wifi, QsTileKind.Bluetooth, QsTileKind.Volume, QsTileKind.Dnd, QsTileKind.Dark)) {
                            val active = isTileOn(tile)
                            QsPillButton(
                                label = stringResource(tile.labelRes),
                                active = active,
                                onClick = { triggerQs(tile) },
                            )
                        }
                    }
                }

                item(key = "divider") {
                    val dotCol = scheme.outlineVariant.copy(alpha = 0.65f)
                    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                        val step = 7.dp.toPx()
                        var x = step * 0.5f
                        while (x < size.width) {
                            drawCircle(dotCol, 1.dp.toPx(), Offset(x, size.height * 0.5f))
                            x += step
                        }
                    }
                }

                items(appRows, key = { row -> "grid-" + row.joinToString("|") { it.key } }) { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (hit in row) {
                            OneSearchAppCell(
                                runtime = runtime,
                                hit = hit,
                                halo = false,
                                view = view,
                                onTap = { bounds -> launchHit(hit, bounds) },
                                onLongPress = { menuHit = hit },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                if (mathResult != null) {
                    item(key = "math") {
                        Surface(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .tactilePress(
                                        onTap = {
                                            clipboard.setText(AnnotatedString(mathResult))
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        },
                                        hapticOnTap = true,
                                    ),
                            shape = RoundedCornerShape(NothingTokens.InnerRadius),
                            color = surfaces.userBubbleFill,
                            border = null,
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    BasicText(
                                        stringResource(R.string.onesearch_calc),
                                        style = Display.copy(color = scheme.onPrimaryContainer.copy(alpha = 0.72f), fontSize = 10.sp),
                                    )
                                    BasicText(
                                        mathResult,
                                        style = Display.copy(color = scheme.onPrimaryContainer, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                                    )
                                }
                                BasicText(
                                    stringResource(R.string.deck_action_copy),
                                    style = MonoCode.copy(color = scheme.onPrimaryContainer, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                )
                            }
                        }
                    }
                }

                if (matchedQs.isNotEmpty()) {
                    item(key = "qs-matches") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BasicText(
                                stringResource(R.string.onesearch_qs_section),
                                style = Display.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                                modifier = Modifier.padding(start = 4.dp),
                            )
                            for (tile in matchedQs) {
                                val active = isTileOn(tile)
                                Surface(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .tactilePress(onTap = { triggerQs(tile) }, hapticOnTap = true),
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (active) scheme.primaryContainer else scheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, if (active) scheme.primary.copy(alpha = 0.5f) else scheme.outlineVariant),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (active) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.5f)),
                                            )
                                            BasicText(
                                                stringResource(tile.labelRes),
                                                style = Mono.copy(color = if (active) scheme.onPrimaryContainer else scheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                                            )
                                        }
                                        BasicText(
                                            stringResource(if (active) R.string.style_on else R.string.onesearch_open_panel),
                                            style = MonoCode.copy(color = if (active) scheme.onPrimaryContainer else scheme.primary, fontSize = 11.sp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filtered.isNotEmpty()) {
                    itemsIndexed(filtered.take(8), key = { _, hit -> "hit-${hit.key}" }) { idx, hit ->
                        OneSearchStagger(index = idx, staggerKey = staggerKey) {
                            OneSearchAppRow(
                                runtime = runtime,
                                hit = hit,
                                view = view,
                                onTap = { bounds -> launchHit(hit, bounds) },
                                onLongPress = { menuHit = hit },
                            )
                        }
                    }
                }

                if (topShortcuts.isNotEmpty()) {
                    item(key = "deep-shortcuts") {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            BasicText(
                                stringResource(R.string.onesearch_shortcuts_section),
                                style = Display.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
                                modifier = Modifier.padding(start = 4.dp),
                            )
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (sc in topShortcuts) {
                                    DrawerPillChip(
                                        label = sc.label,
                                        active = false,
                                        onClick = {
                                            state.query = ""
                                            state.closeNow()
                                            runtime.androidApps.open(sc)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "ask-mascot") {
                    Surface(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .tactilePress(
                                    onTap = {
                                        val q = query.trim()
                                        state.query = ""
                                        state.close()
                                        onAskDeck(q)
                                    },
                                    hapticOnTap = true,
                                ),
                        shape = RoundedCornerShape(NothingTokens.InnerRadius),
                        color = surfaces.cardFill,
                        border = BorderStroke(1.dp, surfaces.borderStrong),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                BasicText(
                                    stringResource(R.string.onesearch_ask_mascot, LauncherStyle.mascotName),
                                    style = Display.copy(color = scheme.primary, fontSize = 10.5.sp),
                                )
                                BasicText(
                                    query.trim(),
                                    style = Mono.copy(color = scheme.onSurface, fontSize = 14.sp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(scheme.primary)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                BasicText(
                                    stringResource(R.string.onesearch_send),
                                    style = MonoCode.copy(color = scheme.onPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                )
                            }
                        }
                    }
                }
            }
        }

        menuHit?.let { hit ->
            Surface(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                shape = RoundedCornerShape(18.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.45f)),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BasicText(
                        hit.label,
                        style = Display.copy(color = scheme.primary, fontSize = 11.5.sp),
                        maxLines = 1,
                    )
                    for (word in hit.actionWords(voice = false)) {
                        DrawerPillChip(
                            label = drawerActionLabel(word),
                            active = word == "pin",
                            onClick = {
                                hit.act(word, handlers)
                                menuHit = null
                            },
                        )
                    }
                    NativeWidgetAppAction(runtime, (hit as? AppHit.Android)?.app) { app ->
                        menuHit = null
                        state.pickNativeWidgets(runtime, app.component.packageName, runtime.nativeWidgets.profile(app.profile))
                    }
                    DrawerPillChip(
                        label = stringResource(R.string.deck_error_dismiss),
                        active = false,
                        onClick = { menuHit = null },
                    )
                }
            }
        }
    }
}

@Composable
private fun drawerActionLabel(word: String): String =
    when (word) {
        "pin" -> stringResource(R.string.onesearch_action_pin)
        "info" -> stringResource(R.string.onesearch_action_info)
        "uninstall" -> stringResource(R.string.onesearch_action_uninstall)
        "remove" -> stringResource(R.string.style_remove)
        else -> word
    }

@Composable
private fun DrawerPillChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .border(1.dp, if (active) scheme.primary.copy(alpha = 0.55f) else scheme.outlineVariant, CircleShape)
            .tactilePress(onTap = onClick, hapticOnTap = true)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        BasicText(
            label,
            style = Mono.copy(color = if (active) scheme.onPrimaryContainer else scheme.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun QsPillButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (active) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .border(1.dp, if (active) scheme.primary else scheme.outlineVariant, CircleShape)
            .tactilePress(onTap = onClick, hapticOnTap = true)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.45f)),
        )
        BasicText(
            label,
            style = Mono.copy(color = if (active) scheme.onPrimaryContainer else scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal fun computeLaunchRect(
    rootLeft: Float,
    rootTop: Float,
    rootRight: Float,
    rootBottom: Float,
    windowOffsetX: Int,
    windowOffsetY: Int,
): IntRect =
    IntRect(
        windowOffsetX + rootLeft.roundToInt(),
        windowOffsetY + rootTop.roundToInt(),
        windowOffsetX + rootRight.roundToInt(),
        windowOffsetY + rootBottom.roundToInt(),
    )

private fun resolveLaunchBounds(
    coords: LayoutCoordinates?,
    view: View,
): android.graphics.Rect? {
    val active = coords?.takeIf { it.isAttached } ?: return null
    val b = active.boundsInRoot()
    val loc = IntArray(2)
    view.getLocationOnScreen(loc)
    val r = computeLaunchRect(b.left, b.top, b.right, b.bottom, loc[0], loc[1])
    return android.graphics.Rect(r.left, r.top, r.right, r.bottom)
}

@Composable
private fun OneSearchStagger(
    index: Int,
    staggerKey: String,
    content: @Composable () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val progress = remember(staggerKey) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(staggerKey, reduceMotion) {
        if (reduceMotion) {
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        val wait = MotionSpecs.staggerDelayMs(index, reduceMotion = false)
        if (wait > 0) delay(wait.toLong())
        progress.animateTo(1f, MotionSpecs.CascadeSpring)
    }
    Box(
        Modifier.graphicsLayer {
            val p = progress.value.coerceIn(0f, 1.05f)
            alpha = p.coerceIn(0f, 1f)
            translationY = (1f - p) * 10.dp.toPx()
        },
    ) {
        content()
    }
}

@Composable
private fun OneSearchAppCell(
    runtime: Runtime,
    hit: AppHit,
    halo: Boolean,
    view: View,
    onTap: (android.graphics.Rect?) -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val mono = LauncherStyle.monochromeIcons
    val icon = appIconOf(runtime, hit.key, mono)
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Column(
        modifier
            .tactilePress(onTap = { onTap(resolveLaunchBounds(coordsRef[0], view)) }, onLongPress = onLongPress, hapticOnTap = true)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .onGloballyPositioned { coords -> coordsRef[0] = coords }
                .notificationDot(hit.hasDot),
        ) {
            OneSearchIconGlyph(
                label = hit.label,
                icon = icon,
                mono = mono,
                size = 46.dp,
                halo = halo,
                haloColor = scheme.primary,
            )
        }
        BasicText(
            hit.label,
            style = Mono.copy(color = scheme.onSurface, fontSize = TextSize.Micro, textAlign = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OneSearchAppRow(
    runtime: Runtime,
    hit: AppHit,
    view: View,
    onTap: (android.graphics.Rect?) -> Unit,
    onLongPress: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val surfaces = LocalNothingSurfaceColors.current
    val mono = LauncherStyle.monochromeIcons
    val icon = appIconOf(runtime, hit.key, mono)
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords -> coordsRef[0] = coords }
                .tactilePress(onTap = { onTap(resolveLaunchBounds(coordsRef[0], view)) }, onLongPress = onLongPress, hapticOnTap = true),
        shape = RoundedCornerShape(NothingTokens.InnerRadius),
        color = surfaces.cardFill,
        border = BorderStroke(1.dp, surfaces.border),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OneSearchIconGlyph(
                label = hit.label,
                icon = icon,
                mono = mono,
                size = 34.dp,
                halo = false,
                haloColor = scheme.primary,
            )
            BasicText(
                hit.label,
                Modifier.weight(1f),
                style = Mono.copy(color = scheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                hit.kind,
                style = MonoCode.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp),
            )
        }
    }
}

@Composable
private fun OneSearchIconGlyph(
    label: String,
    icon: ImageBitmap?,
    mono: Boolean,
    size: Dp,
    halo: Boolean,
    haloColor: Color,
) {
    val surfaces = LocalNothingSurfaceColors.current
    val shape = LauncherStyle.iconShape.toShape(size)
    val tint = LauncherStyle.iconTint
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(surfaces.headerPillFill)
            .then(if (halo) Modifier.border(1.2.dp, haloColor.copy(alpha = 0.72f), shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Image(
                icon,
                label,
                Modifier.size(size * 0.72f).clip(shape),
                colorFilter = if (mono) ColorFilter.tint(tint) else null,
            )
        } else {
            BasicText(
                initials(label),
                style = Display.copy(color = tint, fontSize = (size.value * 0.32f).sp),
            )
        }
    }
}
