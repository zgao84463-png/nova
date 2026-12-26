"""Offline poster selection, threshold and source fallback tests for both release builds."""

import mimetypes
import sys
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import sync_playwright

build = Path(sys.argv[1]).resolve()
placeholder = '<svg xmlns="http://www.w3.org/2000/svg" width="384" height="576"><rect width="384" height="576" fill="#555"/></svg>'


def sample(browser, site, width, density, mode):
    page = browser.new_page(
        viewport=dict(width=width, height=844),
        device_scale_factor=density,
        is_mobile=width < 700,
        service_workers="block",
    )
    page.set_default_timeout(6000)
    pictures, errors = [], []
    page.on("pageerror", lambda err: errors.append(str(err)[:80]))
    cards = [
        dict(
            id=i,
            title="Story " + str(i),
            en="Story " + str(i),
            image=f"https://pictures.invalid/{i}/source.jpg",
            tags=[],
            genre="Drama",
            views=10,
            episodes=20,
            description="Example",
        )
        for i in range(1, 16)
    ]
    if mode != "original":
        for card in cards:
            card["posterSizes"] = {
                str(w): f"https://pictures.invalid/{card['id']}/{w}.jpg"
                for w in [128, 384, 576, 864]
            }
    home = dict(
        hero=dict(enabled=True, items=cards[:5]),
        sections=[dict(title="Popular", layout="posters", items=cards[5:])],
        exitRecommendations=dict(enabled=False, items=[]),
    )

    def route(r):
        req = r.request
        url = urlparse(req.url)
        if url.hostname == "pictures.invalid":
            pictures.append(url.path)
            if mode == "fail" and not url.path.endswith("source.jpg"):
                return r.fulfill(status=404, body="")
            return r.fulfill(content_type="image/svg+xml", body=placeholder)
        if url.hostname != "studio.invalid":
            return r.abort()
        if url.path.startswith("/api/"):
            if url.path == "/api/client-errors":
                errors.append("UI error")
            data = {
                "/api/home": home,
                "/api/auth/me": {"authenticated": False},
                "/api/auth/csrf": {"token": "local-only"},
                "/api/billing/products": {"items": []},
            }.get(url.path, {})
            return r.fulfill(json={"code": 0, "data": data})
        path = (
            build / site / ("index.html" if url.path == "/" else url.path.lstrip("/"))
        )
        if not path.is_file():
            return r.abort()
        return r.fulfill(
            path=str(path),
            content_type=(
                "application/javascript"
                if path.suffix == ".js"
                else mimetypes.guess_type(path.name)[0]
            ),
        )

    try:
        page.route("**/*", route)
        page.goto("https://studio.invalid/")
        page.wait_for_function(
            """()=>['.spotlight-background','.showcase-card img'].every(selector=>{
          const image=document.querySelector(selector)
          return image?.complete && image.naturalWidth>0
        })"""
        )
        current = page.evaluate(
            """()=>['.spotlight-background','.showcase-card img'].map(selector=>document.querySelector(selector).currentSrc.split('/').pop())"""
        )
        print(site, width, density, mode, current, len(pictures), flush=True)
        assert not errors, errors
        if mode == "responsive":
            assert not any(p.endswith("source.jpg") for p in pictures), pictures
            assert all(
                value in ["384.jpg", "576.jpg", "864.jpg"] for value in current
            ), current
            if width >= 1000:
                assert "128.jpg" in {p.split("/")[-1] for p in pictures}
        else:
            assert current == ["source.jpg", "source.jpg"]
            assert len(pictures) < 60
    finally:
        page.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", headless=True)
        for site in ["NOVA", "GLOWS"]:
            for width, dpr in [(390, 3), (1440, 1)]:
                for mode in ["original", "responsive", "fail"]:
                    sample(browser, site, width, dpr, mode)
        browser.close()
    print("pass")
