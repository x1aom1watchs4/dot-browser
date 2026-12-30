package com.dot.browser

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.*
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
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
    private var transferId = 0
    private var pageSnapshot: JSONObject? = null
    private val pageSize = 18
    private val formValues = mutableMapOf<String, String>()
    private val imageWorker = Executors.newSingleThreadExecutor()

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


    // Download at most three visible page images on the phone and create tiny JPEGs for Vela.
    private fun makeWatchThumbnail(source: String): String? {
        val uri = runCatching { Uri.parse(source) }.getOrNull() ?: return null
        if (uri.scheme != "https" && uri.scheme != "http") return null
        val connection = URL(source).openConnection() as? HttpURLConnection ?: return null
        return try {
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", web.settings.userAgentString)
            CookieManager.getInstance().getCookie(source)?.let { connection.setRequestProperty("Cookie", it) }
            connection.connect()
            if (connection.responseCode !in 200..299) return null
            if (connection.contentLength > 5 * 1024 * 1024) return null
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 5 * 1024 * 1024) return null
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 240 || bounds.outHeight / sample > 180) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }) ?: return null
            try {
                var current = bitmap
                if (current.width > 240 || current.height > 180) {
                    val scale = minOf(240f / current.width, 180f / current.height)
                    current = Bitmap.createScaledBitmap(current, (current.width * scale).toInt().coerceAtLeast(1),
                        (current.height * scale).toInt().coerceAtLeast(1), true)
                }
                var quality = 72
                var encoded = ByteArrayOutputStream()
                do {
                    encoded = ByteArrayOutputStream()
                    current.compress(Bitmap.CompressFormat.JPEG, quality, encoded)
                    quality -= 8
                } while (encoded.size() > 15 * 1024 && quality >= 32)
                if (current !== bitmap) current.recycle()
                if (encoded.size() > 15 * 1024) return null
                "data:image/jpeg;base64," + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP)
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun attachWatchThumbnails(result: JSONObject, request: Int) {
        val blocks = result.optJSONArray("blocks") ?: run { sendChunked(result); return }
        val candidates = (0 until blocks.length()).mapNotNull { index ->
            blocks.optJSONObject(index)?.takeIf { it.optString("type") == "image" && it.optString("src").isNotBlank() }
        }.take(3)
        if (candidates.isEmpty()) { sendChunked(result); return }
        imageWorker.execute {
            candidates.forEach { block ->
                val thumb = makeWatchThumbnail(block.optString("src"))
                block.put("src", thumb ?: "")
            }
            main.post {
                if (request == seq) sendChunked(result)
            }
        }
    }

    private fun sendWindow(index: Int) {
        val snapshot = pageSnapshot ?: return error("Сначала откройте страницу")
        val blocks = snapshot.optJSONArray("blocks") ?: org.json.JSONArray()
        val count = maxOf(1, (blocks.length() + pageSize - 1) / pageSize)
        val part = index.coerceIn(0, count - 1)
        val rows = org.json.JSONArray()
        for (i in part * pageSize until minOf((part + 1) * pageSize, blocks.length())) {
            val row = JSONObject(blocks.getJSONObject(i).toString())
            rows.put(row)
        }
        val result = JSONObject().put("t", "b").put("url", snapshot.optString("url"))
            .put("title", snapshot.optString("title")).put("blocks", rows)
            .put("part", part).put("parts", count).put("limited", snapshot.optBoolean("limited"))
        attachWatchThumbnails(result, seq)
    }

    // Keep interconnect packets small; the watch reassembles large page payloads.
    private fun sendChunked(o: JSONObject) {
        val payload = o.toString()
        if (payload.length <= 2600) {
            send(o)
            return
        }
        val n = node ?: return
        val id = ++transferId
        val parts = ArrayList<String>()
        var start = 0
        while (start < payload.length) {
            var end = minOf(start + 600, payload.length)
            if (end < payload.length && end > start &&
                Character.isHighSurrogate(payload[end - 1]) &&
                Character.isLowSurrogate(payload[end])) end--
            parts.add(payload.substring(start, end))
            start = end
        }
        log("Передаю страницу частями: ${parts.size}")
        fun sendPart(index: Int) {
            if (index >= parts.size) return
            val packet = JSONObject().put("t", "chunk").put("id", id)
                .put("i", index).put("n", parts.size).put("data", parts[index])
            Wearable.getMessageApi(this).sendMessage(n, packet.toString().toByteArray())
                .addOnSuccessListener { sendPart(index + 1) }
                .addOnFailureListener { log("Ошибка передачи части ${index + 1}: ${it.message}") }
        }
        sendPart(0)
    }

    private fun handle(msg: String) {
        val m = runCatching { JSONObject(msg) }.getOrNull() ?: return
        when (m.optString("t")) {
            "window" -> {
                val snapshot = pageSnapshot
                if (snapshot != null && m.optString("u") == snapshot.optString("url")) sendWindow(m.optInt("part"))
                else error("Страница изменилась. Откройте её снова")
            }
            "s" -> {
                pageSnapshot = null
                val q = m.optString("q").trim()
                if (q.isNotEmpty()) {
                    pendingQuery = q
                    log("Поиск: $q")
                    searchGoogle(q)
                }
            }
            "a" -> {
                val u = m.optString("u")
                val current = web.url ?: ""
                if (u.isBlank() || Uri.parse(u).host != Uri.parse(current).host) {
                    error("Страница уже изменилась")
                    return
                }
                val blockId = m.optString("blockId").take(100)
                val actionIndex = m.optInt("actionIndex", -1).coerceIn(-1, 20000)
                val actionLabel = JSONObject.quote(m.optString("actionLabel").take(160))
                val actionTag = JSONObject.quote(m.optString("actionTag").take(20).lowercase())
                if (blockId.isBlank() && actionIndex < 0 && m.optString("actionLabel").isBlank()) return
                val idLiteral = JSONObject.quote(blockId)
                val js = """(function(id,index,label,tag){
                  var el=null;
                  if(id){
                    var all=document.querySelectorAll('[data-dot-block-id]');
                    for(var i=0;i<all.length;i++) if(all[i].getAttribute('data-dot-block-id')===id){el=all[i];break;}
                  }
                  var actions=document.querySelectorAll('a,button,input[type="submit"],input[type="button"],[role="button"],[role="option"],[aria-haspopup]');
                  function visible(e){
                    if(!e || !e.isConnected || e.disabled || e.getAttribute('aria-disabled')==='true')return false;
                    var r=e.getBoundingClientRect(),s=window.getComputedStyle(e);
                    return r.width>1&&r.height>1&&s.display!=='none'&&s.visibility!=='hidden'&&Number(s.opacity)!==0;
                  }
                  function norm(s){return String(s||'').replace(/\\s+/g,' ').trim().toLowerCase();}
                  if(!visible(el))el=null;
                  if(!el && index>=0 && index<actions.length){
                    var candidate=actions[index], candidateLabel=norm(candidate.innerText||candidate.value||candidate.getAttribute('aria-label')||candidate.title);
                    if(visible(candidate) && (!label || candidateLabel===norm(label)) && (!tag || candidate.tagName.toLowerCase()===tag))el=candidate;
                  }
                  if(!el && label){
                    for(var j=0;j<actions.length;j++){
                      var item=actions[j], itemLabel=norm(item.innerText||item.value||item.getAttribute('aria-label')||item.title);
                      if(visible(item)&&itemLabel===norm(label)&&(!tag||item.tagName.toLowerCase()===tag)){el=item;break;}
                    }
                  }
                  if(!el)return 'not-found';
                  try{el.scrollIntoView({block:'center',inline:'nearest'});}catch(e){}
                  el.click();
                  return 'clicked';
                })($idLiteral,$actionIndex,$actionLabel,$actionTag)"""
                web.evaluateJavascript(js) { result ->
                    log(if (result?.contains("clicked") == true) "Нажатие выполнено: элемент найден" else "Элемент не найден: страница обновилась")
                    main.postDelayed({ loadPage(current, false) }, 850)
                }
            }
            "f" -> {
                val u = m.optString("u")
                val current = web.url ?: ""
                if (u.isBlank() || Uri.parse(u).host != Uri.parse(current).host) {
                    error("Форма уже не открыта")
                    return
                }
                val name = m.optString("name").take(120)
                val fieldId = m.optString("id").take(120)
                val fieldIndex = m.optInt("index", -1)
                if (m.has("v")) {
                    val key = if (name.isNotBlank()) name else if (fieldId.isNotBlank()) fieldId else if (fieldIndex in 0..100) "#$fieldIndex" else ""
                    if (key.isNotBlank()) formValues[key] = m.optString("v").take(256)
                    if (fieldIndex in 0..100) {
                        val valueLiteral = JSONObject.quote(m.optString("v").take(256))
                        val setField = """(function(i,v){
                          var fields=document.querySelectorAll('input,textarea,select'),el=null;
                          for(var n=0;n<fields.length;n++){if(Number(fields[n].getAttribute('data-dot-field-index'))===i){el=fields[n];break;}}
                          if(!el)return 'not-found';
                          var proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:(el.tagName==='SELECT'?HTMLSelectElement.prototype:HTMLInputElement.prototype);
                          var descriptor=Object.getOwnPropertyDescriptor(proto,'value');
                          if(descriptor&&descriptor.set)descriptor.set.call(el,v);else el.value=v;
                          try{el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}
                          return 'updated';
                        })($fieldIndex,$valueLiteral)"""
                        web.evaluateJavascript(setField, null)
                    }
                    log("Поле формы заполнено на часах")
                }
                if (m.optBoolean("submit")) {
                    val values = JSONObject()
                    formValues.forEach { (key, value) -> values.put(key, value) }
                    val payload = JSONObject().put("values", values)
                        .put("submitId", m.optString("submitId").take(120))
                        .put("submitName", m.optString("submitName").take(120)).toString()
                    val js = """(function(p){
                      var values=p.values||{}, fields=document.querySelectorAll('input,textarea,select');
                      for(var i=0;i<fields.length;i++){
                        var el=fields[i], key=el.name||el.id||('#'+el.getAttribute('data-dot-field-index'));
                        if(key && Object.prototype.hasOwnProperty.call(values,key)){
                          var proto=el.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:(el.tagName==='SELECT'?HTMLSelectElement.prototype:HTMLInputElement.prototype);
                          var descriptor=Object.getOwnPropertyDescriptor(proto,'value');
                          if(descriptor&&descriptor.set)descriptor.set.call(el,values[key]);else el.value=values[key];
                          try{el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}catch(e){}
                        }
                      }
                      var form=document.querySelector('form'), submit=null;
                      if(p.submitId)submit=document.getElementById(p.submitId);
                      if(!submit && p.submitName)submit=document.querySelector('[name="'+String(p.submitName).replace(/["\\\\]/g,'')+'"]');
                      if(!submit && form)submit=form.querySelector('button[type=submit],input[type=submit]');
                      if(submit){submit.click();return 'submitted';}
                      if(form){if(form.requestSubmit)form.requestSubmit();else form.submit();return 'submitted';}
                      return 'no-form';
                    })($payload)"""
                    web.evaluateJavascript(js) { result ->
                        formValues.clear()
                        log(if (result?.contains("submitted") == true) "Форма отправлена" else "Кнопка отправки не найдена")
                        main.postDelayed({ loadPage(current, false) }, 900)
                    }
                }
            }
            "p" -> {
                pageSnapshot = null
                formValues.clear()
                val u = m.optString("u")
                if (u.startsWith("https://") || u.startsWith("http://")) {
                    if (Uri.parse(u).host.equals("web.telegram.org", ignoreCase = true)) {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { log("Не удалось открыть Telegram на телефоне: ${it.message}") }
                        log("Открываю Telegram на телефоне и загружаю страницу для часов")
                    } else {
                        log("Открываю страницу")
                    }
                    loadPage(u)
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
            var l=h.closest('a'); if(l&&a.length<20)a.push({n:(h.innerText||'').slice(0,100),u:(l.href||'').slice(0,500)});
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
            if(a.length<20)a.push({n:(l.innerText||'').slice(0,100),u:(l.href||'').slice(0,500)});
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
                    sendChunked(result)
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

    private fun loadPage(url: String, reload: Boolean = true) {
        val request = ++seq
        val js = """(function(){
          if(!document.documentElement)return {t:'e',m:'Пустая страница'};
          var title=document.title||location.hostname||'Сайт';
          var blocks=[], total=0, limited=false, images=0, visited=0;
          var actions=document.querySelectorAll('a,button,input[type="submit"],input[type="button"],[role="button"],[role="option"],[aria-haspopup]');
          for(var ai=0;ai<actions.length&&ai<20000;ai++)actions[ai].setAttribute('data-dot-action-index',String(ai));
          var fields=document.querySelectorAll('input,textarea,select');
          for(var fi=0;fi<fields.length;fi++)fields[fi].setAttribute('data-dot-field-index',String(fi));
          function clean(s){return String(s||'').replace(/\s+/g,' ').trim();}
          function add(o){
            if(blocks.length>=1800||total>=240000){limited=true;return;}
            o.text=clean(o.text);
            if(!o.text&&!o.src)return;
            total+=o.text.length;blocks.push(o);
          }
          function text(s,tag){
            s=clean(s);
            while(s.length>0&&blocks.length<1800&&total<240000){
              var cut=s.length>520?s.lastIndexOf(' ',520):s.length;
              if(cut<1)cut=Math.min(520,s.length);
              add({type:'text',tag:tag,text:s.slice(0,cut)});
              s=s.slice(cut).trim();
            }
            if(s.length)limited=true;
          }
          function walk(el,depth){
            if(!el||depth>80||blocks.length>=1800||total>=240000||++visited>45000){limited=true;return;}
            if(el.nodeType!==1)return;
            var tag=el.tagName.toLowerCase();
            if(/^(script|style|noscript|template|svg|iframe|head)$/.test(tag))return;
            var style=getComputedStyle(el);
            if(style.display==='none'||style.visibility==='hidden'||Number(style.opacity)===0||el.hidden)return;
            var label=clean(el.innerText||el.getAttribute('aria-label')||el.title||el.alt||'');
            var idx=el.getAttribute('data-dot-action-index');
            var field=el.getAttribute('data-dot-field-index');
            if(tag==='a'||idx!==null||field!==null){
              var id='dot-'+visited;el.setAttribute('data-dot-block-id',id);
              var isField=field!==null&&tag!=='button'&&!/^(submit|button|hidden|file|password)$/.test(el.type||'');
              if(field!==null&&/^(hidden|file|password)$/.test(el.type||''))return;
              var href=tag==='a'&&/^https?:\/\//i.test(el.href||'')?el.href:'';
              add({id:id,type:isField?'field':href?'link':'control',tag:tag,text:(label||el.placeholder||el.name||el.value||'Открыть').slice(0,520),href:href,actionIndex:idx===null?-1:Number(idx),fieldIndex:field===null?-1:Number(field),fieldId:el.id||'',fieldName:el.name||'',value:isField?String(el.value||'').slice(0,300):'',fieldType:el.type||'text'});
              return;
            }
            if(tag==='img'){
              var src=el.currentSrc||el.src||'';
              if(images<120&&/^https?:\/\//i.test(src)){images++;add({type:'image',tag:tag,text:label.slice(0,160),src:src});}
              else if(label)text(label,tag);
              return;
            }
            if(/^(h[1-6]|p|pre|blockquote|li|td|th)$/.test(tag)&&!el.querySelector('a,button,input,textarea,select,img,[role="button"]')){text(label,tag);return;}
            var buf='';
            for(var i=0;i<el.childNodes.length;i++){
              var node=el.childNodes[i];
              if(node.nodeType===3)buf+=' '+node.nodeValue;
              else if(node.nodeType===1){if(buf){text(buf,tag);buf='';}walk(node,depth+1);}
              if(blocks.length>=1800||visited>45000||total>=240000){limited=true;break;}
            }
            if(buf)text(buf,tag);
          }
          walk(document.body,0);
          if(!blocks.length&&document.body)text(document.body.innerText,'p');
          return {t:'b',url:location.href,title:title,blocks:blocks,limited:limited,ready:blocks.length>0};
        })()"""
        var pageSent = false
        var extractionRunning = false
        fun extract(attempt: Int = 0) {
            if (request != seq || pageSent || extractionRunning) return
            extractionRunning = true
            web.evaluateJavascript(js) { raw ->
                extractionRunning = false
                if (request != seq || pageSent) return@evaluateJavascript
                val result = runCatching { JSONObject(raw) }.getOrNull()
                if (result == null) {
                    if (attempt < 4) main.postDelayed({ extract(attempt + 1) }, 1400)
                    else error("Не удалось прочитать HTML страницы")
                } else {
                    val textLength = result.optString("text").length
                    val htmlLength = result.optString("html").length
                    val blockCount = result.optJSONArray("blocks")?.length() ?: 0
                    if ((!result.optBoolean("ready") || (result.optString("t") == "h" && textLength < 24)) && attempt < 4) {
                        main.postDelayed({ extract(attempt + 1) }, 1400)
                    } else {
                        pageSent = true
                        if (result.optString("t") == "b") { pageSnapshot = result; sendWindow(0) } else sendChunked(result)
                        log(if (result.optString("t") == "b") "Передано блоков: $blockCount, текста: " + result.optString("text").length + " симв." else "HTML передан Dot Engine: " + (result.optString("title").ifBlank { url }) + " (" + htmlLength + " символов)")
                    }
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) { main.postDelayed({ extract() }, 1600) }
        }
        if (reload) web.loadUrl(url) else main.postDelayed({ extract() }, 100)
        if (reload) main.postDelayed({ extract(4) }, 12000)
    }

    private fun error(s: String) {
        log(s)
        send(JSONObject().put("t", "e").put("m", s))
    }

    override fun onDestroy() {
        imageWorker.shutdownNow()
        if (::web.isInitialized) {
            web.stopLoading()
            web.destroy()
        }
        super.onDestroy()
    }
}
