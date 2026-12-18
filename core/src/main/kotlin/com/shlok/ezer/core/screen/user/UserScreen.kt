package com.shlok.ezer.core.screen.user

data class ScreenLine(val text: String, val x: Int, val y: Int)

data class UserScreen(
    val id: String,
    val takenAt: Long,
    val packageName: String?,
    val appLabel: String?,
    val blocked: Boolean = false,
    val lines: List<ScreenLine> = emptyList(),
    val fromOcr: Boolean = false,
) {
    
    val app: String get() = appLabel?.takeIf(String::isNotBlank) ?: packageName ?: UNKNOWN_APP

    companion object {
        const val UNKNOWN_APP = "an app"
    }
}

interface UserScreenSource {
    suspend fun screen(id: String): UserScreen?

    
    suspend fun image(id: String): ByteArray?
}

class CapturedScreen(val jpeg: ByteArray?, val screen: UserScreen, val sourcePackages: Set<String> = setOfNotNull(screen.packageName))
