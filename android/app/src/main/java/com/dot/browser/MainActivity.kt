package com.dot.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.*

/** Заголовок точками: текст рисуется мелко, каждый пиксель становится точкой. Работает с кириллицей. */
class DotText(c: Context, text: String) : View(c) {
    private val bmp = Bitmap.createBitmap(64, 18, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawText(text, 0f, 14f, Paint().apply { color = Color.WHITE; textSize = 15f; typeface = Typeface.MONOSPACE })
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    override fun onDraw(canvas: Canvas) {
        val s = width / 64f
        for (x in 0 until 64) for (y in 0 until 18)
            if (Color.alpha(bmp.getPixel(x, y)) > 100) canvas.drawCircle((x + .5f) * s, (y + .5f) * s, s * .42f, dot)
    }
}

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); setPadding(48, 96, 48, 48) }
        root.addView(DotText(this, "МОСТ"), LinearLayout.LayoutParams(-1, 280))
        val start = Button(this).apply {
            text = "Подключить часы"; setTextColor(Color.WHITE); isAllCaps = false
            background = GradientDrawable().apply { setColor(Color.rgb(215, 25, 33)); cornerRadius = 100f }
            setOnClickListener { startForegroundService(Intent(context, BridgeService::class.java)) }
        }
        root.addView(start, LinearLayout.LayoutParams(-1, 160))
        val log = TextView(this).apply { setTextColor(Color.LTGRAY); typeface = Typeface.MONOSPACE; setPadding(0, 48, 0, 0) }
        root.addView(ScrollView(this).apply { addView(log) })
        setContentView(root)
        BridgeService.listener = { log.text = BridgeService.lines.joinToString("\n\n") }
        BridgeService.listener?.invoke()
    }
    override fun onDestroy() { BridgeService.listener = null; super.onDestroy() }
}
