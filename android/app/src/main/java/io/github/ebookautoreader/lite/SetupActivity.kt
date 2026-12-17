package io.github.ebookautoreader.lite

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SetupActivity : Activity() {
    private lateinit var silencePermission: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        val padding = (24 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(padding + bars.left, padding + bars.top,
                    padding + bars.right, padding + bars.bottom)
                insets
            }
        }
        box.addView(TextView(this).apply {
            text = "初回のみユーザー補助とサイレントモードの利用を許可してください。TalkBackをONにすると読書用サイレントが有効になり、DMMブックスの本文画面では自動ページ送りが始まります。OFFで終了します。"
            textSize = 17f
        })
        box.addView(Button(this).apply {
            text = "ユーザー補助設定"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        silencePermission = Button(this).apply {
            text = "サイレントモードの利用を許可"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        }
        box.addView(silencePermission)
        setContentView(box)
        box.requestApplyInsets()
    }

    override fun onResume() {
        super.onResume()
        silencePermission.visibility = if (ReadingSilence.supported() && !ReadingSilence.hasAccess(this))
            View.VISIBLE else View.GONE
        ReadingSilence.sync(this)
    }
}
