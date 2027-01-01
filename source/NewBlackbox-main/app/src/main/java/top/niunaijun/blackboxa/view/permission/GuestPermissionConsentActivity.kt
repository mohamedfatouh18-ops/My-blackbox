package top.niunaijun.blackboxa.view.permission

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.TextView
import top.niunaijun.blackbox.fake.frameworks.BActivityManager

/**
 * Host-owned consent UI for a single authenticated guest permission request.
 * The opaque request ID is the only authority used when completing the decision.
 */
class GuestPermissionConsentActivity : Activity() {
    private var requestId: String? = null
    private var permissionNames: Array<String> = emptyArray()
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getStringExtra(EXTRA_REQUEST_ID)
        permissionNames = intent.getStringArrayExtra(EXTRA_PERMISSION_NAMES) ?: emptyArray()

        if (requestId.isNullOrBlank() || permissionNames.isEmpty() ||
            permissionNames.size > 32 || permissionNames.any { it.isBlank() }) {
            finish()
            return
        }

        val guestPackage = intent.getStringExtra(EXTRA_GUEST_PACKAGE).orEmpty()
        val message = buildString {
            append("التطبيق ")
            append(guestPackage.ifBlank { "داخل الحاوية" })
            append(" يطلب الصلاحيات التالية:\n\n")
            permissionNames.forEach { permission ->
                append("• ")
                append(permissionLabel(permission))
                append("\n")
            }
            append("\nلن تُمنح هذه الصلاحيات إلا لهذا التطبيق داخل المستخدم الافتراضي المحدد.")
        }

        val body = TextView(this).apply {
            text = message
            textSize = 17f
            setTextIsSelectable(true)
            setPadding(40, 24, 40, 12)
        }
        val selected = BooleanArray(permissionNames.size)
        val labels = permissionNames.map { permissionLabel(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("اختر الصلاحيات التي تسمح بها")
            .setMessage(message)
            .setMultiChoiceItems(labels, selected) { _, which, checked ->
                selected[which] = checked
            }
            .setCancelable(false)
            .setPositiveButton("حفظ الاختيارات") { _, _ -> completeDecision(selected) }
            .setNegativeButton("رفض الكل") { _, _ -> completeDecision(BooleanArray(permissionNames.size)) }
            .show()
    }

    private fun permissionLabel(permission: String): String = when (permission) {
        "android.permission.CAMERA" -> "الكاميرا"
        "android.permission.RECORD_AUDIO" -> "الميكروفون"
        "android.permission.ACCESS_FINE_LOCATION" -> "الموقع الدقيق"
        "android.permission.ACCESS_COARSE_LOCATION" -> "الموقع التقريبي"
        "android.permission.READ_CONTACTS" -> "قراءة جهات الاتصال"
        "android.permission.WRITE_CONTACTS" -> "تعديل جهات الاتصال"
        "android.permission.READ_CALENDAR" -> "قراءة التقويم"
        "android.permission.WRITE_CALENDAR" -> "تعديل التقويم"
        "android.permission.READ_CALL_LOG" -> "قراءة سجل المكالمات"
        "android.permission.WRITE_CALL_LOG" -> "تعديل سجل المكالمات"
        "android.permission.READ_PHONE_STATE" -> "حالة الهاتف"
        "android.permission.CALL_PHONE" -> "إجراء المكالمات"
        "android.permission.READ_SMS" -> "قراءة الرسائل"
        "android.permission.SEND_SMS" -> "إرسال الرسائل"
        "android.permission.RECEIVE_SMS" -> "استقبال الرسائل"
        "android.permission.READ_EXTERNAL_STORAGE" -> "قراءة الملفات والوسائط"
        "android.permission.WRITE_EXTERNAL_STORAGE" -> "تعديل الملفات والوسائط"
        else -> permission.substringAfterLast('.')
    }

    private fun completeDecision(allow: Boolean) {
        completeDecision(BooleanArray(permissionNames.size) { allow })
    }

    private fun completeDecision(allowed: BooleanArray) {
        if (completed) return
        if (allowed.size != permissionNames.size) return
        completed = true
        val results = IntArray(permissionNames.size) { index ->
            if (allowed[index]) android.content.pm.PackageManager.PERMISSION_GRANTED
            else android.content.pm.PackageManager.PERMISSION_DENIED
        }
        val delivered = runCatching {
            BActivityManager.get()
                .completeGuestPermissionRequest(requestId, results)
        }.getOrDefault(false)
        if (!delivered) {
            android.widget.Toast.makeText(
                this,
                "تعذر حفظ القرار أو إعادته إلى التطبيق. أعد فتح التطبيق وحاول مجددًا.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
        finish()
    }

    @Deprecated("Deprecated in Android API")
    override fun onBackPressed() {
        completeDecision(false)
    }

    companion object {
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_GUEST_PACKAGE = "guest_package"
        const val EXTRA_GUEST_USER_ID = "guest_user_id"
        const val EXTRA_PERMISSION_NAMES = "permission_names"
    }
}
