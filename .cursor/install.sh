#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repo_root}"

ensure_mise() {
  if command -v mise >/dev/null 2>&1; then
    return 0
  fi

  if ! command -v curl >/dev/null 2>&1; then
    echo "Error: curl is required to install mise but was not found on PATH." >&2
    exit 1
  fi

  echo "Installing mise..."
  # mise.run bundles SHA-256 checksums for the pinned release it installs.
  curl -fsSL https://mise.run | sh
  export PATH="${HOME}/.local/bin:${PATH}"
}

ensure_mise_activate_in_shell() {
  local marker='# cursor-cloud: mise activate'
  if [[ -f "${HOME}/.bashrc" ]] && grep -qF "${marker}" "${HOME}/.bashrc" 2>/dev/null; then
    return 0
  fi

  if ! cat >>"${HOME}/.bashrc" 2>/dev/null <<'EOF'
# cursor-cloud: mise activate
case ":$PATH:" in
  *:"${HOME}/.local/bin":*) ;;
  *) export PATH="${HOME}/.local/bin:${PATH}" ;;
esac
eval "$(mise activate bash)"
EOF
  then
    echo "Warning: could not append mise hook to ${HOME}/.bashrc (read-only HOME?)." >&2
  fi
}

ensure_mise
export PATH="${HOME}/.local/bin:${PATH}"
eval "$(mise activate bash)"

# APM has no Java dependency; install it before mise-managed Java so a transient
# Java download failure does not block agent tooling setup. The Gradle MCP plugin
# downloads its own release JAR lazily when the MCP server starts.
bash "${repo_root}/.github/scripts/install-apm.sh"
"${HOME}/.local/bin/apm" install --frozen

mise run cloud:install
ensure_mise_activate_in_shell
