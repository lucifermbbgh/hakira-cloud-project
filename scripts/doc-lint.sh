#!/usr/bin/env bash
# 文档规范校验：后端四类目录、前端三件套、文件名、头部、编号、链接、SQL 登记、INDEX 覆盖
# 用法：bash scripts/doc-lint.sh
set -uo pipefail
cd "$(dirname "$0")/.."

errors=0
warnings=0
err() { echo "ERROR: $*"; errors=$((errors+1)); }
warn() { echo "WARN:  $*"; warnings=$((warnings+1)); }

# 1) 后端四类目录与前端工程目录必须存在
for d in docs/requirements docs/design docs/detailed-design docs/test docs/conventions \
         docs/design/phase1 docs/design/phase2 docs/detailed-design/phase1 docs/detailed-design/phase2 \
         docs/test/phase1 docs/test/phase2 \
         docs/frontend/design docs/frontend/detailed-design docs/frontend/test; do
  [ -d "$d" ] || err "缺少目录: $d"
done

# 2) 阶段文件名、目录归属、头部
for phase in phase1 phase2; do
  for pair in "design:DESIGN" "detailed-design:DETAILED-DESIGN" "test:TEST-REPORT"; do
    dir="${pair%%:*}"; type="${pair##*:}"
    for f in docs/$dir/$phase/PHASE*.md; do
      [ -e "$f" ] || continue
      base=$(basename "$f")
      case "$base" in
        PHASE[12]-[0-9][0-9]-*-"$type".md) ;;
        *) err "文件名/类型不符: $dir/$phase/$base" ;;
      esac
      grep -q '\*\*阶段：\*\*' "$f" || err "缺少阶段头: $dir/$phase/$base"
      grep -q '\*\*状态：\*\*' "$f" || err "缺少状态头: $dir/$phase/$base"
    done
  done
done

for pair in "design:DESIGN" "detailed-design:DETAILED-DESIGN" "test:TEST-REPORT"; do
  dir="${pair%%:*}"; type="${pair##*:}"
  for f in docs/frontend/$dir/FE-*.md; do
    [ -e "$f" ] || continue
    base=$(basename "$f")
    case "$base" in
      FE-[0-4]-*-"$type".md) ;;
      *) err "前端文件名/类型不符: frontend/$dir/$base" ;;
    esac
    grep -q '\*\*阶段：\*\*' "$f" || err "缺少前端阶段头: frontend/$dir/$base"
    grep -q '\*\*状态：\*\*' "$f" || err "缺少状态头: frontend/$dir/$base"
  done
done

# 3) 阶段文件不得散落在 docs/ 根目录
for f in docs/PHASE-*.md docs/PHASE1-*.md docs/PHASE2-*.md docs/FE-*.md; do [ -e "$f" ] && err "阶段文件应在 design/detailed-design/test: $f"; done
for kind in design detailed-design test; do
  for f in docs/$kind/PHASE*.md; do [ -e "$f" ] && err "阶段文件应在 $kind/phase1|phase2: $f"; done
done

# 4) 核心文档必须有版本头
for f in docs/INDEX.md docs/design/ARCHITECTURE.md docs/design/API-DOCUMENT.md \
         docs/requirements/ROADMAP.md docs/requirements/QUANT-TRADING-ROADMAP.md \
         docs/requirements/PENDING-WORK-CHECKLIST.md docs/requirements/V3-BLOCKCHAIN-QUANT-REQUIREMENTS.md \
         docs/requirements/VISUALIZATION-REQUIREMENTS.md docs/FRONTEND-KICKOFF.md \
         docs/conventions/NAMING-CONVENTIONS.md docs/conventions/DOCUMENTATION-STANDARDS.md \
         docs/conventions/目录约定.md docs/conventions/ENVIRONMENT-STRATEGY.md docs/frontend/README.md; do
  [ -f "$f" ] || { err "核心文档缺失: $f"; continue; }
  grep -q '\*\*版本：\*\*' "$f" || err "缺少版本头: $f"
done

# 5) 遗留编号（排除规范文档、Kimi 交接区）
legacy_patterns=(
  '（路线 P[1-6]）'
  '路线 P[1-6]'
  '^\| *P[0-3] *\|'
  '^\| *S[1-3] *\|'
  '\*\*阶段：\*\* *Phase [0-9]'
)
for pat in "${legacy_patterns[@]}"; do
  hits=$(grep -rnE "$pat" docs --include='*.md' \
    | grep -v 'conventions/DOCUMENTATION-STANDARDS.md' \
    | grep -v 'conventions/NAMING-CONVENTIONS.md' \
    | grep -v 'docs/sessions/' \
    | grep -v 'KIMI-HANDOFF-2026-12-08.md' || true)
  [ -n "$hits" ] && { echo "$hits" | head -10; err "存在遗留编号: $pat"; }
done

f_hits=$(grep -rnE '\bF[0-4]\b' docs --include='*.md' \
  | grep -v 'conventions/DOCUMENTATION-STANDARDS.md' \
  | grep -v 'conventions/NAMING-CONVENTIONS.md' \
  | grep -v 'docs/sessions/' \
  | grep -v 'KIMI-HANDOFF-2026-12-08.md' || true)
[ -n "$f_hits" ] && { echo "$f_hits" | head -10; err "前端阶段应使用 FE-0..FE-4"; }

# 6) 阶段编号唯一性：每个编号 3 份（DESIGN/DETAILED/TEST）
for phase in phase1 phase2; do
  for n in $(find docs/design/$phase docs/detailed-design/$phase docs/test/$phase -name 'PHASE*.md' 2>/dev/null \
    | sed -E 's/.*(PHASE[12]-[0-9]+)-.*/\1/' | sort -u); do
    cnt=$(find docs/design/$phase docs/detailed-design/$phase docs/test/$phase -name "$n-*.md" | wc -l | tr -d ' ')
    [ "$cnt" -ne 3 ] && warn "$n 文档数量为 ${cnt}（期望 3）"
  done
done

for n in $(find docs/frontend/design docs/frontend/detailed-design docs/frontend/test -name 'FE-*.md' 2>/dev/null \
  | sed -E 's/.*FE-([0-4])-.*/\1/' | sort -u); do
  cnt=$(find docs/frontend/design docs/frontend/detailed-design docs/frontend/test -name "FE-$n-*.md" | wc -l | tr -d ' ')
  [ "$cnt" -ne 3 ] && warn "FE-$n 文档数量为 $cnt（期望 3）"
done

# 7) 相对链接（排除 Kimi 交接区）
while IFS= read -r line; do
  file="${line%%:*}"
  link=$(echo "$line" | sed -E 's/.*\]\(([^)#]+\.md)[^)]*\).*/\1/')
  case "$link" in http*|'') continue;; esac
  dir=$(dirname "$file")
  [ -f "$dir/$link" ] || err "死链: $file -> $link"
done < <(grep -rnoE '\]\([^)]+\.md[^)]*\)' docs --include='*.md' \
  | grep -v 'http' | grep -v 'docs/sessions/' | grep -v 'KIMI-HANDOFF-2026-12-08.md')

# 8) file/*.sql 必须登记在 conventions/目录约定.md
for sql in file/*.sql; do
  b=$(basename "$sql")
  grep -q "$b" docs/conventions/目录约定.md || warn "SQL 未登记到目录约定: $b"
done

# 9) INDEX 覆盖（排除 sessions 目录本身）
for f in $(find docs -name '*.md' ! -path 'docs/sessions/*' ! -name 'INDEX.md'); do
  b=$(basename "$f")
  grep -q "$b" docs/INDEX.md || warn "文档未在 INDEX 登记: $f"
done

echo
echo "doc-lint: $errors error(s), $warnings warning(s)"
[ "$errors" -eq 0 ]
