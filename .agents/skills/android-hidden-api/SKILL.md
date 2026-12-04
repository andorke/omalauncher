---
name: android-hidden-api
description: Expert guidance on accessing hidden / non-SDK Android framework APIs (@hide, @SystemApi, greylist/blocklist interfaces) from a normal app. Use when calling private framework methods or fields via reflection, seeing NoSuchMethodException / NoSuchMethodError or "Accessing hidden method ... denied" logcat warnings on android.* classes, bypassing non-SDK interface restrictions, using HiddenApiBypass / FreeReflection / setHiddenApiExemptions, or gating hidden-API calls by API level with a safe fallback.
---

# Android Hidden / Non-SDK API Access

## Instructions

Use a hidden API only as a last resort. It is unsupported, changes between releases, and can vanish on the next Android version. Before writing reflection, look for a public SDK or AndroidX/Jetpack alternative — if one exists, use it and stop here.

When there is genuinely no public path, treat every hidden call as *optional*: probe it at runtime, wrap it in `try/catch`, and always have a public fallback so the feature degrades instead of crashing.

This targets normal (non-privileged) apps. Non-SDK restrictions arrived in Android 9 (API 28), so any app with `minSdk` ≥ 28 always runs under enforcement. Check the module's `build.gradle` for `minSdk` / `targetSdk` — the higher the `targetSdk`, the more lists are blocked (see below).

### 1. Know the restriction lists
The platform sorts every non-SDK member into a list. What you can reach depends on that list and on your `targetSdkVersion`.

| List (current name) | Meaning | Reachable without a bypass? |
|---|---|---|
| `sdk` (allowlist) | Public API | Yes — it is not hidden, just call it |
| `unsupported` (ex «light greylist») | Non-SDK, not yet restricted | Yes, via plain reflection (logged) |
| `max-target-o/p/q/r/s/t` (conditional) | Allowed only if `targetSdk` ≤ that level | Only if your `targetSdk` ≤ that level — else needs a bypass |
| `blocked` (ex «blacklist») | Always restricted for normal apps | No — always needs a bypass |

On a modern app with a high `targetSdk`, the `unsupported` list is usually the only one reachable without tricks. As `targetSdk` rises, more members move from `max-target-*` into blocked territory — Android 15/16 tighten these lists further, so re-verify on each SDK bump.

**Runtime behaviour when a member is restricted:**
- Reached by reflection → `NoSuchMethodException` / `NoSuchFieldException` (looks as if it does not exist).
- Reached by a direct/JNI link → `NoSuchMethodError` / `NoSuchFieldError`.
- Logcat: `Accessing hidden method Landroid/...;->m()V (blocked, reflection, denied)`.

**To find which list a member is on:** run the AOSP `veridex` tool against your APK/AAB — it reports every non-SDK reference and its list. Without it, the logcat tag above is the practical signal: `unsupported` vs `blocked` and `denied` tell you the list at runtime (so step 2 of the decision order often needs one run of the app).

### 2. Decision order
1. Public SDK or AndroidX API exists? → use it.
2. Member is on the `unsupported` list? → plain reflection (section 3), cached + guarded.
3. Member is `blocked` or `max-target-*`? → bypass library (section 4).
4. Member is `@SystemApi` / guarded by a signature|privileged permission? → a normal app cannot call it even after a bypass (section 6). Stop and find another design.

### 3. Plain reflection (unsupported list)
Resolve the member once, cache it, and never let a failure escape. Reflection is slow — do not resolve on a hot path.

```kotlin
// android.os.SystemProperties#get(String) is on the "unsupported" list — reachable by
// plain reflection on any targetSdk. Cache the Method; fall back to a default.
object SystemProps {
    private val getMethod: Method? = runCatching {
        Class.forName("android.os.SystemProperties")
            .getDeclaredMethod("get", String::class.java)
    }.getOrNull()

    fun get(key: String, default: String = ""): String =
        runCatching { getMethod?.invoke(null, key) as? String }
            .getOrNull()?.takeIf { it.isNotEmpty() } ?: default
}
```

### 4. Bypass restrictions (blocked / max-target)
Enforcement is caller-based: the runtime allows the call if the *caller* is a framework class. The modern, maintained way to exploit that is **LSPosed `AndroidHiddenApiBypass`**, which uses `sun.misc.Unsafe` and survives the patches that killed older tricks (works Android 9–15+).

```kotlin
// build.gradle.kts
implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1") // check Maven Central for newer
```

```kotlin
// Option A — exempt once at startup, then use ordinary reflection everywhere:
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // "L" is the prefix of every class descriptor (Landroid/...;) → exempts all.
            // Narrow it (e.g. "Landroid/app/") if you only need one area.
            HiddenApiBypass.addHiddenApiExemptions("L")
        }
    }
}

// Option B — one-off call without a global exemption:
val info = HiddenApiBypass.invoke(
    ActivityManager::class.java, activityManager, "getHiddenMethod", arg
)
```

Exemptions cover the greylist **and** the blocked list. They do **not** grant permissions (section 6).

**Alternative:** tiann `FreeReflection` (`com.github.tiann:FreeReflection:3.2.2`, via JitPack) — call `Reflection.unseal(base)` inside `Application.attachBaseContext`. Simpler API, but `AndroidHiddenApiBypass` is the more robust default.

**Do not** hand-roll double-reflection / meta-reflection (calling the reflection API via reflection to fake a system caller). It worked on Android 9–10 but was blocked in Android 11 (API 30) and silently fails today — the reason to use a library instead.

### 5. Version gating & safe fallback
Feature-detect; never assume a hidden member exists on a given API level. Catch `Throwable`, because direct-link failures throw `Error` (`NoSuchMethodError`), not `Exception`.

```kotlin
fun hiddenBrightnessOrNull(cm: Any): Float? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return try {
        // hidden call here
    } catch (t: Throwable) { // ReflectiveOperationException, NoSuchMethodError, SecurityException, LinkageError
        Log.w("HiddenApi", "unavailable — using public fallback", t)
        null
    }
}
```

### 6. @SystemApi & permissions
A bypass gets you past the *hidden* check only. Separate gates remain:
- **`@SystemApi`** members are exposed to system/privileged apps and are usually guarded by a `signature` or `signature|privileged` permission. A normal app calling one still gets `SecurityException` — the exemption does not help.
- Tell the annotations apart: `@hide` = removed from the SDK (reflectable, subject to the lists); `@SystemApi` = for platform-signed / priv-app callers; `@TestApi` = for CTS.
- Runtime permissions are a different mechanism entirely — see the `permissions` skill. Signature/privileged permissions cannot be granted to a Play-distributed app.

### 7. Testing whether you touch non-SDK APIs
On a debug build, let StrictMode surface every non-SDK access:

```kotlin
if (BuildConfig.DEBUG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    StrictMode.setVmPolicy(
        StrictMode.VmPolicy.Builder()
            .detectNonSdkApiUsage()
            .penaltyLog() // or .penaltyListener(executor) { violation -> ... }
            .build()
    )
}
```

On a rooted / `userdebug` / emulator device you can flip enforcement via adb (debug only — never a production expectation):

```bash
# 1 = allow all non-SDK + log (enables StrictMode reporting); 2 = default enforcement; 0 = detection off
adb shell settings put global hidden_api_policy 1
adb shell settings delete global hidden_api_policy   # restore default
```

### 8. Play Store & maintenance risk
- **Breakage is the default.** The lists change every release; a call that works on 14 can throw on 15/16. Keep the hidden surface small and isolated behind one wrapper so migration is a single file.
- **Play review flags the bypass library.** The signed dependency-metadata block lists `hiddenapibypass`. Strip it so it is not reported:
  ```kotlin
  android {
      dependenciesInfo { includeInApk = false; includeInBundle = false }
  }
  ```
  (Editing Gradle should be an explicit, reviewed change — coordinate with the `play-store-release` skill before a release build.)
- Using hidden APIs to reach security-sensitive or privileged behaviour can violate Play policy independent of the technical restriction. If the goal needs `@SystemApi`, redesign rather than force it.

### Checklist for implementation
- [ ] Confirmed no public SDK / AndroidX alternative exists.
- [ ] Classified the member's list (`unsupported` vs `blocked`/`max-target-*`) to know if a bypass is even needed.
- [ ] Every hidden call is `Build.VERSION.SDK_INT`-gated and wrapped in `try/catch (Throwable)` with a public fallback.
- [ ] Reflected members are resolved once and cached (not on a hot path).
- [ ] Not relying on hand-rolled meta-reflection (dead since Android 11 / API 30).
- [ ] `@SystemApi` / permission-guarded members are ruled out for a non-privileged app.
- [ ] StrictMode `detectNonSdkApiUsage()` wired into debug builds.
- [ ] Hidden surface isolated behind a single wrapper; `dependenciesInfo` reporting disabled if a bypass lib is shipped.

## References
- Restrictions on non-SDK interfaces — https://developer.android.com/guide/app-compatibility/restrictions-non-sdk-interfaces
- Updates to non-SDK restrictions in Android 15 — https://developer.android.com/about/versions/15/changes/non-sdk-15
- LSPosed/AndroidHiddenApiBypass — https://github.com/LSPosed/AndroidHiddenApiBypass
- tiann/FreeReflection — https://github.com/tiann/FreeReflection
