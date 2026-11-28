package com.example.rootpowersaver

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.InputStreamReader
import kotlin.concurrent.thread

data class AppItem(
    val name: String,
    val packageName: String,
    val icon: Drawable,
    var isRestricted: Boolean,
    val isProtected: Boolean
)

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatsTitle: TextView
    private lateinit var tvStatsSub: TextView
    private lateinit var btnRestrictAll: MaterialButton
    private lateinit var btnRestoreAll: MaterialButton
    private lateinit var btnRefresh: MaterialButton
    private lateinit var btnSettings: MaterialButton
    private lateinit var etSearch: TextInputEditText
    private lateinit var tabFilter: TabLayout
    private lateinit var rvApps: RecyclerView

    private val allApps = mutableListOf<AppItem>()
    private val filteredApps = mutableListOf<AppItem>()
    private lateinit var adapter: AppsAdapter

    private var currentTab = 0 // 0 = Все, 1 = Ограниченные, 2 = Активные
    private var searchQuery = ""

    // Базовые исключения, чтобы не поломать рут и часы
    private val defaultProtected = setOf(
        "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk",
        "com.google.android.gms",
        "com.huawei.health"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatsTitle = findViewById(R.id.tvStatsTitle)
        tvStatsSub = findViewById(R.id.tvStatsSub)
        btnRestrictAll = findViewById(R.id.btnRestrictAll)
        btnRestoreAll = findViewById(R.id.btnRestoreAll)
        btnRefresh = findViewById(R.id.btnRefresh)
        btnSettings = findViewById(R.id.btnSettings)
        etSearch = findViewById(R.id.etSearch)
        tabFilter = findViewById(R.id.tabFilter)
        rvApps = findViewById(R.id.rvApps)

        adapter = AppsAdapter(filteredApps,
            onAppClick = { app -> openAppSettings(app.packageName) },
            onToggleRestrict = { app, restrict -> toggleSingleApp(app, restrict) }
        )

        rvApps.layoutManager = LinearLayoutManager(this)
        rvApps.adapter = adapter

        btnRefresh.setOnClickListener { loadAppsState() }
        btnRestrictAll.setOnClickListener { batchRestrict(true) }
        btnRestoreAll.setOnClickListener { batchRestrict(false) }
        btnSettings.setOnClickListener { showPowerSettingsDialog() }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                applyFilters()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        tabFilter.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                currentTab = tab?.position ?: 0
                applyFilters()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        loadAppsState()
    }

    private fun getPrefs() = getSharedPreferences("power_saver_prefs", Context.MODE_PRIVATE)

    private fun isStrictMode(): Boolean = getPrefs().getBoolean("strict_mode", true)
    private fun isForceStopEnabled(): Boolean = getPrefs().getBoolean("force_stop", true)
    private fun isShowSystemEnabled(): Boolean = getPrefs().getBoolean("show_system", false)

    private fun loadAppsState() {
        tvStatsTitle.text = "Сканирование..."
        tvStatsSub.text = "Читаем статусы через Root..."
        setButtonsEnabled(false)

        thread {
            val pm = packageManager
            val showSystem = isShowSystemEnabled()
            val installed = pm.getInstalledApplications(0)

            // Получаем список пакетов, для которых уже стоит запрет фоновой работы
            val restrictedSet = fetchRestrictedPackagesFromSystem()

            val loaded = mutableListOf<AppItem>()
            for (info in installed) {
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (!showSystem && isSystem) continue
                if (info.packageName == packageName) continue

                val label = info.loadLabel(pm).toString()
                val icon = info.loadIcon(pm)
                val isRestricted = restrictedSet.contains(info.packageName)
                val isProtected = defaultProtected.contains(info.packageName)

                loaded.add(AppItem(label, info.packageName, icon, isRestricted, isProtected))
            }

            loaded.sortWith(compareBy({ !it.isRestricted }, { it.name.lowercase() }))

            runOnUiThread {
                allApps.clear()
                allApps.addAll(loaded)
                updateStatsHeader()
                applyFilters()
                setButtonsEnabled(true)
            }
        }
    }

    private fun fetchRestrictedPackagesFromSystem(): Set<String> {
        val result = mutableSetOf<String>()
        val output = executeRootWithOutput("cmd appops query-op --user 0 RUN_ANY_IN_BACKGROUND ignore")
        if (output.isNotEmpty()) {
            output.lines().forEach { line ->
                val pkg = line.trim()
                if (pkg.isNotEmpty() && !pkg.contains(" ")) {
                    result.add(pkg)
                }
            }
        }
        return result
    }

    private fun applyFilters() {
        filteredApps.clear()
        for (app in allApps) {
            val matchesTab = when (currentTab) {
                1 -> app.isRestricted
                2 -> !app.isRestricted
                else -> true
            }
            val matchesQuery = searchQuery.isEmpty() ||
                    app.name.lowercase().contains(searchQuery) ||
                    app.packageName.lowercase().contains(searchQuery)

            if (matchesTab && matchesQuery) {
                filteredApps.add(app)
            }
        }
        adapter.notifyDataSetChanged()
    }

    private fun updateStatsHeader() {
        val total = allApps.size
        val restricted = allApps.count { it.isRestricted }
        val active = total - restricted
        tvStatsTitle.text = "Ограничено: $restricted из $total"
        val modeLabel = if (isStrictMode()) "Жёсткий (HyperOS Max)" else "Сбалансированный"
        tvStatsSub.text = "Активных: $active • Режим: $modeLabel"
    }

    private fun toggleSingleApp(app: AppItem, restrict: Boolean) {
        thread {
            val cmds = buildCommandsForPackage(app.packageName, restrict)
            val ok = executeRootCommands(cmds)
            runOnUiThread {
                if (ok) {
                    app.isRestricted = restrict
                    updateStatsHeader()
                    applyFilters()
                } else {
                    Toast.makeText(this, "Нет доступа Root (проверьте Magisk)", Toast.LENGTH_SHORT).show()
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun batchRestrict(restrict: Boolean) {
        setButtonsEnabled(false)
        tvStatsTitle.text = if (restrict) "Применяем ограничения..." else "Снимаем ограничения..."

        thread {
            val cmds = mutableListOf<String>()
            var count = 0
            for (app in allApps) {
                if (restrict && app.isProtected) continue
                if (app.isRestricted != restrict) {
                    cmds.addAll(buildCommandsForPackage(app.packageName, restrict))
                    app.isRestricted = restrict
                    count++
                }
            }

            val ok = if (cmds.isEmpty()) true else executeRootCommands(cmds)

            runOnUiThread {
                setButtonsEnabled(true)
                if (ok) {
                    updateStatsHeader()
                    applyFilters()
                    Toast.makeText(this, "Обновлено приложений: $count", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Ошибка Root-доступа", Toast.LENGTH_SHORT).show()
                    loadAppsState()
                }
            }
        }
    }

    private fun buildCommandsForPackage(pkg: String, restrict: Boolean): List<String> {
        val list = mutableListOf<String>()
        if (restrict) {
            list.add("cmd appops set $pkg RUN_IN_BACKGROUND ignore")
            list.add("cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore")
            if (isStrictMode()) {
                list.add("am set-standby-bucket $pkg restricted")
                if (isForceStopEnabled()) {
                    list.add("am force-stop $pkg")
                }
            } else {
                list.add("am set-standby-bucket $pkg rare")
            }
        } else {
            list.add("cmd appops set $pkg RUN_IN_BACKGROUND allow")
            list.add("cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            list.add("am set-standby-bucket $pkg active")
        }
        return list
    }

    // Переход на системную страницу ограничиваемого приложения
    private fun openAppSettings(pkg: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", pkg, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Не удалось открыть настройки пакета $pkg", Toast.LENGTH_SHORT).show()
        }
    }

    // Окно настроек энергосбережения
    private fun showPowerSettingsDialog() {
        val prefs = getPrefs()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 32, 56, 16)
        }

        val tvModeLabel = TextView(this).apply {
            text = "Уровень энергосбережения:"
            textSize = 15f
            setPadding(0, 0, 0, 12)
        }
        container.addView(tvModeLabel)

        val radioGroup = RadioGroup(this)
        val rbStrict = RadioButton(this).apply {
            text = "Жёсткий (Restricted + AppOps Ignore)"
            id = View.generateViewId()
        }
        val rbBalanced = RadioButton(this).apply {
            text = "Сбалансированный (Rare + AppOps Ignore)"
            id = View.generateViewId()
        }
        radioGroup.addView(rbStrict)
        radioGroup.addView(rbBalanced)
        if (isStrictMode()) rbStrict.isChecked = true else rbBalanced.isChecked = true
        container.addView(radioGroup)

        val swForceStop = MaterialSwitch(this).apply {
            text = "Принудительно закрывать (force-stop) при ограничении"
            isChecked = isForceStopEnabled()
            setPadding(0, 28, 0, 12)
        }
        container.addView(swForceStop)

        val swShowSystem = MaterialSwitch(this).apply {
            text = "Показывать системные приложения в списке"
            isChecked = isShowSystemEnabled()
            setPadding(0, 12, 0, 12)
        }
        container.addView(swShowSystem)

        val btnBatterySystem = MaterialButton(this).apply {
            text = "Открыть системные настройки батареи"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
                } catch (_: Exception) {}
            }
        }
        container.addView(btnBatterySystem)

        MaterialAlertDialogBuilder(this)
            .setTitle("Настройки энергосбережения")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val oldShowSystem = isShowSystemEnabled()
                prefs.edit()
                    .putBoolean("strict_mode", rbStrict.isChecked)
                    .putBoolean("force_stop", swForceStop.isChecked)
                    .putBoolean("show_system", swShowSystem.isChecked)
                    .apply()

                updateStatsHeader()
                if (oldShowSystem != swShowSystem.isChecked) {
                    loadAppsState()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        btnRestrictAll.isEnabled = enabled
        btnRestoreAll.isEnabled = enabled
        btnRefresh.isEnabled = enabled
    }

    private fun executeRootCommands(commands: List<String>): Boolean {
        return try {
            val process = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(process.outputStream)
            for (cmd in commands) {
                os.writeBytes("$cmd\n")
            }
            os.writeBytes("exit\n")
            os.flush()
            process.waitFor() == 0
        } catch (e: Exception) {
            false
        }
    }

    private fun executeRootWithOutput(command: String): String {
        return try {
            val process = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(process.outputStream)
            os.writeBytes("$command\nexit\n")
            os.flush()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val sb = StringBuilder()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                sb.append(line).append("\n")
            }
            process.waitFor()
            sb.toString()
        } catch (e: Exception) {
            ""
        }
    }

    class AppsAdapter(
        private val items: List<AppItem>,
        private val onAppClick: (AppItem) -> Unit,
        private val onToggleRestrict: (AppItem, Boolean) -> Unit
    ) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val ivIcon: ImageView = view.findViewById(R.id.ivAppIcon)
            val tvName: TextView = view.findViewById(R.id.tvAppName)
            val tvPkg: TextView = view.findViewById(R.id.tvPackageName)
            val tvStatus: TextView = view.findViewById(R.id.tvStatusBadge)
            val switchRestrict: MaterialSwitch = view.findViewById(R.id.switchRestrict)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
            return ViewHolder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.ivIcon.setImageDrawable(item.icon)
            holder.tvName.text = if (item.isProtected) "${item.name} 🛡️" else item.name
            holder.tvPkg.text = item.packageName

            if (item.isRestricted) {
                holder.tvStatus.text = "● В энергосбережении"
                holder.tvStatus.setTextColor(Color.parseColor("#2E7D32"))
            } else {
                holder.tvStatus.text = "● Без ограничений"
                holder.tvStatus.setTextColor(Color.parseColor("#E65100"))
            }

            holder.switchRestrict.setOnCheckedChangeListener(null)
            holder.switchRestrict.isChecked = item.isRestricted
            holder.switchRestrict.setOnCheckedChangeListener { _, isChecked ->
                onToggleRestrict(item, isChecked)
            }

            holder.itemView.setOnClickListener {
                onAppClick(item)
            }
        }
    }
}
