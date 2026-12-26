"""Build and verify two local Vite outputs. No credentials, uploads, restarts or deployment."""
import argparse
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SITES = ("NOVA", "GLOWS")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def verify_site(folder, site):
    manifest = json.loads((folder / ".vite/manifest.json").read_text("utf8"))
    html = (folder / "index.html").read_text("utf8")
    require("<title>" + site + " " in html and 'id="first-episode-start"' in html, f"{site}: wrong landing page")
    require("index.html" in manifest, f"{site}: missing entry")
    files = {p.relative_to(folder).as_posix(): digest(p) for p in folder.rglob("*")
             if p.is_file() and ".vite" not in p.parts}
    for name in ("favicon.svg", "nova-oauth-logo.png"):
        require(name in files, f"{site}: missing {name}")
    visited = set()

    def walk(key):
        if key in visited:
            return
        require(key in manifest, f"{site}: unresolved import {key}")
        visited.add(key)
        entry = manifest[key]
        for name in [entry["file"], *entry.get("css", []), *entry.get("assets", [])]:
            require(name in files, f"{site}: missing asset {name}")
        for ref in entry.get("imports", []) + entry.get("dynamicImports", []):
            walk(ref)

    walk("index.html")
    # Rollup may merge a Vue facade into a hashed chunk; inspect the reachable graph by name.
    entries = {manifest[k].get("name"): manifest[k]["file"] for k in visited if manifest[k]["file"].endswith(".js")}
    for key in ("App", "AdminApp", "MarketingAnalytics", "AdminTraffic"):
        require(key in entries, f"{site}: unreachable {key}")
    for path in re.findall(r'assets/[\w.-]+\.(?:js|css)', html):
        require(path in files, f"{site}: invalid landing preload {path}")
    require(manifest["index.html"]["file"] in html, f"{site}: mismatched entry script")
    return {"files": files, "entry": manifest["index.html"]["file"],
            "admin": entries["AdminApp"], "chunks": len(visited)}


def verify(base):
    report = {site: verify_site(base / site, site) for site in SITES}
    assets = {}
    for site in SITES:
        for name, checksum in report[site]["files"].items():
            if not name.startswith("assets/"):
                continue
            require(assets.setdefault(name, checksum) == checksum, f"Asset collision: {name}")
    # GLOWS serves its own home, while /admin can load the NOVA entry and its transitive imports.
    return {"sites": report, "sharedAssetUnion": assets,
            "entryByRoute": {"NOVA /": "NOVA", "GLOWS /": "GLOWS", "NOVA /admin": "NOVA", "GLOWS /admin": "NOVA"}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path, help="new output directory, or an existing build with --check")
    parser.add_argument("--check", action="store_true", help="verify existing local output and compare its saved inventory")
    args = parser.parse_args()
    base = args.directory.resolve()
    receipt = base / "frontend-inventory.json"
    if args.check:
        require(verify(base) == json.loads(receipt.read_text("utf8")), "Output changed after build")
        print("Verified both sites and the complete asset inventory")
        return
    base.mkdir(parents=True, exist_ok=False)
    for site in SITES:
        # Do not inherit the other brand's flags. Build settings must be explicitly site-scoped.
        env = {k:v for k,v in os.environ.items() if not k.startswith("VITE_")}
        env["VITE_SITE_NAME"] = site
        for key in ("API_BASE", "ASSET_BASE", "AUTH_ORIGIN", "SITE_CONTACT_EMAIL", "SITE_OPERATOR"):
            env["VITE_" + key] = os.getenv(site + "_VITE_" + key, "")
        subprocess.run(["node", "node_modules/vite/bin/vite.js", "build", "--manifest", "--outDir",
                        str(base / site)], cwd=ROOT / "frontend", env=env, check=True)
    report = verify(base)
    receipt.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf8")
    print("Verified", len(report["sharedAssetUnion"]), "distinct assets across both local builds")


if __name__ == "__main__":
    main()
