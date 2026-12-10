package dev.odinnpu.setup

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** The files this app ships in its APK (nothing is downloaded). */
object Payload {
    const val KERNEL = "6.6.87-android15-8-maybe-dirty-4k"
    const val KO_SHA256 = "a06279d165713227cb8ee0e36967ccb83309278d814de34979953e5253815c1c"
    const val MODULE_VERSION = "v2.0.0"
    val CHIPS = setOf("CQ8725S", "SM8750")

    /** Nexagon-sm8750's QNN 2.50 package: the user downloads it; only this exact file is installed. */
    const val QNN_SHA256 = "213047518b39ab76f89cdd89368b701ad0c13a1d16bbc3603e0b97b570584262"
    const val QNN_URL = "https://github.com/yantalibal-null/Nexagon-sm8750/raw/main/prebuilt/qnn_sm8750_accel.zip"
    fun qnnZip(ctx: Context) = File(dir(ctx), "qnn_sm8750_accel.zip")
    private const val ROOT = "odinnpu"
    private const val MODULE = "odinnpu/module"

    fun dir(ctx: Context) = File(ctx.filesDir, ROOT)
    fun helper(ctx: Context) = File(dir(ctx), "odinnpu.sh")
    fun ko(ctx: Context) = File(dir(ctx), "enable_cdsp_own.ko")
    fun zip(ctx: Context) = File(dir(ctx), "odinnpu-module.zip")
    fun ping(ctx: Context) = File(ctx.applicationInfo.nativeLibraryDir, "libnpu_ping.so")

    /** Copies the helper script and the kernel module out of the APK, so root can read them. */
    fun stage(ctx: Context) {
        dir(ctx).mkdirs()
        ctx.assets.open("$ROOT/odinnpu.sh").use { i -> helper(ctx).outputStream().use { i.copyTo(it) } }
        ctx.assets.open("$MODULE/enable_cdsp_own.ko").use { i -> ko(ctx).outputStream().use { i.copyTo(it) } }
    }

    fun koIntact(ctx: Context) = sha256(ko(ctx).readBytes()) == KO_SHA256

    /** Every file of the Magisk module, by its path inside the zip. */
    fun moduleFiles(ctx: Context): Map<String, ByteArray> {
        val out = sortedMapOf<String, ByteArray>()
        fun walk(path: String, rel: String) {
            val children = ctx.assets.list(path).orEmpty()
            if (children.isEmpty()) {
                out[rel] = ctx.assets.open(path).use { it.readBytes() }
            } else {
                children.forEach { walk("$path/$it", if (rel.isEmpty()) it else "$rel/$it") }
            }
        }
        walk(MODULE, "")
        return out
    }
}

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
