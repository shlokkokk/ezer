package com.shlok.ezer.core.engine.screen.access

import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.SystemAction
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.random.Random
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.AppAccessScreenPort as OldAppAccessScreenPort

/** Every member of the port, in random situations, through the guard as it was and as it is. */
class AppAccessOldNewTest {
    private val members = ScreenPort::class.java.methods.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic && it.name != "getAppAccess" }.sortedBy { it.toString() }

    private suspend fun play(seed: Int, guard: (ScreenPort, AppAccessPolicy, suspend () -> List<String?>, () -> Boolean, (() -> Long)?, () -> Long) -> ScreenPort, now: () -> Long): List<String> {
        val r = Random(seed)
        val log = ArrayList<String>()
        fun state() = when (r.nextInt(5)) {
            0 -> AppAccessState()
            1 -> AppAccessState(available = false, revision = r.nextLong(2))
            else -> AppAccessState(blocked = setOf("bank"), revision = r.nextLong(2))
        }
        fun front() = List(r.nextInt(3)) { listOf("notes", "notes", "bank", "ezer", null, "").random(r) }
        var state = state()
        var shown = front()
        var secret = r.nextInt(4) == 0
        var token = r.nextLong(3)
        val counted = r.nextInt(4) > 0
        val port = Proxy.newProxyInstance(ScreenPort::class.java.classLoader, arrayOf(ScreenPort::class.java)) { _, m, args ->
            log += "${m.name}(${args.orEmpty().dropLast(if (args?.lastOrNull() is kotlin.coroutines.Continuation<*>) 1 else 0).joinToString()})"
            if (r.nextInt(3) == 0) { shown = front(); token++ }
            when {
                m.name == "snapshot" || m.name == "peek" -> ScreenSnapshot("s", shown.firstOrNull(), emptyList(), 1, 1,
                    windows = if (r.nextBoolean()) emptyList() else shown.mapIndexed { i, p -> UiWindowTree(i, "application", i, null, p, i == 0, i == 0, emptyList()) })
                m.name == "checkAppAccess" -> Unit
                m.returnType == Boolean::class.javaPrimitiveType -> true
                else -> null
            }
        } as ScreenPort
        val screen = guard(port, { state }, { log += "packages"; if (r.nextInt(4) == 0) state = state(); shown }, { secret }, if (counted) ({ token }) else null, now)
        repeat(4) {
            val m = members.random(r)
            val from = now()
            val args = m.parameterTypes.filter { it != kotlin.coroutines.Continuation::class.java }.map { t ->
                when (t) {
                    Int::class.javaPrimitiveType -> 3
                    Long::class.javaPrimitiveType -> 5L
                    Double::class.javaPrimitiveType -> 0.5
                    Boolean::class.javaPrimitiveType -> true
                    String::class.java -> listOf("bank", "notes", null).let { if (m.name in MAY_BE_NULL) it else it.filterNotNull() }.random(r)
                    Int::class.javaObjectType -> null
                    List::class.java -> emptyList<Any>()
                    SystemAction::class.java -> SystemAction.ShowAlarms
                    else -> error("no sample for ${t.name}")
                }
            }
            log += "> ${m.name} $args"
            log += try {
                "= " + call { c -> m.invoke(screen, *args.toTypedArray(), *(if (m.parameterTypes.lastOrNull() == kotlin.coroutines.Continuation::class.java) arrayOf<Any?>(c) else emptyArray())) }
            } catch (e: AppAccessDenied) {
                "! ${e.code} ${e.packageName}"
            }
            log += "after ${now() - from}"
            if (r.nextInt(3) == 0) state = state()
            if (r.nextInt(3) == 0) secret = r.nextInt(3) == 0
        }
        return log
    }

    private suspend fun call(body: (kotlin.coroutines.Continuation<Any?>) -> Any?): Any? = suspendCoroutineUninterceptedOrReturn { c ->
        try { body(c) } catch (e: InvocationTargetException) { throw e.targetException }
    }.also { check(it !== COROUTINE_SUSPENDED) }

    @Test fun everyMemberIsGuardedAsBefore() = runTest {
        repeat(20_000) { seed ->
            val old = play(seed, { p, a, k, g, t, c -> OldAppAccessScreenPort(p, a, k, g, "ezer", t, c) }) { currentTime }
            val new = play(seed, { p, a, k, g, t, c -> AppAccessScreenPort(p, a, k, g, "ezer", t, c) }) { currentTime }
            assertEquals("seed $seed", old.joinToString("\n"), new.joinToString("\n"))
        }
    }

    private companion object {
        val MAY_BE_NULL = setOf("openLink", "nextEvent", "watchEvents", "typeText", "clearText", "scroll")
    }
}
