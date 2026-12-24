"""Tests for finding texts nobody shows."""

import tempfile
import unittest
from pathlib import Path

import text_audit


class TextAuditTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.write("settings.gradle.kts", 'include(":app", ":feature:chat")')

    def write(self, path, content):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content, encoding="utf-8")

    def test_a_typed_text_nobody_asks_for_is_found(self):
        self.write("task/strings/en.yaml", 'on_it:\n  text: "On it"\n')
        self.write("feature/chat/strings/en.yaml", 'send_now:\n  text: "Send"\nfiles:\n  text: "{n}"\n  args: { n: text }\ngone:\n  text: "Gone"\nonly_tested:\n  text: "x"\ntile:\n  text: "T"\n  android: tile_label\n')
        self.write("settings.gradle.kts", 'include(":app", ":task", ":feature:chat")')
        self.write("app/src/main/java/A.kt", "val a = S.chat::sendNow; val b = S.chat\n    .files(n = 1); val c = S.taskEngine.onIt")
        self.write("feature/chat/src/test/java/T.kt", "S.chat.onlyTested")
        self.assertEqual(["feature/chat/gone", "feature/chat/only_tested"], text_audit.unused(self.root))


if __name__ == "__main__":
    unittest.main()
