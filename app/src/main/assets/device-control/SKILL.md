---
name: android-device-control
description: Control Android apps and device UI on this phone (open apps, search, browse screens, fill forms, add items to cart, change app settings). Use whenever the user asks to perform an interactive task inside an Android app rather than using a direct CLI shortcut.
---

# Android Device Control

Always delegate interactive Android UI tasks to the `android-operator` subagent instead of calling `device_*` MCP tools directly from the main conversation. Delegating keeps screenshots, observation trees, and step-by-step UI loops out of the main chat context.

## When to use

- Delegate to `android-operator` when the request requires navigating or acting inside an Android app (e.g. searching products, adding items to a cart, checking in-app state, changing app or system UI settings).
- Prefer direct `omalauncher` CLI commands when a non-UI shortcut already covers the task (battery, volume, clipboard, notifications, calendar, SMS, contacts, media, launching a URL without interaction).
- **Telegram API first**: For any Telegram task (reading chats, searching messages, sending messages/media, checking channels), ALWAYS use a Telegram API (Bot API, MTProto/Telethon, or existing local Telegram CLI/MCP tools) first — NEVER automate the Telegram Android app UI unless no API option can perform the action or API credentials are unavailable.

## Accessibility preflight (via Shizuku)

Android disables `PhoneControlService` after sideloaded updates or restarts. Before delegating to `android-operator` (and whenever `android-operator` or `omalauncher ui` reports `accessibility_disabled`), automatically ensure Omalauncher's AccessibilityService is enabled via Shizuku without removing other already-enabled services:

```sh
omalauncher shell 'SVC=dev.omalauncher/.system.PhoneControlService; CUR=$(settings get secure enabled_accessibility_services | tr -d "\r\n"); case ":$CUR:" in *":$SVC:"*|*":dev.omalauncher/dev.omalauncher.system.PhoneControlService:"*) ;; "::"|":null:") settings put secure enabled_accessibility_services "$SVC" ;; *) settings put secure enabled_accessibility_services "$CUR:$SVC" ;; esac; settings put secure accessibility_enabled 1'
```

- If the service was just added, wait `1` second for Android to bind it, then delegate (or retry `android-operator`).
- If `omalauncher shell` fails because Shizuku is not running or denied, do not loop — ask the user to enable Accessibility or start Shizuku in Settings > Permissions.

## How to delegate

Invoke subagent `android-operator` with a concise, self-contained task brief containing:

1. **Goal**: the exact target app or URL, items/queries/values to use, and desired end state.
2. **Boundaries**: confirm whether to stop before sensitive actions (payment, checkout, sending messages, deleting data, granting permissions) or ask the user when options are ambiguous.
3. **Display mode**: ALWAYS use `auto` (which runs on the background virtual display first so the user sees the virtual screen indicator and keeps their physical screen free). NEVER force `mode: "main"` just because the user asks to "open app X and go to Y" — instead tell `android-operator` to run in `auto` (virtual display) and pass `keep_app_on_main = true` to `device_finish` when the user wants to view or continue in that app on the main screen. Use `mode: "main"` ONLY if the user explicitly says "on my main screen" / "на основном экране" or asks about what is already visible on screen right now.

## After `android-operator` returns

- Summarize the final outcome concisely for the user: what succeeded, key observed details, or why the task stopped (`held`, `handed_off_to_user`, `approval_denied`, `secure_black_frame`, `stopped_by_user`, or `needs_user`).
- **Respect user cancellation**: If `android-operator` or any `device_*` tool returns `stopped_by_user`, NEVER retry or re-invoke `android-operator` to reopen the virtual screen in the same turn — stop immediately and briefly confirm that device control was stopped.
- When `android-operator` returns with a question or choice for the user (`held`), the virtual screen session stays alive in the background on the exact screen where it paused. Ask the user concisely in chat (using an interactive `openui` card if it saves turns), and as soon as the user replies, delegate back to `android-operator` — its next `device_start` will automatically resume the exact same live virtual screen without restarting the app.
- Do not repeat raw UI dumps, screenshot paths, or internal tool traces in the final reply.
- If the user asks a follow-up UI action on the phone, delegate again to `android-operator`.
