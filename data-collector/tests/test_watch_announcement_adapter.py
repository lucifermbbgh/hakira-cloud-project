import json
import unittest
from copy import deepcopy
from datetime import date, datetime, timedelta
from urllib.parse import parse_qs, urlparse

from market_collector.watch.announcement_adapter import (
    AnnouncementFetchError,
    AnnouncementItemError,
    AnnouncementQueryResult,
    OrgMapCache,
    ParsedAnnouncements,
    announcement_query_window,
    build_detail_url,
    build_query_form,
    classify_title,
    clean_excerpt,
    fetch_announcement_page,
    fetch_org_map,
    filter_unpublished,
    normalize_announcement,
    normalize_pdf_url,
    parse_announcement_items,
    parse_org_map,
    query_code_announcements,
    split_announcement_targets,
    validate_detail_url,
)
from market_collector.watch.envelope import content_hash
from market_collector.watch.http import HttpConnectionError, HttpTimeoutError
from market_collector.watch.session import CST
from market_collector.watch.state import published_key, with_published

ANN_TIME_MS = 1767024000000  # 2025-12-30 00:00:00 +08:00 (date precision)
FETCHED_AT = datetime(2025, 12, 30, 8, 0, tzinfo=CST)
PDF = "http://static.cninfo.com.cn/finalpage/2025-12-30/1224905574.PDF"


def ann_item(**overrides):
    item = {
        "announcementId": "1224905574",
        "secCode": "600000",
        "announcementTitle": "关于收到监管警示函的公告",
        "announcementTime": ANN_TIME_MS,
        "adjunctUrl": "finalpage/2025-12-30/1224905574.PDF",
        "orgId": "gssh0600000",
        "announcementTypeName": "",
        "announcementContent": "<p>hello&nbsp; world</p>",
    }
    item.update(overrides)
    return item


def norm(item=None, *, query_code="600000", fetched_at=FETCHED_AT, org_id="gssh0600000"):
    return normalize_announcement(
        item if item is not None else ann_item(),
        query_code=query_code, org_id=org_id, fetched_at=fetched_at,
    )


class AnnouncementNormalizeTest(unittest.TestCase):
    def test_full_mapping_official_fields(self):
        raw = norm()
        data = raw.to_data()
        self.assertEqual(data["announcementId"], "1224905574")
        self.assertEqual(data["source"], "CNINFO")
        self.assertEqual(data["code"], "600000")
        self.assertEqual(data["codes"], ["600000"])
        self.assertEqual(data["title"], "关于收到监管警示函的公告")
        self.assertEqual(data["publishedAt"], "2025-12-30T00:00:00.000+08:00")
        self.assertEqual(data["publishedAtPrecision"], "DATE")
        self.assertEqual(raw.published_at, datetime(2025, 12, 30, 0, 0, tzinfo=CST))
        self.assertEqual(data["fetchedAt"], "2025-12-30T08:00:00.000+08:00")
        self.assertEqual(data["pdfUrl"], PDF)
        self.assertEqual(data["excerpt"], "hello world")
        self.assertEqual(data["category"], "REGULATORY")
        self.assertEqual(data["categoryMethod"], "KEYWORD_V1")
        self.assertEqual(data["categoryRuleVersion"], "1.0")
        self.assertTrue(data["isPoc"])
        self.assertEqual(len(data["contentHash"]), 64)
        self.assertEqual(data["contentHash"], raw.content_hash)
        self.assertEqual(data["contentHash"],
                         content_hash("1224905574", "关于收到监管警示函的公告",
                                      datetime(2025, 12, 30, 0, 0, tzinfo=CST), PDF))
        url = urlparse(data["url"])
        self.assertEqual(url.scheme, "http")
        self.assertEqual(url.hostname, "www.cninfo.com.cn")
        self.assertEqual(url.path, "/new/disclosure/detail")
        qs = parse_qs(url.query)
        self.assertEqual(qs["stockCode"], ["600000"])
        self.assertEqual(qs["announcementId"], ["1224905574"])
        self.assertEqual(qs["orgId"], ["gssh0600000"])
        self.assertEqual(qs["announcementTime"], [str(ANN_TIME_MS)])
        # announcement metadata must not invent sentiment/forecast/target fields
        for key in data:
            self.assertNotIn("sentiment", key.lower())
            self.assertNotIn("forecast", key.lower())
            self.assertNotIn("target", key.lower())
            self.assertNotIn("inference", key.lower())

    def test_required_fields_and_sec_code_mismatch(self):
        for field in ("announcementId", "announcementTitle", "announcementTime"):
            item = ann_item()
            item.pop(field)
            with self.subTest(missing=field):
                with self.assertRaises(AnnouncementItemError) as cm:
                    norm(item)
                self.assertEqual(cm.exception.code, "INVALID")
        item = ann_item()
        item["announcementTitle"] = "   "
        with self.assertRaises(AnnouncementItemError) as cm:
            norm(item)
        self.assertEqual(cm.exception.code, "INVALID")
        for bad_code in ("000001", "", None):
            with self.subTest(sec_code=bad_code):
                with self.assertRaises(AnnouncementItemError) as cm:
                    norm(ann_item(secCode=bad_code))
                self.assertEqual(cm.exception.code, "CODE_MISMATCH")

    def test_published_at_time_future_is_skipped_with_code(self):
        future_ms = int((FETCHED_AT + timedelta(seconds=61)).timestamp() * 1000)
        with self.assertRaises(AnnouncementItemError) as cm:
            norm(ann_item(announcementTime=future_ms))
        self.assertEqual(cm.exception.code, "ANNOUNCEMENT_TIME_FUTURE")
        plus60_ms = int((FETCHED_AT + timedelta(seconds=60)).timestamp() * 1000)
        self.assertEqual(norm(ann_item(announcementTime=plus60_ms)).published_at,
                         FETCHED_AT + timedelta(seconds=60))

    def test_pdf_url_rules_and_host_whitelist(self):
        self.assertEqual(
            normalize_pdf_url("finalpage/2025-12-30/1224905574.PDF"), PDF,
        )
        self.assertEqual(normalize_pdf_url("/finalpage/x.PDF"),
                         "http://static.cninfo.com.cn/finalpage/x.PDF")
        self.assertEqual(normalize_pdf_url("http://static.cninfo.com.cn/a.PDF"),
                         "http://static.cninfo.com.cn/a.PDF")
        self.assertEqual(normalize_pdf_url("//static.cninfo.com.cn/a.PDF"),
                         "http://static.cninfo.com.cn/a.PDF")
        self.assertIsNone(normalize_pdf_url("http://evil.example.com/a.PDF"))
        self.assertIsNone(normalize_pdf_url("javascript:alert(1)"))
        self.assertIsNone(normalize_pdf_url(None))
        self.assertIsNone(normalize_pdf_url("  "))
        self.assertIsNone(norm(ann_item(adjunctUrl="http://evil.example.com/a.PDF")).data["pdfUrl"])
        self.assertIsNone(norm(ann_item(adjunctUrl=None)).data["pdfUrl"])
        with self.assertRaises(AnnouncementItemError) as cm:
            validate_detail_url("http://evil.example.com/new/disclosure/detail")
        self.assertEqual(cm.exception.code, "URL_INVALID")
        self.assertEqual(urlparse(build_detail_url("600000", "1", "org", 123)).hostname,
                         "www.cninfo.com.cn")

    def test_excerpt_strips_html_and_caps_length(self):
        self.assertIsNone(clean_excerpt(None))
        self.assertIsNone(clean_excerpt(""))
        self.assertIsNone(clean_excerpt("  \n\t "))
        self.assertEqual(clean_excerpt("<div>a&nbsp;<b>b</b>\n c</div>"), "a b c")
        long_text = "<p>" + "字" * 1500 + "</p>"
        self.assertEqual(len(clean_excerpt(long_text)), 1000)
        item = ann_item(announcementContent="")
        self.assertIsNone(norm(item).data["excerpt"])

    def test_title_trim_and_500_cap(self):
        self.assertEqual(norm(ann_item(announcementTitle="  短标题  ")).data["title"], "短标题")
        self.assertEqual(len(norm(ann_item(announcementTitle="长" * 600)).data["title"]), 500)

    def test_category_source_name_wins_over_keywords(self):
        raw = norm(ann_item(announcementTypeName="重大事项",
                           announcementTitle="2025年度业绩预告"))
        self.assertEqual(raw.data["category"], "重大事项")
        self.assertEqual(raw.data["categoryMethod"], "SOURCE")
        self.assertIsNone(raw.data["categoryRuleVersion"])
        raw2 = norm(ann_item(announcementTypeName="", announcementType="年度报告",
                             announcementTitle="随便标题"))
        self.assertEqual(raw2.data["category"], "年度报告")
        self.assertEqual(raw2.data["categoryMethod"], "SOURCE")

    def test_keyword_classification_order_and_none(self):
        cases = [
            ("2025年度业绩预告", "PERFORMANCE"),
            ("2025年年度报告", "PERIODIC_REPORT"),
            ("2025年半年度报告摘要", "PERIODIC_REPORT"),
            ("2025年第三季度报告", "PERIODIC_REPORT"),
            ("关于收到问询函的公告", "REGULATORY"),
            ("关于股票停牌复牌的公告", "TRADING_HALT"),
            ("2025年权益分派实施公告", "DIVIDEND"),
            ("关于签订重大合同中标的公告", "CONTRACT"),
            ("关于重大资产重组的公告", "M_A"),
            ("关于股东减持计划的公告", "SHAREHOLDER_CHANGE"),
            ("关于召开股东大会的通知", None),
            ("关于调整公司债券票面利率的公告", None),
            ("关于重大资产重组停牌的公告", "TRADING_HALT"),
        ]
        for title, expected in cases:
            with self.subTest(title=title):
                self.assertEqual(classify_title(title), expected)
        raw = norm(ann_item(announcementTitle="关于召开股东大会的通知"))
        self.assertIsNone(raw.data["category"])
        self.assertIsNone(raw.data["categoryMethod"])
        self.assertIsNone(raw.data["categoryRuleVersion"])

    def test_content_hash_ignores_code_and_fetch_time_but_not_content(self):
        a = norm(ann_item(secCode="600000", announcementTitle="公告标题"))
        b = norm(ann_item(secCode="000001", announcementTitle="公告标题"), query_code="000001",
                 fetched_at=FETCHED_AT + timedelta(minutes=10))
        self.assertEqual(a.content_hash, b.content_hash)
        c = norm(ann_item(secCode="600000", announcementTitle="公告标题（修订）"))
        self.assertNotEqual(a.content_hash, c.content_hash)
        d = norm(ann_item(secCode="600000", announcementTitle="公告标题",
                          adjunctUrl="finalpage/2025-12-30/other.PDF"))
        self.assertNotEqual(a.content_hash, d.content_hash)


class AnnouncementQueryTest(unittest.TestCase):
    def test_query_form_fields(self):
        form = build_query_form("600000", "gssh0600000", 1, 30, date(2025, 12, 23), date(2025, 12, 30))
        self.assertEqual(form["pageNum"], "1")
        self.assertEqual(form["pageSize"], "30")
        self.assertEqual(form["column"], "szse")
        self.assertEqual(form["tabName"], "fulltext")
        self.assertEqual(form["stock"], "600000,gssh0600000")
        self.assertEqual(form["seDate"], "2025-12-23~2025-12-30")
        self.assertEqual(form["isHLtitle"], "true")
        for key in ("plate", "searchkey", "secid", "category", "trade", "sortName", "sortType"):
            self.assertEqual(form[key], "")

    def test_query_window_lookback_and_overlap(self):
        today = date(2025, 12, 30)
        self.assertEqual(announcement_query_window(today, None, 7),
                         (date(2025, 12, 23), today))
        self.assertEqual(announcement_query_window(today, date(2025, 12, 29), 7),
                         (date(2025, 12, 28), today))
        self.assertEqual(announcement_query_window(today, date(2025, 12, 1), 7),
                         (date(2025, 12, 23), today))
        self.assertEqual(announcement_query_window(today, today, 7),
                         (date(2025, 12, 29), today))

    def make_post(self, items_by_page, total, calls=None):
        calls = calls if calls is not None else []
        def post(url, *, form=None, headers=None, timeout=None):
            calls.append({"url": url, "form": form, "headers": headers, "timeout": timeout})
            page = int(form["pageNum"])
            body = {"totalAnnouncement": total, "announcements": list(items_by_page.get(page, []))}
            return 200, json.dumps(body).encode("utf-8")
        return post, calls

    def test_pagination_fetches_all_pages_under_cap(self):
        calls = []
        post, _ = self.make_post({1: [ann_item()] * 30, 2: [ann_item()] * 30, 3: [ann_item()] * 5}, 65, calls)
        sleeps = []
        res = query_code_announcements(post, code="600000", org_id="gssh0600000",
                                       start_date=date(2025, 12, 23), end_date=date(2025, 12, 30),
                                       page_cap=5, page_size=30, sleep_fn=sleeps.append,
                                       request_interval_seconds=1.0)
        self.assertEqual(res.pages_fetched, 3)
        self.assertEqual(res.total_announcements, 65)
        self.assertEqual(len(res.items), 65)
        self.assertFalse(res.truncated)
        self.assertEqual([int(c["form"]["pageNum"]) for c in calls], [1, 2, 3])
        self.assertEqual(sleeps, [1.0, 1.0])

    def test_page_cap_truncation_is_exposed_not_silent(self):
        items = {n: [ann_item()] * 30 for n in range(1, 8)}
        calls = []
        post, _ = self.make_post(items, 200, calls)
        res = query_code_announcements(post, code="600000", org_id="gssh0600000",
                                       start_date=date(2025, 12, 23), end_date=date(2025, 12, 30),
                                       page_cap=5, page_size=30)
        self.assertTrue(res.truncated)
        self.assertEqual(res.pages_fetched, 5)
        self.assertEqual(len(calls), 5)
        self.assertEqual(len(res.items), 150)
        calls2 = []
        post2, _ = self.make_post(items, 200, calls2)
        res2 = query_code_announcements(post2, code="600000", org_id="gssh0600000",
                                        start_date=date(2025, 12, 23), end_date=date(2025, 12, 30),
                                        page_cap=2, page_size=30)
        self.assertTrue(res2.truncated)
        self.assertEqual(res2.pages_fetched, 2)
        self.assertEqual(len(calls2), 2)

    def test_request_payload_headers_and_parse_error(self):
        calls = []
        post, _ = self.make_post({1: [ann_item()]}, 1, calls)
        res = fetch_announcement_page(post, code="600000", org_id="gssh0600000", page_num=1,
                                      start_date=date(2025, 12, 23), end_date=date(2025, 12, 30),
                                      timeout_seconds=7)
        self.assertEqual(res["totalAnnouncement"], 1)
        self.assertEqual(calls[0]["url"], "http://www.cninfo.com.cn/new/hisAnnouncement/query")
        self.assertEqual(calls[0]["timeout"], 7)
        self.assertIn("hakira-cloud-project/PHASE3-04-POC", calls[0]["headers"]["User-Agent"])
        self.assertEqual(calls[0]["headers"]["Referer"], "http://www.cninfo.com.cn/")
        empty_zero = lambda *a, **k: (200, b'{"totalAnnouncement": 0, "announcements": null}')
        res = fetch_announcement_page(empty_zero, code="600000", org_id="gssh0600000", page_num=1,
                                      start_date=date(2025, 12, 23), end_date=date(2025, 12, 30))
        self.assertEqual(res["announcements"], [])
        # A missing/non-list field is still invalid when there are supposed to be rows.
        bad = lambda *a, **k: (200, b'{"totalAnnouncement": 1}')
        with self.assertRaises(AnnouncementFetchError) as cm:
            fetch_announcement_page(bad, code="600000", org_id="gssh0600000", page_num=1,
                                    start_date=date(2025, 12, 23), end_date=date(2025, 12, 30))
        self.assertEqual(cm.exception.code, "PARSE_ERROR")

    def test_http_classification(self):
        def raising(exc):
            def post(*a, **k):
                raise exc
            return post
        cases = [
            (lambda *a, **k: (429, b"{}"), "RATE_LIMITED"),
            (lambda *a, **k: (500, b"{}"), "HTTP_500"),
            (raising(HttpTimeoutError("t")), "HTTP_TIMEOUT"),
            (raising(TimeoutError("t")), "HTTP_TIMEOUT"),
            (raising(HttpConnectionError("c")), "HTTP_ERROR"),
            (lambda *a, **k: (200, b"not-json"), "PARSE_ERROR"),
            (lambda *a, **k: (200, b"[]"), "PARSE_ERROR"),
        ]
        for post, expected in cases:
            with self.subTest(expected=expected):
                with self.assertRaises(AnnouncementFetchError) as cm:
                    fetch_announcement_page(post, code="600000", org_id="gssh0600000", page_num=1,
                                            start_date=date(2025, 12, 23), end_date=date(2025, 12, 30))
                self.assertEqual(cm.exception.code, expected)


class OrgMapAndCoverageTest(unittest.TestCase):
    def test_parse_org_map_and_invalid_payload(self):
        payload = {"stockList": [
            {"code": "600000", "orgId": "gssh0600000", "zwjc": "浦发银行"},
            {"code": "000001", "orgId": "gssz0000001"},
            {"code": "", "orgId": "skip"},
        ]}
        self.assertEqual(parse_org_map(payload),
                         {"600000": "gssh0600000", "000001": "gssz0000001"})
        for bad in ({}, {"stockList": []}, [], {"stockList": "x"}):
            with self.subTest(bad=bad):
                with self.assertRaises(AnnouncementFetchError) as cm:
                    parse_org_map(bad)
                self.assertEqual(cm.exception.code, "ORG_MAP_UNAVAILABLE")

    def test_cache_refreshes_once_per_day_and_falls_back_to_last_good(self):
        cache = OrgMapCache()
        calls = []
        def good():
            calls.append("good")
            return {"600000": "gssh0600000"}
        day1 = date(2025, 12, 30)
        day2 = date(2025, 12, 31)
        self.assertEqual(cache.get_map(day1, good), {"600000": "gssh0600000"})
        self.assertEqual(cache.get_map(day1, good), {"600000": "gssh0600000"})
        self.assertEqual(len(calls), 1)
        self.assertEqual(cache.get_map(day2, good), {"600000": "gssh0600000"})
        self.assertEqual(len(calls), 2)
        def bad():
            calls.append("bad")
            raise AnnouncementFetchError("ORG_MAP_UNAVAILABLE", "down")
        day3 = date(2026, 1, 1)
        self.assertEqual(cache.get_map(day3, bad), {"600000": "gssh0600000"})
        self.assertEqual(cache.get_map(day3, bad), {"600000": "gssh0600000"})
        self.assertEqual(calls.count("bad"), 1)
        fresh = OrgMapCache()
        with self.assertRaises(AnnouncementFetchError) as cm:
            fresh.get_map(day1, bad)
        self.assertEqual(cm.exception.code, "ORG_MAP_UNAVAILABLE")

    def test_fetch_org_map_wraps_transport_failures(self):
        bad = lambda *a, **k: (500, b"")
        with self.assertRaises(AnnouncementFetchError) as cm:
            fetch_org_map(bad)
        self.assertEqual(cm.exception.code, "ORG_MAP_UNAVAILABLE")
        good = lambda *a, **k: (200, json.dumps({"stockList": [
            {"code": "600000", "orgId": "gssh0600000"}]}).encode())
        self.assertEqual(fetch_org_map(good), {"600000": "gssh0600000"})

    def test_split_targets_only_stocks_on_sse_szse_with_org_id(self):
        codes = ["600000", "000001", "510300", "830001", "600009"]
        instruments = {
            "600000": {"market": "SSE", "asset_type": "STOCK"},
            "000001": {"market": "SZSE", "asset_type": "STOCK"},
            "510300": {"market": "SSE", "asset_type": "ETF"},
            "830001": {"market": "BSE", "asset_type": "STOCK"},
            "600009": {"market": "SSE", "asset_type": "STOCK"},
        }
        org_map = {"600000": "gssh0600000", "000001": "gssz0000001",
                   "510300": "gssh0510300", "830001": "bj830001"}
        covered, uncovered = split_announcement_targets(codes, instruments, org_map)
        self.assertEqual([c["code"] for c in covered], ["000001", "600000"])
        self.assertEqual([c["org_id"] for c in covered], ["gssz0000001", "gssh0600000"])
        self.assertEqual(uncovered, ["510300", "600009", "830001"])


class AnnouncementItemsTest(unittest.TestCase):
    def test_mixed_page_counts_and_dedupe(self):
        items = [
            ann_item(),
            ann_item(secCode="000001"),
            ann_item(announcementTitle=""),
            ann_item(),  # duplicate announcementId
            ann_item(announcementId="1224905575", announcementTitle="关于对外投资暨关联交易的公告"),
        ]
        res = parse_announcement_items(items, query_code="600000", org_id="gssh0600000",
                                       fetched_at=FETCHED_AT)
        self.assertIsInstance(res, ParsedAnnouncements)
        self.assertEqual(res.raw_count, 5)
        self.assertEqual(len(res.items), 2)
        self.assertEqual(res.skipped_invalid, 1)
        self.assertEqual(res.skipped_mismatch, 1)
        self.assertEqual(res.skipped_duplicate, 1)
        self.assertFalse(res.all_invalid)
        self.assertEqual(res.error_codes, [])

    def test_all_invalid_is_parse_error(self):
        res = parse_announcement_items([{"announcementId": "x"}, {"secCode": "600000"}],
                                       query_code="600000", org_id="gssh0600000",
                                       fetched_at=FETCHED_AT)
        self.assertTrue(res.all_invalid)
        self.assertEqual(res.skipped_invalid, 2)
        self.assertEqual(res.error_codes, ["PARSE_ERROR"])
        self.assertEqual(res.items, [])

    def test_future_item_skipped_with_failure_code(self):
        future_ms = int((FETCHED_AT + timedelta(seconds=61)).timestamp() * 1000)
        res = parse_announcement_items([ann_item(announcementTime=future_ms)],
                                       query_code="600000", org_id="gssh0600000",
                                       fetched_at=FETCHED_AT)
        self.assertEqual(res.items, [])
        self.assertEqual(res.skipped_future, 1)
        self.assertIn("ANNOUNCEMENT_TIME_FUTURE", res.error_codes)

    def test_duplicate_ids_across_pages_honour_shared_seen_set(self):
        seen = set()
        res1 = parse_announcement_items([ann_item()], query_code="600000",
                                        org_id="gssh0600000", fetched_at=FETCHED_AT, seen_ids=seen)
        res2 = parse_announcement_items([ann_item()], query_code="600000",
                                        org_id="gssh0600000", fetched_at=FETCHED_AT, seen_ids=seen)
        self.assertEqual(len(res1.items), 1)
        self.assertEqual(res2.items, [])
        self.assertEqual(res2.skipped_duplicate, 1)


class PublishedCursorTest(unittest.TestCase):
    def test_same_code_same_hash_is_suppressed(self):
        raw = norm()
        key = published_key(raw.announcement_id, raw.code, raw.content_hash)
        cursor = {"published": [key]}
        kept, skipped = filter_unpublished([raw], cursor)
        self.assertEqual(kept, [])
        self.assertEqual(skipped, 1)
        self.assertEqual(filter_unpublished([raw], {})[0], [raw])

    def test_new_code_or_new_hash_is_publishable(self):
        raw_600000 = norm(ann_item(secCode="600000"))
        key_600000 = published_key(raw_600000.announcement_id, "600000", raw_600000.content_hash)
        cursor = {"published": [key_600000]}
        raw_000001 = norm(ann_item(secCode="000001"), query_code="000001")
        self.assertEqual(raw_600000.content_hash, raw_000001.content_hash)
        kept, skipped = filter_unpublished([raw_000001], cursor)
        self.assertEqual(len(kept), 1)  # new code: key includes code -> re-publishable
        self.assertEqual(skipped, 0)
        revised = norm(ann_item(secCode="600000", announcementTitle="关于收到监管警示函的公告（修订）"))
        kept2, _ = filter_unpublished([revised], cursor)
        self.assertEqual(len(kept2), 1)  # new contentHash -> re-publishable for revision
        self.assertNotEqual(revised.content_hash, raw_600000.content_hash)

    def test_repeated_polling_does_not_republish(self):
        raw = norm()
        cursor = {}
        published = 0
        for _ in range(3):
            kept, _ = filter_unpublished([raw], cursor)
            for ann in kept:
                published += 1
                cursor = with_published(
                    cursor,
                    [published_key(ann.announcement_id, ann.code, ann.content_hash)],
                )
        self.assertEqual(published, 1)
        self.assertEqual(len(cursor["published"]), 1)

    def test_with_published_keeps_order_dedupes_and_caps_to_last_keys(self):
        cursor = {"windowStart": "2025-12-23", "published": ["a", "b", "c"]}
        out = with_published(cursor, ["b", "d"], limit=3)
        self.assertEqual(out["published"], ["b", "c", "d"])
        self.assertEqual(out["windowStart"], "2025-12-23")
        self.assertEqual(cursor["published"], ["a", "b", "c"])  # input not mutated
        many = with_published({}, [str(i) for i in range(10)], limit=5)
        self.assertEqual(many["published"], ["5", "6", "7", "8", "9"])
        self.assertEqual(len(with_published({}, [str(i) for i in range(6000)])["published"]), 5000)


if __name__ == "__main__":
    unittest.main()
