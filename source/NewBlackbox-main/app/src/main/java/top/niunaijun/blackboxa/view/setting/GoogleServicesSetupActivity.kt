package top.niunaijun.blackboxa.view.setting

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
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.frameworks.BPackageManager
import top.niunaijun.blackboxa.R
import java.io.File
import java.io.FileOutputStream

/**
 * Installs user-selected Google component APKs into virtual user 0.
 * Multiple APKs can be selected together; they are validated and installed
 * in dependency order. Proprietary Google APKs are never bundled or fetched.
 */
class GoogleServicesSetupActivity : AppCompatActivity() {
    private data class Component(val label: String, val packageName: String, val order: Int)
    private val components = listOf(
        Component("Google Account Manager", "com.google.android.gsf.login", 0),
        Component("Google Services Framework", "com.google.android.gsf", 1),
        Component("Google Play services", "com.google.android.gms", 2),
        Component("Google Play Store", "com.android.vending", 3)
    )
    private var busy = false
    private lateinit var status: TextView
    private lateinit var choose: Button
    private lateinit var diagnostics: TextView
    private val main = Handler(Looper.getMainLooper())

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && !busy) importApks(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.google_services_setup)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        status = TextView(this).apply { textSize = 16f }
        choose = Button(this).apply {
            text = getString(R.string.google_choose_all_apks)
            setOnClickListener { chooseApks() }
        }
        val diagnose = Button(this).apply {
            text = getString(R.string.google_run_diagnostics)
            setOnClickListener { runDiagnostics() }
        }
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
        render()
        diagnostics.text = getString(R.string.google_diagnostics_hint)
    }

    private fun render() {
        val missing = missingComponents()
        status.text = if (missing.isEmpty()) {
            getString(R.string.google_all_accepted)
        } else {
            getString(R.string.google_missing_count, missing.size) + "\n" +
                missing.joinToString("\n") { "• ${it.label} — ${it.packageName}" }
        }
        choose.isEnabled = !busy
        choose.text = if (busy) getString(R.string.google_installing_batch)
            else getString(R.string.google_choose_all_apks)
    }

    private fun missingComponents(): List<Component> {
        return try {
            components.filterNot { BPackageManager.get().isInstalled(it.packageName, 0) }
        } catch (_: Throwable) {
            components
        }
    }

    private fun chooseApks() {
        if (busy) return
        picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
    }

    private fun importApks(uris: List<Uri>) {
        busy = true
        render()
        status.text = getString(R.string.google_batch_validating, uris.size)
        Thread {
            val staged = ArrayList<Pair<Component, File>>()
            try {
                val expectedByPackage = components.associateBy { it.packageName }
                for (uri in uris) {
                    val apkFile = File.createTempFile("gms-import-", ".apk", cacheDir)
                    try {
                        contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { getString(R.string.google_cannot_read_apk) }
                            FileOutputStream(apkFile).use { output -> input.copyTo(output) }
                        }
                        val info = packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                            ?: throw IllegalArgumentException(getString(R.string.google_invalid_apk))
                        val component = expectedByPackage[info.packageName]
                            ?: throw IllegalArgumentException(getString(R.string.google_unexpected_package, info.packageName))
                        val minSdk = info.applicationInfo?.minSdkVersion ?: 1
                        require(minSdk <= android.os.Build.VERSION.SDK_INT) {
                            getString(R.string.google_sdk_error, minSdk, android.os.Build.VERSION.SDK_INT)
                        }
                        require(staged.none { it.first.packageName == component.packageName }) {
                            getString(R.string.google_duplicate_package, component.packageName)
                        }
                        staged.add(component to apkFile)
                    } catch (e: Exception) {
                        apkFile.delete()
                        throw e
                    }
                }

                val sorted = staged.sortedBy { it.first.order }
                var installed = 0
                for ((component, apkFile) in sorted) {
                    val result = BlackBoxCore.get().installPackageAsUser(Uri.fromFile(apkFile), 0)
                    if (!result.success) {
                        throw IllegalStateException(
                            getString(R.string.google_batch_failed, component.label, result.msg ?: "unknown")
                        )
                    }
                    installed++
                }
                val remaining = missingComponents()
                main.post {
                    busy = false
                    render()
                    status.text = getString(R.string.google_batch_success, installed, remaining.size) +
                        if (remaining.isEmpty()) "\n" + getString(R.string.google_all_accepted)
                        else "\n" + getString(R.string.google_batch_incomplete)
                }
            } catch (e: Exception) {
                main.post {
                    busy = false
                    render()
                    status.text = getString(R.string.google_install_error, e.message)
                }
            } finally {
                staged.forEach { it.second.delete() }
            }
        }.start()
    }

    private fun runDiagnostics() {
        diagnostics.text = getString(R.string.google_diagnostics_running)
        Thread {
            val lines = ArrayList<String>()
            var pmAvailable = false
            try {
                val pm = BPackageManager.get()
                for (component in components) {
                    val installed = pm.isInstalled(component.packageName, 0)
                    val info = if (installed) pm.getPackageInfo(
                        component.packageName,
                        android.content.pm.PackageManager.GET_SIGNATURES,
                        0
                    ) else null
                    val signatureCount = info?.signatures?.size ?: 0
                    lines.add((if (installed) "✓ " else "✗ ") + component.label + " — " +
                        (if (installed) getString(R.string.google_diag_installed) else getString(R.string.google_diag_missing)) +
                        if (installed) " (" + getString(R.string.google_diag_signatures, signatureCount) + ")" else "")
                }
                pmAvailable = true
            } catch (e: Throwable) {
                lines.add(getString(R.string.google_diag_pm_error, e.javaClass.simpleName + ": " + (e.message ?: "")))
            }
            lines.add(getString(
                R.string.google_diag_pm_status,
                if (pmAvailable) getString(R.string.google_diag_available) else getString(R.string.google_diag_unavailable)
            ))
            lines.add(getString(R.string.google_diag_warning))
            main.post { diagnostics.text = lines.joinToString("\n") }
        }.start()
    }
}
