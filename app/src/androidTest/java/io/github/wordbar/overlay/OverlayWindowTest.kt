package io.github.wordbar.overlay

import android.provider.Settings
import android.view.inspector.WindowInspector
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

// 复现悬浮窗尚未完成首次布局就返回应用的时序，检查是否遗留窗口。
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class OverlayWindowTest {
    @Test fun returningBeforeFirstLayoutLeavesNoWindowBehind() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue("Enable overlay permission for this device test", Settings.canDrawOverlays(context))
        instrumentation.runOnMainSync {
            val controller = OverlayWindowController(context) {}
            val before = WindowInspector.getGlobalWindowViews().toSet()
            controller.attach(0.5f, 120, 0.86f) {}
            val added = WindowInspector.getGlobalWindowViews() - before
            controller.detach()
            assertTrue(added.isNotEmpty())
            assertTrue(added.none { it in WindowInspector.getGlobalWindowViews() })
        }
    }
}
