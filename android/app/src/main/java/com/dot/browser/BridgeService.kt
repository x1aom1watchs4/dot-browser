package com.dot.browser

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.*
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import org.json.JSONObject

class BridgeService : Service() {
    companion object {
        const val ACTION_RETRY = "com.dot.browser.RETRY_SEARCH"
        const val CHANNEL = "dot_browser_bridge"
        val lines = mutableListOf<String>()
        var listener: (() -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private var node: String? = null
    private var seq = 0
    private var pendingQuery: String? = null

    private fun log(s: String) {
        lines.add(0, s)
        if (lines.size > 50) lines.removeAt(50)
        listener?.invoke()
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Мост", NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(1, Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.logo)
            .setContentTitle("Dot Browser")
            .setContentText("Мост для часов работает")
            .setOngoing(true)
            .build())
        CookieManager.getInstance().setAcceptCookie(true)
        web = WebView(applicationContext)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.loadsImagesAutomatically = true
        web.layout(0, 0, 1080, 1920)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == ACTION_RETRY) {
            val q = pendingQuery
            pendingQuery = null
            if (q != null) {
                CookieManager.getInstance().flush()
                log("Повторный поиск Google")
                searchGoogle(q)
            }
        } else if (node == null) connect()
        return START_STICKY
    }

    private fun connect() {
        log("Поиск сопряжённых часов Xiaomi…")
        Wearable.getNodeApi(this).connectedNodes.addOnSuccessListener { nodes ->
            val n = nodes.firstOrNull()?.id ?: return@addOnSuccessListener log("Часы не найдены. Откройте Mi Fitness.")
            log("Часы найдены. Запрашиваю разрешение…")
            Wearable.getAuthApi(this).requestPermission(n, Permission.DEVICE_MANAGER).addOnSuccessListener {
                Wearable.getMessageApi(this).addListener(n, OnMessageReceivedListener { _, bytes ->
                    main.post { handle(String(bytes)) }
                }).addOnSuccessListener { node = n; log("Связь с часами установлена") }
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
        when (m.optString("t")) {
            "s" -> {
                val q = m.optString("q").trim()
                if (q.isNotEmpty()) {
                    pendingQuery = q
                    log("Поиск: $q")
                    searchGoogle(q)
                }
            }
            "p" -> {
                val u = m.optString("u")
                if (u.startsWith("https://") || u.startsWith("http://")) {
                    if (Uri.parse(u).host.equals("web.telegram.org", ignoreCase = true)) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { log("Не удалось открыть Telegram на телефоне: ${it.message}") }
                        log("Telegram Web открыт на телефоне; интерактивный Telegram на часах пока не поддерживается")
                        send(JSONObject()
                            .put("t", "h")
                            .put("url", u)
                            .put("title", "Telegram Web")
                            .put("icon", "https://web.telegram.org/favicon.ico")
                            .put("text", "TELEGRAM WEB ТРЕБУЕТ ПОЛНОЦЕННЫЙ JAVASCRIPT И ИНТЕРАКТИВНЫЙ БРАУЗЕР. НА ЧАСАХ ДОСТУПЕН ТОЛЬКО ПРОСМОТР ОБЫЧНЫХ HTML-СТРАНИЦ. ОТКРОЙТЕ TELEGRAM НА ТЕЛЕФОНЕ.")
                            .put("html", "<main><h1>Telegram Web</h1><p>Для работы Telegram Web нужен полноценный JavaScript-движок и интерактивный браузер. Текущий движок часов поддерживает только ограниченный просмотр HTML. Откройте Telegram на телефоне.</p></main>"))
                    } else {
                        log("Открываю страницу")
                        loadPage(u)
                    }
                }
            }
        }
    }

    private fun searchGoogle(q: String) {
        val url = "https://www.google.com/search?hl=ru&q=" + Uri.encode(q)
        val js = """(function(){
          var body=(document.body&&document.body.innerText||'').toLowerCase();
          var challenge=/unusual traffic|automated queries|before you continue|our systems have detected|recaptcha|not a robot|consent.google.com|прежде чем продолжить|подтвердите, что вы не робот/.test(body) ||
            location.hostname.indexOf('consent.google.')>=0 ||
            !!document.querySelector('form[action*="sorry"],#captcha-form,iframe[src*="recaptcha"]');
          var a=[];
          document.querySelectorAll('a h3').forEach(function(h){
            var l=h.closest('a'); if(l&&a.length<8)a.push({n:(h.innerText||'').slice(0,100),u:(l.href||'').slice(0,500)});
          });
          return {t:'s',items:a,challenge:challenge};
        })()"""
        loadSearchUrl(url, js, q, false)
    }

    private fun searchDuckDuckGo(q: String) {
        log("Google не вернул результаты — поиск DuckDuckGo")
        val url = "https://html.duckduckgo.com/html/?q=" + Uri.encode(q)
        val js = """(function(){
          var a=[];
          document.querySelectorAll('a.result__a').forEach(function(l){
            if(a.length<8)a.push({n:(l.innerText||'').slice(0,100),u:(l.href||'').slice(0,500)});
          });
          return {t:'s',items:a,challenge:false};
        })()"""
        loadSearchUrl(url, js, q, true)
    }

    private fun loadSearchUrl(url: String, js: String, q: String, isFallback: Boolean) {
        val request = ++seq
        var scheduled = false
        fun extract() {
            if (request != seq || scheduled) return
            scheduled = true
            web.evaluateJavascript(js) { raw ->
                if (request != seq) return@evaluateJavascript
                val result = runCatching { JSONObject(raw) }.getOrNull()
                if (result == null) {
                    if (!isFallback) searchDuckDuckGo(q) else error("Не удалось прочитать результаты")
                    return@evaluateJavascript
                }
                if (result.optBoolean("challenge")) {
                    pendingQuery = q
                    val current = web.url ?: url
                    log("Google требует ручную проверку")
                    send(JSONObject().put("t", "e").put("m", "Проверьте телефон"))
                    showVerificationNotification(current)
                    return@evaluateJavascript
                }
                val items = result.optJSONArray("items")
                if ((items == null || items.length() == 0) && !isFallback) {
                    searchDuckDuckGo(q)
                } else if (items == null || items.length() == 0) {
                    error("Результатов не найдено")
                } else {
                    pendingQuery = null
                    send(result)
                    log(if (isFallback) "Результаты DuckDuckGo получены" else "Результаты Google получены")
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) {
                main.postDelayed({ extract() }, 1400)
            }
        }
        web.loadUrl(url)
        main.postDelayed({ extract() }, 18000)
    }

    private fun showVerificationNotification(url: String) {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra("verify_url", url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(this, 77, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.logo)
            .setContentTitle("Dot Browser: проверьте телефон")
            .setContentText("Завершите проверку Google в WebView и нажмите «Готово»")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(77, notification)
    }

    private fun loadPage(url: String) {
        val request = ++seq
        val js = """(function(){
          var root=document.documentElement ? document.documentElement.cloneNode(true) : null;
          if(!root)return {t:'e',m:'Пустая страница'};
          var title=document.title||location.hostname||'Сайт';
          var icon='';
          var iconNode=document.querySelector('link[rel~="icon"],link[rel="shortcut icon"]');
          if(iconNode&&iconNode.href)icon=iconNode.href;
          if(!icon)icon=location.origin+'/favicon.ico';
          var pageText=(document.body&&document.body.innerText||'').trim().slice(0,10000);
          var links=[];
          Array.prototype.forEach.call(document.querySelectorAll('a[href]'),function(a){
            if(links.length>=25)return;
            var label=(a.innerText||a.getAttribute('aria-label')||a.title||'').replace(/\\s+/g,' ').trim();
            var href=a.href||'';
            if(label.length>1 && /^https?:\\/\\//i.test(href) && a.getClientRects().length) links.push({n:label.slice(0,100),u:href.slice(0,500)});
          });
          root.querySelectorAll('head,script,noscript,iframe,object,embed,canvas,form').forEach(function(el){el.remove()});
          root.querySelectorAll('img,source,video').forEach(function(el){
            var tag=el.tagName.toLowerCase();
            if(tag==='img' && !el.getAttribute('src')){
              var lazy=el.getAttribute('data-src')||el.getAttribute('data-original')||el.getAttribute('data-lazy-src');
              if(!lazy){
                var set=el.getAttribute('srcset')||'';
                lazy=set.split(',')[0].trim().split(/\\s+/)[0];
              }
              if(lazy)el.setAttribute('src',lazy);
            }
            ['src','poster'].forEach(function(k){
              var v=el.getAttribute(k);
              if(v){try{el.setAttribute(k,new URL(v,location.href).href)}catch(e){}}
            });
          });
          root.querySelectorAll('a[href]').forEach(function(a){
            try{a.setAttribute('href',new URL(a.getAttribute('href'),location.href).href)}catch(e){}
          });
          return {t:'h',url:location.href,title:title,icon:icon,text:pageText,links:links,ready:(pageText.length>8||links.length>0||!!document.querySelector('body img')),html:root.outerHTML.slice(0,24000)};
        })()"""
        fun extract(attempt: Int = 0) {
            if (request != seq) return
            web.evaluateJavascript(js) { raw ->
                if (request != seq) return@evaluateJavascript
                val result = runCatching { JSONObject(raw) }.getOrNull()
                if (result == null) {
                    if (attempt < 4) main.postDelayed({ extract(attempt + 1) }, 1400)
                    else error("Не удалось прочитать HTML страницы")
                } else {
                    val textLength = result.optString("text").length
                    val htmlLength = result.optString("html").length
                    if ((!result.optBoolean("ready") || textLength < 24) && attempt < 4) {
                        main.postDelayed({ extract(attempt + 1) }, 1400)
                    } else {
                        send(result)
                        log("HTML передан Dot Engine: " + (result.optString("title").ifBlank { url }))
                    }
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) { main.postDelayed({ extract() }, 1600) }
        }
        web.loadUrl(url)
        main.postDelayed({ extract(4) }, 12000)
    }

    private fun error(s: String) {
        log(s)
        send(JSONObject().put("t", "e").put("m", s))
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.stopLoading()
            web.destroy()
        }
        super.onDestroy()
    }
}
