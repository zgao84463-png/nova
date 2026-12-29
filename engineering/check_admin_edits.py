"""Run the compiled editor against local fixtures. Never forward a single request."""

from urllib.parse import parse_qs, urlparse

from playwright.sync_api import expect, sync_playwright

from check_system_views import BUILD, HOST, button, fixture


def exercise(browser, site, width):
    pg = browser.new_page(viewport={"width": width, "height": 900}, service_workers="block")
    pg.set_default_timeout(6500)
    errors, updates, delayed, reviews = [], [], [], []
    user_queries, pending_searches = [], []
    pg.on("pageerror", lambda error: errors.append(str(error)[:100]))
    other = "other.invalid"
    origin = "https://" + HOST
    drama = dict(id=7, title="测试剧", en="Sample", views=100, published=True, tags=[], episodeNumbers=[])
    poll = False
    failed_refresh = False

    def route(intercept):
        nonlocal failed_refresh
        req = intercept.request
        u = urlparse(req.url)
        if u.hostname != HOST:
            return intercept.abort()
        if not u.path.startswith("/api/"):
            asset = BUILD / site / ("index.html" if u.path.startswith("/admin") else u.path[1:])
            if req.method != "GET" or not asset.is_file():
                return intercept.abort()
            return intercept.fulfill(path=asset)
        endpoint = u.path.removeprefix("/api/admin/")
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if req.method == "POST" and endpoint in ("login", "logout"):
            data = {}
        elif req.method == "PUT":
            if req.headers.get("x-nova-site") != other:
                errors.append("wrong workspace")
            body = req.post_data_json
            if endpoint == "dramas/7":
                updates.append(body)
                drama["title"] = body["title"]
                if body.get("originalViews") != body["views"]:
                    drama["views"] = body["views"]
            elif endpoint == "dramas/7/publication":
                drama["published"] = body["published"]
            elif endpoint == "comments/local/review":
                reviews.append(body)
                return intercept.fulfill(json=dict(code=0, data=dict(publiclyVisible=True)))
            else:
                errors.append("unexpected PUT " + endpoint)
                return intercept.abort()
            data = {}
        elif req.method != "GET":
            errors.append("unexpected write " + endpoint)
            return intercept.abort()
        elif endpoint == "sites":
            data = dict(enabled=True, current=other, items=[dict(key=HOST, name="A"), dict(key=other, name="B")])
        elif endpoint == "/api/auth/csrf":
            data = dict(token="local-only")
        elif endpoint == "home":
            data = dict(hero=dict(enabled=True, dramaIds=[]), sections=[])
        elif endpoint == "overview":
            data = dict(sharedCatalog=True)
        elif endpoint == "dramas":
            data = [drama]
        elif endpoint == "jobs":
            data = [dict(id=1, status="COMPLETED")] if poll else []
        elif endpoint == "dramas/7/episodes" and poll and not delayed:
            # Hold an old publication snapshot at the second await in loadCatalog.
            delayed.append(intercept)
            return
        elif endpoint in ("dramas/7/episodes", "taxonomy"):
            data = []
        elif endpoint == "tags":
            data = dict(genres=[], tags=[])
        elif endpoint == "search/users":
            user_queries.append(q)
            if q.get("q") == "old-filter":
                pending_searches.append(intercept)
                return
            data = fixture(endpoint, q)
            if len(user_queries) > 1:
                data["items"][0]["subject"] = "new-session"
        elif endpoint == "comments":
            if reviews and not failed_refresh:
                failed_refresh = True
                return intercept.fulfill(status=500, json=dict(code=500, msg="刷新失败"))
            rows = [] if reviews else [dict(id="local", status="PENDING", content="待审样本", author="Sample")]
            data = dict(items=rows, total=len(rows), size=20, page=1)
        else:
            data = fixture(endpoint, q)
        return intercept.fulfill(json=dict(code=0, data=data))

    pg.route("**/*", route)
    try:
        pg.goto(origin + "/admin/home")
        expect(pg.get_by_role("link", name="预览首页")).to_have_attribute("href", "https://" + other + "/")
        pg.goto(origin + "/admin")
        button(pg, "编辑短剧").click()
        editor = pg.get_by_role("dialog", name="编辑短剧")
        editor.get_by_label("中文标题").fill("修改标题")
        drama["views"] += 7
        button(editor, "保存短剧").click()
        expect(editor).to_have_count(0)
        assert updates[0]["originalViews"] == 100 and drama["views"] == 107
        button(pg, "编辑短剧").click()
        expect(editor.get_by_label("播放量")).to_have_value("107")
        editor.get_by_label("播放量").fill("0")
        button(editor, "保存短剧").click()
        expect(editor).to_have_count(0)
        assert updates[1]["originalViews"] == 107 and drama["views"] == 0
        published = pg.get_by_role("checkbox", name="本站上架")
        expect(published).to_be_enabled()
        poll = True
        with pg.expect_request("**/dramas/7/episodes"):
            pg.evaluate("document.dispatchEvent(new Event('visibilitychange'))")
        published.click()
        button(pg, "本站下架").click()
        expect(published).not_to_be_checked()
        expect(published).to_be_enabled()
        assert not drama["published"]
        delayed[0].fulfill(json=dict(code=0, data=[]))
        pg.evaluate("new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done)))")
        expect(published).not_to_be_checked()

        pg.goto(origin + "/admin/comments")
        button(pg, "通过").click()
        button(pg, "确认通过").click()
        pg.get_by_role("alert").filter(has_text="刷新失败").wait_for()
        assert not button(pg, "通过").count()
        button(pg, "重试").click()
        pg.get_by_text("没有匹配的评论").wait_for()
        assert len(reviews) == 1 and reviews[0]["expectedStatus"] == "PENDING"

        pg.goto(origin + "/admin?panel=users")
        users = pg.locator(".users-panel")
        users.get_by_text("previous", exact=True).wait_for()
        keyword = users.get_by_placeholder("可粘贴完整订单号")
        keyword.fill("old-filter")
        with pg.expect_request("**/search/users?*"):
            button(users, "查询").click()
        assert button(users, "改昵称").is_disabled()
        button(pg, "退出登录").click()
        pg.get_by_label("后台账号").fill("local-test")
        pg.get_by_label("登录密码").fill("local-test")
        button(pg, "登录").click()
        users.get_by_text("new-session", exact=True).wait_for()
        assert not user_queries[-1].get("q")
        expect(keyword).to_have_value("")
        pending_searches[0].fulfill(json=dict(code=0, data=fixture("search/users", user_queries[1])))
        pg.evaluate("new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done)))")
        expect(users.get_by_text("new-session", exact=True)).to_be_visible()
        expect(users.get_by_text("previous", exact=True)).to_have_count(0)
        assert not errors, errors
        print("pass", site, width, flush=True)
    finally:
        pg.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        for site in ("NOVA", "GLOWS"):
            for width in (1440, 390):
                exercise(browser, site, width)
        browser.close()
