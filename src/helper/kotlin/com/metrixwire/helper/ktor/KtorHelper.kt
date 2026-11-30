package com.metrixwire.helper.ktor

import com.metrixwire.helper.coroutines.TraceElement
import com.metrixwire.instrument.MetrixWireGateway
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.ApplicationSendPipeline
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.util.AttributeKey
import kotlinx.coroutines.withContext

/**
 * Installed on every Ktor Application by the agent: one trace per call, run
 * inside a coroutine context that carries it, so the call's queries are
 * recorded wherever its coroutines run (Dispatchers.IO, Exposed's
 * newSuspendedTransaction, …). Works with every engine (Netty, CIO, Jetty,
 * Tomcat) because it sits in the application pipeline.
 */
object KtorHelper {
    private val TRACE = AttributeKey<Any>("metrixwire.trace")
    private val installed = AttributeKey<Unit>("metrixwire.installed")

    @JvmStatic
    fun install(app: Any) {
        val application = app as? Application ?: return
        if (application.attributes.contains(installed)) return
        application.attributes.put(installed, Unit)

        application.intercept(ApplicationCallPipeline.Monitoring) {
            val method = call.request.httpMethod.value
            val trace = MetrixWireGateway.startDetached("$method ${call.request.path()}", method)
            if (trace == null) {
                proceed()
                return@intercept
            }
            call.attributes.put(TRACE, trace)
            var failed = false
            try {
                withContext(TraceElement(trace)) { proceed() }
            } catch (e: Throwable) {
                failed = true
                MetrixWireGateway.attachExceptionTo(trace, e)
                throw e
            } finally {
                val status = if (failed) 500 else call.response.status()?.value ?: 200
                MetrixWireGateway.endDetached(trace, status)
            }
        }

        application.sendPipeline.intercept(ApplicationSendPipeline.After) { subject ->
            val trace = call.attributes.getOrNull(TRACE)
            val length = (subject as? OutgoingContent)?.contentLength
            if (trace != null && length != null && length > 0) {
                MetrixWireGateway.putMetaOn(trace, "responseBytes", length)
            }
        }

        application.monitor.subscribe(RoutingRoot.RoutingCallStarted) { routingCall ->
            val trace = routingCall.attributes.getOrNull(TRACE) ?: return@subscribe
            MetrixWireGateway.refineRoute(trace, "${routingCall.request.httpMethod.value} ${routePath(routingCall.route)}")
        }
    }

    /** "/users/{id}/(method:GET)" -> "/users/{id}" */
    private fun routePath(node: RoutingNode): String {
        val path = node.toString().split('/').filter { it.isNotEmpty() && !it.startsWith("(") }.joinToString("/")
        return "/$path"
    }
}
