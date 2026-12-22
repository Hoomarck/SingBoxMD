package io.github.hoomarck.singboxmd.bg

import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.StringIterator

/** Adapter from Kotlin lists to gomobile's callback iterator interfaces. */
internal class ListStringIterator(values: List<String>) : StringIterator {
    private val values = values.toList()
    private var index = 0

    override fun hasNext(): Boolean = index < values.size

    override fun len(): Int = values.size - index

    override fun next(): String {
        if (!hasNext()) throw NoSuchElementException()
        return values[index++]
    }
}

internal data class RoutePrefixValue(val address: String, val prefix: Int)

internal fun RoutePrefixIterator?.readRoutePrefixes(): List<RoutePrefixValue> {
    if (this == null) return emptyList()
    val result = ArrayList<RoutePrefixValue>()
    while (hasNext()) {
        val route = next()
        result.add(RoutePrefixValue(route.address(), route.prefix()))
    }
    return result
}

internal fun StringIterator?.readStringValues(): List<String> {
    if (this == null) return emptyList()
    val result = ArrayList<String>()
    while (hasNext()) result.add(next() ?: "")
    return result
}
