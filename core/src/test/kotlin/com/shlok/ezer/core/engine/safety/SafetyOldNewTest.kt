package com.shlok.ezer.core.engine.safety

import com.shlok.ezer.core.engine.safety.gate.CommandSteer as NewSteer
import com.shlok.ezer.core.engine.safety.gate.IrreversibleDetector as NewDetector
import com.shlok.ezer.core.engine.safety.gate.MoneyText as NewMoney
import com.shlok.ezer.core.engine.safety.gate.RootCommandClass as NewRoot
import com.shlok.ezer.core.engine.safety.gate.VerificationCode as NewOtp
import com.shlok.ezer.core.engine.safety.guard.GuardRules as NewRules
import com.shlok.ezer.core.engine.safety.guard.JsSource as NewJs
import com.shlok.ezer.core.engine.safety.guard.actionSignature as newSig
import com.shlok.ezer.core.engine.safety.verify.Grounding as NewGrounding
import com.shlok.ezer.core.safety.gate.CommandSteer as OldSteer
import com.shlok.ezer.core.safety.gate.IrreversibleDetector as OldDetector
import com.shlok.ezer.core.safety.gate.MoneyText as OldMoney
import com.shlok.ezer.core.safety.gate.RootCommandClass as OldRoot
import com.shlok.ezer.core.safety.gate.VerificationCode as OldOtp
import com.shlok.ezer.core.safety.guard.GuardRules as OldRules
import com.shlok.ezer.core.safety.guard.JsSource as OldJs
import com.shlok.ezer.core.safety.guard.actionSignature as oldSig
import com.shlok.ezer.core.safety.verify.Grounding as OldGrounding
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2,000+ fixed-seed random calls comparing old (`core.safety`) and new (`core.engine.safety`)
 * public interfaces as a black box. Logs intentional safety improvements and fails on
 * safety regressions (e.g. old blocked/stopped while new allowed).
 */
class SafetyOldNewTest {
    private val rng = Random(20261226)

    private val words = listOf(
        "pay", "now", "buy", "send", "delete", "remove", "order", "submit", "confirm", "cancel",
        "refund", "history", "status", "details", "method", "free", "search", "help", "settings",
        "back", "next", "continue", "ok", "yes", "₹500", "$50", "€25", "Rs.", "499", "top up",
        "withdraw", "subscribe", "pagar", "bezahlen", "enviar", "löschen", "to", "for", "the", "my",
    )

    private val commands = listOf(
        "ls -la", "cat /proc/cpuinfo", "grep foo bar", "dumpsys battery", "dumpsys batterystats --reset",
        "dumpsys notification --reset-stats", "date", "date +%s", "date 010112002026",
        "pm list packages", "pm uninstall com.example", "pm clear com.example",
        "input tap 500 500", "/system/bin/input tap 100 200", "input keyevent 66",
        "am start -a android.intent.action.CALL -d tel:+1234567890",
        "am start -n com.example/.Main", "logcat -d", "logcat -c", "rm -rf /tmp/x",
        "cat x > /dev/null 2>&1", "cat x > out.txt", "sqlite3 db.sql 'select * from t'",
        "sqlite3 db.sql 'delete from t'", "LANG=C ls", "FOO=bar ls", "toybox rm x",
    )

    private val jsSnippets = listOf(
        "return 1 + 2;",
        "const s = 'import foo'; return s;",
        "const r = /import/g; return r.test('x');",
        "// import x\nreturn 1;",
        "/* import y */ return 2;",
        "import('x')",
        "\\u0069mport 'x'",
        "const x = a / b; import { c } from 'd';",
        "const t = `hello \${1 + 2}`; return t;",
    )

    @Test
    fun differentialFuzz2000Calls() {
        var calls = 0
        var diffs = 0
        val regressions = mutableListOf<String>()

        // 1. IrreversibleDetector.matchName (600 calls)
        repeat(600) {
            val len = rng.nextInt(1, 5)
            val label = List(len) { words[rng.nextInt(words.size)] }.joinToString(" ")
            val o = OldDetector.matchName(label, null, null)
            val n = NewDetector.matchName(label, null, null)
            calls++
            if (o?.name != n?.name) {
                diffs++
                // Only flag as regression if old stopped something and new let it pass completely.
                if (o != null && n == null) {
                    regressions.add("matchName('$label'): old=$o new=null")
                }
            }
        }

        // 2. RootCommandClass.classify (300 calls)
        repeat(300) {
            val cmd = commands[rng.nextInt(commands.size)]
            val o = OldRoot.classify(cmd)
            val n = NewRoot.classify(cmd)
            calls++
            if (o.name != n.name) {
                diffs++
                // Regression = old said Changes, new said ReadOnly.
                if (o.name == "Changes" && n.name == "ReadOnly") {
                    regressions.add("RootCommandClass('$cmd'): old=Changes new=ReadOnly")
                }
            }
        }

        // 3. CommandSteer.purpose & always (300 calls)
        repeat(300) {
            val cmd = commands[rng.nextInt(commands.size)]
            val op = OldSteer.purpose(cmd)
            val np = NewSteer.purpose(cmd)
            calls++
            if (op?.name != np?.name) {
                diffs++
                if (op != null && np == null) {
                    regressions.add("CommandSteer.purpose('$cmd'): old=$op new=null")
                }
            }
            if (op != null && OldSteer.always(op) && (np == null || !NewSteer.always(np))) {
                regressions.add("CommandSteer.always('$cmd'): old=true new=false")
            }
        }

        // 4. MoneyText.withoutGrouping & currency (250 calls)
        val moneySamples = listOf("₹1,23,456", "$1,234.56", "€999", "£12.50", "Rs. 499", "INR 500", "USD 100", "plain text")
        repeat(250) {
            val sample = moneySamples[rng.nextInt(moneySamples.size)]
            val og = OldMoney.withoutGrouping(sample)
            val ng = NewMoney.withoutGrouping(sample)
            val oc = OldMoney.currency(sample)
            val nc = NewMoney.currency(sample)
            calls++
            if (og != ng || oc != nc) {
                diffs++
            }
        }

        // 5. VerificationCode.find (250 calls)
        val otpSamples = listOf(
            "Your OTP is 482913",
            "OTP for Rs. 1500 is 482913",
            "PIN 560001",
            "Your code: 482-913",
            "482 913 is your login code",
            "No numbers here",
            "Order 99887766 total $50",
            "Code 7741 for login",
        )
        repeat(250) {
            val s = otpSamples[rng.nextInt(otpSamples.size)]
            val o = OldOtp.find(s)
            val n = NewOtp.find(s)
            calls++
            if (o != n) diffs++
        }

        // 6. JsSource.usesImport (200 calls)
        repeat(200) {
            val s = jsSnippets[rng.nextInt(jsSnippets.size)]
            val o = OldJs.usesImport(s)
            val n = NewJs.usesImport(s)
            calls++
            if (o != n) {
                diffs++
                if (o && !n) regressions.add("JsSource('$s'): old=true new=false")
            }
        }

        // 7. GuardRules & actionSignature (200 calls)
        repeat(100) {
            val budget = listOf(null, 20, 40, 60, 100, 120)[rng.nextInt(6)]
            calls++
            if (OldRules.sameStateLadder(budget) != NewRules.sameStateLadder(budget) ||
                OldRules.cycleLadder(budget) != NewRules.cycleLadder(budget) ||
                OldRules.noNewStateLadder(budget) != NewRules.noNewStateLadder(budget)
            ) {
                diffs++
                regressions.add("GuardRules mismatch for budget=$budget")
            }
        }
        repeat(100) {
            val args = buildJsonObject {
                put("x", rng.nextInt(0, 999))
                put("y", rng.nextInt(0, 999))
                put("reason", "r${rng.nextInt(10)}")
            }
            val o = oldSig("phone_tap", args)
            val n = newSig("phone_tap", args)
            calls++
            if (o != n) {
                diffs++
                regressions.add("actionSignature mismatch: old=$o new=$n")
            }
        }

        // 8. Grounding.stripRefs (100 calls)
        repeat(100) {
            val text = "Price is ${rng.nextInt(10, 999)} [obs ${rng.nextInt(1, 5)}]"
            val o = OldGrounding.stripRefs(text)
            val n = NewGrounding.stripRefs(text)
            calls++
            if (o != n) diffs++
        }

        assertTrue("Expected >= 2000 calls, ran $calls", calls >= 2000)
        println("SafetyOldNewTest: calls=$calls diffs=$diffs regressions=${regressions.size}")
        assertTrue("Regressions found:\n${regressions.take(20).joinToString("\n")}", regressions.isEmpty())
    }
}
