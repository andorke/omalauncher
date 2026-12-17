package dev.omalauncher.digitalassistant.vis

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext

private const val PREFERRED_CHANGED = "android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED"

internal fun confirmedOtherHome(ownPackage: String, holdsRole: Boolean, target: String?, matchesHome: Boolean) =
    !holdsRole && !target.isNullOrBlank() && target != ownPackage && matchesHome

internal fun Context.hasOtherHome(): Boolean = runCatching {
    val roles = getSystemService(RoleManager::class.java)
    if (!roles.isRoleAvailable(RoleManager.ROLE_HOME)) return false
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val match = PackageManager.MATCH_DEFAULT_ONLY
    val target = packageManager.resolveActivity(intent, match)?.activityInfo ?: return false
    val matches = packageManager.queryIntentActivities(intent, match).any {
        val info = it.activityInfo
        info.enabled && info.exported && info.packageName == target.packageName && info.name == target.name
    }
    confirmedOtherHome(packageName, roles.isRoleHeld(RoleManager.ROLE_HOME), target.packageName, matches)
}.getOrDefault(false)

@Composable
internal fun otherHomeActive(visible: Boolean, activation: Long, confirmed: Boolean = false): Boolean {
    val context = LocalContext.current
    if (!visible) return false
    val allowed by produceState(confirmed, context, activation) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == PREFERRED_CHANGED) value = false
                changes.trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PREFERRED_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val packages = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(context, receiver, packages, ContextCompat.RECEIVER_NOT_EXPORTED)
            changes.trySend(Unit)
            changes.receiveAsFlow().collectLatest { value = withContext(Dispatchers.IO) { context.hasOtherHome() } }
        } finally {
            context.unregisterReceiver(receiver)
            changes.close()
        }
    }
    return allowed
}
