package com.mycodex.mobile.updates

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

internal interface UpdateApkInspector {
    fun installedVersion(): InstalledAppVersion
    fun verify(file: File, manifest: AndroidUpdateManifest): ApkVerificationResult
}

internal class AndroidApkInspector(private val context: Context) : UpdateApkInspector {
    private val packageManager = context.packageManager

    override fun installedVersion(): InstalledAppVersion {
        val info = packageInfo(context.packageName)
        return InstalledAppVersion(
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            versionName = info.versionName.orEmpty(),
            minimumAndroidApi = info.applicationInfo?.minSdkVersion ?: Build.VERSION_CODES.O,
        )
    }

    override fun verify(file: File, manifest: AndroidUpdateManifest): ApkVerificationResult {
        if (!file.isFile || file.length() != manifest.app.asset.size) return invalid("size")
        if (AndroidUpdateRepository.sha256(file) != manifest.app.asset.sha256) return invalid("sha256")
        val archive = archiveInfo(file) ?: return invalid("package_parse")
        if (archive.packageName != context.packageName) return invalid("application_id")
        if (PackageInfoCompat.getLongVersionCode(archive) != manifest.app.versionCode) return invalid("version_code")
        if (archive.versionName != manifest.app.versionName) return invalid("version_name")
        val minSdk = archive.applicationInfo?.minSdkVersion ?: return invalid("minimum_api")
        if (minSdk != manifest.app.minimumAndroidApi || minSdk > Build.VERSION.SDK_INT) return invalid("minimum_api")
        if (manifest.app.versionCode <= installedVersion().versionCode) return invalid("not_newer")
        val installed = packageInfo(context.packageName)
        if (!signaturesCompatible(installed, archive)) return invalid("signing")
        return ApkVerificationResult.Valid
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(file: File): PackageInfo? = packageManager.getPackageArchiveInfo(
        file.absolutePath,
        archiveSigningFlags(Build.VERSION.SDK_INT),
    )

    @Suppress("DEPRECATION")
    private fun packageInfo(packageName: String): PackageInfo = packageManager.getPackageInfo(
        packageName,
        installedSigningFlags(Build.VERSION.SDK_INT),
    )

    @Suppress("DEPRECATION")
    private fun signaturesCompatible(installed: PackageInfo, archive: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            val current = installed.signatures.orEmpty().toSet()
            return current.isNotEmpty() && current == archive.signatures.orEmpty().toSet()
        }
        val current = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val incoming = archive.signingInfo ?: return false
        val next = incoming.apkContentsSigners.orEmpty().toSet()
        return current.isNotEmpty() && (current == next ||
            current.size == 1 && next.size == 1 && current.single() in incoming.signingCertificateHistory.orEmpty())
    }

    private fun invalid(category: String) = ApkVerificationResult.Invalid(category)
}

/**
 * Flags for reading an APK archive's signers with [PackageManager.getPackageArchiveInfo].
 *
 * Android 9 and 10 only collect archive certificates when GET_SIGNATURES is present; GET_SIGNING_CERTIFICATES
 * alone leaves `signingInfo` null there. Requesting both fills `signingInfo`. Android 11 collects certificates for
 * either flag, and Android 8.x only knows GET_SIGNATURES. API 28 flags are only returned for `sdkInt >= 28`.
 */
@SuppressLint("InlinedApi")
@Suppress("DEPRECATION")
internal fun archiveSigningFlags(sdkInt: Int): Int = when {
    sdkInt >= Build.VERSION_CODES.R -> PackageManager.GET_SIGNING_CERTIFICATES
    sdkInt >= Build.VERSION_CODES.P -> PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    else -> PackageManager.GET_SIGNATURES
}

/** Flags for reading the installed package's signers with [PackageManager.getPackageInfo]. */
@SuppressLint("InlinedApi")
@Suppress("DEPRECATION")
internal fun installedSigningFlags(sdkInt: Int): Int =
    if (sdkInt >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
