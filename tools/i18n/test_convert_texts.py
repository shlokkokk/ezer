"""Tests for the move to typed texts: nothing a reader sees may change."""

import json
import random
import tempfile
import unittest
from pathlib import Path

import convert_texts as convert

XML = r"""<resources>
    <string name="chat_send">Send</string>
    <string name="chat_running">Running in %1$s</string>
    <string name="chat_odd">Don\'t use {%1$s}\'s 100%% \n"  #1 "</string>
    <string name="chat_two">%2$s, then %1$s</string>
    <string name="chat_kept">Label</string>
    <!-- Under a task -->
    <plurals name="chat_steps">
        <item quantity="one">%1$d step in %2$s</item>
        <item quantity="other">%1$d steps in %2$s</item>
    </plurals>
</resources>
"""
CODE = '''package a

import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.chat.R
import com.shlok.ezer.i18n.tr

val a = tr(R.string.chat_send)
val b = context.getString(R.string.chat_running, app.label)
val c = stringResource(R.string.chat_odd, if (x) "a, (b" else tr(R.string.chat_send))
val d = trPlural(R.plurals.chat_steps, n, n, app.label)
val e = tr(R.string.chat_two, first, second)
'''


class ConvertTextsTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.xml = self.write("feature/chat/src/main/res/values/strings.xml", XML)
        self.code = self.write("feature/chat/src/main/java/A.kt", CODE)
        self.write("feature/chat/src/main/AndroidManifest.xml", '<a label="@string/chat_kept"/>')
        self.write("settings.gradle.kts", 'include(":feature:chat", ":app")')
        self.write("feature/chat/build.gradle.kts", 'namespace = "com.shlok.ezer.feature.chat"')

    def write(self, path, content):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content, encoding="utf-8")
        return file

    def names(self):
        names = convert.plan(self.root, "feature/chat")
        names["chat_odd"]["args"][0]["name"] = "owner"
        return names

    def test_the_plan_takes_names_from_the_code_and_asks_for_the_rest(self):
        names = convert.plan(self.root, "feature/chat")
        self.assertEqual([("n", "count"), ("label", "text")], [(a["name"], a["kind"]) for a in names["chat_steps"]["args"]])
        self.assertEqual("system", names["chat_kept"]["stays"])
        problems = convert.check(names)
        self.assertEqual(1, len(problems), problems)
        self.assertIn("chat_odd: ? is not a good name", problems[0])

    def test_calls_and_files_after_the_move(self):
        self.code.write_text(CODE + "val f = R.string.chat_send\n", encoding="utf-8")
        left = convert.apply(self.root, "feature/chat", self.names())
        self.assertEqual(["feature/chat/src/main/java/A.kt:12: chat_send"], left)
        code = self.code.read_text(encoding="utf-8")
        self.assertIn("val a = S.chat.send\n", code)
        self.assertIn("val b = S.chat.running(label = app.label)\n", code)
        self.assertIn('val c = S.chat.odd(owner = if (x) "a, (b" else S.chat.send)\n', code)
        self.assertIn("val d = S.chat.steps(n = n, label = app.label)\n", code)
        self.assertIn("val e = S.chat.two(first = first, second = second)\n", code)
        self.assertNotIn("stringResource", code)
        self.assertNotIn("i18n.tr", code)
        self.assertIn("import com.shlok.ezer.feature.chat.R\n", code)
        self.assertIn('<string name="chat_kept">', self.xml.read_text(encoding="utf-8"))
        self.assertNotIn("chat_send", self.xml.read_text(encoding="utf-8"))
        yaml = (self.root / "feature/chat/strings/en.yaml").read_text(encoding="utf-8")
        self.assertIn('steps:\n  text: "{n, plural, one {# step in {label}} other {# steps in {label}}}"\n  args: { label: text }\n', yaml)

    def test_other_modules_and_choices(self):
        self.write("app/build.gradle.kts", "")
        other = self.write("app/src/main/java/B.kt", '''package b

import com.shlok.ezer.design.R
import com.shlok.ezer.feature.chat.R as ChatR

val a = resources.getString(ChatR.string.chat_send) + tr(R.string.chat_send)
val b = Text(stringResource(if (x) ChatR.string.chat_send else ChatR.string.chat_send), y)
val c = stringResource(if (x) ChatR.string.chat_send else ChatR.string.chat_send) + "."
val d = stringResource(if (x) ChatR.string.chat_send else R.string.other)
val f = showNotice(ChatR.string.chat_send)
val g = androidx.compose.ui.res.stringResource(ChatR.string.chat_send)
val e = tr(ChatR.string.chat_two, *all)
''')
        left = convert.apply(self.root, "feature/chat", self.names())
        self.assertEqual(["app/src/main/java/B.kt:14: chat_two"], left)
        code = other.read_text(encoding="utf-8")
        self.assertIn("val d = (if (x) S.chat.send else stringResource(R.string.other))\n", code)
        self.assertIn("val f = showNotice(S.chat.send)\nval g = S.chat.send\n", code)
        self.assertIn("val a = S.chat.send + tr(R.string.chat_send)\n", code)
        self.assertIn("val b = Text(if (x) S.chat.send else S.chat.send, y)\n", code)
        self.assertIn('val c = (if (x) S.chat.send else S.chat.send) + "."\n', code)

    def test_any_words_look_the_same_before_and_after(self):
        source = random.Random(3)
        signs = ["{", "}", "'", "''", "#", "%%", "%1$s", "%2$s", "a", " ", "\n", "\u00a0", '"', "\\"]
        for _ in range(20_000):
            words = "".join(source.choice(signs) for _ in range(source.randrange(8)))
            for entry in ({"old": words}, {"forms": {"one": words + "%3$d", "other": words}}):
                entry["args"] = [{"name": "a", "kind": "text"}, {"name": "b", "kind": "text"}, {"name": "n", "kind": "count"}]
                pattern = json.loads(convert.yaml_text(convert.pattern_of(entry)))
                for count in (1, 5):
                    values = ["A'{", "#%s", count]
                    self.assertEqual(convert.show_old(entry, values, count), convert.show_new(pattern, dict(zip("abn", values))), repr(words))

    def test_android_escapes(self):
        self.assertEqual("a b", convert.unescape("  a \n   b "))
        self.assertEqual(" · a", convert.unescape('" · a"'))
        self.assertEqual("don't \"x\"\n\u00a0", convert.unescape(r"don\'t \"x\"\n\u00a0"))

    def test_a_lost_name_and_a_shared_name_are_refused(self):
        entry = {"args": [], "old": "x"}
        problems = convert.check({"chat_step_2": {**entry, "key": "step_two"}, "step_two": {**entry, "key": "step_two"}})
        self.assertEqual(["step_two and chat_step_2 get the same name"], problems)


if __name__ == "__main__":
    unittest.main()
