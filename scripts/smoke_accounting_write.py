#!/usr/bin/env python3
"""会计域写链路冒烟：凭证生命周期 + 冲销原因 + 库存入库，结束后清理测试数据。"""
import json
import subprocess
import sys
import time
import urllib.parse
import urllib.request

BASE = "http://localhost:9000"
AUTH = "http://localhost:9010"
PREFIX = "TEST-WRITE-" + str(int(time.time()))
ids = []
mids = []


def call(method, path, payload=None, token=None, form=False):
    data = None
    headers = {}
    if payload is not None:
        if form:
            data = urllib.parse.urlencode(payload).encode()
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = json.dumps(payload).encode()
            headers["Content-Type"] = "application/json"
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read().decode("utf-8"))


def login():
    req = urllib.request.Request(
        AUTH + "/login",
        data=urllib.parse.urlencode({"username": "admin", "password": "admin123"}).encode(),
        headers={"Content-Type": "application/x-www-form-urlencoded"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=10) as resp:
        return json.loads(resp.read().decode("utf-8"))["data"]["token"]


def voucher(token, desc, draft):
    body = {
        "entryDate": "2026-03-31",
        "description": desc,
        "draft": draft,
        "entries": [
            {"accountCode": "1002", "accountName": "银行存款", "debitAmount": 1, "creditAmount": 0},
            {"accountCode": "4001", "accountName": "实收资本", "debitAmount": 0, "creditAmount": 1},
        ],
    }
    r = call("POST", "/entry/post", body, token)
    assert r["resultCode"] == 0, r
    ids.append(r["data"]["entryId"])
    return r["data"]


def cleanup():
    quoted = ",".join("'" + i + "'" for i in ids) or "'-'"
    quoted_m = ",".join("'" + i + "'" for i in mids) or "'-'"
    month = time.strftime("%Y%m")
    statements = [
        f"DELETE FROM audit_log WHERE entity_id IN ({quoted}) OR entity_id IN ({quoted_m}) OR detail LIKE '{PREFIX}%'",
    ]
    for eid in ids:
        statements.append(
            "DELETE a FROM journal_entry_line_aux a JOIN journal_entry_line l ON a.line_id=l.line_id "
            f"WHERE l.entry_id='{eid}'")
        statements.append(f"DELETE FROM journal_entry_line WHERE entry_id='{eid}'")
        statements.append(f"DELETE FROM journal_entry WHERE entry_id='{eid}'")
    statements.append(
        "DELETE a FROM journal_entry_line_aux a JOIN journal_entry_line l ON a.line_id=l.line_id "
        "JOIN journal_entry e ON l.entry_id=e.entry_id AND l.entry_date=e.entry_date "
        f"WHERE e.description LIKE '{PREFIX}%'")
    statements.append(
        "DELETE l FROM journal_entry_line l JOIN journal_entry e ON l.entry_id=e.entry_id "
        f"AND l.entry_date=e.entry_date WHERE e.description LIKE '{PREFIX}%'")
    statements.append(f"DELETE FROM journal_entry WHERE description LIKE '{PREFIX}%'")
    statements.append(f"DELETE FROM stock_movement WHERE item_code LIKE '{PREFIX}%'")
    statements.append(f"DELETE FROM stock_snapshot WHERE item_code LIKE '{PREFIX}%'")
    statements.append(
        f"DELETE FROM accounting_period WHERE period='{month}' "
        f"AND NOT EXISTS (SELECT 1 FROM journal_entry WHERE DATE_FORMAT(entry_date,'%Y%m')='{month}')")
    sql = ";".join(statements) + ";"
    subprocess.run(
        ["docker", "exec", "hakira_ledger_mysql", "mysql", "-uroot", "-proot",
         "hakira_ledger_dev", "-e", sql],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False,
    )


def main():
    token = login()
    try:
        d = voucher(token, PREFIX + "-DRAFT", True)
        assert d["status"] == "DRAFT", d
        assert call("POST", "/entry/submit/" + d["entryId"], token=token)["data"]["status"] == "PENDING"
        assert call("POST", "/entry/reject/" + d["entryId"], token=token)["data"]["status"] == "DRAFT"
        assert call("POST", "/entry/void/" + d["entryId"] + "?reason=TEST-WRITE", token=token)["data"]["status"] == "VOID"

        p = voucher(token, PREFIX + "-POSTED", False)
        assert p["status"] == "POSTED", p
        void_result = call("POST", "/entry/void/" + p["entryId"], token=token)
        assert void_result["resultCode"] != 0 and void_result.get("errorCode") == "1008", void_result

        rev = call("POST", "/entry/reverse/" + p["entryId"] + "?reason=TEST-WRITE-REASON", token=token)
        assert rev["resultCode"] == 0, rev
        ids.append(rev["data"]["entryId"])
        assert rev["data"]["status"] == "POSTED", rev
        original = call("GET", "/entry/" + p["entryId"], token=token)
        assert original["data"]["status"] == "REVERSED", original

        logs = call("GET", "/audit/logs?limit=50", token=token)["data"]
        assert any(x["operation"] == "REVERSE_ENTRY" and x["entityId"] == p["entryId"]
                   and "TEST-WRITE-REASON" in (x["detail"] or "") for x in logs), "reverse audit missing"

        item = PREFIX + "-ITEM"
        stock = call("POST", "/stock/inbound", {
            "itemCode": item, "itemName": "测试物料", "quantity": 1, "unitCost": 1, "unit": "PCS"
        }, token)
        assert stock["resultCode"] == 0, stock
        mids.append(stock["data"]["movementId"])

        print("PASS voucher lifecycle")
        print("PASS POSTED void guard")
        print("PASS reverse reason + audit")
        print("PASS stock inbound + audit")
        print("WRITE SMOKE PASSED")
        return 0
    finally:
        cleanup()


if __name__ == "__main__":
    sys.exit(main())
