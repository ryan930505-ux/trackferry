#!/usr/bin/env bash
# Builds the Windows installer on a Windows machine over SSH; called by scripts/publish.sh.
#
#   scripts/build-windows-client.sh               builds into dist/
#   scripts/build-windows-client.sh --trial <目录>  试编：安装包放进指定目录，不碰 dist/
#   scripts/build-windows-client.sh --check       只检查构建机连得上、工具齐全
#
# The machine is named in .private/windows-build.env (never in Git):
#   TRACKFERRY_WIN_HOST=<ssh 别名>  TRACKFERRY_WIN_ROOT=<盘符:/目录>
#   TRACKFERRY_WIN_RUST=<盘符:/目录>   可选：rustup 装在别处时，含 .cargo 和 .rustup 的目录
#   TRACKFERRY_WIN_NAME=<主机名>               可选：别名连到别的机器时停下
set -euo pipefail
cd "$(dirname "$0")/.."
. scripts/remote.sh
mode="${1:-}" out=dist
case "$mode" in
  '' | --check) ;;
  --trial) out="${2:?--trial 后面写上放安装包的目录}" ;;
  *) echo "用法：scripts/build-windows-client.sh [--check | --trial <目录>]" >&2; exit 2 ;;
esac

[ ! -f .private/windows-build.env ] || . .private/windows-build.env
host="${TRACKFERRY_WIN_HOST:?在 .private/windows-build.env 里写上 TRACKFERRY_WIN_HOST（Windows 构建机的 ssh 别名）}"
root="${TRACKFERRY_WIN_ROOT:?在 .private/windows-build.env 里写上 TRACKFERRY_WIN_ROOT（构建机上的工作目录，如 D:/tf-build）}"
[[ "$root" =~ ^[A-Za-z]:/([A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+$ ]] || { echo "Windows 构建目录无效" >&2; exit 1; }
rust="${TRACKFERRY_WIN_RUST:-}"
[ -z "$rust" ] || [[ "$rust" =~ ^[A-Za-z]:/([A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+$ ]] || { echo "Windows Rust 目录无效" >&2; exit 1; }
version="$(tr -d '[:space:]' < VERSION)"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 1

# remote runs PowerShell there. -EncodedCommand，免得 $ 被外层 shell 展开。
remote() {
  ssh -n "${ssh_opts[@]}" "$host" "powershell -NoProfile -ExecutionPolicy Bypass -EncodedCommand $(printf '%s' "\$ProgressPreference='SilentlyContinue'; $1" | iconv -t UTF-16LE | base64 | tr -d '\n')"
}
reach "$host" "${TRACKFERRY_WIN_NAME:-}"
# ssh 登录不读用户配置：把 rustup 的 cargo 放到前面。
path=
[ -z "$rust" ] || path="\$env:Path='$rust/.cargo/bin;'+\$env:Path; \$env:RUSTUP_HOME='$rust/.rustup'; "
remote "$path\$bad=0
if (-not (Test-Path '$root')) { 'missing: $root'; \$bad=1 }
foreach (\$c in 'cargo','dotnet','tar') { if (-not (Get-Command \$c -ErrorAction SilentlyContinue)) { \"missing: \$c\"; \$bad=1 } }
if (-not (dotnet --list-sdks | Select-String '^8\.')) { 'missing: .NET 8 SDK'; \$bad=1 }
\$free=(Get-PSDrive '${root%%:*}').Free; if (\$free -lt 5GB) { 'less than 5 GB free on ${root%%:*}:'; \$bad=1 }
exit \$bad" || { echo "Windows 构建机还不能构建，见上" >&2; exit 1; }
[ "$mode" != --check ] || { echo "  ✓ Windows 构建机可用"; exit; }
local_stage="$(mktemp -d "${TMPDIR:-/tmp}/trackferry-setup.XXXXXX")"
trap 'rm -f "$local_stage/source.tar.gz" "$local_stage/setup.exe"; rmdir "$local_stage"' EXIT
remote_stage="$root/$(basename "$local_stage")"
asset="trackferry-windows-$version-x64-setup.exe"

git ls-files -z --cached --others --exclude-standard -- VERSION internal/names/t2s.txt internal/update/release-public-key.txt \
  native-core/Cargo.lock native-core/Cargo.toml native-core/crates native-core/include native-core/testdata windows-native/src windows-native/installer windows-native/contract |
  perl -0ne 'chomp; print "$_\0" if -e' |  # 工作区里删了还没提交的文件不打包
  COPYFILE_DISABLE=1 tar --no-xattrs --null -czf "$local_stage/source.tar.gz" -T -
remote "New-Item -ItemType Directory -Path '$remote_stage' | Out-Null"
echo "构建目录 $host:${remote_stage}（成功后删除，失败时留着排查）"
scp -q "${ssh_opts[@]}" "$local_stage/source.tar.gz" "$host:$remote_stage/"
remote "tar -xzf '$remote_stage/source.tar.gz' -C '$remote_stage'; exit \$LASTEXITCODE"
remote "$path& '$remote_stage/windows-native/installer/build.ps1' -ToolchainRoot '$root'; exit \$LASTEXITCODE"
scp -q "${ssh_opts[@]}" "$host:$remote_stage/$asset" "$local_stage/setup.exe"
mkdir -p "$out"
install -m 644 "$local_stage/setup.exe" "$out/$asset"
shasum -a 256 "$out/$asset"
# 只删这次自己建的目录；删不掉不影响已经拿到的安装包。
remote "cmd /c rmdir /s /q '$(tr / '\\' <<< "$remote_stage")'; if (Test-Path '$remote_stage') { exit 1 }" ||
  echo "  构建目录没删干净：$host:$remote_stage" >&2
