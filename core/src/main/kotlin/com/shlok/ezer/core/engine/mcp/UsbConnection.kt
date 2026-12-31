package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.RemoteTaskApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The two files with which a computer turns access on over USB. */
object UsbConnection {
    const val INFO_FILE = "mcp-usb.json"
    const val SCRIPT = "connect-computer.sh"

    private const val API_VERSION = 1
    private val pretty = Json { prettyPrint = true }

    /** Programs on computers of any age read this: only ever add fields. [script] looks for `boot` as a string on its own line. */
    fun info(port: Int, token: String, boot: String): String {
        val base = "http://127.0.0.1:$port"
        return pretty.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("api_version", API_VERSION)
            put("api_url", base + RemoteTaskApi.ROOT)
            put("transport", "streamable-http")
            put("url", base + McpServer.PATH)
            putJsonObject("headers") { put("Authorization", "Bearer $token") }
            put("token", token)
            put("port", port)
            put("forward", forward(port))
            put("boot", boot)
        }) + "\n"
    }

    fun forward(port: Int): String = "adb forward tcp:$port tcp:$port"

    /** Runs in the shell of the phone, started by adb. It holds no secret; the token is only in the file that the app writes. */
    fun script(
        scriptPath: String, helperScript: String, infoPath: String, component: String, onAction: String, offAction: String, port: Int,
    ): String = """
        |#!/system/bin/sh
        |# Lets a computer connect to Ezer over USB. Add "off" to turn it off.
        |script=${quote(scriptPath)}
        |helper=${quote(helperScript)}
        |info=${quote(infoPath)}
        |
        |if [ "${'$'}(id -u)" != 2000 ]; then
        |  echo "Run this on the computer: adb shell sh ${'$'}script"
        |  exit 1
        |fi
        |
        |# Android reports some failures only as text.
        |service() {
        |  out=${'$'}(am start-foreground-service -n ${quote(component)} -a "${'$'}1" 2>&1)
        |  case "${'$'}out" in
        |    *rror*|*xception*) echo "${'$'}out"; return 1 ;;
        |  esac
        |}
        |
        |if [ "${'$'}1" = off ]; then
        |  service ${quote(offAction)} || exit 1
        |  n=0
        |  while [ -e "${'$'}info" ]; do
        |    n=${'$'}((n + 1))
        |    if [ "${'$'}n" -gt 10 ]; then
        |      echo "Ezer did not answer. Turn it off on the phone: Settings > Connections > Use from other AIs > Other ways to connect."
        |      exit 1
        |    fi
        |    sleep 1
        |  done
        |  echo "USB access is off. The old token no longer works."
        |  exit 0
        |fi
        |
        |if [ -f "${'$'}helper" ]; then
        |  sh "${'$'}helper" || echo "The phone helper did not start. You can connect, but tasks that operate apps must wait for it."
        |fi
        |
        |# A file from before the last restart holds a token that no longer works.
        |boot=${'$'}(settings get global boot_count)
        |if ! service ${quote(onAction)}; then
        |  echo "Is Ezer installed and up to date? Open it once on the phone and try again."
        |  exit 1
        |fi
        |n=0
        |until grep -q "\"boot\": *\"${'$'}boot\"" "${'$'}info" 2>/dev/null; do
        |  n=${'$'}((n + 1))
        |  if [ "${'$'}n" -gt 15 ]; then
        |    echo "Ezer did not turn on USB access. See the phone: Settings > Connections > Use from other AIs."
        |    exit 1
        |  fi
        |  sleep 1
        |done
        |
        |echo "USB access is on. Run this on the computer, again after each time the cable was unplugged:"
        |echo "  ${forward(port)}"
        |echo "Connection:"
        |cat "${'$'}info"
        |
    """.trimMargin()

    private fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"
}
