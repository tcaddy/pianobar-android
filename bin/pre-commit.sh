#!/usr/bin/env bash
set -e

REPO_ROOT="$( cd "$( dirname "${BASH_SOURCE[0]}" )/.." >/dev/null 2>&1 && pwd )"

# Prevent direct commits to main
current_branch=$(git symbolic-ref --short HEAD 2>/dev/null || echo "")
if [[ "$current_branch" == "main" ]]; then
  echo "ERROR: Direct commits to main are not allowed. Create a branch and open a PR." >&2
  exit 1
fi

# Run editorconfig-checker (download once to tmp/, reuse cached binary)
EC_VERSION="v4.1.0"
EC_BINARY="$REPO_ROOT/tmp/editorconfig-checker-$EC_VERSION"
if [[ ! -x "$EC_BINARY" ]]; then
  mkdir -p "$REPO_ROOT/tmp"
  wget -qO- "https://github.com/editorconfig-checker/editorconfig-checker/releases/download/$EC_VERSION/editorconfig-checker-linux-amd64.tar.gz" | tar xz -C "$REPO_ROOT/tmp"
  mv "$REPO_ROOT/tmp/editorconfig-checker" "$EC_BINARY"
  chmod +x "$EC_BINARY"
fi
cd "$REPO_ROOT"
# Run on tracked files only (matches CI behavior, avoids untracked files)
"$EC_BINARY" --format gcc $(git ls-files) || exit 1

