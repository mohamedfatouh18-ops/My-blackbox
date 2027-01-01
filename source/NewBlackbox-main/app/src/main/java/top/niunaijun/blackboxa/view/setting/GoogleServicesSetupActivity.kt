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
        val note = TextView(this).apply {
            text = getString(R.string.google_note)
            textSize = 14f
        }
        root.addView(status)
        root.addView(choose)
        root.addView(note)
        setContentView(ScrollView(this).apply { addView(root) })
        render()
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
