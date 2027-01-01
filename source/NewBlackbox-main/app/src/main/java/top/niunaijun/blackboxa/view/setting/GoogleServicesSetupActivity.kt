package top.niunaijun.blackboxa.view.setting

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import top.niunaijun.blackboxa.R
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.frameworks.BPackageManager
import java.io.File
import java.io.FileOutputStream

/**
 * Imports user-supplied Google APKs into the virtual user in dependency order.
 * Google binaries are deliberately not bundled or downloaded by this project.
 */
class GoogleServicesSetupActivity : AppCompatActivity() {
    private data class Component(val label: String, val packageName: String)
    private val components = listOf(
        Component("Google Account Manager", "com.google.android.gsf.login"),
        Component("Google Services Framework", "com.google.android.gsf"),
        Component("Google Play services", "com.google.android.gms"),
        Component("Google Play Store", "com.android.vending")
    )
    private var index = 0
    private var busy = false
    private lateinit var status: TextView
    private lateinit var choose: Button
    private lateinit var diagnostics: TextView
    private val main = Handler(Looper.getMainLooper())

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) importApk(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.google_services_setup)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        status = TextView(this).apply { textSize = 16f }
        choose = Button(this).apply { text = getString(R.string.google_choose_apk) ; setOnClickListener { chooseNext() } }
        val diagnose = Button(this).apply { text = getString(R.string.google_run_diagnostics); setOnClickListener { runDiagnostics() } }
        diagnostics = TextView(this).apply { textSize = 14f }
        val note = TextView(this).apply {
            text = getString(R.string.google_note)
            textSize = 14f
        }
        root.addView(status)
        root.addView(choose)
        root.addView(diagnose)
        root.addView(diagnostics)
        root.addView(note)
        setContentView(ScrollView(this).apply { addView(root) })
        advancePastInstalled()
        render()
        diagnostics.text = getString(R.string.google_diagnostics_hint)
    }

    private fun advancePastInstalled() {
        try {
            while (index < components.size && BPackageManager.get().isInstalled(components[index].packageName, 0)) {
                index++
            }
        } catch (_: Throwable) {
            // Keep the current step visible; the diagnostics action reports PM failures.
        }
    }

    private fun runDiagnostics() {
        diagnostics.text = getString(R.string.google_diagnostics_running)
        Thread {
            val lines = ArrayList<String>()
            var pmAvailable = false
            try {
                val pm = BPackageManager.get()
                pm.resetTransactionThrottler()
                for (component in components) {
                    val installed = pm.isInstalled(component.packageName, 0)
                    val info = if (installed) pm.getPackageInfo(component.packageName, android.content.pm.PackageManager.GET_SIGNATURES, 0) else null
                    val signatureCount = info?.signatures?.size ?: 0
                    lines.add((if (installed) "✓ " else "✗ ") + component.label + " — " +
                        (if (installed) getString(R.string.google_diag_installed) else getString(R.string.google_diag_missing)) +
                        if (installed) " (" + getString(R.string.google_diag_signatures, signatureCount) + ")" else "")
                }
                pmAvailable = true
            } catch (e: Throwable) {
                lines.add(getString(R.string.google_diag_pm_error, e.javaClass.simpleName + ": " + (e.message ?: "")))
            }
            val gmsInstalled = try { BPackageManager.get().isInstalled("com.google.android.gms", 0) } catch (_: Throwable) { false }
            lines.add(getString(R.string.google_diag_pm_status, if (pmAvailable) getString(R.string.google_diag_available) else getString(R.string.google_diag_unavailable)))
            lines.add(getString(R.string.google_diag_bridge, if (gmsInstalled) getString(R.string.google_diag_virtual_gms) else getString(R.string.google_diag_embedded_bridge)))
            lines.add(getString(R.string.google_diag_warning))
            main.post { diagnostics.text = lines.joinToString("\\n") }
        }.start()
    }

    private fun render() {
        status.text = if (index >= components.size) {
            getString(R.string.google_all_accepted)
        } else {
            getString(R.string.google_step, index + 1, components.size, components[index].label) + "\n" + getString(R.string.google_expected_package, components[index].packageName)
        }
        choose.isEnabled = index < components.size && !busy
        choose.text = if (index >= components.size) getString(R.string.done) else getString(R.string.google_choose_component_apk, components[index].label)
    }

    private fun chooseNext() {
        if (index >= components.size || busy) return
        picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
    }

    private fun importApk(uri: Uri) {
        val expected = components[index]
        busy = true
        render()
        status.text = getString(R.string.google_checking, expected.label)
        Thread {
            var temp: File? = null
            try {
                val apkFile = File.createTempFile("gms-import-", ".apk", cacheDir)
                temp = apkFile
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { getString(R.string.google_cannot_read_apk) }
                    FileOutputStream(apkFile).use { output -> input.copyTo(output) }
                }
                val info = packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                    ?: throw IllegalArgumentException(getString(R.string.google_invalid_apk))
                require(info.packageName == expected.packageName) {
                    getString(R.string.google_wrong_apk, expected.packageName, info.packageName)
                }
                val minSdk = info.applicationInfo?.minSdkVersion ?: 1
                require(minSdk <= android.os.Build.VERSION.SDK_INT) {
                    getString(R.string.google_sdk_error, minSdk, android.os.Build.VERSION.SDK_INT)
                }
                val result = BlackBoxCore.get().installPackageAsUser(Uri.fromFile(apkFile), 0)
                if (!result.success) throw IllegalStateException(result.msg ?: getString(R.string.google_virtual_install_failed))
                main.post {
                    index++
                    advancePastInstalled()
                    busy = false
                    render()
                }
            } catch (e: Exception) {
                main.post {
                    busy = false
                    status.text = getString(R.string.google_install_error, e.message)
                    choose.isEnabled = true
                }
            } finally {
                temp?.delete()
            }
        }.start()
    }
}
