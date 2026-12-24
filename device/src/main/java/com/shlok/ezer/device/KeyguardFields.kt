package com.shlok.ezer.device

import com.shlok.ezer.core.device.CredentialKind

internal object KeyguardFields {
    fun matches(kind: CredentialKind, id: String, className: String, password: Boolean, editable: Boolean, numeric: Boolean,
        untyped: Boolean = false, digitPad: Boolean = false): Boolean {
        if (!password || !id.startsWith("${SystemPackages.SYSTEM_UI}:id/") || "sim" in id.lowercase()) return false
        val pinView = id == "${SystemPackages.SYSTEM_UI}:id/pinEntry" &&
            (className == "com.android.keyguard.PasswordTextView" || digitPad && (editable || untyped))
        val pinField = numeric || untyped && digitPad
        return when (kind) {
            CredentialKind.Pin -> pinView || editable && pinField
            CredentialKind.Password -> editable && !pinField && !pinView
        }
    }

    
    fun digitKey(text: String?, description: String?): Char? =
        listOfNotNull(text, description).firstNotNullOfOrNull { s ->
            s.trim().takeIf { it.isNotEmpty() && it[0] in '0'..'9' && (it.length == 1 || !it[1].isLetterOrDigit()) }?.get(0)
        }

    
    fun isDigitPad(keys: Set<Char>): Boolean = ('0'..'9').all { it in keys }
}
