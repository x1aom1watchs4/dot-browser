package com.dot.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.graphics.*
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.drawable.GradientDrawable
import kotlin.math.max

private object DotGlyphs {
    private val cache = HashMap<String, Bitmap>()
    fun bitmap(context: Context, ch: Char): Bitmap? {
        val code = ch.code.toString(16).uppercase().padStart(4, '0')
        val supported = ch in 'А'..'Я' || ch in 'а'..'я' || ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "Ёё .,!?;:()[]{}<>+-=*/\\_@#$%&'\"№…—–"
        val name = if (supported) "$code.png" else "003F.png"
        return cache[name] ?: runCatching {
            context.assets.open("glyphs/$name").use { BitmapFactory.decodeStream(it) }
        }.getOrNull()?.also { cache[name] = it }
    }
}

class DotText(context: Context, initial: String = "") : View(context) {
    var value: String = initial
        set(v) { field = v; invalidate() }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val gap = 3f
    private val glyphW = 26f
    private val glyphH = 34f
    private val lineH = 40f
    init { setLayerType(View.LAYER_TYPE_SOFTWARE, null) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val maxChars = max(1, ((width - paddingLeft - paddingRight) / (glyphW + gap)).toInt())
        val lines = ArrayList<String>()
        value.split("\\n").forEach { paragraph ->
            var line = ""
            paragraph.split(" ").forEach { word ->
                if (line.isNotEmpty() && line.length + word.length + 1 > maxChars) {
                    lines.add(line); line = ""
                }
                var rest = word
                while (rest.length > maxChars) {
                    if (line.isNotEmpty()) { lines.add(line); line = "" }
                    lines.add(rest.take(maxChars)); rest = rest.drop(maxChars)
                }
                if (rest.isNotEmpty()) line += (if (line.isEmpty()) "" else " ") + rest
            }
            if (line.isNotEmpty() || paragraph.isEmpty()) lines.add(line)
        }
        val visible = lines.take(max(1, ((height - paddingTop - paddingBottom) / lineH).toInt()))
        val totalW = max(1, visible.maxOfOrNull { it.length } ?: 1) * (glyphW + gap)
        var y = paddingTop.toFloat()
        visible.forEach { line ->
            var x = paddingLeft + max(0f, (width - paddingLeft - paddingRight - totalW) / 2f)
            line.forEach { ch ->
                val bmp = DotGlyphs.bitmap(context, ch) ?: DotGlyphs.bitmap(context, '?')
                if (bmp != null) canvas.drawBitmap(bmp, null, RectF(x, y, x + glyphW, y + glyphH), dotPaint)
                x += glyphW + gap
            }
            y += lineH
        }
    }
}

class DotButton(context: Context, private val label: String, private val red: Boolean = false) : View(context) {
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = if (red) Color.rgb(230,32,42) else Color.rgb(90,90,90)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = if (red) Color.rgb(230,32,42) else Color.BLACK
    }
    init { isClickable = true; isFocusable = true; minimumHeight = 52 }
    override fun onDraw(canvas: Canvas) {
        val r = height / 2f - 2f
        canvas.drawRoundRect(2f, 2f, width - 2f, height - 2f, r, r, fill)
        canvas.drawRoundRect(2f, 2f, width - 2f, height - 2f, r, r, border)
        val chars = label.take(12)
        val w = 20f; val h = 26f; val gap = 2f
        val total = chars.length * (w + gap) - gap
        var x = (width - total) / 2f
        val y = (height - h) / 2f
        chars.forEach { ch ->
            val bmp = DotGlyphs.bitmap(context, ch) ?: DotGlyphs.bitmap(context, '?')
            if (bmp != null) canvas.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.ANTI_ALIAS_FLAG))
            x += w + gap
        }
    }
}

class MainActivity : Activity() {
    private var challengeWeb: WebView? = null
    private var connectionLog: DotText? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 22)
        }
        val verifyUrl = intent.getStringExtra("verify_url")
        if (!verifyUrl.isNullOrBlank()) {
            showVerification(verifyUrl)
        } else {
            showHome()
        }
    }

    private fun base(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(Color.BLACK)
        setPadding(28, 36, 28, 24)
    }

    private fun readableText(value: String, size: Float): TextView = TextView(this).apply {
        text = value
        setTextColor(Color.WHITE)
        textSize = size
        typeface = android.graphics.Typeface.MONOSPACE
        letterSpacing = 0.06f
        gravity = Gravity.CENTER
        setPadding(16, 12, 16, 12)
    }

    private fun actionLabel(value: String): TextView = readableText(value, 14f).apply {
        minHeight = 56
        background = GradientDrawable().apply {
            setColor(Color.rgb(230, 32, 42))
            cornerRadius = 28f
        }
        isClickable = true
        isFocusable = true
    }

    private fun showHome() {
        val root = base()
        root.addView(readableText("DOT BROWSER", 18f), LinearLayout.LayoutParams(-1, 76))
        val start = actionLabel("ПОДКЛЮЧИТЬ ЧАСЫ")
        root.addView(start, LinearLayout.LayoutParams(-1, 58).apply { topMargin = 12 })
        val log = readableText(
            if (BridgeService.lines.isEmpty()) "Ожидание подключения.\\nНажмите кнопку выше." else BridgeService.lines.take(8).joinToString("\\n"),
            14f
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            setLineSpacing(8f, 1f)
        }
        connectionLog = null
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(log, -1, -2)
        }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 20 })
        BridgeService.listener = {
            runOnUiThread {
                log.text = BridgeService.lines.take(8).joinToString("\\n")
            }
        }
        start.setOnClickListener {
            log.text = "Запускаю соединение…\\nИщу сопряжённые часы Xiaomi."
            try {
                startForegroundService(Intent(this, BridgeService::class.java))
            } catch (e: Exception) {
                log.text = "Не удалось запустить мост.\\n${e.message ?: e.javaClass.simpleName}"
            }
        }
        setContentView(root)
    }

    private fun showVerification(url: String) {
        val root = base()
        root.addView(readableText("ПРОВЕРЬТЕ GOOGLE НА ТЕЛЕФОНЕ", 16f), LinearLayout.LayoutParams(-1, 72))
        val web = WebView(this)
        challengeWeb = web
        CookieManager.getInstance().setAcceptCookie(true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.loadsImagesAutomatically = true
        web.webChromeClient = WebChromeClient()
        web.loadUrl(url)
        root.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        val retry = actionLabel("ГОТОВО — ПОВТОРИТЬ ПОИСК")
        root.addView(retry, LinearLayout.LayoutParams(-1, 60).apply { topMargin = 12 })
        retry.setOnClickListener {
            CookieManager.getInstance().flush()
            startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_RETRY))
            finish()
        }
        setContentView(root)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = intent.getStringExtra("verify_url")
        if (!url.isNullOrBlank()) showVerification(url)
    }

    override fun onDestroy() {
        BridgeService.listener = null
        challengeWeb?.apply { stopLoading(); loadUrl("about:blank"); destroy() }
        super.onDestroy()
    }
}
