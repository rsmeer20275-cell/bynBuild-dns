package com.example.familydns.model

enum class DnsCategory(val labelAr: String) {
    FAMILY("حماية العائلة"),
    ADBLOCK("حظر الإعلانات"),
    SECURITY("أمان وخصوصية"),
    CUSTOM("مخصص")
}

data class DnsServer(
    val id: String,
    val name: String,
    val dohUrl: String,
    val category: DnsCategory,
    val description: String,
    val bootstrapIps: List<String> = emptyList(),
    var pingMs: Long = -1L,
    var isReachable: Boolean = true,
    var blockingVerified: Boolean? = null
) {
    companion object {
        val BUILTIN_SERVERS = listOf(
            DnsServer(
                id = "adguard_family",
                name = "AdGuard Family Protection",
                dohUrl = "https://family.adguard-dns.com/dns-query",
                category = DnsCategory.FAMILY,
                description = "حظر الإعلانات والتتبع والمحتوى غير اللائق + البحث الآمن",
                bootstrapIps = listOf("94.140.14.15", "94.140.15.16")
            ),
            DnsServer(
                id = "cloudflare_family",
                name = "Cloudflare Family (1.1.1.3)",
                dohUrl = "https://family.cloudflare-dns.com/dns-query",
                category = DnsCategory.FAMILY,
                description = "حماية سريعة من البرامج الضارة والمحتوى للبالغين",
                bootstrapIps = listOf("1.1.1.3", "1.0.0.3")
            ),
            DnsServer(
                id = "cleanbrowsing_family",
                name = "CleanBrowsing Family Filter",
                dohUrl = "https://doh.cleanbrowsing.org/doh/family-filter/",
                category = DnsCategory.FAMILY,
                description = "تصفية صارمة للعائلة والبحث الآمن وحجب المواقع المخلة",
                bootstrapIps = listOf("185.228.168.168", "185.228.169.168")
            ),
            DnsServer(
                id = "controld_family",
                name = "Control D Family",
                dohUrl = "https://freedns.controld.com/family",
                category = DnsCategory.FAMILY,
                description = "حظر الإعلانات والبرمجيات الخبيثة والمحتوى غير اللائق",
                bootstrapIps = listOf("76.76.2.4", "76.76.10.4")
            ),
            DnsServer(
                id = "opendns_family",
                name = "OpenDNS FamilyShield",
                dohUrl = "https://doh.familyshield.opendns.com/dns-query",
                category = DnsCategory.FAMILY,
                description = "حماية عائلية موثوقة من Cisco OpenDNS",
                bootstrapIps = listOf("208.67.222.123", "208.67.220.123")
            ),
            DnsServer(
                id = "adguard_default",
                name = "AdGuard Default (Ads)",
                dohUrl = "https://dns.adguard-dns.com/dns-query",
                category = DnsCategory.ADBLOCK,
                description = "حظر الإعلانات وأدوات التتبع فقط",
                bootstrapIps = listOf("94.140.14.14", "94.140.15.15")
            ),
            DnsServer(
                id = "quad9_security",
                name = "Quad9 Security (9.9.9.9)",
                dohUrl = "https://dns.quad9.net/dns-query",
                category = DnsCategory.SECURITY,
                description = "حماية قوية من التصيد والبرمجيات الخبيثة دون تسجيل IP",
                bootstrapIps = listOf("9.9.9.9", "149.112.112.112")
            )
        )
    }
}

data class DnsQueryLog(
    val timestamp: Long,
    val domain: String,
    val blocked: Boolean,
    val latencyMs: Long
)
