#!/usr/bin/env bash
# Link kuul's git hooks into .git/hooks (opt-in, per clone).
set -eu
root="$(git rev-parse --show-toplevel)"
hooks="$(git rev-parse --git-path hooks)"
mkdir -p "$hooks"
ln -sf "$root/scripts/pre-commit" "$hooks/pre-commit"
echo "installed: $hooks/pre-commit -> scripts/pre-commit"
