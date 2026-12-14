#!/usr/bin/env bash
# 启动单个服务（本地开发）
# 用法：bash scripts/start-service.sh <名称> <jar 相对路径> [额外参数...]
# 说明：
#   1) Nacos 客户端缓存写 ~/.nacos、Sentinel 日志写 ~/logs/csp，受限环境下会失败，
#      因此把 HOME 重定向到工作区内 .runtime/home
#   2) Sentinel 客户端启用（Dashboard 见 localhost:8858），日志目录显式指定，避免初始化失败
set -euo pipefail

NAME="${1:?用法: start-service.sh <名称> <jar路径> [额外参数...]}"
JAR="${2:?缺少 jar 路径}"
shift 2

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT_DIR/logs" "$ROOT_DIR/logs/sentinel" "$ROOT_DIR/.runtime/home"

# 本地开发统一用 127.0.0.1 注册，避免 DHCP/IP 变化导致网关连到旧地址。
# Docker 部署不走此脚本，仍由容器网络自动选择 IP。
export SPRING_CLOUD_NACOS_DISCOVERY_IP="${SPRING_CLOUD_NACOS_DISCOVERY_IP:-127.0.0.1}"

exec env HOME="$ROOT_DIR/.runtime/home" \
  java \
  -Duser.home="$ROOT_DIR/.runtime/home" \
  -Dcsp.sentinel.log.dir="$ROOT_DIR/logs/sentinel" \
  -Dcsp.sentinel.dashboard.server=localhost:8858 \
  -jar "$ROOT_DIR/$JAR" "$@"
