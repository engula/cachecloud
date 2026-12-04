#!/usr/bin/env bash
# Usage: ai-box <agy|codex> [repo_dir]
set -euo pipefail

TOOL="${1:?Usage: ai-box <agy|codex> [repo_dir]}"
REPO_DIR="$(realpath -e "${2:-$PWD}")"

case "$TOOL" in
  agy)   CLI_CMD=(agy --dangerously-skip-permissions --remote-control) ;;
  codex) CLI_CMD=(codex --yolo) ;;
  bash)  export debian_chroot="ai-box"; CLI_CMD=(/bin/bash) ;;
  *)     echo "Error: unsupported tool '$TOOL' (expected: agy | codex | bash)" >&2; exit 1 ;;
esac

# Strip host credentials and Zellij IPC variables from inherited environment
export PATH="$HOME/.local/bin:$PATH"
unset SSH_AUTH_SOCK SSH_AGENT_PID GPG_AGENT_INFO GIT_ASKPASS SSH_ASKPASS \
      GITHUB_TOKEN GH_TOKEN ZELLIJ ZELLIJ_SESSION_NAME ZELLIJ_PANE_ID

# Disable commit signing/auto-gc and block all remote git push URLs
export GIT_CONFIG_PARAMETERS="'commit.gpgsign=false' 'gc.auto=0' 'url.blocked://.pushInsteadOf=git@' 'url.blocked://.pushInsteadOf=https://' 'url.blocked://.pushInsteadOf=http://' 'url.blocked://.pushInsteadOf=ssh://'"

exec bwrap \
  --ro-bind / / \
  --dev /dev \
  --proc /proc \
  --tmpfs /tmp \
  --tmpfs /run/user \
  --tmpfs "$HOME" \
  --ro-bind-try "$HOME/.local" "$HOME/.local" \
  --ro-bind-try "$HOME/.gitconfig" "$HOME/.gitconfig" \
  --bind-try "$HOME/.gemini" "$HOME/.gemini" \
  --bind-try "$HOME/.codex" "$HOME/.codex" \
  --bind "$REPO_DIR" "$REPO_DIR" \
  --chdir "$REPO_DIR" \
  --unshare-pid \
  --die-with-parent \
  "${CLI_CMD[@]}"

