package com.example.familydns.dns

import android.os.SystemClock
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class DohResolver(
    private val dohUrl: String,
    bootstrapIps: List<String> = emptyList()
) {
    private val dnsMediaType = "application/dns-message".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (bootstrapIps.isNotEmpty() && dohUrl.contains(hostname)) {
                    return bootstrapIps.map { InetAddress.getByName(it) }
                }
                return Dns.SYSTEM.lookup(hostname)
            }
        })
        .build()

    fun resolve(rawDnsQuery: ByteArray): ByteArray? {
        return try {
            val request = Request.Builder()
                .url(dohUrl)
                .post(rawDnsQuery.toRequestBody(dnsMediaType))
                .header("Accept", "application/dns-message")
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun measurePingMs(): Long {
        val query = buildSimpleAQuery("example.com")
        val start = SystemClock.elapsedRealtime()
        val response = resolve(query)
        val elapsed = SystemClock.elapsedRealtime() - start
        return if (response != null && response.size > 12) elapsed else -1L
    }

    fun testBlocking(testDomain: String = "doubleclick.net"): Boolean {
        val query = buildSimpleAQuery(testDomain)
        val response = resolve(query) ?: return false
        if (response.size < 12) return false
        val rcode = response[3].toInt() and 0x0F
        val anCount = ((response[6].toInt() and 0xFF) shl 8) or (response[7].toInt() and 0xFF)
        // NXDOMAIN (3) or 0 answers or 0.0.0.0 indicates blocked
        if (rcode == 3 || anCount == 0) return true
        return response.size >= 4 &&
            response[response.size - 4] == 0.toByte() &&
            response[response.size - 3] == 0.toByte() &&
            response[response.size - 2] == 0.toByte() &&
            response[response.size - 1] == 0.toByte()
    }

    companion object {
        fun buildSimpleAQuery(domain: String): ByteArray {
            val out = ByteArrayOutputStream()
            // Header: ID=0x1234, Flags=0x0100 (RD), QDCOUNT=1
            out.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
            domain.split(".").forEach { label ->
                val bytes = label.toByteArray()
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0x00) // End of QNAME
            out.write(byteArrayOf(0x00, 0x01)) // QTYPE A
            out.write(byteArrayOf(0x00, 0x01)) // QCLASS IN
            return out.toByteArray()
        }

        fun extractDomainName(dnsPacket: ByteArray): String {
            if (dnsPacket.size <= 12) return "unknown"
            val sb = StringBuilder()
            var idx = 12
            while (idx < dnsPacket.size) {
                val len = dnsPacket[idx].toInt() and 0xFF
                if (len == 0) break
                if (idx + 1 + len > dnsPacket.size) break
                if (sb.isNotEmpty()) sb.append('.')
                sb.append(String(dnsPacket, idx + 1, len))
                idx += len + 1
            }
            return if (sb.isEmpty()) "unknown" else sb.toString().lowercase()
        }

        fun buildNxDomainResponse(request: ByteArray): ByteArray {
            val response = request.copyOf()
            if (response.size >= 4) {
                response[2] = (response[2].toInt() or 0x80).toByte() // QR = 1 (Response)
                response[3] = ((response[3].toInt() and 0xF0) or 0x03).toByte() // RCODE = 3 (NXDOMAIN)
            }
            return response
        }
    }
}
