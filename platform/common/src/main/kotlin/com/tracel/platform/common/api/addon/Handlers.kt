package com.tracel.platform.common.api.addon

import com.tracel.api.addon.*
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.RecordKind
import com.tracel.api.rollback.RollbackUndone
import com.tracel.api.world.BlockPlace
import com.tracel.engine.common.io.failed
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Records to hear, [only] these kinds or every one when empty; closing ends it.
 */
internal typealias RecordFeed = (only: Set<RecordKind>, sink: (HistoryRecord) -> Unit) -> AutoCloseable

/**
 * One handler to subscribe for one enable; the scope owns it, so it ends with it.
 */
internal typealias Subscription = (AddonScope) -> Unit

/**
 * Subscribes an addon's annotated methods.
 */
internal class Handlers(
    private val extensions: Extensions,
    private val records: RecordFeed,
    private val logger: Logger,
) {
    /**
     * What [addon] listens to. A bad signature throws here, before the addon ever starts.
     */
    fun of(addon: Any): List<Subscription> = listOf(
        handlers<OnRecord>(addon, HistoryRecord::class.java) { method, marked ->
            records(marked.only.toSet()) { later(method, it) }
        },
        handlers<OnRollbackStarted>(addon, RollbackJob::class.java) { method, _ ->
            extensions.rollbacks.onStarted.add { job -> later(method, job) }
        },
        handlers<OnRollbackFinished>(addon, RollbackJob::class.java, RollbackOutcome::class.java) { method, _ ->
            extensions.rollbacks.onFinished.add { job, outcome -> later(method, job, outcome) }
        },
        handlers<OnUndo>(addon, RollbackUndone::class.java) { method, _ ->
            extensions.rollbacks.onUndo.add { undone -> later(method, undone) }
        },
        handlers<OnInspect>(addon, BlockPlace::class.java, InspectLines::class.java) { method, _ ->
            extensions.inspectors.add { place, lines -> now(method, place, lines) }
        },
    ).flatten()

    private inline fun <reified A : Annotation> handlers(
        addon: Any,
        vararg given: Class<*>,
        crossinline subscribe: AddonScope.(AddonMethod, A) -> AutoCloseable,
    ): List<Subscription> {
        val found = findAnnotated(addon, A::class.java)
        found.forEach { [method] -> method.requireParameters(A::class.java.simpleName, *given) }
        return found.map { [method, marked] -> { scope -> val _ = scope.own(scope.subscribe(method, marked)) } }
    }

    private fun AddonScope.later(method: AddonMethod, vararg args: Any) =
        guard.later(method.description) { method.call(*args) }

    private fun AddonScope.now(method: AddonMethod, vararg args: Any) = try {
        guard.now(method.description) { method.call(*args) }
    } catch (failure: Throwable) {
        logger.failed("Addon handler ${method.description} threw", failure, level = Level.SEVERE)
    }
}

/**
 * An annotated addon method and the values it may be handed. Only the addon's own
 * methods are reflected.
 */
internal class AddonMethod(private val target: Any, private val method: Method) {
    val description: String get() = "${target.javaClass.name}.${method.name}"

    init {
        method.isAccessible = true
    }

    /**
     * Checks every parameter can be filled from [available], in order; throws a message
     * saying what fits if not.
     */
    fun requireParameters(annotation: String, vararg available: Class<*>) {
        val params = method.parameterTypes
        require(params.size <= available.size && params.indices.all { params[it].isAssignableFrom(available[it]) }) {
            "$description is annotated with \"@$annotation\", so it must take " +
                "(${available.joinToString { it.simpleName }}) or a leading part of it, not " +
                "(${params.joinToString { it.simpleName }})."
        }
    }

    /**
     * Calls the method with the leading part of [args] it asks for. What the addon
     * throws comes out as is.
     */
    fun call(vararg args: Any?) {
        try {
            method.invoke(target, *args.copyOf(method.parameterCount))
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }
}

/**
 * Methods carrying [annotation] on [addon]'s class and its superclasses.
 */
internal fun <A : Annotation> findAnnotated(addon: Any, annotation: Class<A>): List<Pair<AddonMethod, A>> {
    val found = ArrayList<Pair<AddonMethod, A>>()
    var type: Class<*>? = addon.javaClass
    while (type != null && type != Any::class.java) {
        for (method in type.declaredMethods) {
            if (method.isSynthetic) continue
            val marked = method.getAnnotation(annotation) ?: continue
            found += AddonMethod(addon, method) to marked
        }
        type = type.superclass
    }
    return found
}
