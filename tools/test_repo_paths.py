"""Tests for tools/repo_paths.py: files are found in whichever module holds them."""

import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import repo_paths  # noqa: E402


class RepoPathsTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = tmp.name
        self.write("settings.gradle.kts", 'include(":core", ":app")\ninclude(":feature:tools")\n')

    def write(self, rel, text="x"):
        path = os.path.join(self.root, *rel.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
        return path

    def test_fileThatLeftAppIsFoundInItsNewModule(self):
        moved = self.write("feature/tools/src/main/assets/mcp/catalog.json")
        self.assertEqual(moved, repo_paths.asset_path(self.root, "mcp/catalog.json"))
        self.assertEqual(moved, repo_paths.module_path(self.root, "src/main/assets/mcp/catalog.json"))

    def test_appComesFirst(self):
        app = self.write("app/src/main/res/values/strings.xml")
        self.write("core/src/main/res/values/strings.xml")
        self.assertEqual(app, repo_paths.module_path(self.root, "src/main/res/values/strings.xml"))

    def test_newFileGoesToApp(self):
        want = os.path.join(self.root, "app", "src", "main", "assets", "new", "file.json")
        self.assertEqual(want, repo_paths.asset_path(self.root, "new/file.json"))
        self.assertEqual(want, repo_paths.module_path(self.root, "src/main/assets/new/file.json"))


if __name__ == "__main__":
    unittest.main()
