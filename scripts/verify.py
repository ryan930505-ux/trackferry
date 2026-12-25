"""verify.sh 的内容快照、通过记录和分组执行。只用 Python 3.9 标准库。"""
import argparse
import fcntl
import hashlib
import os
import signal
import subprocess as sp
import sys
import time
from collections import deque
from contextlib import ExitStack, suppress
from functools import lru_cache
from pathlib import Path

# web 和 page 共用 Go 嵌入的 dist。native 还要跑两个 Gradle 工程和 dotnet。
# 两个 Gradle 工程分开跑。Go 有实时时限，冷启动 Gradle 同跑时会超时。
GROUPS = [('web', 'design', 'android'), ('tv', 'windows', 'ha'), ('go',), ('page',), ('native',)]
SIGNALS = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
DESIGN = 'design :(exclude)design/posters'
CHECKS = {
    'go': ('后端：gofmt、go vet、go test -race', 'go',
           'go.mod go.sum cmd internal funding scripts/*.go docs/openapi-client-v1.yaml native-core/testdata '
           'native-core/crates/tf-core/testdata/go_wire_golden.json'),
    'web': ('网页：单元测试、类型检查、构建', 'node npm', 'web native-core/testdata'),
    # 纯后端改动交给 go 和 native。没有本轮网页产物时由 parity.mjs 构建。
    'page': ('网页实测：设计基准、纯听模式、流转连线、文件夹', 'go node npm', f'web {DESIGN} cmd/demo'),
    'design': ('各端一致：令牌、列表规则、写死数值', 'node',
               f'{DESIGN} web/src internal android-native/app/src android-tv/app/src windows-native/src native-core/crates'),
    'native': ('跨端契约：Go、Rust、JNI、P/Invoke', 'go node rustc cargo java dotnet',
               'go.mod internal native-core web/package.json web/src web/tests docs/openapi-client-v1.yaml '
               'VERSION android-native android-tv windows-native scripts/check-native.py scripts/check-native.sh'),
    'android': ('安卓手机单元测试', 'java', f'VERSION android-native native-core {DESIGN}'),
    'tv': ('电视单元测试', 'java', f'VERSION android-tv native-core/testdata {DESIGN}'),
    'windows': ('Windows 单元测试', 'dotnet', 'windows-native native-core/testdata'),
    'ha': ('Home Assistant 集成', 'uv node', 'custom_components tests/homeassistant scripts/check-homeassistant.sh'),
}
ENV = {
    'go': 'UPDATE_GOLDEN', 'node': 'NODE_OPTIONS NODE_ENV', 'npm': 'npm_config_omit',
    'java': 'ANDROID_HOME ANDROID_SDK_ROOT JAVA_HOME', 'dotnet': 'DOTNET_ROLL_FORWARD',
    'cargo': 'RUSTFLAGS CARGO_BUILD_TARGET', 'uv': 'TRACKFERRY_HA_VENV',
    'page': 'FLOW_DIST PLAYWRIGHT_BROWSERS_PATH TRACKFERRY_UI_PREVIEW',
}


def git(*args):
    return sp.check_output(['git', *args])


@lru_cache(None)
def version(tool):
    cmd = [tool, '--version']
    if tool == 'go':
        cmd = ['go', 'env', 'GOVERSION', 'GOOS', 'GOARCH', 'CGO_ENABLED', 'GOFLAGS']
    if tool == 'java':
        home = os.getenv('JAVA_HOME')
        cmd = [os.path.join(home, 'bin/java') if home else 'java', '-version']
    try:
        return sp.check_output(cmd, stderr=sp.STDOUT, cwd='native-core' if tool in ('rustc', 'cargo') else '.')
    except (OSError, sp.CalledProcessError):
        return b'unavailable'  # --list 也能在工具链不齐的机器上用


def key(name):
    _, tools, paths = CHECKS[name]
    h = hashlib.sha256()
    h.update(repr((sys.version, os.uname().sysname, os.uname().machine)).encode())
    for tool in tools.split():
        h.update(version(tool))
    for item in [name, *tools.split()]:
        for var in ENV.get(item, '').split():
            h.update(repr((var, os.getenv(var))).encode())

    # Git 只选路径，直接读工作区（含未跟踪文件），不碰暂存区。删除和改执行位也算变更。
    files = git('ls-files', '-z', '--cached', '--others', '--exclude-standard', '--',
                'scripts/verify.sh', 'scripts/verify.py', *paths.split()).split(b'\0')[:-1]
    extra = []
    for project in ('android-native', 'android-tv'):
        if project not in paths.split():
            continue
        local = Path(project, 'local.properties')
        extra.append(local)
        sdk = os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
        if local.exists():
            for line in local.read_text().splitlines():
                if line.startswith('sdk.dir='):
                    sdk = line.partition('=')[2].strip()
        if sdk:
            extra.append(Path(sdk, 'platforms/android-36/source.properties'))
    for path in sorted(set(files + list(map(os.fsencode, extra)))):
        try:
            with open(path, 'rb') as f:
                digest = hashlib.sha256(f.read()).digest()
                mode = os.fstat(f.fileno()).st_mode & 0o111
        except FileNotFoundError:
            continue
        h.update(path + b'\0' + bytes([mode]) + digest)
    # Vite 本机配置只取文件元数据，不读取 .env 的值。
    if 'npm' in tools:
        for p in sorted(Path('web').glob('.env*')):
            st = p.stat()
            h.update(repr((p.name, st.st_ino, st.st_ctime_ns)).encode())
    return h.hexdigest()


def record(marker, passed=True):
    # 空文件创建即原子发布。对同项的写入和清理加锁，避免并发排序时文件消失。
    with (marker.parent / 'records.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if not passed:
            marker.unlink(missing_ok=True)
            return
        marker.touch()
        records = list(marker.parent.glob('*.ok'))
        for old in sorted(records, key=lambda p: p.stat().st_mtime_ns, reverse=True)[32:]:
            old.unlink()


def interrupted(signum, _frame):
    raise SystemExit(128 + signum)


def stop(children):
    if not children:
        return
    for sig in SIGNALS:
        signal.signal(sig, signal.SIG_IGN)
    # 两个网页基准会用 detached 启动 go run，发信号前先找到它们另开的进程组。
    groups = {p.pid for p in children if p.poll() is None}
    if not groups:
        return
    rows = sp.check_output(['ps', '-axo', 'pid=,ppid=,pgid=']).splitlines()
    parents = {pid: (parent, group) for pid, parent, group in (map(int, line.split()) for line in rows)}
    for pid in parents:
        ancestor = pid
        while ancestor > 1 and ancestor in parents and ancestor not in groups:
            ancestor = parents[ancestor][0]
        if ancestor in groups and parents[pid][1] == pid:
            groups.add(parents[pid][1])
    for sig in (signal.SIGTERM, signal.SIGKILL):
        for group in groups:
            # macOS 对只剩待回收进程的组也可能返回 EPERM。
            with suppress(ProcessLookupError, PermissionError):
                os.killpg(group, sig)
        if sig == signal.SIGTERM:
            time.sleep(0.5)
            for p in children:
                p.poll()
    for p in children:
        p.wait()


def dist_key():
    root = Path('internal/webui/dist')
    try:
        if not (root / 'index.html').is_file():
            return None
        h = hashlib.sha256()
        for path in sorted(root.rglob('*')):
            if path.is_symlink():
                return None
            if path.is_file():
                h.update(os.fsencode(path) + b'\0' + hashlib.sha256(path.read_bytes()).digest())
        return h.digest()
    except OSError:
        return None


def run_group(names, logs, *, reuse_web=False):
    jobs = {}
    try:
        for name in names:
            path = logs / (name + '.log')
            cmd = ['bash', '-c', 'source scripts/verify.sh && run "$@"', 'verify', name]
            if name == 'page' and reuse_web:
                cmd.append('--no-build')
            with path.open('wb') as log:
                output = None if name == 'accept' else log
                start = time.monotonic()
                proc = sp.Popen(cmd, stdin=sp.DEVNULL, stdout=output, stderr=sp.STDOUT, start_new_session=True)
                jobs[name] = proc, path, start
        while jobs:
            for name, (proc, path, start) in list(jobs.items()):
                if proc.poll() is not None:
                    del jobs[name]
                    yield name, proc.returncode, path, round(time.monotonic() - start)
            if jobs:
                time.sleep(0.1)
    finally:
        stop([job[0] for job in jobs.values()])


def verify(args, logs, cache):
    if args.accept_ui:
        return int(any(rc for _, rc, _, _ in run_group(['accept'], logs)))
    selected = dict.fromkeys(args.names or CHECKS)
    external = {'page'} if os.getenv('FLOW_DIST') or os.getenv('TRACKFERRY_UI_PREVIEW') else set()
    failed = []
    built = None
    for group in (selected,) if args.list else GROUPS:
        # 等前一组结束再取快照，避免跳过或撤销别的版本的记录。
        version.cache_clear()
        pending = {}
        for name in group:
            if name not in selected:
                continue
            marker = cache / name / (key(name) + '.ok')
            if not args.force and name not in external and marker.is_file():
                print(f'  ✓ {name}  {CHECKS[name][0]}（内容没变，已测过）')
            elif args.list:
                print(f'  · {name}  {CHECKS[name][0]}（要跑）')
            else:
                pending[name] = marker
        if not pending:
            continue
        print('  验证中：' + '、'.join(pending), flush=True)
        for marker in pending.values():
            marker.parent.mkdir(exist_ok=True)
            if args.force:
                record(marker, passed=False)
        # 跨工作树的通过记录不能证明本机有产物。只复用本轮实跑且输入、输出都没变的构建。
        reuse = 'page' in pending and built is not None and built == (key('web'), dist_key())
        for name, rc, path, elapsed in run_group(pending, logs, reuse_web=reuse):
            version.cache_clear()
            label = f'{name}  {CHECKS[name][0]}'
            if rc:
                print(f'  ✗ {label}，日志末尾：')
                with path.open(errors='replace') as log:
                    for line in deque(log, 40):
                        print('    ' + line.rstrip())
                print(f'    完整日志：{path}', flush=True)
            elif key(name) != pending[name].stem:
                print(f'  ! {name}  通过，但测试期间文件又变了，需要再跑', flush=True)
            else:
                if name == 'web' and (digest := dist_key()) is not None:
                    built = (pending[name].stem, digest)
                if name not in external:
                    record(pending[name])
                print(f'  ✓ {label}（{elapsed} 秒）', flush=True)
                continue
            record(pending[name], passed=False)
            failed.append(name)
    if failed:
        print('没有通过：' + ' '.join(failed), file=sys.stderr)
    return int(bool(failed))


def main():
    parser = argparse.ArgumentParser(prog='scripts/verify.sh', allow_abbrev=False)
    for flag in ('--list', '--force', '--accept-ui'):
        parser.add_argument(flag, action='store_true')
    parser.add_argument('names', nargs='*')
    args = parser.parse_intermixed_args()
    for name in args.names:
        if name not in CHECKS and not args.accept_ui:
            parser.error(f'没有这项检查：{name}（有 {" ".join(CHECKS)}）')
    logs = Path(os.fsdecode(git('rev-parse', '--absolute-git-dir').rstrip())) / 'trackferry-verify'
    cache = Path(os.fsdecode(git('rev-parse', '--git-common-dir').rstrip())).resolve() / 'trackferry-checks'
    if args.list and not args.accept_ui:
        return verify(args, logs, cache)
    logs.mkdir(exist_ok=True)
    cache.mkdir(exist_ok=True)
    # 同一工作树独占日志和构建目录。跨树只串行重项、演示端口和共享的 HA 环境。
    with ExitStack() as stack:
        locks = [logs / 'run.lock']
        if args.accept_ui or not args.names or {'go', 'page', 'native', 'ha'}.intersection(args.names):
            locks.append(cache / 'run.lock')
        for path in locks:
            lock = stack.enter_context(path.open('a'))
            fcntl.flock(lock, fcntl.LOCK_EX)
        return verify(args, logs, cache)


if __name__ == '__main__':
    for sig in SIGNALS:
        signal.signal(sig, interrupted)
    sys.exit(main())
