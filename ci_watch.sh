#!/bin/bash
# CI 状态即时监视 —— 一有结论立刻退出，不再干等固定时长。
#
# 用途：发布后盯 GitHub Actions，失败/成功都在几十秒内报出来，
# 而不是像原来那样 sleep 520 再查一次（CI 3 分钟跑完也要等满 8 分钟）。
#
# 用法：
#   ./ci_watch.sh              # 盯最新一次 run，最多等 15 分钟
#   ./ci_watch.sh v1.61.1      # 盯指定 tag 的 run
#
# 退出码：0=success  1=failure/cancelled  2=超时
# 输出：每次状态变化打印一行，最终打印结论。

set -u
REPO_DIR="/vol1/@appdata/trim.hermes/workspace/etkn-mobile"
cd "$REPO_DIR" || exit 2

TOKEN=$(cat /tmp/ghtok 2>/dev/null)
if [ -z "${TOKEN:-}" ]; then
    TOKEN=$(python3 -c "
import subprocess,re
u=subprocess.run(['git','remote','get-url','origin'],capture_output=True,text=True).stdout.strip()
m=re.match(r'https://([^@]+)@github\.com', u)
print(m.group(1) if m else '')")
    [ -n "$TOKEN" ] && echo "$TOKEN" > /tmp/ghtok
fi

export HTTPS_PROXY=http://192.168.6.88:7893 HTTP_PROXY=http://192.168.6.88:7893

BRANCH_FILTER="${1:-}"
INTERVAL=20
MAX_TRIES=45        # 45 × 20s = 15 分钟

prev=""
for i in $(seq 1 $MAX_TRIES); do
    JSON=$(curl -s --proxy $HTTPS_PROXY -H "Authorization: Bearer $TOKEN" \
        "https://api.github.com/repos/xueyan12345/etkn-mobile/actions/runs?per_page=5")

    LINE=$(echo "$JSON" | BRANCH_FILTER="$BRANCH_FILTER" python3 -c "
import sys, json, os
want = os.environ.get('BRANCH_FILTER','').strip()
try:
    d = json.load(sys.stdin)
except Exception:
    print('ERR|||'); raise SystemExit
if 'message' in d:
    print('ERR|' + d['message'][:60]); raise SystemExit
runs = d.get('workflow_runs', [])
if want:
    runs = [r for r in runs if r.get('head_branch') == want]
if not runs:
    print('NONE|||'); raise SystemExit
r = runs[0]
print(f\"{r['head_branch']}|{r['status']}|{r.get('conclusion') or ''}\")
")

    case "$LINE" in
        ERR*)
            sleep $INTERVAL; continue ;;
        NONE*)
            sleep $INTERVAL; continue ;;
    esac

    BRANCH=$(echo "$LINE" | cut -d'|' -f1)
    STATUS=$(echo "$LINE" | cut -d'|' -f2)
    CONCL=$(echo "$LINE" | cut -d'|' -f3)

    # 静默：中间状态不打印，只在最终结论时输出（省 token）

    if [ "$STATUS" = "completed" ]; then
        if [ "$CONCL" = "success" ]; then
            echo "RESULT=success branch=$BRANCH"
            exit 0
        else
            echo "RESULT=$CONCL branch=$BRANCH"
            exit 1
        fi
    fi

    sleep $INTERVAL
done

echo "RESULT=timeout"
exit 2
