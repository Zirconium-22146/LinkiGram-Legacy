#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$here/tdesktop/out/bin/Telegram" \
	-workdir "$HOME/.local/share/LinkiGram Desktop" -many "$@"
