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
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.microg.MicroGArtifactValidator
import top.niunaijun.blackboxa.microg.MicroGTrustAnchors
import java.io.File
import java.io.FileOutputStream

/** Installs only official-F-Droid-signed microG APKs into virtual user 0. */
class MicroGSetupActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var choose: Button
    @Volatile private var busy = false

    private data class Artifact(val role: MicroGArtifactValidator.Role, val file: File)

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && !busy) installSelected(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "microG داخل الحاوية"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        root.addView(TextView(this).apply {
            textSize = 15f
            text = "اختر microG Services Core، ويمكن اختيار Companion Store معه. ستُفحص كل الملفات قبل بدء التثبيت، ويجري التثبيت داخل المستخدم الافتراضي 0 فقط."
        })
        choose = Button(this).apply {
            text = "اختيار ملفات microG APK وتثبيتها"
            setOnClickListener { if (!busy) picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }
        }
        root.addView(choose)
        status = TextView(this).apply { textSize = 14f; setTextIsSelectable(true) }
        root.addView(status)
        root.addView(TextView(this).apply {
            textSize = 14f
            text = "\nالثقة محصورة في توقيع مستودع microG الرسمي على F-Droid. ملفات GitHub المباشرة ونسخ Huawei -hw لا تُقبل بهذه البصمة. نجاح التثبيت لا يثبت عمل تسجيل الدخول أو FCM أو Play Integrity."
        })
        setContentView(ScrollView(this).apply { addView(root) })
        refreshStatus()
    }

    private fun refreshStatus() {
        Thread {
            val core = runCatching { BlackBoxCore.get().isInstalled("com.google.android.gms", 0) }.getOrDefault(false)
            val store = runCatching { BlackBoxCore.get().isInstalled("com.android.vending", 0) }.getOrDefault(false)
            runOnUiThread {
                status.text = "داخل الحاوية (المستخدم 0):\nmicroG Services Core: " +
                    (if (core) "مثبت" else "غير مثبت") + "\nCompanion Store: " +
                    (if (store) "مثبت" else "غير مثبت")
            }
        }.start()
    }

    private fun installSelected(uris: List<Uri>) {
        busy = true
        choose.isEnabled = false
        status.text = "جارٍ تجهيز وفحص " + uris.size + " ملف قبل التثبيت..."
        Thread {
            val staged = ArrayList<Artifact>()
            var installedCount = 0
            try {
                val seen = HashSet<String>()
                for ((index, uri) in uris.withIndex()) {
                    val file = File.createTempFile("microg-validated-", ".apk", cacheDir)
                    try {
                        contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "تعذرت قراءة الملف رقم " + (index + 1) }
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        }
                        val info = readArchiveInfo(file.absolutePath)
                            ?: throw IllegalArgumentException("الملف رقم " + (index + 1) + " ليس APK صالحاً")
                        val role = when (info.packageName) {
                            "com.google.android.gms" -> MicroGArtifactValidator.Role.GMS_CORE
                            "com.android.vending" -> MicroGArtifactValidator.Role.COMPANION_STORE
                            else -> throw IllegalArgumentException("حزمة غير مسموح بها: " + info.packageName)
                        }
                        require(seen.add(role.packageName)) { "تم اختيار أكثر من ملف للحزمة " + role.packageName }
                        val minSdk = info.applicationInfo?.minSdkVersion ?: -1
                        val certs = signerCertificates(info)
                        val validation = MicroGArtifactValidator.validate(
                            role, info.packageName ?: "", minSdk, Build.VERSION.SDK_INT,
                            certs, MicroGTrustAnchors.trustedSignersFor(role)
                        )
                        require(validation.accepted) {
                            "رفض فحص " + role.packageName + ": " + validation.failure +
                                "; بصمات التوقيع: " + validation.signerSha256.joinToString()
                        }
                        staged.add(Artifact(role, file))
                    } catch (error: Exception) {
                        file.delete()
                        throw error
                    }
                }

                require(staged.any { it.role == MicroGArtifactValidator.Role.GMS_CORE } ||
                    BlackBoxCore.get().isInstalled("com.google.android.gms", 0)) {
                    "يجب اختيار microG Services Core أولاً؛ لا يمكن تثبيت Companion Store وحده."
                }

                val ordered = staged.sortedBy { if (it.role == MicroGArtifactValidator.Role.GMS_CORE) 0 else 1 }
                runOnUiThread { status.text = "اكتمل فحص جميع الملفات. جارٍ التثبيت داخل الحاوية..." }
                for (artifact in ordered) {
                    val packageName = artifact.role.packageName
                    val result = BlackBoxCore.get().installPackageAsUser(Uri.fromFile(artifact.file), 0)
                    if (!result.success) {
                        throw IllegalStateException("فشل تثبيت " + packageName + ": " + (result.msg ?: "سبب غير معروف"))
                    }
                    require(BlackBoxCore.get().isInstalled(packageName, 0)) {
                        "لم يؤكد مدير الحزم الافتراضي تثبيت " + packageName
                    }
                    installedCount++
                }

                val core = BlackBoxCore.get().isInstalled("com.google.android.gms", 0)
                val store = BlackBoxCore.get().isInstalled("com.android.vending", 0)
                runOnUiThread {
                    busy = false
                    choose.isEnabled = true
                    status.text = "انتهى التثبيت. الحزم المثبتة في هذه العملية: " + installedCount +
                        "\nmicroG Services Core: " + (if (core) "موجود داخل الحاوية" else "غير موجود") +
                        "\nCompanion Store: " + (if (store) "موجود داخل الحاوية" else "غير موجود") +
                        "\n\nهذا تحقق من مدير الحزم الافتراضي فقط، وليس اختباراً لتشغيل خدمات Google أو تسجيل الحساب."
                }
            } catch (error: Exception) {
                runOnUiThread {
                    busy = false
                    choose.isEnabled = true
                    status.text = "لم تكتمل العملية: " + (error.message ?: error.javaClass.simpleName) +
                        "\nعدد الحزم التي نجح تثبيتها قبل التوقف: " + installedCount +
                        ". لم يُنفذ حذف تلقائي للحزم السابقة."
                }
            } finally {
                staged.forEach { it.file.delete() }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    private fun readArchiveInfo(path: String): PackageInfo? = if (Build.VERSION.SDK_INT >= 28)
        packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES)
    else packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES)

    @Suppress("DEPRECATION")
    private fun signerCertificates(info: PackageInfo): List<ByteArray> = if (Build.VERSION.SDK_INT >= 28)
        info.signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
    else info.signatures?.map { it.toByteArray() } ?: emptyList()
}
