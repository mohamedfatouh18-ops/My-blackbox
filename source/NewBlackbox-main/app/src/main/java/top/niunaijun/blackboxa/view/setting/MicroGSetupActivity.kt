package top.niunaijun.blackboxa.view.setting

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Inspects user-selected microG APKs without installing them.
 * Installation remains disabled until trusted upstream signer data and a guest installer exist.
 */
class MicroGSetupActivity : AppCompatActivity() {
    private lateinit var resultView: TextView
    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) inspectFiles(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "microG داخل الحاوية"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        root.addView(TextView(this).apply {
            textSize = 15f
            text = "اختر ملفات microG الرسمية لفحص اسم الحزمة وإصدار Android وشهادة التوقيع. هذه المرحلة لا تثبّت الملفات ولا تغيّر خدمات الهاتف."
        })
        root.addView(Button(this).apply {
            text = "اختيار ملفات microG APK"
            setOnClickListener { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }
        })
        resultView = TextView(this).apply { textSize = 14f; textIsSelectable = true; text = "لم يتم اختيار ملفات بعد." }
        root.addView(resultView)
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "\nالتثبيت معطّل مؤقتاً: لم نربط بعد بصمات توقيع موثوقة من مصدر microG الرسمي بمسار التثبيت الافتراضي. ظهور اسم الحزمة أو بصمة الشهادة لا يثبت وحده أصالة الملف."
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun inspectFiles(uris: List<Uri>) {
        resultView.text = "جارٍ فحص " + uris.size + " ملف..."
        Thread {
            val output = ArrayList<String>()
            uris.forEachIndexed { index, uri ->
                val file = File.createTempFile("microg-inspect-", ".apk", cacheDir)
                try {
                    contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "تعذرت قراءة الملف رقم " + (index + 1) }
                        FileOutputStream(file).use { target -> input.copyTo(target) }
                    }
                    val info = getArchiveInfo(file.absolutePath) ?: throw IllegalArgumentException("ملف APK غير صالح")
                    val role = when (info.packageName) {
                        "com.google.android.gms" -> "microG Services Core"
                        "com.android.vending" -> "microG Companion / Store"
                        else -> "حزمة غير معروفة"
                    }
                    val minSdk = info.applicationInfo?.minSdkVersion ?: -1
                    val fingerprints = signerCertificates(info).map { sha256(it) }
                    output += buildString {
                        appendLine("الملف " + (index + 1))
                        appendLine("الدور: " + role)
                        appendLine("Package: " + info.packageName)
                        appendLine("Version: " + (info.versionName ?: "غير معروف"))
                        appendLine("minSdk: " + if (minSdk >= 0) minSdk else "غير معروف")
                        appendLine("إصدار Android الحالي: " + Build.VERSION.SDK_INT)
                        appendLine("التوافق المبدئي: " + if (minSdk in 1..Build.VERSION.SDK_INT) "نعم" else "غير مؤكد/غير متوافق")
                        appendLine("عدد شهادات التوقيع: " + fingerprints.size)
                        fingerprints.forEach { appendLine("SHA-256: " + it) }
                    }
                } catch (error: Exception) {
                    output += "الملف " + (index + 1) + ": فشل الفحص — " + (error.message ?: error.javaClass.simpleName)
                } finally { file.delete() }
            }
            runOnUiThread { resultView.text = output.joinToString("\n\n") }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun getArchiveInfo(path: String): PackageInfo? = if (Build.VERSION.SDK_INT >= 28) {
        packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
    } else {
        packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)
    }

    @Suppress("DEPRECATION")
    private fun signerCertificates(info: PackageInfo): List<ByteArray> = if (Build.VERSION.SDK_INT >= 28) {
        info.signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
    } else {
        info.signatures?.map { it.toByteArray() } ?: emptyList()
    }

    private fun sha256(certificate: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(certificate)
            .joinToString("") { "%02X".format(Locale.US, it.toInt() and 0xff) }
}
