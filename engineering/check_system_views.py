"""Exercise compiled system pages in Chromium. Only synthetic responses, never a real archive or maintenance operation."""

import csv
import re
import sys
from collections import Counter
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from playwright.sync_api import sync_playwright

BUILD = Path(sys.argv[1]).resolve()
UA = "SampleAgent/2.0 " + "a" * 340 + "  "
FENCE = "9007199254740993"
HOST = "studio.invalid"


def page(rows, q, **extra):
    limit, current = int(q["size"]), int(q["page"])
    start = (current - 1) * limit
    return dict(
        items=rows[start : start + limit],
        total=len(rows),
        page=current,
        size=limit,
        **extra
    )


def fixture(endpoint, q):
    now = "2026-12-26T11:50:00Z"
    if endpoint == "me":
        return dict(role="ADMIN", admin=True)
    if endpoint == "sites":
        return dict(enabled=False, current=HOST, items=[])
    if endpoint == "orders/options":
        return dict(products=[], operators=[dict(name="示例投手")], currencies=["USD"])
    if endpoint == "orders/report":
        return dict(summary=dict(revenueMinor=4567, cardSubmittedOrders=4, cardSubmittedPaidOrders=3), **q)
    if endpoint == "orders":
        pending = q.get("status") == "PENDING"
        return page([dict(id="pending-1" if pending else "test-1", status="PENDING" if pending else "PAID",
                          currency="USD", mode="live", price_minor=200, created_at=now,
                          paid_at=None if pending else now)], q)
    if endpoint == "search/users":
        user = "unassigned" if q.get("attribution") == "missing" else "previous"
        return dict(items=[dict(subject=user, status="ACTIVE", account_kind="EMAIL")],
                    page=1, pageSize=int(q["size"]), total=1)
    if endpoint in ("billing/failures", "traffic/analytics/groups", "traffic/analytics/details"):
        return page([], q)
    if endpoint == "playback-quality":
        return dict(options=dict(device=["iOS"]), groups=[], trend=[],
                    health=dict(stale=False, visits=100, active={"全站推广 · 开播率": "70.0% < 85%"}))
    if endpoint in ("traffic/analytics/options", "traffic/options"):
        return dict(links=[], operators=[], accounts=[], currencies=[], products=[], pixels=[])
    if endpoint == "dramas":
        return []
    if endpoint == "logs/status":
        return dict(archiveEnabled=True, r2Enabled=True, running=False)
    if endpoint == "logs/archives":
        return page(
            [
                dict(
                    id=5,
                    created_at=now,
                    coverageFrom=now,
                    coverageUntil=now,
                    bytes=900,
                    record_count=50,
                )
            ],
            q,
        )
    if endpoint == "logs" or endpoint.startswith("logs/"):
        rows = [
            dict(
                id=i,
                created_at=now,
                module="HTTP",
                category="ACCESS",
                trace_id=("%032x" % (i // 2 + 1)),
                method="GET",
                path="/api/test",
                message="GET /api/test",
                status=503 if i % 2 else 200,
                duration_ms=1100 if i % 2 else 12,
                level="ERROR" if i % 2 else "INFO",
            )
            for i in range(50)
        ]
        if endpoint.startswith("logs/detail/"):
            return dict(rows[int(endpoint.split("/")[-1])], stack="Local test stack")
        for key in ("trace_id", "module", "path", "category"):
            if q.get(key):
                rows = [r for r in rows if r[key] == q[key]]
        if q.get("q"):
            rows = [r for r in rows if q["q"] in r["trace_id"]]
        if q.get("http"):
            rows = [r for r in rows if str(r["status"])[0] == q["http"][0]]
        if q.get("min_ms"):
            rows = [r for r in rows if r["duration_ms"] >= int(q["min_ms"])]
        counts = Counter(r["level"] for r in rows)
        if q.get("level"):
            rows = [r for r in rows if r["level"] == q["level"]]
        return page(rows, q, levelCounts=counts, levels=[], snapshot="log-window")
    counts = dict(total=40, blocked=20, allowed=20, AI_AGENT=20, CRAWLER_VERIFIED=20)
    if endpoint == "bot-traffic/summary":
        return dict(
            q,
            today=counts,
            last7=counts,
            last30=counts,
            range=counts,
            retentionDays=90,
            throughId=FENCE,
            trend=[dict(day=q["from"], **counts), dict(day=q["to"], **counts)],
            ranksDeferred=True,
        )
    if endpoint == "bot-traffic/ranking":
        assert q["throughId"] == FENCE
        sample = {
            "ip": dict(ip="192.0.2.1", country="US"),
            "path": dict(path="/"),
            "ua": dict(ua=UA),
        }[q["by"]]
        return dict(items=[dict(**sample, last_at=now, **counts)])
    if endpoint == "bot-traffic":
        return page(
            [
                dict(
                    id=i,
                    created_at=now,
                    action="BLOCKED" if i % 2 else "ALLOWED",
                    kind="AI_AGENT" if i % 2 else "CRAWLER_VERIFIED",
                    status=403 if i % 2 else 200,
                    path="/",
                    host=HOST,
                    ua=UA,
                    country="US",
                    method="GET",
                    ip="192.0.2.1",
                )
                for i in range(40)
            ],
            q,
            snapshot="bot-window",
        )
    return {}


def button(scope, name):
    return scope.get_by_role("button", name=name, exact=True).first


def dimensions(pg):
    assert pg.evaluate("document.documentElement.scrollWidth <= innerWidth + 1")
    assert pg.evaluate(
        """()=>Array.from(document.querySelectorAll('.sys-table,dialog[open] .studio-dialog-body'))
        .every(e=>!e.offsetWidth || e.scrollWidth<=e.clientWidth+1)"""
    )
    for dialog in pg.locator("dialog[open]").all():
        assert dialog.evaluate(
            """d=>[...d.querySelectorAll('.studio-dialog-body,.sys-table')]
            .filter(e=>e.closest('dialog')===d && e.scrollHeight>e.clientHeight+2 &&
              /(auto|scroll)/.test(getComputedStyle(e).overflowY)).length<=1"""
        )


def exercise(browser, site, width):
    pg = browser.new_page(
        viewport={"width": width, "height": 844 if width < 800 else 900},
        service_workers="block",
    )
    pg.set_default_timeout(6500)
    requests, errors, failures = [], [], {}
    pg.on("pageerror", lambda e: errors.append(str(e)[:100]))

    def route(intercept):
        req = intercept.request
        u = urlparse(req.url)
        if u.hostname != HOST:
            return intercept.abort()
        if req.method != "GET":
            errors.append("unexpected write: " + u.path)
            return intercept.abort()
        if u.path.startswith("/api/"):
            endpoint = u.path.removeprefix("/api/admin/")
            q = {k: v[0] for k, v in parse_qs(u.query).items()}
            requests.append((endpoint, q))
            if endpoint in failures:
                status = failures.pop(endpoint)
                if not status:
                    return intercept.abort()
                return intercept.fulfill(
                    status=status, json=dict(code=status, msg="模拟读取失败")
                )
            return intercept.fulfill(json=dict(code=0, data=fixture(endpoint, q)))
        file = (
            BUILD / site / ("index.html" if u.path.startswith("/admin") else u.path[1:])
        )
        if not file.is_file():
            return intercept.abort()
        return intercept.fulfill(
            path=file,
            content_type=(
                "application/javascript"
                if file.suffix == ".js"
                else "text/css" if file.suffix == ".css" else None
            ),
        )

    pg.route("**/*", route)

    def last(name):
        return [q for endpoint, q in requests if endpoint == name][-1]

    def action(scope, name, endpoint):
        with pg.expect_response(
            lambda r: urlparse(r.url).path == "/api/admin/" + endpoint
        ):
            button(scope, name).click()

    try:
        failures["orders/options"] = 500
        pg.goto("https://" + HOST + "/admin/orders")
        pg.locator(".orders-error[role=alert]").wait_for()
        action(pg, "重新查询", "orders")
        assert sum(name == "orders/options" for name, _ in requests) == 2
        rate = pg.locator(".orders-summary article").filter(has_text="支付成功率")
        rate.get_by_text("75.00%", exact=True).wait_for()
        assert "3 / 4 笔" in rate.inner_text() and "仅会话过期" in rate.inner_text()
        form = pg.get_by_role("form", name="订单查询")
        form.get_by_label("订单编号", exact=True).wait_for()
        assert form.locator(".orders-fields > :visible").count() == 10
        for removed in ("套餐", "权益类型", "币种", "支付模式"):
            assert not form.locator("label").filter(has_text=re.compile("^" + removed)).count()
        assert form.get_by_label(re.compile("^订单类型")).is_visible()
        assert form.get_by_label(re.compile("^列表日期依据")).is_visible()
        assert not pg.locator("dialog[open]").count()
        dimensions(pg)
        button(pg, "定位筛选").click()
        assert form.evaluate("el => document.activeElement === el")
        assert not pg.locator("dialog[open]").count()
        form.get_by_label("订单编号", exact=True).fill("test-1")
        form.get_by_label("下单与注册日期").select_option("FIRST_DAY")
        assert button(pg.locator(".orders-list"), "导出当前页").is_disabled()
        action(form, "查询订单", "orders")
        assert last("orders")["orderId"] == "test-1"
        assert last("orders")["registrationTiming"] == "FIRST_DAY"
        assert last("orders")["currency"] == "USD" and last("orders")["mode"] == "all"
        action(pg, "已支付订单", "orders")
        assert last("orders")["status"] == "PAID" and last("orders")["orderId"] == "test-1"
        failures["orders"] = 500
        action(pg, "待支付", "orders")
        pg.locator(".orders-error[role=alert]").wait_for()
        assert "active" in button(pg, "已支付订单").get_attribute("class")
        assert button(pg.locator(".orders-list"), "导出当前页").is_disabled()
        assert button(pg.locator(".orders-list"), "详情").is_disabled()
        action(pg, "重新查询", "orders")
        assert last("orders")["status"] == "PENDING"
        pg.locator(".orders-list tbody").get_by_text("pending-1").wait_for()
        assert button(pg.locator(".orders-list"), "导出当前页").is_enabled()
        with pg.expect_download() as download:
            button(pg.locator(".orders-list"), "导出当前页").click()
        with download.value.path().open(encoding="utf-8-sig", newline="") as stream:
            rows = list(csv.DictReader(stream))
        assert [(row["订单编号"], row["状态"]) for row in rows] == [("pending-1", "PENDING")]
        date_field = form.get_by_label("列表日期依据")
        date_field.select_option("paid")
        action(form, "查询订单", "orders")
        assert last("orders")["status"] == "PAID" and last("orders")["dateField"] == "paid"
        assert last("orders")["orderId"] == "test-1" and last("orders")["registrationTiming"] == "FIRST_DAY"
        pg.locator('.orders-list[aria-busy="false"]').wait_for()
        assert "active" in button(pg, "已支付订单").get_attribute("class")
        assert button(pg, "待支付").is_disabled()
        date_field.select_option("created")
        action(pg, "未支付订单", "orders")
        assert last("orders")["status"] == "UNPAID" and last("orders")["dateField"] == "created"
        form.get_by_label("订单类型").select_option("ACTIVE")
        action(form, "查询订单", "orders")
        assert last("orders")["status"] == "PAID" and last("orders")["purchaseType"] == "ACTIVE"
        pg.locator('.orders-list[aria-busy="false"]').wait_for()
        assert last("orders")["dateField"] == "created" and button(pg, "未支付订单").is_disabled()
        action(pg, "已支付订单", "orders")
        button(pg, "放大查看订单列表").click()
        pg.get_by_role("dialog", name="订单列表").wait_for()
        pg.keyboard.press("Escape")
        pg.locator("dialog[open]").first.wait_for(state="detached")
        assert form.get_by_label("订单编号", exact=True).input_value() == "test-1"
        action(form, "核对正式主动付款", "orders")
        payment = last("orders")
        assert payment["mode"] == "live" and payment["purchaseType"] == "ACTIVE"
        assert payment["dateField"] == "paid" and payment["status"] == "PAID"
        pg.locator('.orders-list[aria-busy="false"]').wait_for()
        for label in ("未支付订单", "待支付", "已过期", "已取消"):
            assert button(pg, label).is_disabled()
        action(form, "重置筛选", "orders")
        assert not {"orderId", "status", "registrationTiming"}.intersection(last("orders"))
        assert form.is_visible()

        failures["orders"] = 403
        action(pg, "待支付", "orders")
        pg.locator(".orders-error[role=alert]").wait_for()
        assert not pg.locator(".orders-list .orders-identity").count()
        assert "$45.67" not in pg.locator(".orders-summary").inner_text()
        assert button(pg.locator(".orders-list"), "导出当前页").is_disabled()

        pg.goto("https://" + HOST + "/admin?panel=users")
        users = pg.locator(".users-panel")
        users.get_by_text("previous", exact=True).wait_for()
        paid = users.get_by_label("付费状态")
        paid.select_option("no")
        users.get_by_label("账户类型").select_option("EMAIL")
        failures["search/users"] = 500
        users.get_by_label("投手归属").select_option("missing")
        users.get_by_role("alert").wait_for()
        assert users.get_by_text("previous", exact=True).is_visible()
        assert not button(users, "人工归属").count()
        assert button(users, "改昵称").is_disabled()
        action(users, "重试", "search/users")
        users.get_by_text("unassigned", exact=True).wait_for()
        assert last("search/users")["attribution"] == "missing"
        assert paid.is_disabled() and paid.input_value() == "live"
        assert "paid" not in last("search/users") and last("search/users")["accountKind"] == "EMAIL"
        assert button(users, "人工归属").is_enabled()
        users.get_by_label("投手归属").select_option("")
        users.get_by_text("previous", exact=True).wait_for()
        assert paid.is_enabled() and paid.input_value() == "no"
        assert last("search/users")["paid"] == "no" and "attribution" not in last("search/users")
        users.get_by_label("投手归属").select_option("missing")
        users.get_by_text("unassigned", exact=True).wait_for()
        failures["search/users"] = 403
        action(users, "查询", "search/users")
        users.get_by_role("alert").wait_for()
        assert not users.get_by_text("unassigned", exact=True).count()
        assert not button(users, "改昵称").count()
        dimensions(pg)

        pg.goto("https://" + HOST + "/admin/traffic")
        traffic = pg.get_by_role("form", name="投流数据筛选")
        term = traffic.get_by_placeholder("链接、投流 ID、账户、投手")
        term.fill("example")
        action(traffic, "应用筛选", "traffic/analytics/report")
        assert last("traffic/analytics/report")["q"] == "example" and term.is_visible()
        action(traffic, "重置", "traffic/analytics/report")
        assert "q" not in last("traffic/analytics/report")
        dimensions(pg)

        pg.goto("https://" + HOST + "/admin?panel=quality")
        pg.locator(".quality-panel [role=status]").get_by_text("1 项告警", exact=True).wait_for()
        assert "全站推广 · 开播率" in pg.locator(".quality-panel [role=status]").inner_text()
        assert pg.locator(".studio-nav button").filter(has_text="播放质量监控").text_content().strip() == "播放质量监控"
        assert not any(endpoint == "playback-quality/alerts" for endpoint, _ in requests)
        quality = pg.locator(".quality-filters")
        with pg.expect_response(lambda r: "device=iOS" in r.url):
            quality.get_by_label("设备").select_option("iOS")
        assert quality.locator("select:visible").count() == 6
        action(quality, "重置筛选", "playback-quality")
        assert "device" not in last("playback-quality")
        dimensions(pg)

        pg.goto("https://" + HOST + "/admin/logs")
        pg.locator(".log-events tr[data-level]").first.wait_for()
        if width < 700:
            button(pg, "夜间模式").click()
        dimensions(pg)
        assert last("logs")["from"] == last("logs")["to"]
        assert not any(x[0] == "logs/archives" for x in requests)
        button(pg, "近 7 天").click()
        pg.wait_for_function(
            "document.querySelector('.log-events').getAttribute('aria-busy')==='false'"
        )
        assert last("logs")["from"] != last("logs")["to"]
        action(pg, "错误 25", "logs")
        assert last("logs")["level"] == "ERROR"
        pg.locator(".logs-trace").first.click()
        trace = pg.get_by_role("dialog", name="同一追踪编号的日志")
        trace.locator("tr[data-level]").first.wait_for()
        assert trace.locator("tr[data-level]").count() == 2
        assert set(last("logs")) == {"from", "to", "page", "size", "trace_id"}
        button(trace, "详情").click()
        pg.locator(".logs-detail pre").wait_for()
        dimensions(pg)
        pg.keyboard.press("Escape")
        pg.keyboard.press("Escape")
        pg.locator("dialog[open]").first.wait_for(state="detached")
        assert not button(pg, "精确筛选").count()
        assert pg.get_by_label("HTTP 状态段").is_visible()
        pg.get_by_label("HTTP 状态段").select_option("5xx")
        with pg.expect_response(lambda r: "min_ms=1000" in r.url):
            pg.get_by_label("最低耗时").select_option("1000")
        assert last("logs")["http"] == "5xx"
        dimensions(pg)
        action(pg, "清空条件", "logs")
        pg.get_by_role("searchbox").fill("draft")
        assert button(pg, "导出当前页").is_disabled()
        pg.get_by_role("searchbox").fill("")
        button(pg, "放大查看系统日志").click()
        focus = pg.get_by_role("dialog", name="系统日志")
        failures["logs"] = 0
        button(focus, "下一页").click()
        focus.get_by_role("alert").wait_for()
        assert focus.locator(".admin-pagination input").input_value() == "1"
        action(focus, "重试", "logs")
        assert last("logs")["page"] == "2" and last("logs")["snapshot"] == "log-window"
        dimensions(pg)
        pg.keyboard.press("Escape")
        action(pg, "刷新日志", "logs")
        assert "snapshot" not in last("logs")
        button(pg, "R2 历史归档").click()
        button(pg, "查看归档内容").click()
        archive = pg.get_by_role("dialog", name="归档内容")
        archive.locator("tr[data-level]").first.wait_for()
        action(archive, "下一页", "logs/archives/5")
        assert last("logs/archives/5")["page"] == "2"
        button(archive, "详情").click()
        action(pg, "在当前归档中追踪", "logs/archives/5")
        assert last("logs/archives/5")["q"] and last("logs/archives/5")["page"] == "1"
        dimensions(pg)
        pg.keyboard.press("Escape")
        pg.locator(".status-link").click()
        button(pg, "立即维护").click()
        button(pg, "取消").click()
        pg.keyboard.press("Escape")
        assert not errors, errors

        pg.goto("https://" + HOST + "/admin?panel=bot-traffic")
        pg.locator(".bot-metrics").wait_for()
        dimensions(pg)
        assert not any(x[0] == "bot-traffic" for x in requests)
        assert last("bot-traffic/summary").get("view") == "overview"
        assert all(
            q["by"] == "ip" for name, q in requests if name == "bot-traffic/ranking"
        )
        chart = pg.get_by_role("slider")
        chart.press("Home")
        assert chart.get_attribute("aria-valuenow") == "1"
        action(pg, "查看当日明细", "bot-traffic")
        assert last("bot-traffic")["from"] == last("bot-traffic")["to"]
        pg.keyboard.press("Escape")
        for option, field, expected in [
            ("IP 地址", "ip", "192.0.2.1"),
            ("访问路径", "path", "/"),
            ("User-Agent", "q", UA),
        ]:
            if field == "path":
                failures["bot-traffic/ranking"] = 500
            button(pg, option).click()
            if field == "path":
                pg.locator(".bot-ranking [role=alert]").wait_for()
                assert pg.locator(".bot-metrics").is_visible()
                action(pg.locator(".bot-ranking"), "重试", "bot-traffic/ranking")
            pg.locator(".bot-link").first.click()
            assert last("bot-traffic/ranking")["by"] == (
                "ua" if field == "q" else field
            )
            modal = pg.get_by_role("dialog", name="机器人判定明细")
            modal.locator(".bot-record").first.wait_for()
            assert last("bot-traffic")[field] == expected
            assert last("bot-traffic")["exact"] == field
            assert last("bot-traffic")["throughId"] == FENCE
            dimensions(pg)
            action(modal, "下一页", "bot-traffic")
            assert last("bot-traffic")["snapshot"] == "bot-window"
            action(modal, "读取最新", "bot-traffic")
            assert "throughId" not in last("bot-traffic") and "snapshot" not in last(
                "bot-traffic"
            )
            pg.keyboard.press("Escape")
        button(pg, "IP 地址").click()
        pg.locator(".bot-link").first.wait_for()
        assert [q["by"] for name, q in requests if name == "bot-traffic/ranking"] == [
            "ip",
            "path",
            "path",
            "ua",
        ]
        failures["bot-traffic/summary"] = 500
        button(pg, "刷新").click()
        pg.get_by_role("alert").wait_for()
        assert pg.locator(".bot-link").first.is_disabled()
        action(pg, "重试", "bot-traffic/summary")
        assert last("bot-traffic/summary")["fresh"] == "1"
        pg.get_by_role("alert").wait_for(state="detached")
        action(pg, "判定明细", "bot-traffic")
        pg.locator(".bot-table .bot-record").first.wait_for()
        assert "throughId" not in last("bot-traffic")
        assert not button(pg, "更多筛选").count()
        assert pg.get_by_label("IP 前缀").is_visible()
        pg.get_by_label("IP 前缀").fill("192.0.2.")
        action(pg, "查询", "bot-traffic")
        assert last("bot-traffic")["ip"] == "192.0.2." and "exact" not in last(
            "bot-traffic"
        )
        button(pg, "详情").click()
        dimensions(pg)
        action(pg, "仅看此 IP", "bot-traffic")
        assert last("bot-traffic")["exact"] == "ip"
        failures["bot-traffic"] = 403
        button(pg, "刷新").click()
        pg.get_by_role("alert").wait_for()
        assert pg.locator(".bot-record").count() == 0
        assert not errors, errors
        print("pass", site, width, flush=True)
    finally:
        pg.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", headless=True)
        for site in ("NOVA", "GLOWS"):
            for width in (1440, 390):
                exercise(browser, site, width)
        browser.close()
