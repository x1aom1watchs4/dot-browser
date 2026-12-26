package com.dot.browser

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.*
import android.webkit.WebView
import android.webkit.WebViewClient
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import org.json.JSONObject

class BridgeService : Service() {
    companion object {
        val lines = mutableListOf<String>()
        var listener: (() -> Unit)? = null
    }
    private val main = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private var node: String? = null
    private var seq = 0

    private fun log(s: String) { lines.add(0, s); if (lines.size > 50) lines.removeAt(50); listener?.invoke() }
    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("b", "Мост", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "b").setSmallIcon(R.drawable.logo).setContentTitle("Мост для часов работает").build())
        web = WebView(applicationContext)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.layout(0, 0, 1080, 1920)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { if (node == null) connect(); return START_STICKY }

    private fun connect() {
        Wearable.getNodeApi(this).connectedNodes.addOnSuccessListener { nodes ->
            val n = nodes.firstOrNull()?.id ?: return@addOnSuccessListener log("Часы не найдены. Откройте Mi Fitness.")
            Wearable.getAuthApi(this).requestPermission(n, Permission.DEVICE_MANAGER).addOnSuccessListener {
                Wearable.getMessageApi(this).addListener(n, OnMessageReceivedListener { _, bytes ->
                    main.post { handle(String(bytes)) }
                }).addOnSuccessListener { node = n; log("Часы подключены") }
                    .addOnFailureListener { log("Ошибка подписки: ${it.message}") }
            }.addOnFailureListener { log("Нет разрешения: ${it.message}") }
        }.addOnFailureListener { log("Ошибка связи: ${it.message}") }
    }

    private fun send(o: JSONObject) {
        val n = node ?: return
        Wearable.getMessageApi(this).sendMessage(n, o.toString().toByteArray())
            .addOnFailureListener { log("Не отправлено: ${it.message}") }
    }

    private fun handle(msg: String) {
        val m = runCatching { JSONObject(msg) }.getOrNull() ?: return
        if (m.optString("t") == "s") {
            val q = m.optString("q")
            log("Запрос: $q")
            load("https://www.google.com/search?hl=ru&q=" + Uri.encode(q), """(function(){
                var a=[];document.querySelectorAll('a h3').forEach(function(h){
                var l=h.closest('a');if(a.length<8)a.push({n:h.innerText.slice(0,90),u:l.href.slice(0,500)})});
                return {t:'s',items:a}})()""")
        } else {
            val u = m.optString("u")
            if (!u.startsWith("http")) return
            log("Страница: $u")
            load(u, "(function(){return {t:'p',text:document.body.innerText.slice(0,3000)}})()")
        }
    }

    private fun error(s: String) { log(s); send(JSONObject().put("t", "e").put("m", s)) }

    private fun load(url: String, js: String) {
        val s = ++seq
        var done = false
        var scheduled = false
        fun extract() {
            if (s != seq || done) return
            done = true
            web.evaluateJavascript(js) { r ->
                val o = runCatching { JSONObject(r) }.getOrNull()
                if (o == null || o.optJSONArray("items")?.length() == 0) error("Пусто: возможно, Google просит капчу")
                else send(o)
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) {
                if (!scheduled) { scheduled = true; main.postDelayed({ extract() }, 1500) }
            }
        }
        web.loadUrl(url)
        main.postDelayed({ extract() }, 20000)
    }
}
