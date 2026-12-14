---
name: android-device-control
description: Fallback Android app and device UI control on this phone (open apps, search, browse screens, fill forms, add items to cart, change app settings). Use ONLY when no native MCP server, direct API, or CLI shortcut covers the task, or when the user explicitly asks to act on screen.
---

# Android Device Control

Always delegate interactive Android UI tasks to the `android-operator` subagent instead of calling `device_*` MCP tools directly from the main conversation. Delegating keeps screenshots, observation trees, and step-by-step UI loops out of the main chat context.

## Native MCP & API First (Before Device Control)

Follow this strict tool priority before delegating to `android-operator`:

1. **Native MCP servers & direct APIs first**: Always check and use configured MCP tools and APIs for mail (Gmail, Yandex Mail, Outlook, IMAP/SMTP MCP), messaging (Telegram API — Bot API, MTProto/Telethon, or local Telegram CLI/MCP; Mattermost, Slack), calendar, notes, contacts, trackers, and the built-in `omalauncher-phone` MCP (`phone_calendar_*`, `phone_notifications_*`, `phone_sms_*`, `phone_calls_*`, `phone_contacts_*`, `phone_clipboard_*`, `phone_device_status`, `phone_apps_list`, `phone_files_*`, `phone_control`, `phone_open_url`, `phone_notify`).
2. **Direct CLI shortcuts second**: Use `omalauncher` CLI commands and local Linux tools whenever a non-UI command already covers the task.
3. **`android-operator` (`device_control`) strictly as fallback**: Delegate to UI automation ONLY when (a) no native MCP/API/CLI exists for the app or action (e.g. shopping, delivery, banking, UI-only settings), (b) the native tool was tried and failed or lacks the needed action, or (c) the user explicitly asked to open or view the app on screen.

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
2. **Fallback reason**: when targeting an app that may have a native MCP/API/CLI alternative (mail, Telegram, calendar, SMS, contacts, calls, notes), explicitly state `fallback_reason` (`no_native_tool`, `native_tool_failed`, or `user_requested_ui`) and a short detail.
3. **Boundaries**: confirm whether to stop before sensitive actions (payment, checkout, sending messages, deleting data, granting permissions) or ask the user when options are ambiguous.
4. **Display mode**: ALWAYS use `auto` (background virtual display first so the user's physical screen stays free). NEVER force `mode: "main"` just because the user asks to "open app X and go to Y" — instead run in `auto` and pass `keep_app_on_main = true` to `device_finish` when the user wants to view or continue in that app on the main screen. Use `mode: "main"` ONLY if the user explicitly says "on my main screen" / "на основном экране" or asks about what is already visible on screen right now.

## After `android-operator` returns

- Summarize the final outcome concisely for the user: what succeeded, key observed details, or why the task stopped (`held`, `handed_off_to_user`, `approval_denied`, `secure_black_frame`, `auth_prompt_requires_unlock`, `stopped_by_user`, `use_native_mcp_first`, or `needs_user`).
- **Locked screen**: Virtual displays run normally while the phone is locked (even when accessibility text is empty); never ask the user to unlock unless `android-operator` explicitly reports `requires_unlock` (`secure_black_frame` or `auth_prompt_requires_unlock`) or a visible biometric/PIN prompt.
- **Respect user cancellation**: If `android-operator` or any `device_*` tool returns `stopped_by_user`, NEVER retry or re-invoke `android-operator` to reopen the virtual screen in the same turn — stop immediately and briefly confirm that device control was stopped.
- When `android-operator` returns with a question or choice for the user (`held`), the virtual screen session stays alive in the background on the exact screen where it paused. Ask the user concisely in chat (using an interactive `openui` card if it saves turns), and as soon as the user replies, delegate back to `android-operator` — its next `device_start` will automatically resume the exact same live virtual screen without restarting the app.
- Do not repeat raw UI dumps, screenshot paths, or internal tool traces in the final reply.
