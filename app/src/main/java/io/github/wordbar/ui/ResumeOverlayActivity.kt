package io.github.wordbar.ui

import androidx.activity.ComponentActivity
import android.content.Intent
import android.os.Bundle
import io.github.wordbar.overlay.OverlayWordService

/** 仅供应用自己的不可变提醒操作恢复学习，外部快捷方式另走确认流程。 */
class ResumeOverlayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) OverlayWordService.startSafely(this)
        startActivity(Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ))
        finish()
    }
}
