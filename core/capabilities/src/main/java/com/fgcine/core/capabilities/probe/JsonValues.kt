package com.fgcine.core.capabilities.probe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Converte qualquer valor de metadados em JSON. Chaves de fabricante chegam em tipos
 * imprevisíveis, então o que não for conhecido vira texto, nunca erro.
 */
object JsonValues {
    private const val MAX_ARRAY = 2048
    private const val MAX_DEPTH = 6

    fun toJson(value: Any?, fallback: (Any) -> JsonElement = { JsonPrimitive(it.toString()) }, depth: Int = 0): JsonElement {
        if (depth > MAX_DEPTH) return JsonPrimitive(value.toString())
        return when (value) {
            null -> JsonNull
            is Boolean -> JsonPrimitive(value)
            is Float -> number(value.toDouble())
            is Double -> number(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Enum<*> -> JsonPrimitive(value.name)
            is BooleanArray -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is ByteArray -> list(value.size, value.take(MAX_ARRAY).map { it.toInt() }, fallback, depth)
            is ShortArray -> list(value.size, value.take(MAX_ARRAY).map { it.toInt() }, fallback, depth)
            is IntArray -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is LongArray -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is FloatArray -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is DoubleArray -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is Array<*> -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            is Collection<*> -> list(value.size, value.take(MAX_ARRAY), fallback, depth)
            else -> runCatching { fallback(value) }.getOrElse { JsonPrimitive("<erro: ${it.javaClass.simpleName}>") }
        }
    }

    private fun number(value: Double): JsonElement =
        if (value.isNaN() || value.isInfinite()) JsonPrimitive(value.toString()) else JsonPrimitive(value)

    private fun list(total: Int, items: List<Any?>, fallback: (Any) -> JsonElement, depth: Int): JsonElement {
        val array = JsonArray(items.map { toJson(it, fallback, depth + 1) })
        return if (total <= items.size) {
            array
        } else {
            buildJsonObject {
                put("truncado", true)
                put("total", total)
                put("itens", array)
            }
        }
    }
}
