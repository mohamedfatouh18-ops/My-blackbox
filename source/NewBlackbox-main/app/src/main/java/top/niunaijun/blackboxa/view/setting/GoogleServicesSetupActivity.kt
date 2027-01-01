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
        title = "Google services setup"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        status = TextView(this).apply { textSize = 16f }
        choose = Button(this).apply { text = "Choose APK" ; setOnClickListener { chooseNext() } }
        val note = TextView(this).apply {
            text = "Select original APK files that you obtained yourself. Install order is Account Manager → Google Services Framework → Google Play services → Play Store. This does not grant system privileges or guarantee Google sign-in, Play Integrity, billing, or licensing."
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
            "All four package files were accepted by the virtual package installer. Restart the virtual apps before testing."
        } else {
            "Step ${index + 1} of ${components.size}: ${components[index].label}\nExpected package: ${components[index].packageName}"
        }
        choose.isEnabled = index < components.size && !busy
        choose.text = if (index >= components.size) "Finished" else "Choose ${components[index].label} APK"
    }

    private fun chooseNext() {
        if (index >= components.size || busy) return
        picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream"))
    }

    private fun importApk(uri: Uri) {
        val expected = components[index]
        busy = true
        render()
        status.text = "Checking ${expected.label}…"
        Thread {
            var temp: File? = null
            try {
                val apkFile = File.createTempFile("gms-import-", ".apk", cacheDir)
                temp = apkFile
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Cannot read selected APK." }
                    FileOutputStream(apkFile).use { output -> input.copyTo(output) }
                }
                val info = packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
                    ?: throw IllegalArgumentException("The selected file is not a valid APK.")
                require(info.packageName == expected.packageName) {
                    "Wrong APK. Expected ${expected.packageName}, found ${info.packageName}."
                }
                val minSdk = info.applicationInfo?.minSdkVersion ?: 1
                require(minSdk <= android.os.Build.VERSION.SDK_INT) {
                    "This APK requires Android API $minSdk; this device provides API ${android.os.Build.VERSION.SDK_INT}."
                }
                val result = BlackBoxCore.get().installPackageAsUser(Uri.fromFile(apkFile), 0)
                if (!result.success) throw IllegalStateException(result.msg ?: "Virtual installation failed.")
                main.post {
                    index++
                    busy = false
                    render()
                }
            } catch (e: Exception) {
                main.post {
                    busy = false
                    status.text = "Not installed: ${e.message}\nPlease choose a compatible APK for this step and retry."
                    choose.isEnabled = true
                }
            } finally {
                temp?.delete()
            }
        }.start()
    }
}
