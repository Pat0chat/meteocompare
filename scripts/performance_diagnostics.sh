#!/usr/bin/env bash
# Read-only diagnostics shared by preboot and the running benchmark. No ADB polling.
mc_perf_emulator_version() {
  local sdk
  for sdk in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}"; do
    if [[ -n "$sdk" && -x "$sdk/emulator/emulator" ]]; then
      # SDK package metadata remains readable even if the native binary cannot load.
      if [[ -r "$sdk/emulator/source.properties" ]]; then
        grep -E '^Pkg\.(Revision|BuildId)[[:space:]]*=' "$sdk/emulator/source.properties" || true
      fi
      timeout 15s "$sdk/emulator/emulator" -version
      return $?
    fi
  done
  if command -v emulator >/dev/null 2>&1; then
    timeout 15s emulator -version
  else
    echo 'Emulator executable unavailable in SDK or PATH' >&2
    return 1
  fi
}

mc_perf_host_sample() {
  date -u +%FT%TZ
  free -m
  df -h "$PWD" /tmp
  ps -eo pid,ppid,comm,rss,%cpu --sort=-rss | head -n 16 || true
  # Include emulator and adb processes even if their RSS falls out of the top 15.
  echo 'Emulator/ADB process state (STAT, RSS KiB, wait channel):'
  ps -eo pid,ppid,stat,comm,rss,wchan:32 | awk 'NR == 1 || $4 ~ /^(qemu-system|emulator|adb$)/' || true
  # Record the kernel's raw wait status when an exiting task is still visible.
  # A zero value before termination is not evidence of a successful exit.
  local pid stat tail cgroup dir kind
  local -a fields
  while read -r pid; do
    if IFS= read -r stat 2>/dev/null < "/proc/$pid/stat"; then
      tail="${stat##*) }"
      read -r -a fields <<< "$tail"
      if (( ${#fields[@]} >= 50 )); then
        printf 'QEMU pid=%s state=%s raw_exit_status=%s\n' "$pid" "${fields[0]}" "${fields[49]}"
      fi
    fi
    # A cgroup limit can kill a process even when host RAM is plentiful.
    cgroup="$(awk -F: '$1 == "0" {print $3; exit}' "/proc/$pid/cgroup" 2>/dev/null || true)"
    if [[ "$cgroup" == /* ]]; then
      dir="/sys/fs/cgroup$cgroup"
      for kind in memory.events memory.max memory.current; do
        if [[ -r "$dir/$kind" ]]; then
          printf 'QEMU pid=%s cgroup %s:\n' "$pid" "$kind"
          cat "$dir/$kind" 2>/dev/null || true
        fi
      done
    fi
  done < <(ps -eo pid=,comm= | awk '$2 ~ /^qemu-system/ {print $1}')
  for kind in memory io cpu; do
    echo "PSI $kind:"
    cat "/proc/pressure/$kind" 2>/dev/null || true
  done
  echo 'Disk counters (/proc/diskstats):'
  cat /proc/diskstats 2>/dev/null || true
}

mc_perf_crash_inventory() {
  # Record only file metadata, not dumps or the contents of crash-report databases.
  local root
  for root in /tmp/android-runner "${TMPDIR:-/tmp}/android-${USER:-runner}"; do
    [[ -d "$root" ]] || continue
    echo "Crash reporter files under $root:"
    find "$root" -maxdepth 5 -type f \( -name '*.dmp' -o -name 'emu-crash*.db*' -o -name '*.log' \) \
      -printf '%TY-%Tm-%TdT%TH:%TM:%TS %s %p\n' 2>/dev/null || true
  done
}
