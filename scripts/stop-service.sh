#!/usr/bin/env bash
# 按端口停止服务（只杀监听进程，避免误杀连接该端口的客户端，例如网关到 trade 的连接）
# 用法：bash scripts/stop-service.sh 9000 9010 9020 9030 9040
set -euo pipefail
for port in "$@"; do
  PIDS=$(lsof -ti tcp:"$port" -sTCP:LISTEN 2>/dev/null || true)
  if [ -n "$PIDS" ]; then
    kill $PIDS 2>/dev/null || true
    echo "stopped $port: $PIDS"
  else
    echo "port $port: no listener"
  fi
done
