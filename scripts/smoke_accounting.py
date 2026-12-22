#!/usr/bin/env python3
"""会计域只读冒烟回归：登录 + 核心查询/报表/审计/RBAC。"""
import json
import sys
import urllib.parse
import urllib.request

BASE = "http://localhost:9000"
AUTH = "http://localhost:9010"
PERIOD = "202603"


def request(url, token=None, data=None, headers=None):
    req = urllib.request.Request(url, data=data, headers=headers or {})
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read().decode("utf-8"))


def main():
    form = urllib.parse.urlencode({"username": "admin", "password": "admin123"}).encode()
    login = request(AUTH + "/login", data=form,
                    headers={"Content-Type": "application/x-www-form-urlencoded"})
    token = login["data"]["token"]
    failures = []

    def check(name, fn):
        try:
            fn()
            print("PASS", name)
        except Exception as e:
            failures.append(name)
            print("FAIL", name, "->", e)

    def data(path):
        body = request(BASE + path, token)
        assert body.get("resultCode") == 0, body
        return body.get("data")

    def post(path, payload):
        body = request(BASE + path, token, data=json.dumps(payload).encode(),
                       headers={"Content-Type": "application/json"})
        assert body.get("resultCode") == 0, body
        return body.get("data")

    check("subject list", lambda: (_ for _ in ()).throw(AssertionError("empty"))
          if not data("/subject/list") else None)
    check("aux dimensions", lambda: (_ for _ in ()).throw(AssertionError("empty"))
          if not data("/aux/dimensions") else None)
    check("entry search page", lambda: (_ for _ in ()).throw(AssertionError("no page"))
          if "total" not in post("/entry/search", {"page": 1, "size": 2}) else None)
    check("trial balance", lambda: (_ for _ in ()).throw(AssertionError("not balanced"))
          if not data("/closing/trial-balance?period=" + PERIOD)["balanced"] else None)
    check("balance sheet", lambda: (_ for _ in ()).throw(AssertionError("not balanced"))
          if not data("/report/balance-sheet?period=" + PERIOD)["balanced"] else None)
    for report in ("income-statement", "cash-flow"):
        check(report, lambda r=report: data("/report/" + r + "?period=" + PERIOD))
    check("audit stats", lambda: data("/audit/stats"))
    check("rbac me", lambda: (_ for _ in ()).throw(AssertionError("no roles"))
          if not data("/rbac/me")["roles"] else None)
    check("bad debt policy", lambda: (_ for _ in ()).throw(AssertionError("not 4"))
          if len(data("/baddebt/policy")) != 4 else None)
    check("asset page", lambda: data("/asset/page?page=1&size=5"))
    check("audit page", lambda: data("/audit/logs/page?page=1&size=5"))
    check("report templates", lambda: data("/report/templates"))

    def check_export():
        req = urllib.request.Request(
            BASE + "/report/export/income-statement?period=" + PERIOD,
            headers={"Authorization": "Bearer " + token})
        with urllib.request.urlopen(req, timeout=10) as resp:
            assert resp.status == 200
            assert "text/csv" in resp.headers.get("Content-Type", "")

    check("report export", check_export)

    def check_render():
        for report_type in ("balance-sheet", "income-statement", "cash-flow"):
            req = urllib.request.Request(
                BASE + "/report/render/" + report_type + "?period=" + PERIOD,
                headers={"Authorization": "Bearer " + token})
            with urllib.request.urlopen(req, timeout=20) as resp:
                assert resp.status == 200
                assert "spreadsheetml" in resp.headers.get("Content-Type", "")
                assert len(resp.read()) > 10000

    check("report render", check_render)
    check("report coverage", lambda: data("/report/render/coverage?reportType=income-statement&period=" + PERIOD))
    check("report export logs", lambda: data("/report/export/logs?page=1&size=2"))
    check("budget page", lambda: data("/budget/query/page?period=" + PERIOD + "&page=1&size=2"))

    def check_openapi():
        for name in ("entry", "task"):
            req = urllib.request.Request(BASE + "/docs/" + name + "/v3/api-docs")
            with urllib.request.urlopen(req, timeout=10) as resp:
                assert resp.status == 200
                doc = json.loads(resp.read().decode("utf-8"))
                assert doc.get("openapi"), name
                assert doc.get("paths"), name

    check("openapi docs", check_openapi)

    def check_task_language():
        req = urllib.request.Request(
            BASE + "/task/reconciliation/runs",
            headers={"Authorization": "Bearer " + token,
                     "Accept-Language": "zh-CN,zh;q=0.9"})
        with urllib.request.urlopen(req, timeout=10) as resp:
            assert resp.status == 200
            body = json.loads(resp.read().decode("utf-8"))
            assert body.get("resultCode") == 0, body

    check("task accept-language", check_task_language)

    def check_reconciliation():
        result = post("/task/reconciliation/run", {})
        assert result.get("ruleCount") == 4, result
        assert "hitCount" in result, result

    check("reconciliation run", check_reconciliation)
    check("market instruments", lambda: data("/market/instruments?page=1&size=2"))
    check("market jobs", lambda: data("/market/jobs?page=1&size=2"))

    def check_portfolio():
        portfolios = data("/trade/portfolio")
        assert portfolios, "no portfolio"
        pid = portfolios[0]["portfolioId"]
        detail = data("/trade/portfolio/" + pid)
        assert detail.get("equity") is not None, detail
        data("/trade/portfolio/" + pid + "/rebalance")
        data("/trade/portfolio/" + pid + "/risk")
        data("/trade/portfolio/" + pid + "/risk-limit")
        data("/trade/risk/alerts?limit=5")

    check("portfolio & risk", check_portfolio)

    def check_chain():
        v = data("/chain/verify")
        assert v.get("chainValid") is True, v
        assert v.get("valid") is True, v
        blocks = data("/chain/blocks?page=1&size=1")
        assert "total" in blocks, blocks
        items = blocks.get("items") or []
        if items:
            detail = data("/chain/blocks/" + str(items[0]["height"]))
            rec = detail["records"][0]
            proof = data("/chain/records/" + rec["recordType"] + "/" + rec["bizKey"])
            assert proof.get("proofValid") is True and proof.get("currentMatches") is True, proof

    check("chain verify & proof", check_chain)

    if failures:
        print("SMOKE FAILED:", ", ".join(failures))
        return 1
    print("SMOKE PASSED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
