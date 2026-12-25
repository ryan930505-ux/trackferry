# Sourced by deploy.sh and build-windows-client.sh: one way to reach a machine over SSH.
# Never prompts, gives up instead of hanging, and only talks to a host whose key is known.
ssh_opts=(-o BatchMode=yes -o StrictHostKeyChecking=yes -o ConnectTimeout=10 -o ServerAliveInterval=15 -o ServerAliveCountMax=8)

# reach <ssh alias> [expected hostname]: the machine answers, and is the one meant.
reach() {
  local name
  [[ "$1" =~ ^[A-Za-z0-9._-]+$ && "$1" != -* ]] || { echo "ssh 别名无效：$1" >&2; return 1; }
  name="$(ssh -n "${ssh_opts[@]}" "$1" hostname)" || {
    echo "连不上 ${1}。不在同一局域网时先看 VPN / Tailscale 是否连着；地址和端口用 ssh -G $1 核对" >&2
    return 1
  }
  name="${name//$'\r'/}"
  [ -z "${2:-}" ] || [ "$name" = "$2" ] || { echo "$1 连到的是 ${name}，不是 ${2}，已停止" >&2; return 1; }
  echo "$1 → $name"
}
