package com.bluewink.android.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object LogRedactor {
    private val sensitiveKeyRegex = Regex(
        pattern = """pass(word)?|pin|secret|token|cookie|authorization|authentication|session|sid|otp(key)?|^xid$|email|user_?name|user_?id|login_?id""",
        option = RegexOption.IGNORE_CASE,
    )

    private val formParamRegex = Regex(
        pattern = """([^&=]*(?:pass(?:word)?|pin|secret|token|cookie|code|otp|xid|email|user_?name|login_?id)[^&=]*)=([^&]*)""",
        option = RegexOption.IGNORE_CASE,
    )

    private val emailPathRegex = Regex(
        pattern = """/[^/]*(?:@|%40)[^/]*""",
        option = RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun redactHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (k, v) -> if (sensitiveKeyRegex.containsMatchIn(k)) "[REDACTED]" else v }

    fun redactJsonElement(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (k, v) ->
                if (sensitiveKeyRegex.containsMatchIn(k)) JsonPrimitive("[REDACTED]") else redactJsonElement(v)
            },
        )
        is JsonArray -> JsonArray(element.map { redactJsonElement(it) })
        else -> element
    }

    fun redactBody(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return body
        if (trimmed.startsWith('{') || trimmed.startsWith('[')) {
            runCatching {
                val parsed = json.parseToJsonElement(trimmed)
                return redactJsonElement(parsed).toString()
            }
        }
        return formParamRegex.replace(body, "$1=[REDACTED]")
    }

    fun redactUrl(url: String): String {
        val qIdx = url.indexOf('?')
        val rawBase = if (qIdx == -1) url else url.substring(0, qIdx)
        val redactedBase = emailPathRegex.replace(rawBase, "/[REDACTED]")
        if (qIdx == -1) return redactedBase
        val redactedQuery = formParamRegex.replace(url.substring(qIdx + 1), "$1=[REDACTED]")
        return "$redactedBase?$redactedQuery"
    }
}
