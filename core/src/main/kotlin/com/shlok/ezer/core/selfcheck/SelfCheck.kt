package com.shlok.ezer.core.selfcheck

import com.shlok.ezer.core.engine.run.record.Redactor

enum class SelfCheck(val key: String, val timeoutMs: Long) {
    
    DEVICE("device", 5_000),
    
    PERMISSIONS("permissions", 5_000),
    
    HELPER("helper", 15_000),
    
    VIRTUAL_DISPLAY("virtual display", 10_000),
    
    APP_LAUNCH("app launch", 20_000),
    
    SCREEN_READING("screen reading", 10_000),
    
    ACTIONS("actions", 20_000),
    
    STAYS_ALIVE("stays alive", 25_000),
    
    MAIN_SCREEN("main screen", 5_000),
    
    BROWSER("browser", 15_000),
    
    SANDBOX("sandbox", 20_000),
    
    APP_COPIES("app copies", 10_000),
    ;

    
    val number: Int get() = ordinal + 1

    
    val needs: List<SelfCheck>
        get() = when (this) {
            DEVICE, PERMISSIONS, BROWSER, SANDBOX -> emptyList()
            HELPER -> listOf(DEVICE)
            VIRTUAL_DISPLAY -> listOf(HELPER)
            APP_LAUNCH -> listOf(PERMISSIONS, VIRTUAL_DISPLAY)
            SCREEN_READING -> listOf(APP_LAUNCH)
            ACTIONS -> listOf(SCREEN_READING)
            STAYS_ALIVE -> listOf(SCREEN_READING)
            MAIN_SCREEN -> listOf(VIRTUAL_DISPLAY)
            APP_COPIES -> listOf(HELPER)
        }
}

enum class CheckStatus {
    Pending, Running, Pass, Partial, Fail, Skipped;

    
    val passed: Boolean get() = this == Pass || this == Partial

    
    val final: Boolean get() = this != Pending && this != Running
}

enum class Advice {
    
    PhoneTooOld,
    
    NoWirelessDebugging,
    
    PhoneControlUnavailable,
    
    TurnOnAccessibility,
    
    RestartAccessibility,
    
    AllowNotifications,
    
    AllowBattery,
    
    SetUpPhoneControl,
    
    DisplayFailed,
    
    RootHelper,
    
    FocusShared,
    
    LaunchFailed,
    
    OpenedOnMainScreen,
    
    SettingsInUse,
    
    ReadFailed,
    
    BlankFrames,
    
    ActionFailed,
    
    KeyInjectDenied,
    
    FramesStopped,
    
    MainScreenChanged,
    
    NoWebView,
    
    WebFailed,
    
    SandboxUnsupported,
    
    SandboxNotPrepared,
    
    SandboxFailed,
    
    TimedOut,
    
    Error,
    
    OutOfTime,
    
    Cancelled,
}

data class CheckOutcome(val status: CheckStatus, val detail: String, val advice: Advice? = null) {
    companion object {
        fun pass(detail: String) = CheckOutcome(CheckStatus.Pass, detail)
        fun partial(detail: String, advice: Advice) = CheckOutcome(CheckStatus.Partial, detail, advice)
        fun fail(detail: String, advice: Advice) = CheckOutcome(CheckStatus.Fail, detail, advice)
        fun skipped(detail: String, advice: Advice? = null) = CheckOutcome(CheckStatus.Skipped, detail, advice)
    }
}

object SelfCheckDiagnostics {
    const val MAX_TAIL = 200
    private val SPACES = Regex("\\s+")

    fun tail(text: String?, max: Int = MAX_TAIL): String? {
        val line = text?.let(Redactor::text)?.replace(SPACES, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (line.length <= max) return line
        var start = line.length - max
        if (line[start].isLowSurrogate() && line[start - 1].isHighSurrogate()) start++
        return "…" + line.substring(start)
    }
}

data class CheckResult(
    val check: SelfCheck,
    val status: CheckStatus = CheckStatus.Pending,
    val detail: String = "",
    val advice: Advice? = null,
    val blockedBy: SelfCheck? = null,
    val durationMs: Long = 0,
)

data class DeviceFacts(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
    val ramBytes: Long,
    val screenWidth: Int,
    val screenHeight: Int,
    val wirelessDebugging: Boolean?,
    val appVersion: String,
    val appBuild: String,
    val developerOptionsPage: Boolean? = null,
    val phoneControlUnavailable: Boolean = false,
    
    val rom: String? = null,
) {
    
    val modelName: String get() = com.shlok.ezer.core.engine.device.PhoneIdentityResolver.modelName(manufacturer, model)

    val arm64: Boolean get() = ARM64 in abis

    companion object {
        const val ARM64 = "arm64-v8a"
        
        const val MIN_PHONE_SDK = 31
        
        const val OWN_FOCUS_SDK = 34
    }
}

interface SelfCheckPort {
    
    suspend fun facts(): DeviceFacts

    
    suspend fun check(check: SelfCheck): CheckOutcome

    
    suspend fun release()
}
