package com.tracel.platform.common.util.runtime

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * A [T] for those who want one before there is any: every call goes to what [now] has then.
 *
 * Fails while there is nothing.
 */
public inline fun <reified T : Any> late(noinline now: () -> T?): T = late(T::class.java, now)

@PublishedApi
internal fun <T : Any> late(type: Class<T>, now: () -> T?): T = type.cast(
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
        val real = checkNotNull(now()) { "Tracel is not running." }
        try {
            method.invoke(real, *arguments.orEmpty())
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    },
)
