package io.github.wordbar.ui.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import io.github.wordbar.data.requireDocumentAccess
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 头像只保存为应用私有缩略图，原图地址和图片内容均不写入 JSON 备份。 */
class ProfilePhoto(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "profile.png"))
    private val lock = Mutex()
    private val image = MutableStateFlow<Bitmap?>(null)
    val photo = image.asStateFlow()
    private var loaded = false

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!loaded) {
                image.value = runCatching { file.openRead().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                loaded = true
            }
        }
    }

    internal suspend fun save(source: Bitmap?, crop: CropSquare?) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (source == null || crop == null) {
                file.delete()
                check(!file.baseFile.exists())
                image.value = null
            } else {
                val clipped = Bitmap.createBitmap(source, crop.x, crop.y, crop.size, crop.size)
                val photo = Bitmap.createScaledBitmap(clipped, 384, 384, true)
                val stream = file.startWrite()
                try {
                    check(photo.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    file.finishWrite(stream)
                } catch (error: Throwable) {
                    file.failWrite(stream)
                    throw error
                }
                image.value = photo
            }
            loaded = true
        }
    }
}

internal suspend fun decodePhoto(context: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
    context.requireDocumentAccess(uri)
    fun open() = requireNotNull(context.contentResolver.openInputStream(uri))
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, opts) }
    require(opts.outWidth in 1..65535 && opts.outHeight in 1..65535)
    opts.inJustDecodeBounds = false
    opts.inSampleSize = 1
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1600) opts.inSampleSize *= 2
    val original = requireNotNull(open().use { BitmapFactory.decodeStream(it, null, opts) })
    val orientation = runCatching {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
    }.getOrDefault(1)
    val transform = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            else -> return@withContext original
        }
    }
    Bitmap.createBitmap(original, 0, 0, original.width, original.height, transform, true)
}
