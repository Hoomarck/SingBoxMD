package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ipc.OutboundGroupSnapshot

/**
 * RuntimeConfigBuilder applies x_outbound_order to the outbound array before
 * writing running_config.json. Using that recomputed order as a tie-breaker
 * keeps the policy chips exactly in runtime order even if a libbox version
 * returns a group map in insertion order.
 */
fun orderOutboundGroups(
    groups: List<OutboundGroupSnapshot>,
    runtimeOrder: List<String>,
): List<OutboundGroupSnapshot> {
    if (groups.size < 2 || runtimeOrder.isEmpty()) return groups
    val rank = HashMap<String, Int>(runtimeOrder.size)
    runtimeOrder.forEachIndexed { index, tag -> rank.putIfAbsent(tag, index) }
    return groups.withIndex()
        .sortedWith(compareBy({ rank[it.value.tag] ?: Int.MAX_VALUE }, { it.index }))
        .map { it.value }
}
