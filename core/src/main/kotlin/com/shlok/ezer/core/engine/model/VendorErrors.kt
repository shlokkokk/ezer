package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import kotlinx.serialization.json.JsonObject

/** Errors that a service hides in an answer with a good status. */
internal abstract class VendorErrors(private val model: String) {
    /** Throws the error of [root], if there is one. */
    fun check(root: JsonObject) = errorIn(root)?.let { throw it } ?: Unit

    protected abstract fun errorIn(root: JsonObject): ModelError?

    /** The error that a status with these words means. */
    protected fun like(status: Int, message: String): ModelError = ServiceErrors(model).of(status, WaitTime.of(null, message.lowercase(), 0), ErrorText.of(message))

    /** `code` and `message` at the top. */
    open class Plain(model: String) : VendorErrors(model) {
        override fun errorIn(root: JsonObject): ModelError? {
            val code = root.scalar("code")?.takeIf { it.isNotEmpty() && it !in GOOD } ?: return null
            return named(code, root.str("message").orEmpty())
        }

        protected open fun named(code: String, message: String): ModelError = like(ErrorWords.statusOf(code) ?: 400, message.ifEmpty { code })

        private companion object {
            val GOOD = setOf("0", "200", "20000", "Success")
        }
    }

    class DashScope(model: String) : Plain(model) {
        override fun named(code: String, message: String): ModelError = when {
            code.startsWith("Throttling.AllocationQuota") || code.startsWith("Arrearage") -> ModelError.QuotaExceeded()
            code.startsWith("Throttling") || code == "LimitRequests" -> like(429, message)
            code == "InvalidApiKey" -> ModelError.Auth()
            code.startsWith("AccessDenied") || code.startsWith("Model.AccessDenied") -> like(403, message)
            code == "DataInspectionFailed" -> ModelError.ContentRefused()
            code == "ModelNotFound" || code == "Model.NotFound" -> like(404, message)
            code.startsWith("InternalError") || code == "SystemError" || code == "ServiceUnavailable" -> ModelError.Server(500)
            else -> super.named(code, message)
        }
    }

    class MiniMax(model: String) : VendorErrors(model) {
        override fun errorIn(root: JsonObject): ModelError? {
            val answer = root.obj("base_resp") ?: return null
            val message = answer.str("status_msg").orEmpty()
            return when (answer.count("status_code")) {
                null, 0 -> null
                1002, 1039, 2045 -> like(429, message)
                1004, 2049 -> ModelError.Auth()
                1008, 2056 -> ModelError.QuotaExceeded()
                1026, 1027 -> ModelError.ContentRefused()
                1000, 1001, 1013, 1024, 1033 -> ModelError.Server(500)
                else -> like(400, message)
            }
        }
    }

    class Kling(model: String) : VendorErrors(model) {
        override fun errorIn(root: JsonObject): ModelError? {
            val message = root.str("message").orEmpty()
            return when (root.count("code")) {
                null, 0 -> null
                in 1000..1004 -> ModelError.Auth()
                1100, 1103 -> like(403, message)
                1101, 1102 -> ModelError.QuotaExceeded()
                1301 -> ModelError.ContentRefused()
                1302, 1303, 1304 -> like(429, message)
                in 5000..5002 -> ModelError.Server(500)
                else -> like(400, message)
            }
        }
    }
}
