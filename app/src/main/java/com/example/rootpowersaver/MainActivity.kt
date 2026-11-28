package com.example.rootpowersaver

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.DataOutputStream
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var tvLog: TextView
    private lateinit var btnOptimize: Button
    private lateinit var btnRestore: Button

    // Исключения: Magisk, Google сервисы и софт для часов (чтобы не отваливались)
    private val excludedPackages = setOf(
        "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk",
        "com.google.android.gms",
        "com.huawei.health"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvLog = findViewById(R.id.tvLog)
        btnOptimize = findViewById(R.id.btnOptimize)
        btnRestore = findViewById(R.id.btnRestore)

        btnOptimize.setOnClickListener {
            runPowerOptimization(restrict = true)
        }

        btnRestore.setOnClickListener {
            runPowerOptimization(restrict = false)
        }
    }

    private fun runPowerOptimization(restrict: Boolean) {
        btnOptimize.isEnabled = false
        btnRestore.isEnabled = false
        tvLog.text = "Запрос root-прав и сканирование пакетов...\n"

        thread {
            val targetPackages = getThirdPartyPackages()
            val commands = mutableListOf<String>()

            for (pkg in targetPackages) {
                if (restrict) {
                    commands.add("cmd appops set $pkg RUN_IN_BACKGROUND ignore")
                    commands.add("cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore")
                    commands.add("am set-standby-bucket $pkg restricted")
                } else {
                    commands.add("cmd appops set $pkg RUN_IN_BACKGROUND allow")
                    commands.add("cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
                    commands.add("am set-standby-bucket $pkg active")
                }
            }

            val success = executeRootCommands(commands)

            runOnUiThread {
                btnOptimize.isEnabled = true
                btnRestore.isEnabled = true
                if (success) {
                    val modeText = if (restrict) "переведены в жёсткое энергосбережение" else "возвращены в обычный режим"
                    tvLog.append("\nГотово! Обработано приложений: ${targetPackages.size}.\nВсе они $modeText.\n\nСписок:\n")
                    tvLog.append(targetPackages.joinToString("\n"))
                } else {
                    tvLog.append("\nОшибка: не удалось получить root-доступ (проверьте Magisk).")
                }
            }
        }
    }

    private fun getThirdPartyPackages(): List<String> {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
        return apps.filter { appInfo ->
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isSelf = appInfo.packageName == packageName
            val isExcluded = excludedPackages.contains(appInfo.packageName)
            !isSystem && !isSelf && !isExcluded
        }.map { it.packageName }.sorted()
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
            e.printStackTrace()
            false
        }
    }
}
