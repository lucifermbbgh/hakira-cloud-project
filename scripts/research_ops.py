#!/usr/bin/env python3
"""PHASE3-07/08 研究数据与验证运维入口（dataset-build / industry-import /
factor-panel-build / factor-validate / factor-correlate / backtest / status）。

dataset-build 调用既有 spark-job profile 运行 ResearchDatasetBuildJob；
industry-import 本地校验 JSON（含 IND_SNAPSHOT_V1 checksum）+ 单事务写 quant_industry_snapshot*；
PHASE3-08 的四个子命令仅做对象状态预检后调用 Spark one-shot 作业（锁/attempt 由
Spark job 负责；退出码 0 成功或已 SUCCESS、1 失败、2 参数/未知 id、3 命名锁冲突）；
status 只读（--type 可选 panel/validation/correlation/backtest/experiment/report）。
无内建调度/常驻循环。
环境变量沿用 MYSQL_CONTAINER、MYSQL_USER、MYSQL_PASS、HAKIRA_DB_NAME、SPARK_JOB_SERVICE；无新密钥。
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import subprocess
import sys
from datetime import date, datetime, time as dtime, timedelta, timezone

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)
MYSQL_CONTAINER = os.getenv("MYSQL_CONTAINER", "hakira_ledger_mysql")
MYSQL_USER = os.getenv("MYSQL_USER", "root")
MYSQL_PASS = os.getenv("MYSQL_PASS", "root")
DB_NAME = os.getenv("HAKIRA_DB_NAME", "hakira_ledger_dev")
SPARK_SERVICE = os.getenv("SPARK_JOB_SERVICE", "spark-job")
SHANGHAI = timezone(timedelta(hours=8))

PIPELINE_DEFINITION_ID = "P3_R1_RESEARCH_DATA"
STAGE = "DATASET_BUILD"
MAIN_CLASS = "com.hakira.ledger.spark.job.ResearchDatasetBuildJob"
DEFAULT_FROM = "2018-01-02"
AUTHORITIES = ("MANUAL_SEED", "PUBLIC_POC", "LICENSED_OFFICIAL")

IDENTITY_FIELDS = ["standardCode", "standardName", "standardVersion", "asOfDate", "authority",
                   "sourceName", "sourceUrl", "licenseRef", "licenseNote"]
CLI_TO_JSON = {
    "standard": "standardCode",
    "as-of": "asOfDate",
    "standard-name": "standardName",
    "standard-version": "standardVersion",
    "authority": "authority",
    "source-name": "sourceName",
    "source-url": "sourceUrl",
    "license-ref": "licenseRef",
    "license-note": "licenseNote",
}
VALUE_OPTS = set(CLI_TO_JSON) | {"file", "captured-at", "note", "source-file-hash", "triggered-by"}


class ValidationError(Exception):
    """退出码 1 的校验/写入错误（reasonCode 文案首段）。"""


def mysql_query(sql, timeout=60):
    p = subprocess.run(["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-u" + MYSQL_USER,
                        "-p" + MYSQL_PASS, "-N", "-B", DB_NAME], input=sql, text=True,
                       capture_output=True, timeout=timeout)
    if p.returncode != 0:
        raise RuntimeError((p.stderr or p.stdout or "")[:800])
    return p.stdout.strip()


def mysql_exec(sql, timeout=120):
    return subprocess.run(["docker", "exec", "-i", MYSQL_CONTAINER, "mysql", "-u" + MYSQL_USER,
                           "-p" + MYSQL_PASS, DB_NAME], input=sql, text=True,
                          capture_output=True, timeout=timeout)


def parse_opts(args, value_opts, bool_opts):
    opts = {}
    i = 0
    while i < len(args):
        a = args[i]
        if not a.startswith("--") or len(a) <= 2:
            raise SystemExit(2)
        body = a[2:]
        if "=" in body:
            k, v = body.split("=", 1)
            inline = True
        else:
            k, v, inline = body, None, False
        if k in bool_opts:
            if inline:
                opts[k] = v.strip().lower() not in ("0", "false", "no", "off")
            else:
                opts[k] = True
        elif k in value_opts:
            if not inline:
                if i + 1 >= len(args):
                    raise SystemExit(2)
                i += 1
                v = args[i]
            opts[k] = v
        else:
            raise SystemExit(2)
        i += 1
    return opts


def valid_ymd(s):
    if not isinstance(s, str) or not re.match(r"^\d{4}-\d{2}-\d{2}$", s):
        return False
    try:
        date.fromisoformat(s)
        return True
    except ValueError:
        return False


def user():
    return os.getenv("USER") or os.getenv("SUDO_USER") or "ops"


def triggered_by(opts):
    v = (opts.get("triggered-by") or user()).strip()
    return (v or "ops")[:64]


# ---------------------------------------------------------------- dataset-build

def cmd_dataset_build(args):
    o = parse_opts(args, {"as-of", "from", "triggered-by"}, set())
    as_of = o.get("as-of")
    from_ = o.get("from", DEFAULT_FROM)
    if not as_of or not valid_ymd(as_of):
        print("usage: dataset-build --as-of yyyy-MM-dd [--from yyyy-MM-dd] [--triggered-by who]",
              file=sys.stderr)
        return 2
    if not valid_ymd(from_):
        print("invalid --from yyyy-MM-dd: " + str(from_), file=sys.stderr)
        return 2
    if from_ > as_of:
        print("--from must not be after --as-of", file=sys.stderr)
        return 2
    trig = triggered_by(o)
    cmd = ["docker", "compose", "--profile", "jobs", "run", "--rm", SPARK_SERVICE,
           "/opt/spark/bin/spark-submit", "--master", "local[2]",
           "--class", MAIN_CLASS,
           "--conf", "spark.ui.enabled=false",
           "--conf", "spark.sql.session.timeZone=Asia/Shanghai",
           "--conf", "spark.driver.memory=512m",
           "/opt/spark/jars/hakira-ledger-spark-job.jar",
           "--asOf", as_of, "--from", from_, "--triggeredBy", trig]
    try:
        p = subprocess.run(cmd, text=True, capture_output=True)
    except Exception as exc:  # noqa: BLE001
        print("dataset-build failed to start spark-job: " + str(exc), file=sys.stderr)
        return 1
    if p.stdout:
        sys.stdout.write(p.stdout)
    if p.stderr:
        sys.stderr.write(p.stderr)
    return p.returncode


# ---------------------------------------------------------------- status

def cmd_status(args):
    o = parse_opts(args, {"as-of", "type", "limit"}, set())
    as_of = o.get("as-of")
    if as_of is not None and not valid_ymd(as_of):
        print("invalid --as-of yyyy-MM-dd: " + str(as_of), file=sys.stderr)
        return 2
    limit = 20
    if "limit" in o:
        raw = str(o["limit"]).strip()
        if not re.match(r"^\d+$", raw) or int(raw) < 1:
            print("invalid --limit (positive integer): " + raw, file=sys.stderr)
            return 2
        limit = int(raw)
    kind = o.get("type")
    if kind is not None:
        if kind not in R2_ENTITIES:
            print("invalid --type: " + str(kind) +
                  " (panel|validation|correlation|backtest|experiment|report)", file=sys.stderr)
            return 2
        try:
            print_r2_status(kind, limit)
        except Exception as exc:  # noqa: BLE001
            print("research status failed: " + str(exc), file=sys.stderr)
            return 1
        return 0
    try:
        print("-- latest industry snapshots (standard/asOf/authority/members) --")
        cond = ""
        if as_of:
            cond = " WHERE as_of_date <= '" + as_of + "'"
        print(mysql_query("SELECT snapshot_id,standard_code,as_of_date,authority,is_official,is_poc," +
                          "member_count,status FROM quant_industry_snapshot" + cond +
                          " ORDER BY as_of_date DESC,created_at DESC,snapshot_id DESC LIMIT 5;"))
        print("-- recent dataset build attempts (attempt/status/attemptNo/datasetVersionId/error) --")
        where = ("WHERE r.pipeline_definition_id='" + PIPELINE_DEFINITION_ID + "' AND r.stage='" + STAGE + "'")
        if as_of:
            where += " AND r.trade_date='" + as_of + "'"
        print(mysql_query(
            "SELECT a.attempt_id,r.trade_date,a.status,a.attempt," +
            "COALESCE(a.output_snapshot_id,''),COALESCE(a.error_code,'')," +
            "COALESCE(a.data_cutoff,''),COALESCE(a.triggered_by,'') " +
            "FROM quant_pipeline_run r JOIN quant_pipeline_run_attempt a ON a.run_id=r.run_id " +
            where + " ORDER BY a.started_at DESC,a.attempt_id DESC LIMIT 20;"))
        print("-- factor batch status counts --")
        fcond = (" WHERE trade_date='" + as_of + "'") if as_of else ""
        print(mysql_query("SELECT status,COUNT(*) FROM quant_factor_batch" + fcond +
                          " GROUP BY status ORDER BY status;"))
    except Exception as exc:  # noqa: BLE001
        print("research status failed: " + str(exc), file=sys.stderr)
        return 1
    # PHASE3-08 R2 summary（最佳努力：phase45 未迁移时只提示，不让旧 3-07 status 失败）
    try:
        for k in R2_STATUS_ORDER:
            print_r2_status(k, limit)
    except Exception as exc:  # noqa: BLE001
        print("PHASE3-08 R2 status skipped (phase45 not migrated?): " + str(exc)[:300], file=sys.stderr)
    return 0


# ---------------------------------------------------------------- industry-import

def norm(v):
    if v is None:
        return None
    if not isinstance(v, str):
        v = str(v)
    v = v.strip()
    return v if v != "" else None


def sql_str(v):
    if v is None:
        return "NULL"
    s = str(v)
    s = (s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n")
         .replace("\r", "\\r").replace("\x00", "\\0"))
    return "'" + s + "'"


def sha256_hex(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def has_forbidden(s):
    return ("|" in s) or ("\n" in s) or ("\r" in s)


def require_len(field, value, max_len):
    if len(value) > max_len:
        raise ValidationError("FIELD_TOO_LONG:" + field)


def parse_captured_at(raw, now=None):
    if raw is None:
        return now if now is not None else datetime.now(SHANGHAI).replace(tzinfo=None)
    s = raw.strip()
    if not s:
        raise ValidationError("INVALID_CAPTURED_AT")
    if s.endswith("Z"):
        s = s[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(s)
    except ValueError:
        raise ValidationError("INVALID_CAPTURED_AT")
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=SHANGHAI)
    return dt.astimezone(SHANGHAI).replace(tzinfo=None)


def fmt_ts(dt):
    return dt.strftime("%Y-%m-%d %H:%M:%S.") + ("%03d" % (dt.microsecond // 1000))


def validate_nodes(nodes):
    if not isinstance(nodes, list) or not nodes:
        raise ValidationError("EMPTY_NODES")
    by_code = {}
    for raw in nodes:
        if not isinstance(raw, dict):
            raise ValidationError("INVALID_NODE")
        code = norm(raw.get("industryCode"))
        name = norm(raw.get("industryName"))
        parent = norm(raw.get("parentCode"))
        level = raw.get("level")
        if not code or not name:
            raise ValidationError("MISSING_FIELD:node")
        if not isinstance(level, int) or isinstance(level, bool) or level < 1 or level > 10:
            raise ValidationError("INVALID_LEVEL:" + code)
        if len(code) > 32:
            raise ValidationError("FIELD_TOO_LONG:industryCode")
        if len(name) > 128:
            raise ValidationError("FIELD_TOO_LONG:industryName")
        if len(parent or "") > 32:
            raise ValidationError("FIELD_TOO_LONG:parentCode")
        if has_forbidden(code) or has_forbidden(name) or has_forbidden(parent or ""):
            raise ValidationError("FORBIDDEN_CHAR:node")
        if code in by_code:
            raise ValidationError("DUPLICATE_NODE:" + code)
        by_code[code] = {"industryCode": code, "industryName": name, "level": level,
                         "parentCode": parent}
    for code, n in by_code.items():
        parent = n["parentCode"]
        if parent is None:
            if n["level"] != 1:
                raise ValidationError("INVALID_LEVEL:" + code)
            continue
        if parent == code:
            raise ValidationError("NODE_CYCLE:" + code)
        if parent not in by_code:
            raise ValidationError("UNKNOWN_PARENT:" + parent)
        if n["level"] != by_code[parent]["level"] + 1:
            raise ValidationError("INVALID_LEVEL:" + code)
    for code in by_code:
        seen = set()
        cur = code
        while cur is not None:
            if cur in seen:
                raise ValidationError("NODE_CYCLE:" + code)
            seen.add(cur)
            cur = by_code[cur]["parentCode"]
    roots = [n for n in by_code.values() if n["parentCode"] is None]
    if not roots:
        raise ValidationError("NO_ROOT")
    max_depth = max(n["level"] for n in by_code.values())
    return by_code, roots, max_depth


def validate_members(members, by_code):
    if members is None:
        members = []
    if not isinstance(members, list):
        raise ValidationError("INVALID_MEMBERS")
    out = {}
    for raw in members:
        if not isinstance(raw, dict):
            raise ValidationError("INVALID_MEMBER")
        code = norm(raw.get("code"))
        ind = norm(raw.get("industryCode"))
        if not code or not ind:
            raise ValidationError("MISSING_FIELD:member")
        if not re.match(r"^[0-9A-Za-z._-]{2,16}$", code):
            raise ValidationError("INVALID_MEMBER_CODE:" + code)
        if ind not in by_code:
            raise ValidationError("UNKNOWN_INDUSTRY:" + ind)
        if code in out:
            raise ValidationError("DUPLICATE_MEMBER:" + code)
        out[code] = {"code": code, "industryCode": ind}
    return out


def snapshot_checksum(standard_code, standard_version, as_of, authority, by_code, members):
    lines = ["IND_SNAPSHOT_V1",
             "standardCode=" + standard_code,
             "standardVersion=" + standard_version,
             "asOfDate=" + as_of,
             "authority=" + authority]
    for code in sorted(by_code):
        n = by_code[code]
        lines.append("node|%s|%s|%d|%s" % (n["industryCode"], n["industryName"],
                                             n["level"], n["parentCode"] or ""))
    for code in sorted(members):
        m = members[code]
        lines.append("member|%s|%s" % (m["code"], m["industryCode"]))
    return sha256_hex("\n".join(lines) + "\n")


def unknown_instruments(members):
    codes = sorted(members)
    if not codes:
        return []
    found = set()
    for i in range(0, len(codes), 500):
        chunk = codes[i:i + 500]
        sql = ("SELECT code FROM market_instrument WHERE code IN (" +
               ",".join(sql_str(c) for c in chunk) + ");")
        out = mysql_query(sql)
        for line in out.splitlines():
            if line.strip():
                found.add(line.strip())
    return [c for c in codes if c not in found]


def resolve_identity(cli, data):
    """CLI 与 JSON 身份字段：显式冲突退出 1；只一方提供时用该方；authority 默认 MANUAL_SEED。"""
    resolved = {}
    for cli_key, field in CLI_TO_JSON.items():
        cli_val = norm(cli.get(cli_key)) if cli_key in cli else None
        json_val = norm(data.get(field)) if field in data else None
        if cli_val is not None and json_val is not None and cli_val != json_val:
            raise ValidationError("IDENTITY_FIELD_CONFLICT:" + field)
        resolved[field] = cli_val if cli_val is not None else json_val
    if resolved.get("authority") is None:
        resolved["authority"] = "MANUAL_SEED"
    return resolved


def import_summary(snapshot_id, reused, authority, is_official, is_poc, node_count, root_count,
                   member_count, max_depth, checksum, warnings):
    return {
        "snapshotId": snapshot_id,
        "reused": reused,
        "authority": authority,
        "isOfficial": bool(is_official),
        "isPoc": bool(is_poc),
        "nodeCount": node_count,
        "rootCount": root_count,
        "memberCount": member_count,
        "maxDepth": max_depth,
        "checksum": checksum,
        "warnings": warnings,
    }


def cmd_industry_import(args):
    o = parse_opts(args, VALUE_OPTS, set())
    path = o.get("file")
    std = o.get("standard")
    as_of = o.get("as-of")
    if not path or not std or not as_of:
        print("usage: industry-import --file <json> --standard SW2021 --as-of yyyy-MM-dd ...",
              file=sys.stderr)
        return 2
    if not re.match(r"^[A-Za-z0-9._-]{1,16}$", std):
        print("invalid --standard", file=sys.stderr)
        return 2
    if not valid_ymd(as_of):
        print("invalid --as-of yyyy-MM-dd", file=sys.stderr)
        return 2
    try:
        with open(path, "rb") as fh:
            raw_bytes = fh.read()
    except OSError as exc:
        print("cannot read --file: " + str(exc), file=sys.stderr)
        return 2
    file_hash = hashlib.sha256(raw_bytes).hexdigest()
    try:
        data = json.loads(raw_bytes.decode("utf-8"))
    except Exception as exc:  # noqa: BLE001
        print("INVALID_JSON: " + str(exc), file=sys.stderr)
        return 1
    if not isinstance(data, dict):
        print("INVALID_JSON: root must be an object", file=sys.stderr)
        return 1
    try:
        if "source-file-hash" in o and o["source-file-hash"].strip().lower() != file_hash:
            raise ValidationError("SOURCE_FILE_HASH_MISMATCH")
        cli_for_resolve = dict(o)
        cli_for_resolve["standard"] = std
        cli_for_resolve["as-of"] = as_of
        fields = resolve_identity(cli_for_resolve, data)
        standard_code = fields["standardCode"]
        if standard_code != std:
            raise ValidationError("IDENTITY_FIELD_CONFLICT:standardCode")
        if fields["asOfDate"] != as_of:
            raise ValidationError("IDENTITY_FIELD_CONFLICT:asOfDate")
        standard_name = fields.get("standardName")
        standard_version = fields.get("standardVersion")
        authority = fields.get("authority")
        source_name = fields.get("sourceName")
        source_url = fields.get("sourceUrl")
        license_ref = fields.get("licenseRef")
        license_note = fields.get("licenseNote")

        if not standard_name:
            raise ValidationError("MISSING_FIELD:standardName")
        if not standard_version:
            raise ValidationError("MISSING_FIELD:standardVersion")
        if authority not in AUTHORITIES:
            raise ValidationError("INVALID_AUTHORITY")
        if not source_name:
            raise ValidationError("MISSING_FIELD:sourceName")
        if authority == "PUBLIC_POC" and not source_url:
            raise ValidationError("MISSING_FIELD:sourceUrl")
        if authority == "LICENSED_OFFICIAL" and not license_ref:
            raise ValidationError("MISSING_FIELD:licenseRef")
        require_len("standardCode", standard_code, 16)
        require_len("standardName", standard_name, 64)
        require_len("standardVersion", standard_version, 16)
        require_len("sourceName", source_name, 128)
        if source_url:
            require_len("sourceUrl", source_url, 500)
        if license_ref:
            require_len("licenseRef", license_ref, 255)
        if license_note:
            require_len("licenseNote", license_note, 500)
        note = o.get("note")
        if note is not None:
            note = norm(note)
        if note and len(note) > 500:
            raise ValidationError("FIELD_TOO_LONG:note")

        as_of_date = date.fromisoformat(as_of)
        now_local = datetime.now(SHANGHAI).replace(tzinfo=None)
        if as_of_date > now_local.date():
            raise ValidationError("INVALID_AS_OF_DATE: future")
        captured = parse_captured_at(o.get("captured-at"), now_local)
        if captured < datetime.combine(as_of_date, dtime.min) or captured > now_local:
            raise ValidationError("INVALID_CAPTURED_AT")

        by_code, roots, max_depth = validate_nodes(data.get("nodes"))
        members = validate_members(data.get("members"), by_code)
        checksum = snapshot_checksum(standard_code, standard_version, as_of, authority,
                                     by_code, members)
        snapshot_id = ("IND-" + standard_code + "-" + as_of.replace("-", "") + "-" +
                       checksum[:8])
        if len(snapshot_id) > 48:
            raise ValidationError("FIELD_TOO_LONG:snapshotId")
        is_official = 1 if authority == "LICENSED_OFFICIAL" else 0
        is_poc = 1 if authority == "PUBLIC_POC" else 0
        node_count = len(by_code)
        root_count = len(roots)
        member_count = len(members)
        trig = triggered_by(o)

        warnings = {
            "unknownInstrumentCount": 0,
            "unknownInstrumentCodes": [],
            "memberCount": member_count,
            "zeroMembers": member_count == 0,
            "nodesWithoutDirectMember": len([c for c in by_code if c not in
                                               {m["industryCode"] for m in members.values()}]),
        }
        warnings["unknownInstrumentCodes"] = unknown_instruments(members)
        warnings["unknownInstrumentCount"] = len(warnings["unknownInstrumentCodes"])
        warnings["unknownInstrumentCodes"] = warnings["unknownInstrumentCodes"][:20]

        existing = mysql_query(
            "SELECT snapshot_id FROM quant_industry_snapshot WHERE standard_code=" + sql_str(standard_code) +
            " AND as_of_date=" + sql_str(as_of) + " AND authority=" + sql_str(authority) +
            " AND checksum=" + sql_str(checksum) + " LIMIT 1;")
        if existing.strip():
            print(json.dumps(import_summary(existing.strip().splitlines()[0].strip(), True,
                                           authority, is_official, is_poc, node_count, root_count,
                                           member_count, max_depth, checksum, warnings),
                             ensure_ascii=False))
            return 0
        same_id = mysql_query("SELECT standard_code,as_of_date,authority,checksum FROM " +
                              "quant_industry_snapshot WHERE snapshot_id=" + sql_str(snapshot_id) + " LIMIT 1;")
        if same_id.strip():
            raise ValidationError("SNAPSHOT_ID_CONFLICT:" + snapshot_id)

        captured_db = fmt_ts(captured)
        stmts = ["START TRANSACTION;"]
        stmts.append(
            "INSERT INTO quant_industry_snapshot(snapshot_id,standard_code,standard_name," +
            "standard_version,as_of_date,authority,is_official,is_poc,source_name,source_url," +
            "source_file_hash,license_ref,license_note,captured_at,node_count,root_count," +
            "member_count,max_depth,checksum,checksum_version,status,note,created_by) VALUES(" +
            ",".join([
                sql_str(snapshot_id), sql_str(standard_code), sql_str(standard_name),
                sql_str(standard_version), sql_str(as_of), sql_str(authority), str(is_official),
                str(is_poc), sql_str(source_name), sql_str(source_url), sql_str(file_hash),
                sql_str(license_ref), sql_str(license_note), sql_str(captured_db),
                str(node_count), str(root_count), str(member_count), str(max_depth),
                sql_str(checksum), sql_str("IND_SNAPSHOT_V1"), sql_str("PUBLISHED"),
                sql_str(note), sql_str(trig),
            ]) + ");")
        node_rows = []
        for code in sorted(by_code):
            n = by_code[code]
            node_rows.append("(" + ",".join([sql_str(snapshot_id), sql_str(code),
                                                sql_str(n["industryName"]), str(n["level"]),
                                                sql_str(n["parentCode"])]) + ")")
        for i in range(0, len(node_rows), 200):
            stmts.append("INSERT INTO quant_industry_snapshot_node(snapshot_id,industry_code," +
                          "industry_name,level,parent_code) VALUES " +
                          ",".join(node_rows[i:i + 200]) + ";")
        member_rows = []
        for code in sorted(members):
            m = members[code]
            member_rows.append("(" + ",".join([sql_str(snapshot_id), sql_str(code),
                                                 sql_str(m["industryCode"])]) + ")")
        for i in range(0, len(member_rows), 200):
            stmts.append("INSERT INTO quant_industry_snapshot_member(snapshot_id,code," +
                          "industry_code) VALUES " + ",".join(member_rows[i:i + 200]) + ";")
        detail = ("standard=" + standard_code + ";asOfDate=" + as_of + ";authority=" +
                  authority + ";memberCount=" + str(member_count) + ";reused=false")[:500]
        stmts.append("INSERT INTO audit_log(operation,operator,entity_type,entity_id,detail) VALUES(" +
                      sql_str("QUANT_INDUSTRY_IMPORT") + "," + sql_str(trig) + "," +
                      sql_str("INDUSTRY_SNAPSHOT") + "," + sql_str(snapshot_id) + "," +
                      sql_str(detail) + ");")
        stmts.append("COMMIT;")
        p = mysql_exec("\n".join(stmts))
        if p.returncode != 0:
            err = (p.stderr or p.stdout or "")[:800]
            if "Duplicate entry" in err:
                again = mysql_query(
                    "SELECT snapshot_id FROM quant_industry_snapshot WHERE standard_code=" +
                    sql_str(standard_code) + " AND as_of_date=" + sql_str(as_of) +
                    " AND authority=" + sql_str(authority) + " AND checksum=" +
                    sql_str(checksum) + " LIMIT 1;")
                if again.strip():
                    print(json.dumps(import_summary(again.strip().splitlines()[0].strip(), True,
                                                   authority, is_official, is_poc, node_count,
                                                   root_count, member_count, max_depth, checksum,
                                                   warnings), ensure_ascii=False))
                    return 0
            raise ValidationError("WRITE_FAILED: " + err.replace("\n", " "))
        print(json.dumps(import_summary(snapshot_id, False, authority, is_official, is_poc,
                                       node_count, root_count, member_count, max_depth,
                                       checksum, warnings), ensure_ascii=False))
        return 0
    except ValidationError as exc:
        print("INDUSTRY_IMPORT_FAILED " + str(exc), file=sys.stderr)
        return 1
    except Exception as exc:  # noqa: BLE001
        print("INDUSTRY_IMPORT_FAILED " + str(exc), file=sys.stderr)
        return 1


# ---------------------------------------------------------------- PHASE3-08 R2
# 主类以 a4-spark-builder 的实际实现为准：com.hakira.ledger.spark.job.*（详细设计
# §3.3 曾写 com.hakira.ledger.spark.r2.*）。可用 RESEARCH_R2_JOB_PACKAGE 覆盖包前缀，
# 或用 RESEARCH_R2_<KIND>_JOB_CLASS 覆盖单个主类（如 RESEARCH_R2_PANEL_JOB_CLASS）。
# 参数：--panelId/--validationId/--correlationId/--backtestId + --triggeredBy。
# 锁、attempt、孤儿收口由 Spark job 负责（本脚本只做对象存在/状态预检并透传退出码）。
R2_DEFAULT_JOB_PACKAGE = "com.hakira.ledger.spark.job"
R2_STATUS_ORDER = ("panel", "validation", "correlation", "backtest", "experiment", "report")
R2_ENTITIES = {
    "panel": {
        "table": "quant_factor_panel",
        "id_column": "panel_id",
        "cli_flag": "--panel",
        "id_flag": "--panelId",
        "job_class": "ResearchFactorPanelJob",
        "class_env": "RESEARCH_R2_PANEL_JOB_CLASS",
        "run_prefix": "P3_R2_FP:",
        "stage": "FACTOR_PANEL_BUILD",
        "status_columns": ("panel_id,status,metric_code,metric_version,date_from,date_to,"
                           "row_count,error_code,created_at"),
        "status_order": "created_at DESC,panel_id DESC",
        "status_header": "panelId,status,metricCode,metricVersion,dateFrom,dateTo,rowCount,errorCode,createdAt",
    },
    "validation": {
        "table": "quant_factor_validation",
        "id_column": "validation_id",
        "cli_flag": "--validation",
        "id_flag": "--validationId",
        "job_class": "ResearchFactorValidationJob",
        "class_env": "RESEARCH_R2_VALIDATION_JOB_CLASS",
        "run_prefix": "P3_R2_VAL:",
        "stage": "FACTOR_VALIDATION",
        "status_columns": ("validation_id,panel_id,status,sample_status,date_from,date_to,"
                           "error_code,created_at"),
        "status_order": "created_at DESC,validation_id DESC",
        "status_header": "validationId,panelId,status,sampleStatus,dateFrom,dateTo,errorCode,createdAt",
    },
    "correlation": {
        "table": "quant_factor_correlation",
        "id_column": "correlation_id",
        "cli_flag": "--correlation",
        "id_flag": "--correlationId",
        "job_class": "ResearchFactorCorrelationJob",
        "class_env": "RESEARCH_R2_CORRELATION_JOB_CLASS",
        "run_prefix": "P3_R2_CORR:",
        "stage": "FACTOR_CORRELATION",
        "status_columns": ("correlation_id,status,panel_a_id,panel_b_id,sample_status,"
                           "mean_corr,n_dates,error_code,created_at"),
        "status_order": "created_at DESC,correlation_id DESC",
        "status_header": "correlationId,status,panelAId,panelBId,sampleStatus,meanCorr,nDates,errorCode,createdAt",
    },
    "backtest": {
        "table": "quant_backtest_run",
        "id_column": "backtest_id",
        "cli_flag": "--backtest",
        "id_flag": "--backtestId",
        "job_class": "ResearchBacktestJob",
        "class_env": "RESEARCH_R2_BACKTEST_JOB_CLASS",
        "run_prefix": "P3_R2_BT:",
        "stage": "BACKTEST",
        "status_columns": ("backtest_id,status,strategy_version_id,start_date,end_date,"
                           "initial_equity,result_hash,error_code,created_at"),
        "status_order": "created_at DESC,backtest_id DESC",
        "status_header": ("backtestId,status,strategyVersionId,startDate,endDate,initialEquity,"
                          "resultHash,errorCode,createdAt"),
    },
    "experiment": {
        "table": "quant_experiment",
        "id_column": "experiment_id",
        "status_columns": ("experiment_id,status,experiment_group_id,version_no,primary_metric,"
                           "min_samples,definition_hash,registered_at"),
        "status_order": "registered_at DESC,experiment_id DESC",
        "status_header": ("experimentId,status,experimentGroupId,versionNo,primaryMetric,"
                          "minSamples,definitionHash,registeredAt"),
    },
    "report": {
        "table": "quant_research_report",
        "id_column": "report_id",
        "status_columns": "report_id,report_type,ref_id,report_hash,generated_at",
        "status_order": "generated_at DESC,report_id DESC",
        "status_header": "reportId,reportType,refId,reportHash,generatedAt",
    },
}
CLI_TO_R2 = {
    "factor-panel-build": "panel",
    "factor-validate": "validation",
    "factor-correlate": "correlation",
    "backtest": "backtest",
}


def r2_main_class(kind):
    ent = R2_ENTITIES[kind]
    override = (os.getenv(ent["class_env"]) or "").strip()
    if override:
        return override
    package = (os.getenv("RESEARCH_R2_JOB_PACKAGE") or R2_DEFAULT_JOB_PACKAGE).strip().rstrip(".")
    return package + "." + ent["job_class"]


def r2_object_status_sql(kind, limit):
    ent = R2_ENTITIES[kind]
    return ("SELECT " + ent["status_columns"] + " FROM " + ent["table"] +
            " ORDER BY " + ent["status_order"] + " LIMIT " + str(int(limit)) + ";")


def r2_ledger_status_sql(kind, limit):
    ent = R2_ENTITIES.get(kind) or {}
    prefix = ent.get("run_prefix")
    if not prefix:
        return None
    return ("SELECT r.pipeline_definition_id,r.stage,r.trade_date,r.status," +
            "COALESCE(r.current_attempt_id,''),COALESCE(a.attempt,0)," +
            "COALESCE(a.status,''),COALESCE(a.error_code,'')," +
            "COALESCE(a.started_at,''),COALESCE(a.finished_at,'') " +
            "FROM quant_pipeline_run r " +
            "LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id " +
            "WHERE r.pipeline_definition_id LIKE '" + prefix + "%' " +
            "ORDER BY COALESCE(a.started_at,r.updated_at) DESC LIMIT " + str(int(limit)) + ";")


def print_r2_status(kind, limit):
    ent = R2_ENTITIES[kind]
    print("-- PHASE3-08 R2 " + kind + " (" + ent["status_header"] + "; latest " +
          str(limit) + ") --")
    print(mysql_query(r2_object_status_sql(kind, limit)))
    sql = r2_ledger_status_sql(kind, limit)
    if sql:
        print("-- PHASE3-08 R2 " + kind + " ledger/currentAttempt (pipelineDefinitionId/stage/"
              "tradeDate/status/currentAttemptId/attempt/attemptStatus/errorCode/startedAt/finishedAt; latest " +
              str(limit) + ") --")
        print(mysql_query(sql))


def valid_object_id(value):
    return isinstance(value, str) and re.match(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$", value) is not None


def cmd_r2_job(kind, args):
    ent = R2_ENTITIES[kind]
    opt_name = ent["cli_flag"][2:]
    o = parse_opts(args, {opt_name, "triggered-by"}, set())
    oid = (o.get(opt_name) or "").strip()
    if not oid or not valid_object_id(oid):
        print("usage: " + [k for k, v in CLI_TO_R2.items() if v == kind][0] + " " +
              ent["cli_flag"] + " <id> [--triggered-by who]", file=sys.stderr)
        return 2
    try:
        out = mysql_query("SELECT status FROM " + ent["table"] + " WHERE " + ent["id_column"] +
                          "=" + sql_str(oid) + " LIMIT 1;")
    except Exception as exc:  # noqa: BLE001
        print("PHASE3-08 " + kind + " status lookup failed: " + str(exc)[:500], file=sys.stderr)
        return 1
    rows = [line.split("\t")[0].strip().upper() for line in out.splitlines() if line.strip()]
    if not rows:
        print("PHASE3-08 unknown " + kind + " id: " + oid, file=sys.stderr)
        return 2
    status = rows[0]
    if status == "SUCCESS":
        print("PHASE3-08 " + kind + " " + oid + " already SUCCESS (no new attempt)")
        return 0
    if status not in ("REQUESTED", "RUNNING", "FAILED"):
        print("PHASE3-08 " + kind + " " + oid + " unexpected status=" + status, file=sys.stderr)
        return 1
    trig = triggered_by(o)
    main_class = r2_main_class(kind)
    cmd = ["docker", "compose", "--profile", "jobs", "run", "--rm", SPARK_SERVICE,
           "/opt/spark/bin/spark-submit", "--master", "local[2]",
           "--class", main_class,
           "--conf", "spark.ui.enabled=false",
           "--conf", "spark.sql.session.timeZone=Asia/Shanghai",
           "--conf", "spark.driver.memory=512m",
           "/opt/spark/jars/hakira-ledger-spark-job.jar",
           ent["id_flag"], oid, "--triggeredBy", trig]
    print("PHASE3-08 " + kind + " " + oid + " status=" + status + " -> " + main_class,
          file=sys.stderr)
    try:
        p = subprocess.run(cmd, text=True, capture_output=True)
    except Exception as exc:  # noqa: BLE001
        print("PHASE3-08 " + kind + " failed to start spark-job: " + str(exc), file=sys.stderr)
        return 1
    if p.stdout:
        sys.stdout.write(p.stdout)
    if p.stderr:
        sys.stderr.write(p.stderr)
    if p.returncode in (0, 1, 2, 3):
        return p.returncode
    print("PHASE3-08 spark-job exit=" + str(p.returncode) + " normalized to 1", file=sys.stderr)
    return 1


COMMANDS = {
    "dataset-build": cmd_dataset_build,
    "industry-import": cmd_industry_import,
    "factor-panel-build": lambda a: cmd_r2_job("panel", a),
    "factor-validate": lambda a: cmd_r2_job("validation", a),
    "factor-correlate": lambda a: cmd_r2_job("correlation", a),
    "backtest": lambda a: cmd_r2_job("backtest", a),
    "status": cmd_status,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print("usage: research-ops.sh <dataset-build|industry-import|factor-panel-build|" +
              "factor-validate|factor-correlate|backtest|status> ...", file=sys.stderr)
        return 2
    try:
        return COMMANDS[sys.argv[1]](sys.argv[2:])
    except SystemExit as e:
        return int(e.code) if isinstance(e.code, int) else 2
    except Exception as exc:  # noqa: BLE001
        print("research ops failed: " + str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
