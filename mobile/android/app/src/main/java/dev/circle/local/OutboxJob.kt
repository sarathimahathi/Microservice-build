package dev.circle.local

import android.annotation.SuppressLint
import android.app.job.*
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.webkit.*
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.*
import com.facebook.react.uimanager.ViewManager
import org.json.JSONObject

class OutboxPackage : ReactPackage {
    override fun createNativeModules(context: ReactApplicationContext): List<NativeModule> =
        listOf(OutboxModule(context))
    override fun createViewManagers(context: ReactApplicationContext): List<ViewManager<*, *>> =
        emptyList()
}

class OutboxModule(private val app: ReactApplicationContext) : ReactContextBaseJavaModule(app) {
    override fun getName() = "CircleOutbox"

    @ReactMethod
    fun schedule(uid: String, cancel: Boolean, promise: Promise) {
        try {
            val account = java.util.UUID.fromString(uid).toString()
            require(account == uid)
            val scheduler = app.getSystemService(JobScheduler::class.java)
            val id = 0x43000000 or (account.hashCode() and 0x00ffffff)
            if (cancel) {
                scheduler.cancel(id)
                promise.resolve(true)
                return
            }
            // Only the account selector goes to Android. Keys, tokens and content
            // remain in the WebView's origin-scoped encrypted IndexedDB vault.
            val job = JobInfo.Builder(id, ComponentName(app, OutboxJob::class.java))
                .setExtras(PersistableBundle().apply { putString("account", account) })
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            promise.resolve(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS)
        } catch (e: Exception) {
            promise.reject("OUTBOX_JOB", "Unable to schedule delivery", e)
        }
    }
}

// Use the same WebView profile as the foreground UI. No Activity, login screen,
// remote scripts or JavaScript-to-native interface are needed by the job.
class OutboxJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private val views = mutableMapOf<Int, WebView>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onStartJob(params: JobParameters): Boolean {
        val account = params.extras.getString("account") ?: return false
        val origin = BuildConfig.CIRCLE_ORIGIN
        val page = "$origin/circle-delivery.html"
        val script = "$origin/circle-outbox.js"
        val view = WebView(this)
        views[params.jobId] = view
        fun current() = views[params.jobId] === view
        fun complete(retry: Boolean) {
            if (!current()) return
            dispose(params)
            jobFinished(params, retry)
        }
        fun check() {
            if (!current()) return
            view.evaluateJavascript("window.circleStatus") { state ->
                if (!current()) return@evaluateJavascript
                when (state) {
                    "1" -> complete(false)
                    "2" -> complete(true)
                    "3" -> {
                        android.util.Log.w("CircleOutbox","Delivery bundle unavailable")
                        complete(true)
                    }
                    else -> handler.postAtTime({ check() }, params, android.os.SystemClock.uptimeMillis()+500)
                }
            }
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (url == page && request.isForMainFrame && request.method == "GET") {
                    val html = "<!doctype html><script src=\"$script\"></script>"
                    return WebResourceResponse("text/html","UTF-8",html.byteInputStream())
                }
                if (url == script && request.method == "GET")
                    return WebResourceResponse("application/javascript","UTF-8",assets.open("circle-outbox.js"))
                if (url == "$origin/api/chat/background" && request.method == "POST") return null
                return WebResourceResponse("text/plain","UTF-8",403,"Denied",emptyMap(),null)
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (!current() || url != page) return
                val user = JSONObject.quote(account)
                v.evaluateJavascript("""
                    (() => {
                      if (window.circleStatus !== undefined) return;
                      if (!window.CircleDelivery) { window.circleStatus = 3; return; }
                      window.circleStatus = 0;
                      Promise.resolve().then(() => CircleDelivery.runDelivery($user))
                        .then(() => window.circleStatus = 1, () => window.circleStatus = 2);
                    })()
                """.trimIndent()) { check() }
            }
        }
        handler.postAtTime({ complete(true) }, params, android.os.SystemClock.uptimeMillis()+120000)
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val diagnostic = message.message()
                if (diagnostic.matches(Regex("Delivery stage [a-z]+ [A-Za-z0-9_]+")))
                    android.util.Log.w("CircleOutbox", diagnostic)
                return true
            }
        }
        view.loadUrl(page)
        return true
    }

    private fun dispose(params: JobParameters) {
        handler.removeCallbacksAndMessages(params)
        views.remove(params.jobId)?.destroy()
    }

    override fun onStopJob(params: JobParameters): Boolean {
        dispose(params)
        return true
    }
}
