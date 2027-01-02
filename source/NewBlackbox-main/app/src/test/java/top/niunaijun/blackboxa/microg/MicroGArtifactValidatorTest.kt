package top.niunaijun.blackboxa.microg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class MicroGArtifactValidatorTest {
    private val certificate = "test-certificate".toByteArray()
    private val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate)
        .joinToString("") { "%02X".format(it.toInt() and 0xff) }

    @Test fun acceptsExpectedPackageWithTrustedSignerAndSupportedSdk() {
        val result = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
            "com.google.android.gms", 23, 29, listOf(certificate), setOf(fingerprint))
        assertTrue(result.accepted)
        assertEquals(MicroGArtifactValidator.Failure.NONE, result.failure)
    }

    @Test fun rejectsUnexpectedPackage() {
        val result = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
            "com.example.lookalike", 23, 29, listOf(certificate), setOf(fingerprint))
        assertFalse(result.accepted)
        assertEquals(MicroGArtifactValidator.Failure.PACKAGE_NOT_ALLOWED, result.failure)
    }

    @Test fun rejectsUnsupportedOrUnknownSdk() {
        listOf(30, 0, -1).forEach { minSdk ->
            val result = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
                "com.google.android.gms", minSdk, 29, listOf(certificate), setOf(fingerprint))
            assertFalse(result.accepted)
            assertEquals(MicroGArtifactValidator.Failure.MIN_SDK_UNSUPPORTED, result.failure)
        }
    }

    @Test fun rejectsUnknownSignerAndMissingTrustAnchor() {
        val unknown = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
            "com.google.android.gms", 23, 29, listOf(certificate), setOf("00".repeat(32)))
        assertFalse(unknown.accepted)
        assertEquals(MicroGArtifactValidator.Failure.SIGNER_NOT_TRUSTED, unknown.failure)
        val noAnchor = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
            "com.google.android.gms", 23, 29, listOf(certificate), emptySet())
        assertFalse(noAnchor.accepted)
        assertEquals(MicroGArtifactValidator.Failure.SIGNER_NOT_TRUSTED, noAnchor.failure)
    }

    @Test fun officialFdroidTrustAnchorIsPinnedForBothOfficialPackages() {
        val expected = "9BD06727E62796C0130EB6DAB39B73157451582CBD138E86C468ACC395D14165"
        assertEquals(setOf(expected), MicroGTrustAnchors.trustedSignersFor(MicroGArtifactValidator.Role.GMS_CORE))
        assertEquals(setOf(expected), MicroGTrustAnchors.trustedSignersFor(MicroGArtifactValidator.Role.COMPANION_STORE))
    }

    @Test fun rejectsMissingSigner() {
        val result = MicroGArtifactValidator.validate(MicroGArtifactValidator.Role.GMS_CORE,
            "com.google.android.gms", 23, 29, emptyList(), setOf(fingerprint))
        assertFalse(result.accepted)
        assertEquals(MicroGArtifactValidator.Failure.SIGNER_MISSING, result.failure)
    }
}
