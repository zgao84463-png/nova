"""Check the compiled admin entry with local assets and synthetic responses only."""

from urllib.parse import parse_qs, urlparse

from playwright.sync_api import expect, sync_playwright

from check_system_views import BUILD, button, fixture


def exercise(browser, site, width, height, demo=False, offline=False):
    host = "glowsshort.com" if site == "GLOWS" else "novadramasshort.com"
    root = "/adminadmin" if demo else "/admin"
    pg = browser.new_page(viewport=dict(width=width, height=height), service_workers="block")
    pg.set_default_timeout(7500)
    errors, pending, artwork = [], [], []
    signed_in = False
    operator = not demo and width < 800
    pg.on("pageerror", lambda error: errors.append(str(error)[:90]))
    pg.on("console", lambda line: errors.append(line.text[:90]) if "No target found" in line.text else None)

    def route(r):
        nonlocal signed_in
        req, u = r.request, urlparse(r.request.url)
        if u.hostname != host:
            errors.append("external request")
            return r.abort()
        if not u.path.startswith("/api/"):
            if "StudioOpening-" in u.path and u.path.endswith(".js"):
                artwork.append(u.path)
                if offline:
                    return r.abort()
            file = BUILD / "NOVA" / ("index.html" if u.path.startswith(root) else u.path[1:])
            if req.method == "GET" and file.is_file():
                return r.fulfill(path=file)
            return r.abort()
        if u.path == "/api/auth/csrf":
            return r.fulfill(json=dict(code=0, data=dict(token="test-only")))
        if not u.path.startswith("/api" + root + "/"):
            errors.append("unexpected endpoint " + u.path)
            return r.abort()
        key = u.path.removeprefix("/api" + root + "/")
        if req.method == "POST" and key == "login":
            pending.append(r)
            return
        if req.method == "POST" and key == "logout":
            signed_in = False
            return r.fulfill(json=dict(code=0, data={}))
        if req.method != "GET":
            errors.append("unexpected write")
            return r.abort()
        if key == "me":
            data = dict(admin=signed_in and not operator)
            if signed_in and operator:
                data.update(role="OPERATOR", operator=dict(id=5, name="示例投手"))
        elif key == "sites":
            data = dict(enabled=False, current=host, items=[])
        elif key == "operator/permissions":
            data = dict(granted=["library.view"])
        elif key == "operator/library":
            data = []
        else:
            data = fixture(key, {k: v[0] for k, v in parse_qs(u.query).items()})
        return r.fulfill(json=dict(code=0, data=data))

    def expect_idle():
        assert not pg.locator(".studio-entry").evaluate(
            """el => el.getAnimations({subtree:true}).some(a =>
                a.playState === 'running' && a.effect.getTiming().iterations === Infinity)"""
        )

    def workspace_ready():
        if operator:
            pg.get_by_text("暂无匹配的短剧", exact=True).first.wait_for()
        else:
            pg.locator('.orders-list[aria-busy="false"]').wait_for()

    pg.route("**/*", route)
    try:
        pg.goto("https://" + host + root + ("/library" if operator else "/orders"))
        user, password = pg.get_by_label("后台账号", exact=True), pg.get_by_label("登录密码", exact=True)
        login = button(pg, "登录")
        expect(login).to_be_enabled()
        expect(pg).to_have_title(site + " Studio · 后台登录")
        expect(user).to_have_attribute("autocomplete", "username")
        expect(password).to_have_attribute("autocomplete", "current-password")
        expect(pg.get_by_role("link", name="返回前台")).to_have_attribute("href", "/")
        login.click()
        expect(pg.get_by_role("alert")).to_contain_text("请输入后台账号和密码")
        assert not pending
        user.fill("  local-only  ")
        password.fill("sample-only")
        button(pg, "显示密码").click()
        expect(password).to_have_attribute("type", "text")
        button(pg, "隐藏密码").click()
        expect(password).to_have_attribute("type", "password")
        expect(pg.locator(".identity")).to_contain_text(site)
        if offline:
            expect(pg.locator(".screen")).to_contain_text(site)
            assert artwork
            expect_idle()
        else:
            art = pg.locator(".screen svg")
            expect(art).to_be_visible()
            expect(art.locator('[data-part="core"]')).to_be_visible()
            before = art.get_attribute("viewBox")
            assert before == ("0 0 900 900" if site == "NOVA" else "0 0 720 720")
            button(pg, "暂停动画").click()
            expect(button(pg, "继续动画")).to_be_visible()
            expect(art.locator('[data-part="name"]')).to_have_css("opacity", "1")
            expect_idle()
            button(pg, "继续动画").click()
            button(pg, "重播片头").click()
            button(pg, "切换片头").click()
            expect(art).not_to_have_attribute("viewBox", before)
            for theme in ("日间", "夜间", "柔和"):
                button(pg, theme + "模式").click()
                expect(button(pg, theme + "模式")).to_have_attribute("data-state", "on")
                assert pg.evaluate("document.documentElement.scrollWidth <= innerWidth + 1")
            pg.emulate_media(reduced_motion="reduce")
            expect(button(pg, "暂停动画")).to_have_count(0)
            expect(art.locator('[data-part="name"]')).to_have_css("opacity", "1")
            button(pg, "切换片头").click()
            expect(art).to_have_attribute("viewBox", before)
            expect(art.locator('[data-part="name"]')).to_have_css("opacity", "1")
            assert not pg.locator(".studio-entry").evaluate(
                "el => el.getAnimations({subtree:true}).some(a => a.playState === 'running')"
            )
        expect(user).to_have_value("  local-only  ")
        expect(password).to_have_value("sample-only")
        for attempt in (1, 2):
            with pg.expect_request("**/api" + root + "/login"):
                password.press("Enter")
            expect(button(pg, "正在登录…")).to_be_disabled()
            assert len(pending) == attempt
            req = pending[-1].request
            assert req.post_data_json == dict(username="local-only", password="sample-only")
            assert req.headers["x-xsrf-token"] == "test-only"
            assert req.headers.get("x-nova-demo-admin") == ("1" if demo else None)
            assert req.headers.get("x-nova-site") == (None if demo else host)
            if attempt == 1:
                pending[-1].fulfill(status=401, json=dict(code=401, msg="登录失败示例"))
                expect(pg.get_by_role("alert")).to_contain_text("登录失败示例")
                expect(login).to_be_enabled()
            else:
                signed_in = True
                pending[-1].fulfill(json=dict(code=0, data={}))
        workspace_ready()
        expect(pg.locator(".studio-entry")).to_have_count(0)
        expect(pg).to_have_title(site + " Studio · " + ("片库管理" if operator else "订单管理"))
        if operator:
            expect(pg.locator(".studio-sidebar")).to_contain_text("示例投手")
            expect(button(pg, "订单管理")).to_have_count(0)
        else:
            expect(pg.get_by_role("heading", name="订单管理", exact=True)).to_be_visible()
        if not offline and not demo:
            artwork.clear()
            pg.reload()
            workspace_ready()
            expect(pg.locator(".studio-entry")).to_have_count(0)
            assert not artwork
        button(pg, "退出登录").click()
        expect(login).to_be_enabled()
        expect(pg).to_have_title(site + " Studio · 后台登录")
        expect(password).to_have_value("")
        assert not pg.evaluate("JSON.stringify([localStorage, sessionStorage]).includes('sample-only')")
        assert not errors, errors
        print("PASS", site, width, "demo" if demo else "operator" if operator else "admin",
              "fallback" if offline else "motion", flush=True)
    finally:
        pg.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        for brand in ("NOVA", "GLOWS"):
            exercise(browser, brand, 1440, 900)
            exercise(browser, brand, 390, 844)
            exercise(browser, brand, 320, 680, demo=True)
            exercise(browser, brand, 1280, 720, offline=True)
        browser.close()
