#!/usr/bin/env bash
# 唯一的验证入口：按内容判断哪些检查还没对现在的代码跑过，只跑那些。
# 开发完、推送前（钩子）、准备发版、发版都走这里，同样的内容不会测第二遍。
#
#   scripts/verify.sh            跑还没验证过的
#   scripts/verify.sh --list     只看每项的状态，不跑
#   scripts/verify.sh --force    强制重跑
#   scripts/verify.sh go web     只管这几项
#   scripts/verify.sh --accept-ui  界面是有意改的：把所有界面基准一次更新到现在的样子
set -uo pipefail
# verify.py 每项开一个独立进程组，加载下面的命令；兼容系统 Bash 3.2。
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  cd "$(dirname "$0")/.." || exit 1
  unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_COMMON_DIR

  if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
    for j in /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17; do [ ! -x "$j/bin/java" ] || { export JAVA_HOME="$j"; break; }; done
  fi
  [ -n "${ANDROID_HOME:-}" ] || [ ! -d "$HOME/Library/Android/sdk" ] || export ANDROID_HOME="$HOME/Library/Android/sdk"
  export DOTNET_ROLL_FORWARD="${DOTNET_ROLL_FORWARD:-Major}" # 工程面向 .NET 8，只装了更新的也能测
  exec python3 -B scripts/verify.py "$@"
fi

npm_ready() (
  cd web || exit 1
  stamp=node_modules/.trackferry-package-lock.json
  cmp -s package-lock.json "$stamp" && exit 0
  npm ci --no-audit --no-fund && cp package-lock.json "$stamp"
)

run() {
  case $1 in
    accept) npm_ready && accept_ui ;;
    go)
      # go:embed 需要 dist 才能编译，后端测试不检查网页内容。
      if [ -z "$(find internal/webui/dist -type f -print -quit 2>/dev/null)" ]; then
        npm_ready && (cd web && npm run build) || return 1
      fi
      bad="$(gofmt -l cmd internal funding scripts)" && [ -z "$bad" ] || { echo "没有 gofmt：$bad"; return 1; }
      go vet ./... && go test -race ./... ;;
    web) npm_ready && (cd web && npm test && npm run build) ;;
    page) npm_ready && node design/parity/parity.mjs all "${@:2}" && node design/parity/local-player/check.mjs && (cd web && npm run test:browser) ;;
    design) python3 -B design/parity/check_generated.py && python3 -B design/parity/check_list_rules.py && node design/parity/literals.mjs ;;
    native) bash scripts/check-native.sh ;;
    android) (cd android-native && ./gradlew -q testDebugUnitTest) ;;
    tv) (cd android-tv && ./gradlew -q testDebugUnitTest) ;;
    windows) dotnet test windows-native/tests/TrackFerry.Desktop.Tests -p:NuGetAudit=false --nologo ;;
    ha) bash scripts/check-homeassistant.sh ;;
  esac
}

accept_ui() {
  { node design/parity/parity.mjs all --write && python3 design/generate.py && node design/parity/local-player/check.mjs shots --write; } || exit 1
  echo "变了的基准（逐张看过，确认是这次想要的样子）："
  git status --short -- design android-native/app/src/main/java/com/trackferry/nativeapp/design windows-native/src/TrackFerry.Desktop/Design
  echo "接着跑 scripts/verify.sh；安卓的 SpecParityTest 会指出原生端要跟的地方"
}
