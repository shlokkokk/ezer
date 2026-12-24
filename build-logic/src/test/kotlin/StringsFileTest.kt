import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StringsFileTest {
    private fun read(yaml: String) = StringsFile.read("en.yaml", yaml.trimIndent())

    private fun problems(yaml: String) = assertThrows(StringsFileException::class.java) { read(yaml) }.problems

    @Test fun aRightFileBecomesKotlin() {
        val kotlin = read(
            """
            send:
              text: "Send"
            steps_done:
              text: "{count, plural, one {# step in {app}} other {# steps in {app}}}"
              note: "Under a finished */ task"
              args: { app: text }
            port:
              text: 'Port {port}, ${'$'}{x} "quoted" \ {size}'
              args: { port: id, x: text, size: number }
              critical: true
            """,
        ).toKotlin("mini-app".replace("-", "_"))
        assertEquals(
            """
            // Made from strings/en.yaml by the task generateStrings. Changes here are lost.
            @file:Suppress("RedundantVisibilityModifier", "unused")

            package com.shlok.ezer.strings

            public val S.miniApp: MiniAppStrings get() = MiniAppStrings

            public object MiniAppStrings {
                /** Send */
                public val send: String get() = Strings.current.plain("mini_app.send", "Send")

                /** {count, plural, one {# step in {app}} other {# steps in {app}}} (Under a finished * / task) */
                public fun stepsDone(count: Int, app: String): String =
                    Strings.current.format("mini_app.steps_done", "{count, plural, one {# step in {app}} other {# steps in {app}}}", "count" to count, "app" to app)

                /** Port {port}, ${'$'}{x} "quoted" \ {size} */
                public fun port(port: Any, x: String, size: Number): String =
                    Strings.current.format("mini_app.port", "Port {port}, \${'$'}{x} \"quoted\" \\ {size}", "port" to port.toString(), "x" to x, "size" to size)
            }

            """.trimIndent(),
            kotlin,
        )
    }

    @Test fun theNameOfTheAssistantIsFilledInByItself() {
        val texts = read("a:\n  text: \"{assistant} is here\"\nb:\n  text: \"{assistant} opens {app}\"\n  args: { app: text }")
        val kotlin = texts.toKotlin("x")
        assertTrue(kotlin, kotlin.contains("val a: String get() =\n        Strings.current.format(\"x.a\", \"{assistant} is here\", \"assistant\" to Strings.assistant)"))
        assertTrue(kotlin, kotlin.contains("fun b(app: String): String ="))
        assertTrue(texts.toJson().contains("\"args\": {\"assistant\": \"text\"}"))
        assertTrue(problems("a:\n  text: \"{assistant}\"\n  args: { assistant: text }").single().contains("Leave it out"))
    }

    @Test fun theAppGetsTheSameTexts() {
        val texts = read("a:\n  text: \"\\\"{n}\\\" \\\\\\n\\u200f\"\n  note: \"Title\"\n  args: { n: id }\n  critical: true\nb:\n  text: \"B\"")
        assertEquals("""
            {
            "a": {"text": "\\"{n}\\" \\\\\\n\\u200f", "args": {"n": "id"}, "note": "Title", "critical": true},
            "b": {"text": "B"}
            }

        """.trimIndent().replace("\\\\", "\\"), texts.toJson())
    }

    @Test fun androidGetsTheTextsItShowsItself() {
        val texts = read("a:\n  text: \"What's <on> \\\"it\\\"\"\n  android: tile_label\nb:\n  text: \"B\"")
        assertTrue(texts.toResources("x")!!.contains("""<string name="tile_label">"What\'s &lt;on> \"it\""</string>"""))
        assertTrue(texts.toResources("x", mapOf("x.a" to "@क")).orEmpty().contains(""">"@क"<"""))
        assertEquals(null, texts.toResources("x", mapOf("x.b" to "ख")))
        assertEquals(null, read("b:\n  text: \"B\"").toResources("x"))
        assertTrue(problems("a:\n  text: \"{n}\"\n  args: { n: id }\n  android: a_b").single().contains("cannot put values in"))
        assertTrue(problems("a:\n  text: \"n\"\n  android: A-b").single().contains("name of a resource"))
    }

    @Test fun quotedSignsAndInvisibleOnesStayWhatTheyAre() {
        val kotlin = read("a:\n  text: \"'{app}' don't\\n\\u00a0\\u200f\"").toKotlin("x")
        assertTrue(kotlin, "\"{app} don't\\n\\u00a0\\u200f\"" in kotlin)
    }

    @Test fun everyMistakeNamesItsLine() {
        val found = problems(
            """
            twice:
              text: "a"
            twice:
              text: "b"
            two_words:
              text: "a"
            two_words_:
              text: "a"
            when:
              text: "a"
            no_text:
              note: "x"
            bare:
              text: yes
            bare_number:
              text: 12
            open:
              text: "Hi {name"
            untold:
              text: "Hi {name}"
            unused:
              text: "Hi"
              args: { name: text }
            unknown:
              text: "Hi {name}"
              args: { name: string }
            no_other:
              text: "{n, plural, one {x}}"
            not_count:
              text: "{n, plural, other {x}}"
              args: { n: text }
            typo:
              text: "a"
              nota: "b"
            keyword:
              text: "{in}"
              args: { in: text }
            maybe:
              text: "a"
              critical: yes
            """,
        )
        val expected = listOf(
            3 to "twice", 7 to "not a name", 9 to "word of Kotlin", 11 to "no text", 14 to "needs quotes", 16 to "needs quotes", 18 to "without its }",
            20 to "does not say what name is", 23 to "does not use name", 26 to "not string", 28 to "the form other", 31 to "it is a count",
            34 to "does not know nota", 36 to "in in keyword is a word of Kotlin", 40 to "true or false",
        )
        assertEquals(found.joinToString("\n"), expected.size, found.size)
        expected.zip(found).forEach { (want, got) -> assertTrue("$want: $got", got.startsWith("en.yaml:${want.first}: ") && want.second in got) }
    }

    @Test fun twoKeysWithOneKotlinNameAreRefused() {
        val same = problems("step_2:\n  text: \"a\"\nstep2:\n  text: \"b\"")
        assertEquals(listOf("en.yaml:3: step_2 and step2 give the same Kotlin name step2"), same)
    }

    @Test fun noTwoModulesShareAName() {
        val modules = Regex("include\\((.*?)\\)", RegexOption.DOT_MATCHES_ALL).findAll(java.io.File("../settings.gradle.kts").readText())
            .flatMap { Regex("\"(:[^\"]+)\"").findAll(it.groupValues[1]) }.map { it.groupValues[1] }.toList()
        assertTrue(modules.toString(), modules.size > 20)
        assertEquals(modules.size, modules.map(::textsName).toSet().size)
    }

    @Test fun brokenYamlNamesItsLine() {
        assertTrue(problems("a:\n  text: \"open").single().startsWith("en.yaml:"))
        assertTrue(problems("- a\n- b").single().startsWith("en.yaml:1: "))
    }

    @Test fun anEmptyFileAndWindowsLinesAreFine() {
        assertEquals(0, read("# nothing yet").entries.size)
        assertEquals("b", StringsFile.read("en.yaml", "\uFEFFa:\r\n  text: \"b\"\r\n").entries.single().text)
    }

    /** One text is one constant, so only the constants of the class count: about three for each text, of 65,535. */
    @Test fun theOrderIsThatOfTheFile() {
        val many = (1..3_000).joinToString("\n") { "key_${3_001 - it}:\n  text: \"$it\"" }
        val file = StringsFile.read("en.yaml", many)
        assertEquals("key_3000", file.entries.first().key)
        assertEquals(file.toKotlin("a"), StringsFile.read("en.yaml", many).toKotlin("a"))
    }
}
