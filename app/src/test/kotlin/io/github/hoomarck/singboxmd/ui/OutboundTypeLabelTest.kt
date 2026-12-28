package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ui.screens.displayOutboundType
import org.junit.Assert.assertEquals
import org.junit.Test

class OutboundTypeLabelTest {
    @Test
    fun outboundTypes_useCanonicalProductCasing() {
        assertEquals("Selector", displayOutboundType("selector"))
        assertEquals("URLTest", displayOutboundType("urltest"))
        assertEquals("AnyTLS", displayOutboundType("anytls"))
        assertEquals("Hysteria2", displayOutboundType("hysteria2"))
        assertEquals("VLESS", displayOutboundType("vless"))
        assertEquals("WireGuard", displayOutboundType("wireguard"))
        assertEquals("AnyTLS", displayOutboundType("  AnyTLS  "))
    }

    @Test
    fun unknownOutboundType_capitalizesAndEmptyStaysEmpty() {
        assertEquals("Custom", displayOutboundType("custom"))
        assertEquals("", displayOutboundType("   "))
    }
}
