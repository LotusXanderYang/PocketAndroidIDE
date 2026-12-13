#!/usr/bin/env bash
set -uo pipefail
stage="${1:?stage required}"
case "$stage" in dependencies|binutils|gcc|all) ;; *) exit 2 ;; esac
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
log="/build/${stage}-console.log"
bash "$script_dir/build-host-tools.sh" "$stage" > "$log" 2>&1
result=$?
tail -n 25 "$log"
exit "$result"
