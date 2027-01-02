package top.niunaijun.blackboxa.microg

import java.security.MessageDigest
import java.util.Locale

/**
 * Validates metadata extracted from a user-selected upstream microG APK.
 * Trust anchors are supplied by a separately verified upstream release manifest.
 */
object MicroGArtifactValidator {
    enum class Role(val packageName: String) {
        GMS_CORE("com.google.android.gms"),
        COMPANION_STORE("com.android.vending")
    }

    enum class Failure { NONE, PACKAGE_NOT_ALLOWED, MIN_SDK_UNSUPPORTED, SIGNER_MISSING, SIGNER_NOT_TRUSTED }

    data class Result(val accepted: Boolean, val failure: Failure, val signerSha256: List<String>)

    fun validate(
        role: Role,
        packageName: String,
        minSdkVersion: Int,
        currentSdkVersion: Int,
        signerCertificates: List<ByteArray>,
        trustedSignerSha256: Set<String>
    ): Result {
        val fingerprints = signerCertificates.map { sha256(it) }.sorted()
        if (packageName != role.packageName) return Result(false, Failure.PACKAGE_NOT_ALLOWED, fingerprints)
        if (minSdkVersion < 1 || minSdkVersion > currentSdkVersion) {
            return Result(false, Failure.MIN_SDK_UNSUPPORTED, fingerprints)
        }
        if (fingerprints.isEmpty()) return Result(false, Failure.SIGNER_MISSING, fingerprints)
        val trusted = trustedSignerSha256.map { normalizeFingerprint(it) }.toSet()
        if (trusted.isEmpty() || fingerprints.any { it !in trusted }) {
            return Result(false, Failure.SIGNER_NOT_TRUSTED, fingerprints)
        }
        return Result(true, Failure.NONE, fingerprints)
    }

    private fun sha256(certificate: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(certificate)
            .joinToString("") { "%02X".format(Locale.US, it.toInt() and 0xff) }

    private fun normalizeFingerprint(value: String): String =
        value.replace(":", "").replace(" ", "").uppercase(Locale.US)
}
