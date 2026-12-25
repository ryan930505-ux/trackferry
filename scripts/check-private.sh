#!/usr/bin/env bash
# 拦住家里的地址、域名、机器名这类私有信息。要拦的词写在 .private/denylist.txt，一行一个，
# 按原文匹配；清单本身也是私有的，所以不在仓库里，没有这份文件就不检查。
#
#   scripts/check-private.sh            查整个仓库现有内容
#   scripts/check-private.sh --staged   只查这次提交新增的行
#   scripts/check-private.sh <文件>      查一个文件，如提交说明
set -euo pipefail
root="$(git rev-parse --show-toplevel)"
common="$(cd "$(git rev-parse --git-common-dir)" && pwd)"
words=
for f in "$root/.private/denylist.txt" "$(dirname "$common")/.private/denylist.txt"; do [ ! -f "$f" ] || { words="$f"; break; }; done
[ -n "$words" ] || exit 0
list="$(grep -v -e '^#' -e '^[[:space:]]*$' "$words" || true)"
[ -n "$list" ] || exit 0
case "${1:-}" in
  '') hits="$(git -C "$root" grep -nIF -e "$list" || true)" ;;
  --staged) hits="$(git diff --cached -U0 --no-color --diff-filter=ACMR | grep -a '^+' | grep -aF -e "$list" || true)" ;;
  *) hits="$(grep -nF -e "$list" -- "$1" || true)" ;;
esac
[ -z "$hits" ] || { printf '✗ 有私有信息，不能进仓库：\n%s\n' "$(cut -c1-200 <<< "$hits" | head -20)" >&2; exit 1; }
