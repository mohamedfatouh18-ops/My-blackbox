package top.niunaijun.blackboxa.microg

/**
 * Trust anchor for APKs published through the official microG F-Droid repository only.
 *
 * The SHA-256 fingerprint is published on https://microg.org/fdroid/repo/ for manual
 * verification of the repository signing key. The official repository index lists this
 * same signer fingerprint for com.google.android.gms and com.android.vending.
 *
 * This does NOT establish trust for GitHub release APKs, Huawei "-hw" builds, forks,
 * development previews, or APKs from other repositories. Do not reuse it for those.
 */
object MicroGTrustAnchors {
    const val OFFICIAL_FDROID_REPOSITORY_SIGNER_SHA256 =
        "9BD06727E62796C0130EB6DAB39B73157451582CBD138E86C468ACC395D14165"

    fun trustedSignersFor(role: MicroGArtifactValidator.Role): Set<String> = when (role) {
        MicroGArtifactValidator.Role.GMS_CORE,
        MicroGArtifactValidator.Role.COMPANION_STORE -> setOf(OFFICIAL_FDROID_REPOSITORY_SIGNER_SHA256)
    }
}
