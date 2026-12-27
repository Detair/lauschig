package io.wolftown.lauschig.auto

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * Whether an installed package is the app its name stands for. Anyone can give an app the name of a car host that is not on
 * the phone; only the system image and the owner of the signing key can bring the real one.
 *
 * The packages must be declared under `<queries>` in the manifest, otherwise Android 11 and later hide them from us.
 */
class CallerCheck(
    private val packages: PackageManager,
    /** Whether a package is signed with the certificate of this SHA-256 (also one it was signed with before a key change). */
    private val signedWith: (packageName: String, sha256: ByteArray) -> Boolean =
        { name, sha256 -> packages.hasSigningCertificate(name, sha256, PackageManager.CERT_INPUT_SHA256) },
) {
    constructor(context: Context) : this(context.packageManager)

    /** Part of the system image (also after an update from a store), or signed with the known key. */
    fun isGenuine(packageName: String): Boolean = try {
        packages.getApplicationInfo(packageName, 0).flags and SYSTEM != 0 ||
            SIGNING_CERTIFICATES[packageName].orEmpty().any { signedWith(packageName, bytes(it)) }
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** [uid] belongs to [packageName]: some callers only state their name before Android 13. */
    fun ownsName(uid: Int, packageName: String): Boolean = packages.getPackagesForUid(uid)?.contains(packageName) == true

    companion object {
        private const val SYSTEM = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP

        /**
         * SHA-256 of the release signing certificates, for phones that install these apps like any other. From Google's sample
         * player (github.com/android/uamp, `allowed_media_browser_callers.xml`).
         */
        internal val SIGNING_CERTIFICATES = mapOf(
            "com.google.android.projection.gearhead" to listOf(
                "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf",
                "1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295",
            ),
            "com.google.android.googlequicksearchbox" to listOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),
            "com.google.android.carassistant" to listOf("74b6fbf710e8d90d44d340125889b42306a62c4379d0e5a66220e3a68abf90e2"),
        )

        private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
