package com.shlok.ezer.core.export

import com.shlok.ezer.core.run.record.Redactor

object ExportRedactor {
    private const val MASK = "***"

    private val EMAIL = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val PHONE_CN = Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""")
    private val PHONE_IN = Regex("""(?<![\d.])(?:0|91[ -]?)?[6-9]\d{4}[ -]?\d{5}(?![\d.]?\d)""")
    private val PHONE_US = Regex("""(?<!\d)(?:\(\d{3}\) ?|\d{3}[-. ])\d{3}[-. ]\d{4}(?!\d)""")
    private val AADHAAR = Regex("""(?<!\d)[2-9]\d{3}([ -])\d{4}\1\d{4}(?![ -]?\d)""")
    private val PHONE_INTL = Regex("""\+\d[\d ()-]{7,}\d""")
    private val PRIVATE_PATH = Regex("""(?<![\w])(?:/data/user/\d+/|/storage/emulated/\d+/|/sdcard/)[^\s"'<>]+""")

    fun apply(text: String, level: RedactionLevel): String {
        var out = Redactor.text(text)
        if (level == RedactionLevel.SecretsAndPii) {
            out = EMAIL.replace(out, MASK)
            for (re in listOf(PHONE_INTL, PHONE_CN, PHONE_IN, PHONE_US, AADHAAR)) out = re.replace(out, MASK)
            out = PRIVATE_PATH.replace(out, MASK)
        }
        return out
    }
}
