package io.github.wordbar.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

class UpdateFileProvider : FileProvider()

@Suppress("DEPRECATION")
private val signatureFlags: Int
    get() = if (Build.VERSION.SDK_INT >= 28) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

@Suppress("DEPRECATION")
internal fun PackageManager.installedIdentity(name: String) = getPackageInfo(name, signatureFlags).identity()

@Suppress("DEPRECATION")
internal fun PackageManager.checkUpgrade(installedPackage: String, file: File, version: String) {
    val current = installedIdentity(installedPackage)
    val candidate = getPackageArchiveInfo(file.absolutePath, signatureFlags)?.identity()
        ?: throw UpdateFailure("系统无法识别安装包，请重新下载。")
    verifyUpgrade(current, candidate, version)
}

@Suppress("DEPRECATION")
internal fun PackageInfo.identity(): ApkIdentity {
    val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    val signer = certificates?.singleOrNull() ?: throw UpdateFailure("无法确认唯一的应用签名，已停止安装。")
    return ApkIdentity(
        packageName, versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(this),
        MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).hexDigest(),
    )
}

internal fun installIntent(context: Context, file: File): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
    return Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
