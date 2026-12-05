#!/usr/bin/env bash
set -euo pipefail

log_file="$(mktemp)"
trap 'rm -f "$log_file"' EXIT

if ./gradlew "$@" 2>&1 | tee "$log_file"; then
  exit 0
fi

if grep -qE "was not found in any of the following sources|Could not resolve|Could not GET|Could not HEAD|Connection reset|timed out" "$log_file"; then
  echo "::warning::Transient Gradle resolution failure detected; retrying once with --refresh-dependencies..."
  sleep 5
  exec ./gradlew "$@" --refresh-dependencies --info
fi

exit 1
