package io.github.ebookautoreader.lite

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView

class SetupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("turn", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        box.addView(TextView(this).apply {
            text = "初回のみEbook Auto Turnをユーザー補助で有効にしてください。DMMブックスの本文画面でTalkBackをONにすると自動ページ送りが始まり、OFFにすると終了します。"
            textSize = 17f
        })
        box.addView(Button(this).apply {
            text = "ユーザー補助設定"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        box.addView(CheckBox(this).apply {
            text = "右向きスワイプ（左→右）が次ページ"
            isChecked = prefs.getBoolean("swipeRightV2", true)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("swipeRightV2", checked).apply() }
        })
        setContentView(box)
    }
}
