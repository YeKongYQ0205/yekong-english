package io.github.wordbar.ui.profile

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun ProfileAvatar(store: ProfilePhoto, nickname: String, modifier: Modifier, useDefault: Boolean = false) {
    val photo by store.photo.collectAsState()
    LaunchedEffect(store) { store.load() }
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
        val saved = photo
        if (saved != null && !useDefault) {
            Image(saved.asImageBitmap(), null, Modifier.fillMaxSize())
        } else if (nickname.isNotBlank() && nickname != "背单词") {
            Text(String(Character.toChars(nickname.codePointAt(0))).uppercase(),
                color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        } else {
            Icon(Icons.Rounded.Person, null, Modifier.fillMaxSize(.56f), tint = colors.onPrimaryContainer)
        }
    }
}

@Composable
internal fun ProfileEditor(container: AppContainer, initialNickname: String, onDismiss: () -> Unit) {
    val store = container.profilePhoto
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val existing by store.photo.collectAsState()
    var nickname by rememberSaveable { mutableStateOf(initialNickname) }
    var photoUri by rememberSaveable { mutableStateOf<String?>(null) }
    var reset by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var source by remember(photoUri) { mutableStateOf<Bitmap?>(null) }
    var zoom by rememberSaveable(photoUri) { mutableFloatStateOf(1f) }
    var panX by rememberSaveable(photoUri) { mutableFloatStateOf(0f) }
    var panY by rememberSaveable(photoUri) { mutableFloatStateOf(0f) }
    val loading = photoUri != null && source == null
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) {
            error = null
            reset = false
            photoUri = uri.toString()
        }
    }
    LaunchedEffect(photoUri) {
        val uri = photoUri ?: return@LaunchedEffect
        try {
            source = decodePhoto(context, Uri.parse(uri))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法读取图片，请重新选择。"
            photoUri = null
        }
    }
    val image = source
    val crop = image?.let { cropSquare(it.width, it.height, zoom, panX, panY) }
    // 缩放和平移共用裁剪范围，预览位置要和最终保存的头像一致。
    fun adjust(next: Float, dx: Float = 0f, dy: Float = 0f) {
        val current = image ?: return
        val side = cropSquare(current.width, current.height, next, 0f, 0f).size
        panX = boundedPan(current.width, side, panX * next / zoom + dx)
        panY = boundedPan(current.height, side, panY * next / zoom + dy)
        zoom = next
    }
    fun submit() {
        val name = nickname.trim().ifEmpty { "背单词" }
        saving = true
        scope.launch {
            try {
                if (reset || image != null) store.save(image, crop)
                if (name != initialNickname) container.coordinator.updateSettings { it.copy(userNickname = name) }
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "保存失败，请重试。"
            } finally {
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("个人资料", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                val preview = Modifier.size(if (image == null) 100.dp else 164.dp).clip(CircleShape)
                if (loading) Box(preview, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (image != null && crop != null) {
                    val bitmap = remember(image) { image.asImageBitmap() }
                    Canvas(preview.semantics { contentDescription = "头像预览，可拖动或双指缩放" }
                        .pointerInput(image) {
                            detectTransformGestures { _, pan, scale, _ ->
                                adjust((zoom * scale).coerceIn(1f, 5f), pan.x / size.width, pan.y / size.height)
                            }
                        }) {
                        drawImage(bitmap, IntOffset(crop.x, crop.y), IntSize(crop.size, crop.size),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                    Text("拖动调整位置，双指或滑块缩放", style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 12.dp))
                    Slider(zoom, { next -> adjust(next) }, enabled = !saving, valueRange = 1f..5f,
                        modifier = Modifier.semantics { contentDescription = "头像缩放" })
                } else ProfileAvatar(store, nickname, preview, reset)
                Row {
                    TextButton(onClick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                        enabled = !saving && !loading) { Text("选择照片") }
                    if (!reset && (existing != null || image != null)) {
                        TextButton(onClick = { photoUri = null; reset = true; error = null },
                            enabled = !saving) { Text("恢复默认") }
                    }
                }
                OutlinedTextField(value = nickname, onValueChange = { if (it.length <= 20) nickname = it },
                    singleLine = true, enabled = !saving, label = { Text("昵称") },
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                Text("头像仅保存在这台设备上", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 10.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !saving && !loading) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } },
    )
}
