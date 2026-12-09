package com.example.familydns.dns

import com.example.familydns.model.DnsCategory
import com.example.familydns.model.DnsServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class DnsDiscoveryManager {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val publicSources = listOf(
        "https://raw.githubusercontent.com/wiki/curl/curl/DNS-over-HTTPS.md"
    )

    suspend fun fetchFreeServersOnline(): List<DnsServer> = withContext(Dispatchers.IO) {
        val discovered = linkedMapOf<String, DnsServer>()
        DnsServer.BUILTIN_SERVERS.forEach { discovered[normalizeUrl(it.dohUrl)] = it }

        val urlRegex = Regex("https://[a-zA-Z0-9._-]+(?::\\d+)?/[a-zA-Z0-9._/?=&-]*")

        for (sourceUrl in publicSources) {
            try {
                val req = Request.Builder().url(sourceUrl).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    body.lines().forEach { line ->
                        val lower = line.lowercase()
                        val matches = urlRegex.findAll(line)
                        for (m in matches) {
                            val rawUrl = m.value.trimEnd('.', ',', ')', ']')
                            if (!isLikelyDohEndpoint(rawUrl)) continue
                            val key = normalizeUrl(rawUrl)
                            if (discovered.containsKey(key)) continue

                            val category = classifyServer(rawUrl, lower)
                            val host = rawUrl.removePrefix("https://").substringBefore("/")
                            discovered[key] = DnsServer(
                                id = "auto_${host.replace('.', '_')}_${key.hashCode()}",
                                name = host,
                                dohUrl = rawUrl,
                                category = category,
                                description = when (category) {
                                    DnsCategory.FAMILY -> "خادم مجاني مجلوب تلقائياً (حماية العائلة)"
                                    DnsCategory.ADBLOCK -> "خادم مجاني مجلوب تلقائياً (حظر الإعلانات)"
                                    DnsCategory.SECURITY -> "خادم مجاني مجلوب تلقائياً (أمان وخصوصية)"
                                    DnsCategory.CUSTOM -> "خادم DoH مجاني مجلوب تلقائياً"
                                }
                            )
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        discovered.values.toList()
    }

    private fun isLikelyDohEndpoint(url: String): Boolean {
        val l = url.lowercase()
        if (l.contains("github.com") || l.contains("wikipedia") || l.contains("ietf.org")) return false
        return l.contains("dns-query") || l.contains("/doh") || l.contains("/dns") || l.contains("freedns.")
    }

    private fun classifyServer(url: String, contextLine: String): DnsCategory {
        val text = "$url $contextLine".lowercase()
        return when {
            text.contains("family") || text.contains("child") || text.contains("adult") || text.contains("cleanbrowsing") ->
                DnsCategory.FAMILY
            text.contains("adguard") || text.contains("adblock") || text.contains("ads") || text.contains("adhole") ->
                DnsCategory.ADBLOCK
            else -> DnsCategory.SECURITY
        }
    }

    private fun normalizeUrl(url: String): String = url.trim().trimEnd('/').lowercase()

    suspend fun benchmarkServers(servers: List<DnsServer>): List<DnsServer> = coroutineScope {
        servers.take(40).map { server ->
            async(Dispatchers.IO) {
                val resolver = DohResolver(server.dohUrl, server.bootstrapIps)
                val ping = resolver.measurePingMs()
                server.copy(
                    pingMs = ping,
                    isReachable = ping >= 0,
                    blockingVerified = if (ping >= 0) resolver.testBlocking() else false
                )
            }
        }.awaitAll().sortedWith(
            compareBy<DnsServer> { !it.isReachable }.thenBy { if (it.pingMs < 0) Long.MAX_VALUE else it.pingMs }
        )
    }

    suspend fun findFastestFamilyServer(servers: List<DnsServer>): DnsServer? = withContext(Dispatchers.IO) {
        val familyServers = servers.filter { it.category == DnsCategory.FAMILY }
        val tested = benchmarkServers(familyServers.ifEmpty { servers })
        tested.firstOrNull { it.isReachable }
    }

    fun filterServers(
        servers: List<DnsServer>,
        query: String,
        category: DnsCategory?
    ): List<DnsServer> {
        return servers.filter { server ->
            val matchesCategory = category == null || server.category == category
            val matchesQuery = query.isBlank() ||
                server.name.contains(query, ignoreCase = true) ||
                server.dohUrl.contains(query, ignoreCase = true) ||
                server.description.contains(query, ignoreCase = true)
            matchesCategory && matchesQuery
        }
    }
}
