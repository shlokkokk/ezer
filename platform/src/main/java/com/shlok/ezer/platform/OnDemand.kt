package com.shlok.ezer.platform

import kotlin.reflect.KProperty

/** One object, made on first use. [orNull] tells whether it exists and never makes it. */
class OnDemand<out T : Any>(create: () -> T) {
    private val made = lazy(create)

    val value: T get() = made.value

    operator fun getValue(owner: Any?, property: KProperty<*>): T = made.value

    fun orNull(): T? = if (made.isInitialized()) made.value else null
}
