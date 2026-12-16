#!/usr/bin/env bash
set -uo pipefail

log_file="${GITHUB_WORKSPACE:-$PWD}/gradle-ci.log"
: > "$log_file"

if [[ "${CI_USE_XVFB:-0}" == "1" ]]; then
  xvfb-run -a gradle --no-daemon --stacktrace "$@" 2>&1 | tee "$log_file"
else
  gradle --no-daemon --stacktrace "$@" 2>&1 | tee "$log_file"
fi
status=${PIPESTATUS[0]}

if [[ $status -ne 0 ]]; then
  details=$(grep -Ei '(error|failed|failure|exception|caused by|what went wrong|^e:)' "$log_file" | grep -Ev '^> Task .* (UP-TO-DATE|NO-SOURCE|FROM-CACHE|SKIPPED)$' | tail -n 24 || true)
  if [[ -z "$details" ]]; then
    details=$(tail -n 36 "$log_file")
  fi
  {
    echo '### Gradle failure details'
    echo '```text'
    printf '%s\n' "$details"
    echo '```'
  } >> "${GITHUB_STEP_SUMMARY:?GITHUB_STEP_SUMMARY must be set}"
  while IFS= read -r line; do
    [[ -z "$line" ]] || echo "::error title=Gradle failure::$line"
  done <<< "$details"
fi

exit "$status"
