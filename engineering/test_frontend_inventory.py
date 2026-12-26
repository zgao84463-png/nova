"""Negative cases for the local release check, using only ephemeral fixture files."""
import json
from pathlib import Path
import tempfile
import unittest
from check_frontend import verify, SITES


class InventoryTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.base = Path(root.name)
        for site in SITES:
            folder = self.base / site
            (folder / ".vite").mkdir(parents=True)
            (folder / "assets").mkdir()
            for name in ["favicon.svg", "nova-oauth-logo.png"]:
                (folder / name).write_bytes(b"fixture")
            entry = "assets/" + site + ".js"
            (folder / entry).write_bytes(b"entry")
            (folder / "index.html").write_text(
                f'<title>{site} test</title><script id="first-episode-start" src="/{entry}"></script>',
                encoding="utf8")
            refs = ["App", "AdminApp", "MarketingAnalytics", "AdminTraffic"]
            manifest = {"index.html": {"file": entry, "dynamicImports": refs}}
            for name in refs:
                path = "assets/" + name + ".js"
                (folder / path).write_bytes(b"chunk")
                manifest[name] = {"name": name, "file": path, "imports": ["index.html"]}
            (folder / ".vite/manifest.json").write_text(json.dumps(manifest), encoding="utf8")

    def test_preserves_both_entries_and_shared_assets(self):
        report = verify(self.base)
        self.assertEqual(len(report["sharedAssetUnion"]), 6)
        self.assertNotEqual(report["sites"]["NOVA"]["entry"], report["sites"]["GLOWS"]["entry"])

    def test_missing_dynamic_import_blocks_inventory(self):
        (self.base / "GLOWS/assets/AdminTraffic.js").unlink()
        with self.assertRaisesRegex(ValueError, "missing asset"):
            verify(self.base)

    def test_conflicting_bytes_cannot_override_the_other_site(self):
        (self.base / "GLOWS/assets/AdminApp.js").write_bytes(b"different")
        with self.assertRaisesRegex(ValueError, "collision"):
            verify(self.base)

    def test_wrong_brand_is_rejected(self):
        path = self.base / "GLOWS/index.html"
        path.write_text(path.read_text(encoding="utf8").replace("GLOWS test", "NOVA test"), encoding="utf8")
        with self.assertRaisesRegex(ValueError, "wrong landing page"):
            verify(self.base)


if __name__ == "__main__":
    unittest.main()
