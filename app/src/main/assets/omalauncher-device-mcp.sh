#!/usr/bin/env bash
set -u
inbox=${OMALAUNCHER_INBOX:-/run/user/0/phone}
readonly_flag=${OMALAUNCHER_DEVICE_READONLY:-0}

[ -d "$inbox" ] || exit 4

fast=
enable -f /usr/lib/bash/sleep sleep 2>/dev/null && fast=1
enable -f /usr/lib/bash/rm rm 2>/dev/null

req_seq=0
closed=0
active_id=

send_close() {
  [ "$closed" -eq 0 ] || return 0
  closed=1
  trap '' HUP INT TERM
  if [ -n "$active_id" ]; then
    rm -f "$inbox/$active_id.req" "$inbox/$active_id.ack" "$inbox/$active_id.done"
    active_id=
  fi
  [ -d "$inbox" ] || return 0
  req_seq=$((req_seq + 1))
  local stamp=${EPOCHREALTIME:-$SECONDS}
  local id="${stamp//./}-${req_seq}-$$"
  printf '%s\0' "device-mcp-close" "$$" >"$inbox/$id.req" 2>/dev/null || return 0
  local ms=0
  while ((ms < 5000)); do
    if [ -f "$inbox/$id.done" ]; then
      rm -f "$inbox/$id.done" "$inbox/$id.ack"
      return 0
    fi
    if [ -n "$fast" ] && ((ms < 500)); then
      sleep 0.01
      ms=$((ms + 10))
    else
      sleep 0.1
      ms=$((ms + 100))
    fi
  done
  rm -f "$inbox/$id.req" "$inbox/$id.ack" "$inbox/$id.done"
}

on_signal() {
  send_close
  exit 0
}

trap 'send_close' EXIT
trap 'on_signal' HUP INT TERM

send_bridge() {
  [ -d "$inbox" ] || return 4
  req_seq=$((req_seq + 1))
  local stamp=${EPOCHREALTIME:-$SECONDS}
  local id="${stamp//./}-${req_seq}-$$"
  active_id=$id
  printf '%s\0' "$@" >"$inbox/$id.req" || {
    active_id=
    return 4
  }
  local acked=
  local ms=0
  local status=
  local body=
  while :; do
    if [ -f "$inbox/$id.done" ]; then
      status=
      body=
      {
        IFS= read -r status || :
        IFS= read -r body || :
      } <"$inbox/$id.done"
      rm -f "$inbox/$id.done" "$inbox/$id.ack"
      active_id=
      case $status in
        ok)
          [ -n "$body" ] && printf '%s\n' "$body"
          return 0
          ;;
        *)
          printf 'omalauncher-device-mcp: %s\n' "${status#*: }" >&2
          return 1
          ;;
      esac
    fi
    [ -n "$acked" ] || [ ! -f "$inbox/$id.ack" ] || acked=$ms
    if [ -z "$acked" ] && ((ms >= 5000)); then
      rm -f "$inbox/$id.req" "$inbox/$id.ack" "$inbox/$id.done"
      active_id=
      printf 'omalauncher-device-mcp: bridge did not accept request\n' >&2
      return 4
    fi
    if [ -n "$acked" ] && ((ms - acked >= 35000)); then
      rm -f "$inbox/$id.req" "$inbox/$id.ack" "$inbox/$id.done"
      active_id=
      printf 'omalauncher-device-mcp: bridge timed out\n' >&2
      return 4
    fi
    if [ -n "$fast" ] && ((ms < 500)); then
      sleep 0.01
      ms=$((ms + 10))
    else
      sleep 0.1
      ms=$((ms + 100))
    fi
  done
}

while IFS= read -r line || [ -n "$line" ]; do
  line=${line%$'\r'}
  [ -n "${line//[$' \t']/}" ] || continue
  send_bridge "device-mcp" "$$" "$readonly_flag" "$line" || exit $?
done
