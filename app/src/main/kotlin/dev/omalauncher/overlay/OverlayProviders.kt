package dev.omalauncher.overlay

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.omalauncher.system.registerNotExported

const val ACTION_WINDOW_OVERLAY = "com.android.launcher3.WINDOW_OVERLAY"
const val LEFT_FEED_OFF = "off"
const val LEFT_FEED_AUTO = "auto"
const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"

val KNOWN_BRIDGE_PACKAGES =
    listOf(
        "com.amirzaidi.aidlbridge",
        "amirz.aidlbridge",
        "app.lawnchair.lawnfeed",
        "ch.deletescape.lawnchair.lawnfeed",
        "com.google.android.apps.nexuslauncher",
    )

data class OverlayProvider(
    val packageName: String,
    val label: String,
)

fun isGoogleAppProvider(packageName: String): Boolean = packageName == GOOGLE_APP_PACKAGE

fun isKnownOverlayBridge(packageName: String): Boolean = packageName in KNOWN_BRIDGE_PACKAGES

fun rankOverlayProviders(
    installed: List<OverlayProvider>,
    debugBuild: Boolean,
): List<OverlayProvider> =
    installed
        .distinctBy { it.packageName }
        .sortedWith(
            compareBy<OverlayProvider>(
                { providerPriorityBucket(it.packageName, debugBuild) },
                { bridgeOrder(it.packageName) },
                { it.packageName },
            ),
        )

fun selectOverlayProvider(
    setting: String,
    installed: List<OverlayProvider>,
    debugBuild: Boolean,
): OverlayProvider? {
    val normalized = setting.trim()
    if (normalized.isEmpty() || normalized == LEFT_FEED_OFF) return null
    if (normalized == LEFT_FEED_AUTO) return rankOverlayProviders(installed, debugBuild).firstOrNull()
    return installed.firstOrNull { it.packageName == normalized }
}

fun overlayBindUri(
    callerPackageName: String,
    callerUid: Int,
    serverVersion: Int = 9,
    clientVersion: Int = 14,
): String = "app://$callerPackageName:$callerUid?v=$serverVersion&cv=$clientVersion"

fun queryOverlayProviders(
    context: Context,
    debugBuild: Boolean,
): List<OverlayProvider> {
    val intent = Intent(ACTION_WINDOW_OVERLAY).setData(Uri.parse("app://${context.packageName}"))
    val pm = context.packageManager
    val resolved =
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        }.getOrDefault(emptyList())
    val providers =
        resolved.mapNotNull { info ->
            val serviceInfo = info.serviceInfo ?: return@mapNotNull null
            if (!serviceInfo.exported) return@mapNotNull null
            val pkg = serviceInfo.packageName?.takeIf { it.isNotBlank() && it != context.packageName } ?: return@mapNotNull null
            val appLabel =
                runCatching {
                    serviceInfo.applicationInfo?.loadLabel(pm)?.toString()?.trim().orEmpty()
                }.getOrDefault("")
            OverlayProvider(
                packageName = pkg,
                label = appLabel.ifEmpty { pkg },
            )
        }
    return rankOverlayProviders(providers, debugBuild)
}

fun registerOverlayPackageChanges(
    context: Context,
    onChanged: () -> Unit,
): () -> Unit {
    val filter =
        IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
    val receiver = context.registerNotExported(filter) { onChanged() }
    return { runCatching { context.unregisterReceiver(receiver) } }
}

private fun providerPriorityBucket(
    packageName: String,
    debugBuild: Boolean,
): Int =
    when {
        debugBuild && packageName == GOOGLE_APP_PACKAGE -> 0
        debugBuild && packageName in KNOWN_BRIDGE_PACKAGES -> 1
        !debugBuild && packageName in KNOWN_BRIDGE_PACKAGES -> 0
        !debugBuild && packageName == GOOGLE_APP_PACKAGE -> 1
        else -> 2
    }

private fun bridgeOrder(packageName: String): Int =
    KNOWN_BRIDGE_PACKAGES.indexOf(packageName).let { if (it >= 0) it else Int.MAX_VALUE }
