package io.github.wordbar.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.wordbar.R
import io.github.wordbar.WordBarApplication
import io.github.wordbar.overlay.OverlayWordService
import io.github.wordbar.ui.navigation.AppRoutes
import io.github.wordbar.ui.navigation.MainNavHost
import io.github.wordbar.ui.navigation.MainTab
import io.github.wordbar.ui.navigation.PendingNavTarget
import io.github.wordbar.ui.theme.WordBarTheme
import io.github.wordbar.ui.theme.resolveDarkTheme
import io.github.wordbar.update.UpdateDialogs
import io.github.wordbar.widget.WordBarCardWidgetReceiver
import io.github.wordbar.widget.WordBarCompactWidgetReceiver

class MainActivity : ComponentActivity() {

    private var showToggleDialog by mutableStateOf(false)
    private var navSequence = 0L
    private val pendingNavTargetState = mutableStateOf<PendingNavTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as WordBarApplication).container
        val initialTarget = if (savedInstanceState == null) handleLaunch(intent) else null
        if (initialTarget?.route != null) pendingNavTargetState.value = initialTarget

        setContent {
            val settings by container.coordinator.settings.collectAsState()
            val isDark = resolveDarkTheme(settings.themeMode, isSystemInDarkTheme())
            var showPinDialog by remember { mutableStateOf(false) }

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
                onDispose {}
            }

            LaunchedEffect(Unit) {
                container.coordinator.ensureInitialized()
            }

            WordBarTheme(themeMode = settings.themeMode) {
                val pendingLegacy by remember(container) {
                    container.wordRepository.pendingAssignment()
                }.collectAsState(initial = -1)
                if (pendingLegacy > 0) LegacyProgressDialog(container, pendingLegacy)
                MainNavHost(
                    container = container,
                    initialTab = initialTarget?.tab ?: MainTab.HOME,
                    pendingNavTarget = pendingNavTargetState.value,
                    onNavigationHandled = { pendingNavTargetState.value = null },
                    onPinWidgetClick = { showPinDialog = true },
                )

                if (showToggleDialog) {
                    val snapshot by container.coordinator.snapshot.collectAsState()
                    val running = snapshot.isOverlayRunning
                    val verb = if (running) "停止" else "开始"
                    val target = "随身听"
                    AlertDialog(
                        onDismissRequest = { showToggleDialog = false },
                        title = { Text("${verb}${target}？") },
                        confirmButton = {
                            TextButton(onClick = {
                                showToggleDialog = false
                                if (running) {
                                    OverlayWordService.stop(this@MainActivity)
                                } else if (OverlayWordService.startSafely(this@MainActivity)) {
                                    pendingNavTargetState.value = PendingNavTarget(++navSequence, route = AppRoutes.PLAYER)
                                } else {
                                    Toast.makeText(this@MainActivity, "暂时无法开始随身听", Toast.LENGTH_LONG).show()
                                }
                            }) { Text(verb) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showToggleDialog = false }) { Text("取消") }
                        },
                    )
                } else if (showPinDialog) {
                    AlertDialog(
                        onDismissRequest = { showPinDialog = false },
                        title = { Text("添加桌面小组件") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        showPinDialog = false
                                        requestPinWidget(WordBarCompactWidgetReceiver::class.java)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("4×1 紧凑词条")
                                }
                                OutlinedButton(
                                    onClick = {
                                        showPinDialog = false
                                        requestPinWidget(WordBarCardWidgetReceiver::class.java)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("4×2 标准词卡")
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { showPinDialog = false }) { Text("取消") }
                        },
                    )
                } else if (pendingLegacy == 0) {
                    UpdateDialogs(container.updates)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as WordBarApplication).container.updates.onStart()
    }

    // 已有页面被系统复用时，桌面组件和通知的跳转请求从这里进入。
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingNavTargetState.value = handleLaunch(intent)
    }

    private fun handleLaunch(intent: Intent?): PendingNavTarget? {
        if (intent?.component?.className == UPDATE_ENTRY) {
            (application as WordBarApplication).container.updates.checkNow()
            return null
        }
        if (intent?.action == ACTION_OPEN_PLAYER &&
            !(application as WordBarApplication).container.coordinator.snapshot.value.isOverlayRunning
        ) return null
        val target = launchTarget(intent?.action, intent?.dataString, ++navSequence)
        showToggleDialog = target?.confirmOverlayToggle == true
        return target
    }

    private fun requestPinWidget(receiverClass: Class<*>) {
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported) {
            Toast.makeText(this, "当前桌面不支持快捷添加，请长按桌面手动添加", Toast.LENGTH_LONG).show()
            return
        }
        val provider = ComponentName(this, receiverClass)
        val ok = manager.requestPinAppWidget(provider, null, null)
        if (!ok) {
            val hint = getString(R.string.widget_add_hint, getString(R.string.app_name))
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val UPDATE_ENTRY = "io.github.wordbar.update.OpenRelease"
        const val ACTION_OPEN_PLAYER = "io.github.wordbar.OPEN_PLAYER"
        const val ACTION_OPEN_WORD = "io.github.wordbar.OPEN_WORD"
        const val ACTION_OPEN_SETTINGS = "io.github.wordbar.ACTION_OPEN_SETTINGS"
        const val ACTION_SHORTCUT_TOGGLE_OVERLAY = "io.github.wordbar.SHORTCUT_TOGGLE_OVERLAY"
        const val ACTION_SHORTCUT_FAVORITES = "io.github.wordbar.SHORTCUT_FAVORITES"
        const val ACTION_SHORTCUT_STATS = "io.github.wordbar.SHORTCUT_STATS"
    }
}
