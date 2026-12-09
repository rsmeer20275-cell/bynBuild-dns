package com.example.familydns.data

import android.content.Context
import com.example.familydns.model.DnsCategory
import com.example.familydns.model.DnsServer
import org.json.JSONArray
import org.json.JSONObject

class PrefsManager(context: Context) {

    private val prefs = context.getSharedPreferences("family_dns_prefs", Context.MODE_PRIVATE)

    var selectedServerId: String
        get() = prefs.getString("selected_server_id", "adguard_family") ?: "adguard_family"
        set(value) = prefs.edit().putString("selected_server_id", value).apply()

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean("auto_start_boot", false)
        set(value) = prefs.edit().putBoolean("auto_start_boot", value).apply()

    var autoFailover: Boolean
        get() = prefs.getBoolean("auto_failover", true)
        set(value) = prefs.edit().putBoolean("auto_failover", value).apply()

    var parentalPin: String
        get() = prefs.getString("parental_pin", "") ?: ""
        set(value) = prefs.edit().putString("parental_pin", value).apply()

    var denylist: Set<String>
        get() = prefs.getStringSet("denylist", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("denylist", value).apply()

    var allowlist: Set<String>
        get() = prefs.getStringSet("allowlist", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("allowlist", value).apply()

    var bypassedPackages: Set<String>
        get() = prefs.getStringSet("bypassed_packages", emptySet()) ?: emptySet()
        set(value) = prefs.edit().putStringSet("bypassed_packages", value).apply()

    fun getCustomServers(): List<DnsServer> {
        val raw = prefs.getString("custom_servers", "[]") ?: "[]"
        val list = mutableListOf<DnsServer>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    DnsServer(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        dohUrl = obj.getString("dohUrl"),
                        category = DnsCategory.CUSTOM,
                        description = obj.optString("description", "خادم DoH مخصص")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun addCustomServer(name: String, dohUrl: String): DnsServer {
        val current = getCustomServers().toMutableList()
        val server = DnsServer(
            id = "custom_${System.currentTimeMillis()}",
            name = name,
            dohUrl = dohUrl,
            category = DnsCategory.CUSTOM,
            description = "خادم مخصص"
        )
        current.add(server)
        saveCustomServers(current)
        return server
    }

    private fun saveCustomServers(servers: List<DnsServer>) {
        val arr = JSONArray()
        servers.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("name", it.name)
                put("dohUrl", it.dohUrl)
                put("description", it.description)
            })
        }
        prefs.edit().putString("custom_servers", arr.toString()).apply()
    }

    fun getAllServers(): List<DnsServer> = DnsServer.BUILTIN_SERVERS + getCustomServers()

    fun getSelectedServer(): DnsServer {
        return getAllServers().firstOrNull { it.id == selectedServerId }
            ?: DnsServer.BUILTIN_SERVERS.first()
    }

    fun exportBackupJson(): String {
        return JSONObject().apply {
            put("selectedServerId", selectedServerId)
            put("autoStartOnBoot", autoStartOnBoot)
            put("autoFailover", autoFailover)
            put("denylist", JSONArray(denylist.toList()))
            put("allowlist", JSONArray(allowlist.toList()))
            put("bypassedPackages", JSONArray(bypassedPackages.toList()))
            put("customServers", JSONArray(prefs.getString("custom_servers", "[]") ?: "[]"))
        }.toString(2)
    }

    fun importBackupJson(jsonStr: String): Boolean {
        return try {
            val obj = JSONObject(jsonStr)
            selectedServerId = obj.optString("selectedServerId", "adguard_family")
            autoStartOnBoot = obj.optBoolean("autoStartOnBoot", false)
            autoFailover = obj.optBoolean("autoFailover", true)
            denylist = jsonArrayToSet(obj.optJSONArray("denylist"))
            allowlist = jsonArrayToSet(obj.optJSONArray("allowlist"))
            bypassedPackages = jsonArrayToSet(obj.optJSONArray("bypassedPackages"))
            obj.optJSONArray("customServers")?.let {
                prefs.edit().putString("custom_servers", it.toString()).apply()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun jsonArrayToSet(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            set.add(arr.getString(i))
        }
        return set
    }
}
