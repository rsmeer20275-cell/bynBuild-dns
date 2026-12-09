package com.example.familydns.ui

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.familydns.R
import com.example.familydns.data.PrefsManager
import com.example.familydns.databinding.ActivityMainBinding
import com.example.familydns.dns.DnsDiscoveryManager
import com.example.familydns.model.DnsCategory
import com.example.familydns.model.DnsServer
import com.example.familydns.vpn.FamilyDnsVpnService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrefsManager
    private lateinit var adapter: DnsServerAdapter
    private val discoveryManager = DnsDiscoveryManager()
    private val handler = Handler(Looper.getMainLooper())

    private var allServers: List<DnsServer> = emptyList()
    private var currentCategory: DnsCategory? = null
    private var currentQuery: String = ""

    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) startDnsService()
    }

    private val statusRunnable = object : Runnable {
        override fun run() {
            updateStatusUi()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrefsManager(this)
        allServers = prefs.getAllServers()

        adapter = DnsServerAdapter(allServers, prefs.selectedServerId) { selected ->
            requirePinIfLocked {
                prefs.selectedServerId = selected.id
                refreshFilteredList()
                Toast.makeText(this, "تم اختيار: ${selected.name}", Toast.LENGTH_SHORT).show()
                if (FamilyDnsVpnService.isRunning.get()) {
                    stopDnsService()
                    startDnsService()
                }
            }
        }

        binding.rvServers.layoutManager = LinearLayoutManager(this)
        binding.rvServers.adapter = adapter

        setupSearchAndFilters()
        setupActionButtons()
        runPingBenchmark()
    }

    private fun setupSearchAndFilters() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString() ?: ""
                refreshFilteredList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.chipAll.setOnClickListener { currentCategory = null; refreshFilteredList() }
        binding.chipFamily.setOnClickListener { currentCategory = DnsCategory.FAMILY; refreshFilteredList() }
        binding.chipAdblock.setOnClickListener { currentCategory = DnsCategory.ADBLOCK; refreshFilteredList() }
        binding.chipSecurity.setOnClickListener { currentCategory = DnsCategory.SECURITY; refreshFilteredList() }
    }

    private fun setupActionButtons() {
        binding.btnToggle.setOnClickListener {
            if (FamilyDnsVpnService.isRunning.get()) {
                requirePinIfLocked { stopDnsService() }
            } else {
                val prep = VpnService.prepare(this)
                if (prep != null) vpnLauncher.launch(prep) else startDnsService()
            }
        }

        binding.btnPingAll.setOnClickListener { runPingBenchmark() }

        binding.btnFastest.setOnClickListener {
            lifecycleScope.launch {
                Toast.makeText(this@MainActivity, "جاري البحث عن أسرع خادم عائلي...", Toast.LENGTH_SHORT).show()
                val fastest = discoveryManager.findFastestFamilyServer(allServers)
                if (fastest != null) {
                    prefs.selectedServerId = fastest.id
                    refreshFilteredList()
                    Toast.makeText(
                        this@MainActivity,
                        "الأسرع: ${fastest.name} (${fastest.pingMs} ms)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        binding.btnAddCustom.setOnClickListener { showAddCustomDialog() }
        binding.btnLogs.setOnClickListener { showLogsDialog() }
        binding.btnRules.setOnClickListener { showRulesDialog() }
        binding.btnSettings.setOnClickListener { showSettingsDialog() }
        binding.btnPause.setOnClickListener {
            requirePinIfLocked {
                startService(Intent(this, FamilyDnsVpnService::class.java).apply {
                    action = FamilyDnsVpnService.ACTION_PAUSE
                    putExtra(FamilyDnsVpnService.EXTRA_PAUSE_MINUTES, 5)
                })
                Toast.makeText(this, "تم إيقاف الحماية مؤقتاً لمدة 5 دقائق", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runPingBenchmark() {
        binding.btnPingAll.isEnabled = false
        binding.btnPingAll.text = "جلب مجاني + قياس..."
        lifecycleScope.launch {
            val fetched = discoveryManager.fetchFreeServersOnline() + prefs.getCustomServers()
            allServers = discoveryManager.benchmarkServers(fetched.distinctBy { it.dohUrl.lowercase() })
            refreshFilteredList()
            binding.btnPingAll.isEnabled = true
            binding.btnPingAll.text = "جلب مجاني وقياس البنج"
        }
    }

    private fun refreshFilteredList() {
        val filtered = discoveryManager.filterServers(allServers, currentQuery, currentCategory)
        adapter.updateData(filtered, prefs.selectedServerId)
    }

    private fun showAddCustomDialog() {
        val input = EditText(this).apply { hint = "https://example.com/dns-query" }
        AlertDialog.Builder(this)
            .setTitle("إضافة خادم DoH مخصص")
            .setView(input)
            .setPositiveButton("إضافة") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("https://")) {
                    val created = prefs.addCustomServer("خادم مخصص", url)
                    prefs.selectedServerId = created.id
                    runPingBenchmark()
                } else {
                    Toast.makeText(this, "يجب أن يبدأ الرابط بـ https://", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showLogsDialog() {
        val logs = FamilyDnsVpnService.recentLogs.take(25)
        val text = if (logs.isEmpty()) {
            "لا توجد استعلامات مسجلة بعد."
        } else {
            logs.joinToString("\n") {
                val mark = if (it.blocked) "🚫 محظور" else "✅ مسموح"
                "$mark | ${it.domain} (${it.latencyMs} ms)"
            }
        }
        AlertDialog.Builder(this)
            .setTitle("سجل استعلامات DNS المباشر")
            .setMessage(text)
            .setPositiveButton("إغلاق", null)
            .show()
    }

    private fun showRulesDialog() {
        val input = EditText(this).apply {
            hint = "أدخل نطاقاً لحظره (مثال: ads.example.com)"
        }
        AlertDialog.Builder(this)
            .setTitle("قائمة الحظر المحلية (${prefs.denylist.size})")
            .setView(input)
            .setPositiveButton("حظر النطاق") { _, _ ->
                val domain = input.text.toString().trim().lowercase()
                if (domain.isNotEmpty()) {
                    prefs.denylist = prefs.denylist + domain
                    Toast.makeText(this, "تمت إضافة $domain للحظر", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("مسح الكل") { _, _ ->
                prefs.denylist = emptySet()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showSettingsDialog() {
        val options = arrayOf(
            "تشغيل تلقائي عند الإقلاع: ${if (prefs.autoStartOnBoot) "مفعل" else "معطل"}",
            "التبديل التلقائي عند الفشل: ${if (prefs.autoFailover) "مفعل" else "معطل"}",
            "تعيين/إزالة رمز PIN للوالدين",
            "تصدير نسخة احتياطية (JSON)"
        )
        AlertDialog.Builder(this)
            .setTitle("إعدادات متقدمة")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> prefs.autoStartOnBoot = !prefs.autoStartOnBoot
                    1 -> prefs.autoFailover = !prefs.autoFailover
                    2 -> showPinSetupDialog()
                    3 -> AlertDialog.Builder(this)
                        .setTitle("النسخة الاحتياطية JSON")
                        .setMessage(prefs.exportBackupJson())
                        .setPositiveButton("حسناً", null)
                        .show()
                }
            }
            .show()
    }

    private fun showPinSetupDialog() {
        val input = EditText(this).apply { hint = "اتركه فارغاً لإلغاء القفل" }
        AlertDialog.Builder(this)
            .setTitle("رمز PIN للوالدين")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                prefs.parentalPin = input.text.toString().trim()
            }
            .show()
    }

    private fun requirePinIfLocked(action: () -> Unit) {
        val pin = prefs.parentalPin
        if (pin.isEmpty()) {
            action()
            return
        }
        val input = EditText(this).apply { hint = "أدخل رمز PIN" }
        AlertDialog.Builder(this)
            .setTitle("مطلوب رمز الوالدين")
            .setView(input)
            .setPositiveButton("تحقق") { _, _ ->
                if (input.text.toString().trim() == pin) action()
                else Toast.makeText(this, "رمز PIN غير صحيح", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun startDnsService() {
        val intent = Intent(this, FamilyDnsVpnService::class.java).apply {
            action = FamilyDnsVpnService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
        updateStatusUi()
    }

    private fun stopDnsService() {
        startService(Intent(this, FamilyDnsVpnService::class.java).apply {
            action = FamilyDnsVpnService.ACTION_STOP
        })
        updateStatusUi()
    }

    private fun updateStatusUi() {
        val running = FamilyDnsVpnService.isRunning.get()
        val paused = FamilyDnsVpnService.isPaused.get()
        val selected = prefs.getSelectedServer()
        binding.tvStatus.text = when {
            paused -> "متوقف مؤقتاً — ${selected.name}"
            running -> "متصل بـ ${selected.name} | الطلبات: ${FamilyDnsVpnService.totalQueries.get()} | المحظور: ${FamilyDnsVpnService.blockedQueries.get()} | ${FamilyDnsVpnService.lastLatencyMs.get()} ms"
            else -> "غير متصل — المختار: ${selected.name}"
        }
        binding.btnToggle.text = getString(if (running) R.string.action_stop else R.string.action_start)
    }

    override fun onResume() {
        super.onResume()
        handler.post(statusRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(statusRunnable)
    }
}
