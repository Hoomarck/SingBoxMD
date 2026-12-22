package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ipc.OutboundGroupSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class OutboundOrderingTest {
    private fun group(tag: String) = OutboundGroupSnapshot(
        tag = tag,
        type = "Selector",
        selectable = true,
        selected = "",
        expanded = false,
        items = emptyList(),
    )

    @Test
    fun groups_followRuntimeOutboundOrder_andUnknownGroupsStayStableAtEnd() {
        val groups = listOf(group("c"), group("a"), group("unknown-1"), group("b"), group("unknown-2"))
        val ordered = orderOutboundGroups(groups, listOf("b", "c", "a"))
        assertEquals(listOf("b", "c", "a", "unknown-1", "unknown-2"), ordered.map { it.tag })
    }

    @Test
    fun emptyRuntimeOrder_keepsOriginalList() {
        val groups = listOf(group("c"), group("a"))
        assertEquals(groups, orderOutboundGroups(groups, emptyList()))
    }
}
