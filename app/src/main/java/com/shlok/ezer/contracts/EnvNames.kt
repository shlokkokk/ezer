package com.shlok.ezer.contracts

/** Which environment variable names a user may set for the workspace. */
object EnvNames {
    private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

    private val RESERVED_ENV = setOf(
        "PROOT_LOADER", "PROOT_TMP_DIR", "HOME", "PATH", "LANG", "TMPDIR", "TZ",
        "EZER_BRIDGE", "EZER_TOKEN", "EZER_CONVERSATION", "TERM", "HISTFILE",
        "http_proxy", "https_proxy", "all_proxy", "no_proxy",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
    )

    fun allowed(name: String): Boolean = ENV_NAME.matches(name) && name !in RESERVED_ENV
}
