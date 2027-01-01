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
import top.niunaijun.blackboxa.microg.MicroGArtifactValidator
import top.niunaijun.blackboxa.microg.MicroGTrustAnchors
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Inspects user-selected microG APKs without installing them.
 * Installation remains disabled until the official repository trust chain is integrated
 * and a guest installer has been implemented and tested.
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
            text = "اختر ملفات microG لفحص اسم الحزمة وإصدار Android وشهادة التوقيع. الفحص لا يثبت الملفات ولا يغيّر خدمات الهاتف."
        })
        root.addView(Button(this).apply {
            text = "اختيار ملفات microG APK"
            setOnClickListener { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }
        })
        resultView = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
            text = "لم يتم اختيار ملفات بعد."
        }
        root.addView(resultView)
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "\nحالة الأمان: التثبيت معطّل. أُضيفت بصمة توقيع مستودع microG الرسمي في F-Droid لفحص ملفات هذا المستودع فقط. ملفات GitHub المباشرة ونسخ Huawei -hw لا تُقبل بهذه البصمة. لم يكتمل بعد مسار التثبيت الافتراضي داخل الحاوية."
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
                        "com.google.android.gms" -> MicroGArtifactValidator.Role.GMS_CORE
                        "com.android.vending" -> MicroGArtifactValidator.Role.COMPANION_STORE
                        else -> null
                    }
                    val minSdk = info.applicationInfo?.minSdkVersion ?: -1
                    val certificates = signerCertificates(info)
                    val validation = role?.let {
                        MicroGArtifactValidator.validate(
                            role = it,
                            packageName = info.packageName ?: "",
                            minSdkVersion = minSdk,
                            currentSdkVersion = Build.VERSION.SDK_INT,
                            signerCertificates = certificates,
                            trustedSignerSha256 = MicroGTrustAnchors.trustedSignersFor(it)
                        )
                    }
                    output += buildString {
                        appendLine("الملف " + (index + 1))
                        appendLine("الدور: " + when (role) {
                            MicroGArtifactValidator.Role.GMS_CORE -> "microG Services Core"
                            MicroGArtifactValidator.Role.COMPANION_STORE -> "microG Companion / Store"
                            null -> "حزمة غير مسموح بها"
                        })
                        appendLine("Package: " + (info.packageName ?: "غير معروف"))
                        appendLine("Version: " + (info.versionName ?: "غير معروف"))
                        appendLine("minSdk: " + if (minSdk >= 1) minSdk else "غير معروف")
                        appendLine("إصدار Android الحالي: " + Build.VERSION.SDK_INT)
                        appendLine("عدد شهادات التوقيع: " + certificates.size)
                        certificates.map { sha256(it) }.forEach { appendLine("SHA-256: " + it) }
                        appendLine("نتيجة سياسة التحقق: " + when (validation?.failure) {
                            MicroGArtifactValidator.Failure.NONE -> "مقبول وفق بيانات الثقة الحالية"
                            MicroGArtifactValidator.Failure.PACKAGE_NOT_ALLOWED -> "PACKAGE_NOT_ALLOWED"
                            MicroGArtifactValidator.Failure.MIN_SDK_UNSUPPORTED -> "MIN_SDK_UNSUPPORTED"
                            MicroGArtifactValidator.Failure.SIGNER_MISSING -> "SIGNER_MISSING"
                            MicroGArtifactValidator.Failure.SIGNER_NOT_TRUSTED -> "SIGNER_NOT_TRUSTED — بصمة التوقيع غير معتمدة؛ التثبيت مرفوض"
                            null -> "PACKAGE_NOT_ALLOWED — الحزمة ليست ضمن الأدوار المسموح بها"
                        })
                        appendLine("مصدر الثقة: مستودع microG الرسمي في F-Droid فقط")
                        appendLine("التثبيت: غير متاح حتى اكتمال مسار التثبيت الافتراضي")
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
