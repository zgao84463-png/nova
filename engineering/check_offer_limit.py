"""Exercise the published frontend layout with local fixtures only. No external requests."""
import argparse
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import expect, sync_playwright


def exercise(browser, build, site, width, screenshots=None, guest=False):
    host = "novadramasshort.com" if site == "NOVA" else "glowsshort.com"
    page = browser.new_page(viewport={"width": width, "height": 844}, has_touch=True, service_workers="block")
    page.set_default_timeout(10000)
    errors, writes = [], []
    page.on("pageerror", lambda exc: errors.append(str(exc)))
    paid = 0
    stale = False
    other = dict(id="standard", kind="COINS", coins=2500, bonus_coins=0, enabled=True, currency="USD",
                 checkout_type="ONE_TIME", price_minor=999, display_stage="PRIMARY", sort_order=2)
    offer = dict(other, id="intro", initial_price_minor=490, price_minor=2999, purchase_limit=3,
                 coins=500, sort_order=1)
    if site == "GLOWS":
        offer.update(kind="TIME", display_stage="GIFT", duration_hours=168)

    def route(request):
        nonlocal paid
        req = request.request
        u = urlparse(req.url)
        if u.hostname != host:
            return request.abort()
        path = u.path
        if not path.startswith("/api/"):
            asset = build / site / ("index.html" if path == "/" else path.lstrip("/"))
            if req.method != "GET" or not asset.is_file():
                return request.abort()
            return request.fulfill(path=asset)
        data = {}
        if req.method != "GET":
            writes.append(path)
        if path == "/api/auth/me":
            data = dict(authenticated=not guest, user=None if guest else dict(name="Test reader"), googleEnabled=False)
        elif path == "/api/auth/csrf":
            data = dict(token="fixture")
        elif path == "/api/home":
            data = dict(hero=dict(items=[]), sections=[])
        elif path in ("/api/dramas/genres", "/api/me/favorites", "/api/me/progress"):
            data = []
        elif path == "/api/billing/account":
            data = dict(coins=paid * 500, subscribed=False, unlocks=[])
        elif path == "/api/billing/guest-checkout":
            data = dict(subject="local-guest")
        elif path == "/api/billing/products":
            data = dict(mode="mock", items=[dict(offer, purchase_limit_reached=paid >= 3 and not stale), other])
        elif path == "/api/billing/orders":
            limited = req.post_data_json["productId"] == offer["id"]
            if limited and paid >= 3:
                return request.fulfill(status=409, json=dict(code=409, purchase_limit=3, msg="Offer limit"))
            data = dict(id=f"fixture-{len(writes)}", mode="mock", status="PENDING",
                        price_minor=490 if limited else 999, currency="USD")
        elif path.endswith("/checkout"):
            data = dict(action="capture")
        elif path.endswith("/pay"):
            paid += 1
            data = dict(status="PAID")
        return request.fulfill(json=dict(code=0, data=data))

    page.route("**/*", route)
    card = page.locator('[data-product-id="intro"]')
    dialog = page.get_by_role("alertdialog", name="Purchase limit reached")

    def open_plan():
        page.locator(".billing-wallet-button").first.click()
        page.locator(".billing-campaign .campaign-pack").first.wait_for()
        if site == "GLOWS":
            page.locator(".billing-close").click()
        expect(card).to_be_enabled()
        expect(card.locator(".campaign-hot")).to_have_count(0)
        expect(page.locator(".campaign-limit")).to_have_count(0)
        expect(dialog).to_have_count(0)

    try:
        page.goto("https://" + host + "/")
        for n in range(3):
            open_plan()
            card.click()
            expect(dialog).to_have_count(0)
            page.get_by_role("button", name="Pay $4.90", exact=True).click()
            expect(card).to_have_count(0)
            assert paid == n + 1
        open_plan()
        step = page.locator(".billing-campaign").get_attribute("data-offer-step")
        before = len(writes)
        card.tap()
        expect(dialog).to_be_visible()
        expect(dialog).to_contain_text("$4.90 offer up to 3 times per account")
        expect(dialog.get_by_role("button", name="Got it")).to_be_focused()
        assert dialog.evaluate("el => el.scrollWidth <= el.clientWidth + 1")
        if screenshots and not guest:
            page.screenshot(path=screenshots / f"{site}-limit-{width}.png")
        page.keyboard.press("Escape")
        expect(dialog).to_have_count(0)
        expect(card).to_be_focused()
        expect(page.locator(".billing-campaign")).to_have_attribute("data-offer-step", step)
        card.press("Enter")
        dialog.get_by_role("button", name="Got it").click()
        expect(card).to_be_focused()
        assert len(writes) == before and paid == 3
        if site == "NOVA":
            page.locator('[data-product-id="standard"]').click()
            expect(page.get_by_role("button", name="Pay $9.99", exact=True)).to_be_visible()

        # Simulate a third payment completed elsewhere after the catalog was prefetched.
        stale = True
        page.reload()
        open_plan()
        before = len(writes)
        card.click()
        expect(dialog).to_be_visible()
        dialog.get_by_role("button", name="Got it").click()
        expect(card).to_be_focused()
        card.click()
        expect(dialog).to_be_visible()
        assert writes[before:] == ["/api/billing/orders"] and paid == 3
        assert not errors, errors
        print("pass", site, width, "guest" if guest else "account", flush=True)
    finally:
        page.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("build", type=Path)
    parser.add_argument("--screenshots", type=Path)
    args = parser.parse_args()
    if args.screenshots:
        args.screenshots.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        for site in ("NOVA", "GLOWS"):
            for width in (390, 1440):
                exercise(browser, args.build, site, width, args.screenshots)
        exercise(browser, args.build, "GLOWS", 390, guest=True)
        browser.close()
