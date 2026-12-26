package com.dot.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.net.Uri
import android.app.AlertDialog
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

class MainActivity : Activity() {
    private var challengeWeb: WebView? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        requestBackgroundModeIfNeeded()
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

    private fun requestBackgroundModeIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (power.isIgnoringBatteryOptimizations(packageName)) return
        AlertDialog.Builder(this)
            .setTitle("Разрешить фоновую работу?")
            .setMessage("Это поможет Dot Browser сохранять связь с часами, когда экран телефона выключен. Android откроет системный запрос. Подключение часов начнётся отдельно — кнопкой «ПОДКЛЮЧИТЬ ЧАСЫ».")
            .setPositiveButton("Разрешить") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
            .setNegativeButton("Позже", null)
            .show()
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
