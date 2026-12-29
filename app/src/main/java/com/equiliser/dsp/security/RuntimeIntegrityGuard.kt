package com.equiliser.dsp.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.equiliser.dsp.BuildConfig
import java.io.File
import java.security.MessageDigest

data class IntegrityReport(
    val validSignature: Boolean,
    val packageIntact: Boolean,
    val hookDetected: Boolean,
    val debuggerAttached: Boolean,
    val installerSource: String?
) {
    val isCompromised: Boolean
        get() = !validSignature || !packageIntact || hookDetected || debuggerAttached
}

/**
 * Runtime package, signing certificate SHA-256, and debug-state verifier.
 */
object RuntimeIntegrityGuard {

    private val KEY_STREAM = intArrayOf(0x6D, 0x3A, 0x91, 0x4E, 0xB7, 0x25, 0xC8, 0x53)

    private val EXPECTED_PKG = byteArrayOf(
        0x2D.toByte(), 0xE3.toByte(), 0x6D.toByte(), 0x14.toByte(), 0x42.toByte(), 0x28.toByte(),
        0xFE.toByte(), 0x15.toByte(), 0xCA.toByte(), 0xFD.toByte(), 0x6B.toByte(), 0x37.toByte(),
        0x7D.toByte(), 0x9F.toByte(), 0xD7.toByte(), 0x77.toByte(), 0xEE.toByte()
    )

    private val RELEASE_CERT_SHA256_MASKED = byteArrayOf(
        0xDB.toByte(), 0x01.toByte(), 0x3A.toByte(), 0xA7.toByte(), 0x7D.toByte(), 0xB9.toByte(),
        0xAE.toByte(), 0xF5.toByte(), 0x5C.toByte(), 0x80.toByte(), 0x09.toByte(), 0x42.toByte(),
        0x2E.toByte(), 0x9C.toByte(), 0x45.toByte(), 0x1E.toByte(), 0xE0.toByte(), 0x70.toByte(),
        0x4F.toByte(), 0x18.toByte(), 0xBC.toByte(), 0x3C.toByte(), 0xF6.toByte(), 0x69.toByte(),
        0x26.toByte(), 0x63.toByte(), 0x5C.toByte(), 0x62.toByte(), 0x89.toByte(), 0x9A.toByte(),
        0x91.toByte(), 0xBB.toByte()
    )

    private val XPOSED_CLS = byteArrayOf(
        0x2A.toByte(), 0xE9.toByte(), 0x2E.toByte(), 0x48.toByte(), 0x48.toByte(), 0x3B.toByte(),
        0xFD.toByte(), 0x52.toByte(), 0xC7.toByte(), 0xFA.toByte(), 0x7C.toByte(), 0x20.toByte(),
        0x60.toByte(), 0xD8.toByte(), 0xD7.toByte(), 0x2A.toByte(), 0xE6.toByte(), 0x0C.toByte(),
        0x5F.toByte(), 0x39.toByte(), 0x72.toByte(), 0xCD.toByte(), 0x75.toByte(), 0x74.toByte(),
        0x86.toByte(), 0x2B.toByte(), 0xBB.toByte(), 0x07.toByte(), 0x1B.toByte(), 0xC3.toByte(),
        0x31.toByte(), 0x5D.toByte(), 0x8A.toByte(), 0x4B.toByte(), 0x85.toByte()
    )

    private val FRIDA_TAG = byteArrayOf(
        0x28.toByte(), 0xFE.toByte(), 0x69.toByte(), 0x5E.toByte(), 0x46.toByte()
    )

    private val SUBSTRATE_TAG = byteArrayOf(
        0x2D.toByte(), 0xE3.toByte(), 0x6D.toByte(), 0x14.toByte(), 0x54.toByte(), 0x38.toByte(),
        0xFE.toByte(), 0x0E.toByte(), 0xCF.toByte(), 0xFF.toByte(), 0x36.toByte(), 0x21.toByte(),
        0x7A.toByte(), 0xD3.toByte(), 0xC0.toByte(), 0x70.toByte(), 0xEC.toByte(), 0x1D.toByte(),
        0x44.toByte(), 0x2F.toByte()
    )

    private val PROC_MAPS = byteArrayOf(
        0x61.toByte(), 0xFC.toByte(), 0x72.toByte(), 0x55.toByte(), 0x44.toByte(), 0x76.toByte(),
        0xF8.toByte(), 0x19.toByte(), 0xCA.toByte(), 0xF2.toByte(), 0x37.toByte(), 0x3F.toByte(),
        0x6E.toByte(), 0xC1.toByte(), 0xC0.toByte()
    )

    private val PROC_STATUS = byteArrayOf(
        0x61.toByte(), 0xFC.toByte(), 0x72.toByte(), 0x55.toByte(), 0x44.toByte(), 0x76.toByte(),
        0xF8.toByte(), 0x19.toByte(), 0xCA.toByte(), 0xF2.toByte(), 0x37.toByte(), 0x21.toByte(),
        0x7B.toByte(), 0xD0.toByte(), 0xC7.toByte(), 0x71.toByte(), 0xED.toByte()
    )

    private val TRACER_PREFIX = byteArrayOf(
        0x1A.toByte(), 0xFE.toByte(), 0x61.toByte(), 0x59.toByte(), 0x42.toByte(), 0x2B.toByte(),
        0xDB.toByte(), 0x15.toByte(), 0xC2.toByte(), 0xAE.toByte()
    )

    private const val DYNAMIC_CHECK_TTL_MS = 10_000L

    private data class StaticIntegrity(
        val validSignature: Boolean,
        val packageIntact: Boolean,
        val installerSource: String?
    )

    @Volatile
    private var cachedStatic: StaticIntegrity? = null

    @Volatile
    private var lastDynamicCheckMs: Long = 0L

    @Volatile
    private var cachedReport: IntegrityReport? = null

    fun verify(context: Context): IntegrityReport {
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val prevReport = cachedReport
        val staticChecks = cachedStatic ?: StaticIntegrity(
            validSignature = verifySignature(context),
            packageIntact = context.packageName == decodeStr(EXPECTED_PKG),
            installerSource = readInstallerPackage(context)
        ).also { cachedStatic = it }

        if (prevReport != null && (nowMs - lastDynamicCheckMs) in 0L..DYNAMIC_CHECK_TTL_MS) {
            return prevReport
        }

        val debugActive = if (BuildConfig.DEBUG) {
            false
        } else {
            val flagDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            flagDebuggable || Debug.isDebuggerConnected() || Debug.waitingForDebugger() || hasTracerPid()
        }
        val hooksFound = if (BuildConfig.DEBUG) false else detectRuntimeHooks()

        val report = IntegrityReport(
            validSignature = staticChecks.validSignature,
            packageIntact = staticChecks.packageIntact,
            hookDetected = hooksFound,
            debuggerAttached = debugActive,
            installerSource = staticChecks.installerSource
        )
        lastDynamicCheckMs = nowMs
        cachedReport = report
        return report
    }

    @Suppress("DEPRECATION")
    private fun verifySignature(context: Context): Boolean {
        return runCatching {
            val pm = context.packageManager
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo ?: return false
            val certs = signingInfo.apkContentsSigners?.takeIf { it.isNotEmpty() }
                ?: signingInfo.signingCertificateHistory
                ?: return false

            if (BuildConfig.DEBUG) {
                return certs.isNotEmpty()
            }

            val expectedDigest = unmaskBytes(RELEASE_CERT_SHA256_MASKED)
            val sha256 = MessageDigest.getInstance("SHA-256")
            certs.any { sig ->
                val rawBytes = sig.toByteArray()
                if (rawBytes.isEmpty()) {
                    false
                } else {
                    val actualDigest = sha256.digest(rawBytes)
                    sha256.reset()
                    MessageDigest.isEqual(actualDigest, expectedDigest)
                }
            }
        }.getOrDefault(false)
    }

    private fun hasTracerPid(): Boolean {
        return runCatching {
            val prefix = decodeStr(TRACER_PREFIX)
            val lines = File(decodeStr(PROC_STATUS)).bufferedReader().useLines { seq ->
                seq.firstOrNull { it.startsWith(prefix) }
            }
            val pid = lines?.substringAfter(prefix)?.trim()?.toIntOrNull() ?: 0
            pid != 0
        }.getOrDefault(false)
    }

    private fun detectRuntimeHooks(): Boolean {
        val classFound = runCatching {
            Class.forName(decodeStr(XPOSED_CLS))
            true
        }.getOrDefault(false)
        if (classFound) return true

        val frida = decodeStr(FRIDA_TAG)
        val substrate = decodeStr(SUBSTRATE_TAG)
        return runCatching {
            File(decodeStr(PROC_MAPS)).bufferedReader().useLines { lines ->
                lines.any { line ->
                    val lower = line.lowercase()
                    lower.contains(frida) || lower.contains(substrate)
                }
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun readInstallerPackage(context: Context): String? {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                pm.getInstallerPackageName(context.packageName)
            }
        }.getOrNull()
    }

    private fun unmaskBytes(masked: ByteArray): ByteArray {
        val out = ByteArray(masked.size)
        for (i in masked.indices) {
            val keyByte = KEY_STREAM[(i * 7 + 3) % KEY_STREAM.size] xor ((i * 29) and 0xFF)
            out[i] = ((masked[i].toInt() and 0xFF) xor keyByte).toByte()
        }
        return out
    }

    private fun decodeStr(masked: ByteArray): String {
        return String(unmaskBytes(masked), Charsets.UTF_8)
    }
}
