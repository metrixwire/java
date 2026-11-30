package com.metrixwire.helper.coroutines

import com.metrixwire.instrument.MetrixWireGateway
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Carries a request's trace inside a coroutine context: whenever the coroutine
 * runs — on whichever thread, after whatever suspension — the trace is bound
 * to that thread, so JDBC and HTTP advice attach their spans to the request.
 * Children (launch, async, withContext) inherit it like any context element.
 */
class TraceElement(val trace: Any) : ThreadContextElement<Any?> {
    companion object Key : CoroutineContext.Key<TraceElement>

    override val key: CoroutineContext.Key<TraceElement> get() = Key

    override fun updateThreadContext(context: CoroutineContext): Any? = MetrixWireGateway.bind(trace)

    override fun restoreThreadContext(context: CoroutineContext, oldState: Any?) = MetrixWireGateway.restore(oldState)
}

object CoroutinesHelper {
    /** Add the current thread's trace to a coroutine context being created. */
    @JvmStatic
    fun withTrace(context: Any): Any {
        val ctx = context as? CoroutineContext ?: return context
        if (ctx[TraceElement] != null) return ctx
        val trace = MetrixWireGateway.current() ?: return ctx
        return ctx + TraceElement(trace)
    }
}
