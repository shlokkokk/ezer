package com.shlok.ezer.settings

import org.junit.Assert.*
import org.junit.Test

class TaskTemplateTest {
    @Test fun repeatedNamesShareOneValueInFirstAppearanceOrder() {
        val prompt = "check {{ contact }}'s messages {{time range}}, write a reply to {{contact}}."
        assertEquals(listOf("contact", "time range"), TaskTemplate.fields(prompt))
        assertEquals("check Xiao Wang's messages today, write a reply to Xiao Wang.", TaskTemplate.render(prompt,
            mapOf("contact" to " Xiao Wang ", "time range" to "today")))
    }

    @Test fun missingOrBlankValuesCannotProduceADraft() {
        assertNull(TaskTemplate.render("{{object}}:{{content}}", mapOf("object" to "classmate")))
        assertNull(TaskTemplate.render("{{object}}:{{content}}", mapOf("object" to "classmate", "content" to " \n ")))
    }

    @Test fun valuesAreLiteralAndNeverRecursivelyExpanded() {
        val value = "first line\n{{another field}} \\$1 \\path"
        assertEquals(value + " / done", TaskTemplate.render("{{content}} / {{another field}}",
            mapOf("content" to value, "another field" to "done")))
    }

    @Test fun ordinaryTextAndInvalidMarkersRemainLiteral() {
        val text = "JSON: {\"a\":1}; {{}}; {{  }}; {{not closed; {{cross\nrow}}"
        assertTrue(TaskTemplate.fields(text).isEmpty())
        assertEquals(text, TaskTemplate.render(text, emptyMap()))
    }

    @Test fun limitsBoundTheFormAndRequireValidNames() {
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString { "{{field $it}}" }
        assertNull(TaskTemplate.render(prompt, (1..13).associate { "field $it" to "value" }))
        assertTrue(TaskTemplate.validName("contact"))
        assertFalse(TaskTemplate.validName(" "))
        assertFalse(TaskTemplate.validName("name\ncontent"))
        assertFalse(TaskTemplate.validName("{name}"))
        assertFalse(TaskTemplate.validName("p".repeat(41)))
    }
}
