package com.shlok.ezer.core.engine.screen

/** A key as a browser knows it, with what Android calls it. [text]: what it writes. */
data class CdpKey(val key: String, val code: String, val keyCode: Int, val text: String?, val androidKeyCode: Int)

/** [bit]: for the browser. [androidMeta]: for Android, the key itself and its left one. */
enum class KeyModifier(val bit: Int, val key: CdpKey, val androidMeta: Int) {
    Alt(1, CdpKey("Alt", "AltLeft", 18, null, 57), 0x02 or 0x10),
    Control(2, CdpKey("Control", "ControlLeft", 17, null, 113), 0x1000 or 0x2000),
    Meta(4, CdpKey("Meta", "MetaLeft", 91, null, 117), 0x10000 or 0x20000),
    Shift(8, CdpKey("Shift", "ShiftLeft", 16, null, 59), 0x01 or 0x40),
}

data class KeyCombo(val modifiers: List<KeyModifier>, val key: CdpKey) {
    val bits: Int get() = modifiers.fold(0) { all, m -> all or m.bit }
    val androidMeta: Int get() = modifiers.fold(0) { all, m -> all or m.androidMeta }
    /** With anything but shift it is a command and writes nothing. */
    val text: String? get() = if (modifiers.any { it != KeyModifier.Shift }) null else if (modifiers.isEmpty()) key.text else key.text?.uppercase()
    override fun toString(): String = (modifiers.map { it.name } + key.key).joinToString("+")
}

object CdpKeys {
    private const val ANDROID_NUMPAD_ENTER = 160
    private val NAMED = listOf(
        CdpKey("Enter", "Enter", 13, "\r", 66), CdpKey("Tab", "Tab", 9, null, 61), CdpKey("Backspace", "Backspace", 8, null, 67), CdpKey("Delete", "Delete", 46, null, 112),
        CdpKey("Escape", "Escape", 27, null, 111), CdpKey(" ", "Space", 32, " ", 62),
        CdpKey("ArrowUp", "ArrowUp", 38, null, 19), CdpKey("ArrowDown", "ArrowDown", 40, null, 20), CdpKey("ArrowLeft", "ArrowLeft", 37, null, 21), CdpKey("ArrowRight", "ArrowRight", 39, null, 22),
        CdpKey("Home", "Home", 36, null, 122), CdpKey("End", "End", 35, null, 123), CdpKey("PageUp", "PageUp", 33, null, 92), CdpKey("PageDown", "PageDown", 34, null, 93),
    )
    private val BY_NAME: Map<String, CdpKey> = NAMED.associateBy { it.code.lowercase() }.let { names ->
        names + mapOf("return" to "enter", "esc" to "escape", "del" to "delete", "up" to "arrowup", "down" to "arrowdown", "left" to "arrowleft", "right" to "arrowright", " " to "space").mapValues { names.getValue(it.value) }
    }
    private val MODIFIERS = mapOf(
        "control" to KeyModifier.Control, "ctrl" to KeyModifier.Control, "shift" to KeyModifier.Shift, "alt" to KeyModifier.Alt, "option" to KeyModifier.Alt,
        "meta" to KeyModifier.Meta, "cmd" to KeyModifier.Meta, "command" to KeyModifier.Meta,
    )

    /** A key by its name, a letter or a digit. */
    fun named(name: String): CdpKey? = BY_NAME[name.lowercase()] ?: name.singleOrNull()?.let { c ->
        when (c) {
            in 'a'..'z' -> CdpKey("$c", "Key${c.uppercaseChar()}", c.uppercaseChar().code, "$c", 29 + (c - 'a'))
            in 'A'..'Z' -> named("${c.lowercaseChar()}")
            in '0'..'9' -> CdpKey("$c", "Digit$c", c.code, "$c", 7 + (c - '0'))
            else -> null
        }
    }

    fun forAndroid(code: Int): CdpKey? = if (code == ANDROID_NUMPAD_ENTER) NAMED.first().copy(code = "NumpadEnter", androidKeyCode = code) else NAMED.firstOrNull { it.androidKeyCode == code }

    /** Such as `Ctrl+Shift+A`. Null when it is none. */
    fun parseCombo(spec: String): KeyCombo? {
        val parts = spec.split('+').map { it.trim() }
        if (parts.any { it.isEmpty() }) return null
        val modifiers = parts.dropLast(1).map { MODIFIERS[it.lowercase()] ?: return null }
        if (modifiers.toSet().size < modifiers.size) return null
        return KeyCombo(modifiers, named(parts.last()) ?: return null)
    }
}

/** The keys of the phone that may be pressed. None that leaves the app, switches the phone off or takes a picture. */
object PressKeys {
    val DEVICE: Map<String, Int> = named("VOLUME_UP" to 24, "VOLUME_DOWN" to 25, "VOLUME_MUTE" to 164, "MEDIA_PLAY_PAUSE" to 85, "MEDIA_PLAY" to 126, "MEDIA_PAUSE" to 127, "MEDIA_NEXT" to 87, "MEDIA_PREVIOUS" to 88, "MEDIA_STOP" to 86)

    val BY_NAME: Map<String, Int> = named(
        "DPAD_UP" to 19, "DPAD_DOWN" to 20, "DPAD_LEFT" to 21, "DPAD_RIGHT" to 22, "DPAD_CENTER" to 23, "ENTER" to 66, "NUMPAD_ENTER" to 160, "DEL" to 67, "FORWARD_DEL" to 112, "TAB" to 61, "SPACE" to 62,
        "ESCAPE" to 111, "PAGE_UP" to 92, "PAGE_DOWN" to 93, "MOVE_HOME" to 122, "MOVE_END" to 123, "BACK" to 4, "MENU" to 82,
    ) + DEVICE

    private val CODES = BY_NAME.values.toSet()
    private val DEVICE_CODES = DEVICE.values.toSet()

    fun isAllowed(code: Int): Boolean = code in CODES

    /** Keys that reach the phone as a whole, not the app in front. */
    fun isDeviceKey(code: Int): Boolean = code in DEVICE_CODES

    /** By name or number. */
    fun resolve(key: String): Int? = key.trim().let { BY_NAME[it] ?: it.toIntOrNull()?.takeIf(::isAllowed) }

    private fun named(vararg keys: Pair<String, Int>) = keys.associate { (name, code) -> "KEYCODE_$name" to code }
}
