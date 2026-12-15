package io.eksoda.engine.fetch

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.net.Inet6Address
import java.net.InetAddress

class PublicAddressTest {
    private fun public(address: String) = isPublicAddress(InetAddress.getByName(address))

    @Test
    fun `only globally routable IPv4 addresses are public`() {
        mapOf(
            "8.8.8.8" to true,
            "172.15.255.255" to true,
            "192.0.0.9" to true, // a global exception inside 192.0.0.0/24
            "10.0.0.1" to false,
            "100.64.0.1" to false,
            "127.0.0.1" to false,
            "169.254.1.1" to false,
            "172.16.0.1" to false,
            "172.31.255.255" to false,
            "192.168.1.1" to false,
            "198.51.100.7" to false,
            "224.0.0.1" to false,
            "255.255.255.255" to false,
            "0.0.0.0" to false,
        ).forEach { (address, expected) ->
            assertThat(public(address), name = address).isEqualTo(expected)
        }
    }

    @Test
    fun `only globally routable IPv6 addresses are public`() {
        mapOf(
            "2606:4700:4700::1111" to true,
            "2001:4:112::1" to true, // a global exception inside 2001::/23
            "::1" to false,
            "::" to false,
            "fe80::1" to false,
            "fc00::1" to false,
            "ff02::1" to false,
            "2001:db8::1" to false,
            "64:ff9b:1::1" to false,
            "::ffff:10.0.0.1" to false, // judged as the IPv4 address it reaches
            "::ffff:8.8.8.8" to true,
        ).forEach { (address, expected) ->
            assertThat(public(address), name = address).isEqualTo(expected)
        }
    }

    /**
     * "::ffff:a.b.c.d" as an [Inet6Address], as a resolver may answer it ([InetAddress.getByName]
     * turns the text form into an IPv4 address, so the cases above never see one).
     */
    private fun mapped(ipv4: String): Inet6Address {
        val bytes = ByteArray(16).also {
            it[10] = 0xFF.toByte()
            it[11] = 0xFF.toByte()
        }
        InetAddress.getByName(ipv4).address.copyInto(bytes, destinationOffset = 12)
        return Inet6Address.getByAddress(null, bytes, 0)
    }

    @Test
    fun `an IPv4-mapped IPv6 address is judged as the IPv4 address it reaches`() {
        mapOf(
            "8.8.8.8" to true,
            "10.0.0.1" to false,
            "127.0.0.1" to false,
            "169.254.169.254" to false, // a cloud metadata service
            "192.168.1.1" to false,
            "0.0.0.0" to false,
        ).forEach { (ipv4, expected) ->
            assertThat(isPublicAddress(mapped(ipv4)), name = ipv4).isEqualTo(expected)
        }
    }
}
