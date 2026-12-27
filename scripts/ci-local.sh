#!/usr/bin/env bash
# 一期本地 Docker 质量门禁（不依赖云服务器、不做部署）
# 用法：
#   bash scripts/ci-local.sh
#   bash scripts/ci-local.sh --with-write   # 追加写链路冒烟（会创建/清理测试凭证）
#   bash scripts/ci-local.sh --no-smoke     # 只编译 + 单测 + 文档
set -euo pipefail
cd "$(dirname "$0")/.."

WITH_WRITE=0
SKIP_SMOKE=0
for arg in "$@"; do
  case "$arg" in
    --with-write) WITH_WRITE=1 ;;
    --no-smoke) SKIP_SMOKE=1 ;;
    *) echo "未知参数: $arg"; exit 2 ;;
  esac
done

echo "== 1/4 单测（hakira-common）+ 编译 =="
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-common test
mvn -q -Dmaven.repo.local=.m2repo -DskipTests clean package
# PHASE3-02 B0 + PHASE3-03 B1：纳入 flink/spark/quant 单测
# （normalizer/watermark/ledger/sink/checksum/quality/BigDataQuery + B1 risk + B2 market 规则/桶/阈值/公告/序列化/ops）
python3 -m py_compile scripts/realtime_ops.py scripts/market_ops.py scripts/b3_ops.py scripts/research_ops.py scripts/docker-healthcheck.py
if [ -x data-collector/.venv/bin/python ]; then
  (cd data-collector && PYTHONPATH=. .venv/bin/python -m unittest discover -s tests -q)
fi
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-spark,hakira-ledger-quant,hakira-ledger-trade test
echo "BUILD/TEST OK"

echo "== 2/4 文档校验 =="
bash scripts/doc-lint.sh

echo "== 3/4 只读冒烟 =="
if [ "$SKIP_SMOKE" -eq 1 ]; then
  echo "SKIP (--no-smoke)"
else
  python3 scripts/smoke_accounting.py
  if [ "$WITH_WRITE" -eq 1 ]; then
    echo "== 4/4 写链路冒烟 =="
    python3 scripts/smoke_accounting_write.py
  else
    echo "== 4/4 写链路冒烟 SKIP（加 --with-write 开启） =="
  fi
fi

echo "CI LOCAL PASSED"