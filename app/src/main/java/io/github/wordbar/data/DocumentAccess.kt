package io.github.wordbar.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process

// 只接受有提供方的内容 URI，读写权限按本次操作分别检查。
internal fun checkDocumentAccess(scheme: String?, authority: String?, granted: () -> Boolean) {
    require(scheme == "content" && !authority.isNullOrBlank()) { "文件来源无效，请重新选择" }
    require(granted()) { "没有文件访问权限，请重新选择" }
}

internal fun Context.requireDocumentAccess(uri: Uri, write: Boolean = false) {
    checkDocumentAccess(uri.scheme, uri.authority) {
        val flag = if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else Intent.FLAG_GRANT_READ_URI_PERMISSION
        checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED
    }
}
