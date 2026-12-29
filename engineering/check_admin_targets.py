import csv
from urllib.parse import parse_qs, urlparse

from playwright.sync_api import expect, sync_playwright

from check_system_views import BUILD, HOST, button, fixture


def exercise(browser, site, width):
    pg = browser.new_page(viewport=dict(width=width, height=900), service_workers="block")
    pg.set_default_timeout(6500)
    errors, writes, reads = [], [], []
    pg.on("pageerror", lambda e: errors.append(str(e)))
    operators = [dict(id=i, name=name, username=name, enabled=True) for i, name in [(7, "Alpha"), (8, "Beta")]]
    dramas = [dict(id=o["id"], title=o["name"], tags=[], episodeNumbers=[1]) for o in operators]
    series = dict(id="c" * 32, title="Sources", activeCount=0, assetCount=1, assets=[
        dict(id="d" * 32, status="READY", uploadStatus="READY", number=1,
             title="Source", originalName="sample.mp4", size=1234)])
    expected_bind = "storage/series/" + series["id"] + "/bind"

    def route(r):
        req = r.request
        u = urlparse(req.url)
        if u.hostname != HOST:
            return r.abort()
        if not u.path.startswith("/api/"):
            file = BUILD / site / ("index.html" if u.path.startswith("/admin") else u.path[1:])
            if req.method != "GET" or not file.is_file():
                return r.abort()
            return r.fulfill(path=file)
        key = u.path.removeprefix("/api/admin/")
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        name = q.get("q", "Alpha")
        if req.method != "GET":
            writes.append((req.method, key, req.post_data_json if req.post_data else None))
            return r.fulfill(status=422, json=dict(code=422, msg="模拟拦截写入"))
        reads.append((key, q))
        if name == "fail":
            return r.fulfill(status=503, json=dict(code=503, msg="模拟查询失败"))
        data = dict(items=[], total=0, size=20, page=1)
        if key == "/api/auth/csrf":
            data = dict(token="local-only")
        elif key == "dramas":
            data = dramas
        elif key in ("jobs", "taxonomy"):
            data = []
        elif key == "tags":
            data = dict(genres=[], tags=[])
        elif key == "storage/config":
            data = dict(enabled=True)
        elif key == "storage/series":
            data.update(items=[series], total=1)
        elif key == "storage/series/" + series["id"]:
            data = series
        elif key == "comments":
            data.update(items=[dict(id="review", status="PENDING", content=name)], total=21)
        elif key == "search/jobs":
            data.update(items=[dict(id=71, status="FAILED", sourcePath="r2:sample", episodeNumber=1, title=name)], total=21)
        elif key == "traffic/options":
            data = dict(operators=operators)
        elif key == "operators":
            data.update(items=[o for o in operators if o["name"] == name], total=21)
        elif key == "operators/links":
            data.update(items=[dict(id=5, name=name, operator_id=7, enabled=True, url="https://example.invalid")], total=21)
        elif key == "watch/report":
            data = dict(summary={})
        elif key in ("watch/groups", "watch/sessions"):
            data.update(items=[dict(id=1, dramaId=7, dramaTitle="Sample", name=name, episode=1)], total=21)
        elif key.startswith("marketing/"):
            data.update(operators=[dict(value=o["id"], label=o["name"]) for o in operators],
                        dramas=[], accounts=[], defaultFrom="2026-12-01", defaultTo="2026-12-02",
                        summary={}, overview={}, days=[], trend=[], currency="USD", dimension="OPERATOR",
                        operatorId=q.get("operatorId"), thresholds={}, comparison=[])
        else:
            data = fixture(key, q)
        return r.fulfill(json=dict(code=0, data=data))

    def visit(path):
        pg.goto("https://" + HOST + "/admin" + path)

    def select(picker, label):
        picker.click()
        pg.get_by_role("option").filter(has_text=label).first.click()

    def check(label, condition):
        print(site, width, label, "PASS" if condition else "FAIL", flush=True)
        if not condition:
            errors.append(label)

    pg.route("**/*", route)
    try:
        visit("/marketing")
        dialog = pg.locator(".spend-dialog")
        button(pg, "录入消耗").click()
        dialog.wait_for()
        owner = dialog.locator(".searchable-select button").first
        check("explicit-spend-owner", "Alpha" not in owner.inner_text()
              and not any(key == "marketing/spend-entry" for key, _ in reads))
        select(owner, "Beta")
        account = dialog.locator(".spend-account-row").first
        account.get_by_label("广告账户 ID").fill("sample")
        account.get_by_label("当日累计总消耗").fill("110")
        account.get_by_placeholder("补填前一日累计").fill("100")
        with pg.expect_request("**/marketing/spend-batch") as post:
            button(dialog, "保存并刷新看板").click()
        assert str(post.value.post_data_json["operatorId"]) == "8"
        dialog.get_by_role("alert").filter(has_text="模拟拦截写入").wait_for()

        visit("/watch")
        watch = pg.locator(".watch-analytics")
        export = button(watch, "导出当前页")
        expect(export).to_be_enabled()
        watch.get_by_placeholder("输入关键词").fill("Beta")
        check("watch-filter", export.is_disabled() and button(watch, "查看").is_disabled())
        button(watch, "查询").click()
        expect(export).to_be_enabled()
        with pg.expect_download() as download:
            export.click()
        with download.value.path().open(encoding="utf-8-sig", newline="") as stream:
            assert list(csv.DictReader(stream))[0]["用户"] == "Beta"

        visit("/comments")
        review = button(pg, "通过")
        expect(review).to_be_enabled()
        pg.get_by_placeholder("输入关键词").fill("Beta")
        check("review-filter", review.is_disabled() and button(pg, "下一页").is_disabled())
        button(pg, "查询").click()
        pg.locator(".admin-comment-text").get_by_text("Beta").wait_for()
        expect(review).to_be_enabled()

        visit("?panel=upload")
        job = pg.locator(".job-row button").first
        expect(job).to_be_enabled()
        task = pg.get_by_placeholder("搜索任务")
        task.fill("fail")
        check("task-filter", job.is_disabled())
        button(pg, "查询").click()
        pg.get_by_text("模拟查询失败", exact=False).first.wait_for()
        check("task-error", job.is_disabled())
        task.fill("Beta")
        button(pg, "查询").click()
        pg.locator(".job-row").filter(has_text="Beta").wait_for()
        expect(job).to_be_enabled()

        visit("/operators")
        for label, control in [("搜索投手", button(pg, "停用")),
                               ("搜索推广链接", pg.locator('select[aria-label="归属投手"]').first)]:
            if label == "搜索推广链接":
                button(pg, "链接归属").click()
            expect(control).to_be_enabled()
            field = pg.get_by_label(label, exact=True)
            field.fill("fail")
            check(label + "-draft", control.is_disabled() and button(pg, "下一页").is_disabled())
            button(pg, "查询").click()
            pg.get_by_text("模拟查询失败", exact=False).first.wait_for()
            check(label + "-failed", control.is_disabled() and button(pg, "下一页").is_disabled())
            field.fill("Beta")
            button(pg, "查询").click()
            pg.locator(".operators-page tbody b").get_by_text("Beta").wait_for()
            expect(control).to_be_enabled()

        visit("/storage")
        pg.locator(".series-folder-card").first.click()
        button(pg, "绑定并生成 1 集").click()
        button(pg, "绑定已有短剧").click()
        picker = pg.get_by_label("绑定到片库短剧", exact=True).first
        replace = pg.get_by_label("替换对应集数的已有片源")
        check("explicit-drama", "Alpha" not in picker.inner_text() and replace.is_disabled())
        select(picker, "Alpha")
        replace.check()
        select(picker, "Beta")
        check("switch-drama", not replace.is_checked())
        replace.check()
        pg.locator(".series-bind-entries input[type=number]").first.fill("2")
        check("change-episode", not replace.is_checked())
        replace.check()
        button(pg, "确认绑定并生成剧集").click()
        note = pg.get_by_role("alertdialog").first.inner_text()
        check("confirm-target", all(value in note for value in ("Beta", "#8", "第 2 集", "sample.mp4")))
        button(pg.get_by_role("alertdialog"), "取消").click()
        check("cancel-replace", not replace.is_checked())
        replace.check()
        button(pg, "确认绑定并生成剧集").click()
        with pg.expect_response("**/bind") as post:
            button(pg, "替换片源").click()
        binding = post.value.request.post_data_json
        assert binding["dramaId"] == 8 and binding["replace"] and binding["entries"][0]["number"] == 2
        assert [(method, path) for method, path, _ in writes] == [
            ("POST", "marketing/spend-batch"), ("POST", expected_bind)], writes
        assert not errors, errors
    finally:
        pg.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        for brand in ("NOVA", "GLOWS"):
            for viewport in (1440, 390):
                exercise(browser, brand, viewport)
        browser.close()
