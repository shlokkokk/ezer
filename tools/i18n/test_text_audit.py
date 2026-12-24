"""Tests for the sorting of English texts."""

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

    def audit(self, body, code=""):
        self.write("feature/chat/src/main/res/values/strings.xml", f"<resources>{body}</resources>")
        self.write("feature/chat/src/main/java/A.kt", code)
        return {text.name: text for text in text_audit.read(self.root)}

    def test_every_category(self):
        self.write("app/src/main/AndroidManifest.xml", '<application label="@string/name"/>')
        texts = self.audit(
            '<string name="name">Ezer</string>'
            '<string name="plain">100%% sure</string>'
            '<string name="text">Hi %1$s</string>'
            '<string name="number">%1$d of %2$s</string>'
            '<string name="percent" formatted="false">Put %s here</string>'
            '<string name="bold">So <b>bold</b></string>'
            '<string name="date">%1$tY</string>'
            '<plurals name="steps"><item quantity="one">%1$d step</item><item quantity="other">%1$d steps</item></plurals>'
        )
        self.assertEqual(
            {"name": "system", "plain": "plain", "text": "text", "number": "number",
             "percent": "hand", "bold": "hand", "date": "hand", "steps": "plural"},
            {name: text.category for name, text in texts.items()},
        )
        self.assertEqual(set(text_audit.CATEGORIES), {text.category for text in texts.values()})

    def test_notes_name_what_could_change_by_accident(self):
        texts = self.audit(r"""<string name="a">don\'t {x}\nnext</string><string name="b">" wide "</string><string name="c">\u00a0</string>""")
        self.assertLessEqual({"escaped sign", "apostrophe", "line break", "sign that is special in the new system"}, texts["a"].notes)
        self.assertIn("space at the edge", texts["b"].notes)
        self.assertIn("escaped letter", texts["c"].notes)

    def test_a_text_is_used_through_any_name_of_the_resource_class(self):
        texts = self.audit(
            '<string name="own">a</string><string name="other">b</string><string name="gone">c</string>',
            "tr(R.string.own); tr(DesignR.string.other)",
        )
        self.assertEqual(["gone"], [name for name, text in texts.items() if "not used" in text.notes])

    def test_a_typed_text_nobody_asks_for_is_found(self):
        self.write("task/strings/en.yaml", 'on_it:\n  text: "On it"\n')
        self.write("feature/chat/strings/en.yaml", 'send_now:\n  text: "Send"\nfiles:\n  text: "{n}"\n  args: { n: text }\ngone:\n  text: "Gone"\nonly_tested:\n  text: "x"\n')
        self.write("settings.gradle.kts", 'include(":app", ":task", ":feature:chat")')
        self.write("app/src/main/java/A.kt", "val a = S.chat::sendNow; val b = S.chat\n    .files(n = 1); val c = S.taskEngine.onIt")
        self.write("feature/chat/src/test/java/T.kt", "S.chat.onlyTested")
        self.assertEqual(["feature/chat/gone", "feature/chat/only_tested"], text_audit.unused_typed(self.root))


if __name__ == "__main__":
    unittest.main()
