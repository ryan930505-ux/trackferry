#!/usr/bin/env bash
# Test the Home Assistant integration against a real Home Assistant core and a pretend TrackFerry.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
# 每个工作树用自己的环境：几个会话同时跑时不会把共享环境里的包元数据装坏。
stamp=$(printf '%s' "$root" | cksum | awk '{print $1}')
env=${TRACKFERRY_HA_VENV:-${TMPDIR:-/tmp}/trackferry-homeassistant-$stamp}
if [ -x "$env/bin/python" ] && ! "$env/bin/python" -c 'import homeassistant, pytest_homeassistant_custom_component, btsocket, habluetooth' >/dev/null 2>&1; then
  rm -rf "$env"
fi
[ -x "$env/bin/python" ] || uv venv -q --python 3.14 "$env"
# habluetooth 不在 Home Assistant 的核心依赖里，不写版本会装成最新的，和测试插件对不上。
# 升级测试插件时，照 homeassistant/components/bluetooth/manifest.json 里的版本一起改。
uv pip install -q --python "$env/bin/python" 'pytest-homeassistant-custom-component==0.13.375' 'habluetooth==7.1.2'
# The card is one module with no build step: at least it has to parse.
node --check "$root/custom_components/trackferry/www/trackferry-card.js"
cd "$root/tests/homeassistant"
# Home Assistant has to be imported before the test package.
PYTHONDONTWRITEBYTECODE=1 exec "$env/bin/python" -c \
  'import sys, homeassistant, pytest; sys.exit(pytest.main(["-q", "-p", "no:cacheprovider", ".", *sys.argv[1:]]))' "$@"
