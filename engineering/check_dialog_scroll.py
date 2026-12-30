"""Run against engineering/check_frontend.py output. Requests never leave Chromium."""

from pathlib import Path
import sys, mimetypes
from urllib.parse import urlparse, parse_qs
from playwright.sync_api import sync_playwright

build = Path(sys.argv[1]).resolve()
site = "NOVA"
domain = "studio.invalid"


def respond(p, q, domain, role):
    page = int(q.get("page", ["1"])[0])
    common = dict(
        items=[],
        total=0,
        summary={},
        page=page,
        pageSize=20,
        size=20,
        accounts=[],
        operators=[],
        dramas=[],
        currencies=["USD"],
        days=[],
        comparison=[],
        trend=[],
        thresholds={},
        overview={},
        currency="USD",
    )
    if p == "me":
        if role == "op":
            return dict(
                admin=False, role="OPERATOR", operator=dict(id=2, name="测试投手")
            )
        return dict(admin=True)
    if p == "operator/permissions":
        return dict(granted=["panel.marketing", "marketing.view", "marketing.returns"])
    if p == "sites":
        return dict(enabled=False, current=domain, items=[])
    if p == "marketing/options":
        common.update(defaultFrom="2026-12-01", defaultTo="2026-12-25")
    if p == "marketing/report":
        assert q.get("dashboard") == ["1"]
        common.update(
            {"from": "2026-12-01", "to": "2026-12-25"},
            dimension="OPERATOR",
            overview=dict(
                totalSpendMinor=42000, monthSpendMinor=20000,
                totalRecoveryMinor=82000, monthRecoveryMinor=28000, monthRoi=1.4,
                totalPaidUsers=105, monthPaidUsers=15, totalPaidOrders=132, monthPaidOrders=19,
                **({} if role == "op" else dict(totalRechargeMinor=102000, monthRechargeMinor=38000)),
            ),
            summary=dict(
                spendMinor=9600, customers=16, firstRevenueMinor=4800,
                periodPaidUsers=7, periodPaidOrders=11,
                firstRoi=0.5, health="LOSS", totalRoi=1.25,
            ),
            thresholds=dict(
                profitRoi=1.2, watchBand=0.1, zeroRevenueMinor=900, highSpendMinor=1500
            ),
            snapshot="mock-report",
            total=36,
            items=[
                dict(
                    day=f"2026-12-{i:02}",
                    operatorId=1,
                    resourceId="1",
                    label="示例",
                    firstRoi=0.5,
                    spendMinor=600,
                    spendRecorded=True,
                    firstRevenueMinor=300,
                    health="LOSS",
                    customers=1,
                )
                for i in range(1, 17)
            ],
        )
        if "hasDaily" not in q:
            common["roiDaily"] = {
                **{"from": "2026-12-01", "to": "2026-12-25"},
                "items": [
                    dict(day=f"2026-12-{i:02}", spendMinor=600, customers=1, windows=[])
                    for i in range(1, 25)
                ],
                "total": 24,
                "summary": dict(customers=24, spendMinor=14400, windows=[]),
                "days": [],
                "currency": "USD",
            }
    if p == "marketing/heatmap":
        windows = [{"from": i, "to": i, "label": "D" + str(i)} for i in range(12)]
        days = [
            dict(
                day=f"2026-12-{i:02}",
                paidOrders=12,
                paidCustomers=10,
                registrations=25,
                spendMinor=9500,
                spendRecorded=True,
                cells=[dict(win, revenueMinor=100, mature=True) for win in windows],
            )
            for i in range(25, 0, -1)
        ]
        common.update(
            items=days[(page - 1) * 20 : page * 20], total=25, windows=windows
        )
    if p == "marketing/payments":
        orders = [dict(id="test" + str(i), price_minor=100) for i in range(20)]
        common.update(
            items=orders,
            total=25,
            summary=dict(revenueMinor=2000, orders=20, customers=10),
        )
    if p in ("jobs", "dramas", "operator/library"):
        return []
    return common


def test(browser, role="admin"):
    pg = browser.new_page(
        viewport=dict(width=1650, height=827), service_workers="block"
    )
    pg.set_default_timeout(5500)
    messages = []
    pg.on("pageerror", lambda e: messages.append(str(e)[:125]))

    jobs = []
    requested = []
    fail_report = []
    fail_once = set()
    attempts = []
    failed_polls = []
    modes = []
    export_path = "/api/admin/marketing/exports"

    def route(r):
        req = r.request
        u = urlparse(req.url)
        p = u.path
        q = parse_qs(u.query)
        if u.hostname != domain:
            return r.abort()
        if p == "/api/auth/csrf":
            return r.fulfill(json={"code": 0, "data": {"token": "local-only"}})
        if p == export_path:
            if jobs and not failed_polls:
                failed_polls.append(True)
                return r.abort("failed")
            for job in jobs:
                job["status"] = "ready"
            return r.fulfill(json={"code": 0, "data": jobs})
        if p.startswith(export_path + "/") and req.method == "POST":
            assert req.headers.get("x-xsrf-token") == "local-only"
            requested.append(req.post_data_json)
            job = dict(
                id=str(len(jobs) + 1),
                kind=p.split("/")[-1],
                status="queued",
                range="2026-12-01_2026-12-25",
                createdAt="2026-12-25T18:00:00Z",
            )
            jobs.insert(0, job)
            return r.fulfill(status=202, json={"code": 0, "data": job})
        if p.startswith(export_path + "/") and p.endswith("/file"):
            return r.fulfill(
                body="day,amount\n2026-12-12,100", content_type="text/csv;charset=UTF-8"
            )
        if p.startswith("/api/admin/marketing/"):
            attempts.append((p.split("/")[-1], q.get("page"), q.get("size")))
            if p in fail_once:
                fail_once.remove(p)
                return r.abort("failed")
        if p == "/api/admin/marketing/report":
            modes.append(q.get("history", ["live"])[0])
            if fail_report:
                fail_report.pop()
                return r.abort("failed")
        if p in ("/api/admin/marketing/roi-summary", "/api/admin/marketing/settings"):
            messages.append("redundant query " + p)
            return r.abort()
        if p.startswith("/api/"):
            if req.method != "GET":
                messages.append("mutation " + p)
                return r.abort()
            p = p.removeprefix("/api/admin/")
            fresh_page = (
                p == "marketing/report" and "snapshot" in q and len(modes) in (3, 4)
            )
            if fresh_page:
                q.pop("hasDaily", None)
            data = respond(p, q, domain, role)
            if fresh_page:
                data["snapshot"] = "expired-" + str(len(modes))
                if len(modes) == 4:
                    data["roiDaily"]["items"] = data["roiDaily"]["items"][:5]
                    data["roiDaily"]["total"] = 5
            return r.fulfill(json=dict(code=0, data=data))
        file = (build / site) / (
            "index.html" if p.startswith("/admin") or p == "/" else p[1:]
        )
        if not file.is_file():
            return r.abort()
        return r.fulfill(
            path=str(file),
            content_type=(
                "application/javascript"
                if p.endswith(".js")
                else mimetypes.guess_type(p)[0]
            ),
        )

    pg.route("**/*", route)
    pg.goto("https://" + domain + "/admin/marketing")

    def click(t):
        pg.get_by_role("button", name=t, exact=True).first.click()

    # A scoped table style used to cover the numeric colour even though the
    # correct semantic attribute was present. Test the rendered foreground.
    def check_operator_view():
        if role != "op":
            return
        visible = pg.locator(".marketing-workspace").evaluate("""root => [
            root.innerText,
            ...[...root.querySelectorAll('[title],[aria-label]')].filter(el=>el.getClientRects().length)
              .map(el=>[el.title,el.getAttribute('aria-label')].join(' '))
        ].join(' ')""")
        # 手续费 means transaction fees, not a recurring payment.
        assert not any(term in visible.replace('手续费','') for term in ('续订','续费','总充 ROI','留存客户','管理员专属'))
        assert '仅主动充值' in visible

    pg.locator(".marketing-overview article").first.wait_for()
    pg.locator("#marketing-batches tbody td[data-metric]").first.wait_for()
    def verify_metrics():
        stats = pg.evaluate("""() => {
            const pick = (root, field) => document.querySelector(root + ' [data-metric="' + field + '"]')
            const header = '.marketing-overview', table = '#marketing-batches tbody'
            const fields = ['spend','income','rate']
            return {
                header: fields.map(key => getComputedStyle(pick(header,key).querySelector('strong')).color),
                surface: fields.map(key => getComputedStyle(pick(header,key)).backgroundColor),
                columns: ['spend','income'].map(key => getComputedStyle(pick(table,key)).color),
                stripes: [...document.querySelectorAll(table+' tr')].slice(0,3).map(row =>
                  [...new Set([...row.cells].map(cell=>getComputedStyle(cell).backgroundColor))]),
                heads: [...document.querySelectorAll('#marketing-batches thead tr')].map(row =>
                  getComputedStyle(row.cells[0]).backgroundColor),
                edges: ['thead tr:last-child','tbody tr:first-child'].map(selector =>
                  [...document.querySelector('#marketing-batches '+selector).cells]
                    .filter(cell=>cell.classList.contains('group-start')).map(cell=>cell.cellIndex)),
                overflow: document.documentElement.scrollWidth - innerWidth,
            }
        }""")
        assert len(set(stats['header'])) == len(set(stats['surface'])) == 3
        assert stats['columns'] == stats['header'][:2]
        # Stripes include pinned dates on wide screens and unpinned dates on mobile.
        odd, even, third = stats['stripes']
        assert odd == third and odd != even and len(odd) == len(even) == 1
        assert 'rgba(0, 0, 0, 0)' not in odd + even
        assert len(set(stats['heads'] + odd + even)) == 4
        assert stats['edges'][0] and stats['edges'][0] == stats['edges'][1]
        assert stats['overflow'] <= 1
        assert pg.locator('.marketing-kpis [data-metric="danger"] .metric-tag').inner_text() == (
            "尚未覆盖广告费 · 距目标 70 个百分点"
        )
        assert pg.locator('.marketing-kpis > article').count()==(6 if role=="op" else 8)
        receipts = pg.locator('.marketing-overview .receipt-card')
        labels = ['总回收','本月回收'] if role == 'op' else ['总充值','本月总充值']
        amounts = ['$820.00','$280.00'] if role == 'op' else ['$1,020.00','$380.00']
        check_operator_view()
        assert receipts.locator('span').all_inner_texts() == labels
        assert receipts.locator('strong').all_inner_texts() == amounts
        period = pg.locator('.period-receipts')
        assert period.count() == (1 if role == 'op' else 0)
        if role == 'op':
            assert '2026-12-01 至 2026-12-25' in period.inner_text()
            assert period.locator('dt').all_inner_texts() == ['充值人数','订单数']
            assert period.locator('dd[data-category]').all_inner_texts() == ['7 人','11 笔']
            assert receipts.locator('dt').all_inner_texts() == ['充值人数','订单数'] * 2
        assert receipts.locator('dd[data-category=people]').all_inner_texts() == ['105 人','15 人']
        assert receipts.locator('dd[data-category=orders]').all_inner_texts() == ['132 笔','19 笔']
        assert all(('仅主动充值' if role == 'op' else '含自动续订') in s for s in receipts.locator('small').all_inner_texts())
        assert pg.locator('.marketing-overview article').last.locator('strong').inner_text() == '140%'
        return stats

    pg.mouse.move(1, 1)
    assert pg.locator('html').get_attribute('data-studio-theme') == 'dim'
    dim = verify_metrics()
    # Highlight is local and reversible. It cannot change the report or its verdict.
    tbody = pg.locator('#marketing-batches tbody')
    values = tbody.inner_text()
    order_key = pg.locator('.metric-key [data-metric=orders]')
    order_key.click()
    if role == 'op':
        assert pg.locator('.period-receipts dd[data-category=orders]').evaluate(
            "el=>getComputedStyle(el).outlineStyle==='solid'")
    assert pg.locator('.receipt-counts dd[data-category=orders]').evaluate_all(
        "cells=>cells.length===2 && cells.every(cell=>getComputedStyle(cell).outlineStyle==='solid')")
    order_key.click()
    key = pg.locator('.metric-key [data-metric=people]')
    key.click()
    assert key.get_attribute('aria-pressed') == 'true'
    for selector in ['.marketing-kpis article', '#marketing-batches th', '#marketing-batches td']:
        assert pg.locator(selector+'[data-metric=people]').first.evaluate(
            'e=>getComputedStyle(e).outlineStyle === "solid"')
    assert tbody.locator('td[data-metric=income]').first.evaluate(
        'e=>getComputedStyle(e).outlineStyle === "none"')
    key.click()
    assert key.get_attribute('aria-pressed') == 'false' and tbody.inner_text() == values
    pg.locator('[data-theme-choice=day]').click()
    light = verify_metrics()
    assert dim['surface'] != light['surface']
    row = pg.locator("#marketing-batches tbody tr").nth(1)
    row.locator("td").nth(1).hover()
    highlighted = row.evaluate("el=>[...new Set([...el.cells].map(c=>getComputedStyle(c).backgroundColor))]")
    assert len(highlighted) == 1 and highlighted not in light['stripes']
    pg.mouse.move(1, 1)
    pg.locator('[data-theme-choice=night]').click()
    pg.set_viewport_size(dict(width=390,height=844))
    night = verify_metrics()
    assert light['header'] != night['header']
    assert pg.locator('.marketing-overview').bounding_box()['y'] < pg.locator('.marketing-filter').bounding_box()['y']
    pg.locator('[data-theme-choice=day]').click()
    pg.set_viewport_size(dict(width=1650,height=827))

    click("365 天批次热力表")
    tbl = pg.locator(".heatmap-scroll")
    tbl.locator("tbody tr").first.wait_for()

    def inspect(w, h, cls=".heatmap-scroll"):
        pg.set_viewport_size(dict(width=w, height=h))
        result = pg.locator(cls).first.evaluate("""e=>{
    const b=e.closest('.studio-dialog-body'), d=b.parentElement
    const bars=[d,b,...b.querySelectorAll('*')].filter(x=>x.closest('dialog')===d && x.clientHeight>0 && x.scrollHeight>x.clientHeight+1 && ['auto','scroll'].includes(getComputedStyle(x).overflowY))
    return {view:[innerWidth,innerHeight],height:e.clientHeight,bars:bars.map(x=>x.className),dx:b.scrollWidth-b.clientWidth,items:e.querySelectorAll("tbody tr").length}
   }""")
        print(role, cls, result, flush=True)

        assert (
            len(result["bars"]) <= 1 and result["dx"] <= 1 and result["height"] >= 110
        )
        if result["items"] > 12 and h < 1000:
            assert len(result["bars"]) == 1
        return result

    for w, h in [
        (1650, 827),
        (1366, 768),
        (1280, 720),
        (840, 550),
        (820, 640),
        (768, 1024),
        (390, 844),
        (360, 680),
        (320, 570),
        (844, 390),
        (1280, 520),
        (1024, 600),
        (1920, 1200),
    ]:
        result = inspect(w, h)
        if len(result["bars"]) and "heatmap-scroll" in result["bars"][0]:
            tup = tbl.evaluate(
                """e=>{e.scrollTo(888,360);let r=e.getBoundingClientRect(), th=e.querySelector('th').getBoundingClientRect();return [e.scrollTop,e.scrollLeft,th.y-r.y,th.x-r.x]}"""
            )
            assert tup[0] > 0 and abs(tup[2]) <= 2 and abs(tup[3]) <= 2, tup
            if w < 1350:
                assert tup[1] > 0, tup
            tbl.evaluate("e=>e.scrollTo(0,0)")
    inspect(1440, 900)
    tbl.evaluate("e=>e.scrollTo(144,332)")
    click("统计说明")
    pg.get_by_role("heading", name="统计说明").wait_for()
    check_operator_view()
    pg.keyboard.press("Escape")
    assert tbl.evaluate("e=>e.scrollTop") == 332
    # A failed request must not move controls away from the rows being shown.
    fail_once.add("/api/admin/marketing/heatmap")
    click("下一页")
    panel = pg.locator("dialog.insight-dialog")
    panel.get_by_role("alert").first.wait_for()
    assert panel.locator(".admin-pagination input").input_value() == "1"
    panel.get_by_role("button", name="重试").click()
    pg.wait_for_function(
        "document.querySelectorAll('.heatmap-scroll tbody tr').length===5"
    )
    assert tbl.evaluate("e=>e.scrollTop") == 0
    assert [q for q in attempts if q[0] == "heatmap"][-2:] == [("heatmap", ["2"], ["20"])] * 2
    fail_once.add("/api/admin/marketing/heatmap")
    panel.locator(".admin-pagination select").select_option("10")
    panel.get_by_role("alert").first.wait_for()
    assert panel.locator(".admin-pagination select").input_value() == "20"
    assert panel.locator(".admin-pagination input").input_value() == "2"
    panel.get_by_role("button", name="重试").click()
    pg.wait_for_function("document.querySelector('.insight-dialog .admin-pagination select').value==='10'")
    assert [q for q in attempts if q[0] == "heatmap"][-2:] == [("heatmap", ["1"], ["10"])] * 2
    panel.locator(".admin-pagination select").select_option("20")
    pg.wait_for_function("document.querySelector('.insight-dialog .admin-pagination select').value==='20'")
    click("按日到账")
    pg.locator(".daily-receipts tbody tr").first.wait_for()
    check_operator_view()
    inspect(390, 844)
    if role == "admin":
        pg.locator(".daily-receipts .heat-total button").first.click()
        pg.locator(".renewal-detail-table").wait_for()
        inspect(390, 844, ".renewal-detail-table")
        inspect(1440, 828, ".renewal-detail-table")
        detail = pg.locator("dialog.renewal-detail")
        fail_once.add("/api/admin/marketing/payments")
        detail.get_by_role("button", name="下一页").click()
        detail.get_by_role("alert").first.wait_for()
        assert detail.locator(".admin-pagination input").input_value() == "1"
        detail.get_by_role("button", name="重试").click()
        pg.wait_for_function("document.querySelector('.renewal-detail .admin-pagination input').value==='2'")
        assert [q for q in attempts if q[0] == "payments"][-2:] == [("payments", ["2"], ["20"])] * 2
        pg.keyboard.press("Escape")
    pg.keyboard.press("Escape")
    pg.locator(".heatmap-scroll").wait_for(state="detached")
    pg.set_viewport_size(dict(width=1280, height=700))
    pg.locator(".roi-summary .admin-pagination").get_by_role(
        "button", name="下一页"
    ).click()
    pg.wait_for_function(
        "document.querySelector('.roi-summary .admin-pagination input').value==='2'"
    )
    assert modes == ["daily"]
    trigger = pg.get_by_role("button", name="放大查看每日批次对比")
    trigger.evaluate("e=>e.scrollIntoView({block:'center',behavior:'instant'})")
    original_y = pg.evaluate("scrollY")
    trigger.click()
    d = pg.get_by_role("dialog", name="每日批次对比")
    d.locator(".report-scroll").wait_for()
    assert d.evaluate(
        "el=>el.querySelector('.studio-dialog-body').scrollHeight<=el.querySelector('.studio-dialog-body').clientHeight+1"
    )
    d.get_by_role("button", name="下一页").click()
    pg.wait_for_function(
        "document.querySelector('.studio-table-dialog .admin-pagination input').value==='2'"
    )
    pg.keyboard.press("Escape")
    d.wait_for(state="detached")
    assert pg.locator(".roi-summary .admin-pagination input").input_value() == "2"
    assert abs(pg.evaluate("scrollY") - original_y) < 3
    assert modes == ["daily", "daily"]
    # A one-minute snapshot may expire while reading details. Keep the other
    # table's location when the server issues a fresh snapshot for the same query.
    pager = pg.locator("#marketing-batches .admin-pagination")
    pager.get_by_role("button", name="上一页").click()
    pg.wait_for_function(
        "document.querySelector('#marketing-batches .admin-pagination input').value==='1'"
    )
    assert (
        pg.locator(".roi-summary .admin-pagination input").input_value() == "2"
    ), "lost daily page after expiry"
    pager.get_by_role("button", name="下一页").click()
    pg.wait_for_function(
        "document.querySelector('#marketing-batches .admin-pagination input').value==='2'"
    )
    assert pg.locator(".roi-summary .admin-pagination input").input_value() == "1"
    assert pg.locator(".roi-summary tbody tr").count() == 5
    # Simulate losing the network while paging inside the modal on both layouts.
    if role == "op":
        pg.set_viewport_size(dict(width=390, height=844))
    trigger.click()
    fail_once.add("/api/admin/marketing/report")
    d.get_by_role("button", name="上一页").click()
    d.get_by_role("alert").first.wait_for()
    assert d.locator(".admin-pagination input").input_value() == "2"
    assert d.evaluate("""el=>{
        const body=el.querySelector('.studio-dialog-body')
        const pager=el.querySelector('.admin-pagination').getBoundingClientRect()
        return body.scrollHeight<=body.clientHeight+1 && pager.bottom<=innerHeight
    }""")
    if role == "op":
        pg.set_viewport_size(dict(width=350, height=520))
        assert d.evaluate("""el=>{
            const body=el.querySelector('.studio-dialog-body')
            const table=el.querySelector('.report-scroll')
            return body.scrollHeight>body.clientHeight && table.scrollHeight<=table.clientHeight+1 &&
                body.scrollWidth<=body.clientWidth+1 && table.clientHeight>table.querySelector('thead').offsetHeight+50
        }""")
        pg.set_viewport_size(dict(width=390, height=844))
    d.get_by_role("button", name="重试").click()
    pg.wait_for_function("document.querySelector('.studio-table-dialog .admin-pagination input').value==='1'")
    assert [q for q in attempts if q[0] == "report"][-2:] == [("report", ["1"], ["20"])] * 2
    assert modes[-1] == "live"
    pg.keyboard.press("Escape")
    d.wait_for(state="detached")
    if role == "admin":
        fail_report.append(True)
        click("今天")
        pg.locator(".marketing-error").filter(has_text="保留上次成功结果").wait_for()
        assert pg.locator("#marketing-batches").is_visible()
        assert pg.get_by_role("button", name="导出表格", exact=True).is_disabled()
        assert pg.get_by_role("button", name="导出 ROI 汇总", exact=True).is_disabled()
        click("重试")
        pg.locator(".marketing-error").wait_for(state="detached")
        assert modes[-1] == "live"
        with pg.expect_download(timeout=10000) as export:
            click("导出表格")
        assert export.value.suggested_filename.startswith("marketing-roi-")
        assert "columns" in requested[0] and "actions" not in requested[0]["columns"]
        with pg.expect_download() as roi:
            click("导出 ROI 汇总")
        assert roi.value.suggested_filename.startswith("roi-summary-")
        assert all("history" not in q and "snapshot" not in q for q in requested)
        assert pg.get_by_role("button", name="下载 CSV", exact=True).count() == 2
        pg.set_viewport_size(dict(width=390, height=844))
        assert pg.locator(".export-panel").evaluate(
            "e => e.scrollWidth <= e.clientWidth+1"
        )
        with pg.expect_response(lambda res: "/api/admin/marketing/report?" in res.url):
            click("刷新数据")
        assert modes[-1] == "live"
        pg.reload()
        pg.get_by_role("button", name="展开", exact=False).filter(
            has_text="导出记录"
        ).click()
        with pg.expect_download() as again:
            pg.get_by_role("button", name="下载 CSV", exact=True).first.click()
        assert again.value.suggested_filename == roi.value.suggested_filename
        assert len(requested) == 2 and failed_polls == [True]
    assert not messages, messages
    pg.close()


with sync_playwright() as p:
    browser = p.chromium.launch(channel="chrome", headless=True)
    for role in ["admin", "op"]:
        test(browser, role)
    browser.close()
print("pass")
