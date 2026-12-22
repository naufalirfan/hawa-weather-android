package com.naufal.hawaweather

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private lateinit var googleSignInClient: GoogleSignInClient
    private var pendingOpenSection: String? = null

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(ApiException::class.java)
            val idToken = account?.idToken
            if (idToken != null) {
                runOnUiThread {
                    web.evaluateJavascript(
                        "window.onNativeGoogleLoginSuccess && window.onNativeGoogleLoginSuccess('$idToken')",
                        null
                    )
                }
            } else {
                runOnUiThread {
                    web.evaluateJavascript(
                        "window.onNativeGoogleLoginError && window.onNativeGoogleLoginError('Gagal mendapatkan ID token dari Google')",
                        null
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("HawaAuth", "Google sign-in exception: ${e.message}")
            val safeMsg = e.message?.replace("'", "\\'")?.replace("\n", " ") ?: "Login dibatalkan"
            runOnUiThread {
                web.evaluateJavascript(
                    "window.onNativeGoogleLoginError && window.onNativeGoogleLoginError('$safeMsg')",
                    null
                )
            }
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val locationGranted = grants[android.Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (locationGranted) {
            if (::web.isInitialized) {
                web.reload()
            }
            HawaWidget.refreshAll(this)
            HawaClockWidget.refreshAll(this)
        }
    }

    fun startNativeGoogleSignIn() {
        // Sign out first so user can choose account or switch account if desired
        googleSignInClient.signOut().addOnCompleteListener {
            val signInIntent = googleSignInClient.signInIntent
            googleSignInLauncher.launch(signInIntent)
        }
    }

    class WebAppInterface(private val activity: MainActivity) {
        @JavascriptInterface
        fun loginWithGoogle() {
            activity.runOnUiThread {
                activity.startNativeGoogleSignIn()
            }
        }

        @JavascriptInterface
        fun isAndroidApp(): Boolean = true

        @JavascriptInterface
        fun canPinWidgets(): Boolean =
            AppWidgetManager.getInstance(activity).isRequestPinAppWidgetSupported

        @JavascriptInterface
        fun pinWeatherWidget(): Boolean = activity.requestPinWidget(HawaWidget::class.java)

        @JavascriptInterface
        fun pinClockWidget(): Boolean = activity.requestPinWidget(HawaClockWidget::class.java)

        @JavascriptInterface
        fun updateActiveLocation(cityName: String, lat: Double, lon: Double) {
            if (cityName.isBlank() || lat.isNaN() || lon.isNaN()) return
            activity.getSharedPreferences(WeatherAlertWorker.PREFS_ALERTS, Context.MODE_PRIVATE)
                .edit()
                .putString(WeatherAlertWorker.KEY_ACTIVE_CITY, cityName.trim())
                .putString(WeatherAlertWorker.KEY_ACTIVE_LAT, lat.toString())
                .putString(WeatherAlertWorker.KEY_ACTIVE_LON, lon.toString())
                .apply()
        }

        @JavascriptInterface
        fun isAlertsEnabled(): Boolean =
            activity.getSharedPreferences(WeatherAlertWorker.PREFS_ALERTS, Context.MODE_PRIVATE)
                .getBoolean(WeatherAlertWorker.KEY_ALERTS_ENABLED, true)

        @JavascriptInterface
        fun setAlertsEnabled(enabled: Boolean) {
            activity.getSharedPreferences(WeatherAlertWorker.PREFS_ALERTS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(WeatherAlertWorker.KEY_ALERTS_ENABLED, enabled)
                .apply()
        }

        @JavascriptInterface
        fun getAlertHour(): Int =
            activity.getSharedPreferences(WeatherAlertWorker.PREFS_ALERTS, Context.MODE_PRIVATE)
                .getInt(WeatherAlertWorker.KEY_MORNING_HOUR, 7)

        @JavascriptInterface
        fun setAlertHour(hour: Int) {
            activity.getSharedPreferences(WeatherAlertWorker.PREFS_ALERTS, Context.MODE_PRIVATE)
                .edit()
                .putInt(WeatherAlertWorker.KEY_MORNING_HOUR, hour.coerceIn(5, 11))
                .apply()
        }

        @JavascriptInterface
        fun shareWeather(text: String): Boolean {
            if (text.isBlank()) return false
            return try {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Prakiraan Cuaca — Hawa Weather")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                val chooser = Intent.createChooser(shareIntent, "Bagikan Cuaca").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(chooser)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String = try {
            val pInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
            pInfo.versionName ?: "1.1.9"
        } catch (_: Exception) {
            "1.1.9"
        }

        @JavascriptInterface
        fun sendFeedbackEmail(category: String, message: String, contact: String): Boolean {
            val version = getAppVersion()
            val subject = "[Hawa Weather v$version] $category"
            val body = buildString {
                appendLine("Kategori: $category")
                if (contact.isNotBlank()) appendLine("Kontak: $contact")
                appendLine("Versi App: $version")
                appendLine("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})")
                appendLine()
                appendLine("Pesan / Masukan:")
                appendLine(message)
            }
            val uri = android.net.Uri.parse(
                "mailto:naufalfaster@gmail.com?subject=${android.net.Uri.encode(subject)}&body=${android.net.Uri.encode(body)}"
            )
            return try {
                val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun requestPinWidget(providerClass: Class<*>): Boolean {
        val mgr = AppWidgetManager.getInstance(this)
        if (!mgr.isRequestPinAppWidgetSupported) return false
        val provider = ComponentName(this, providerClass)
        return mgr.requestPinAppWidget(provider, null, null)
    }

    private fun hasAnyPinnedWidget(): Boolean {
        val mgr = AppWidgetManager.getInstance(this)
        val weatherIds = mgr.getAppWidgetIds(ComponentName(this, HawaWidget::class.java))
        val clockIds = mgr.getAppWidgetIds(ComponentName(this, HawaClockWidget::class.java))
        return weatherIds.isNotEmpty() || clockIds.isNotEmpty()
    }

    private fun buildWidgetPromoBanner(container: FrameLayout): View? {
        val mgr = AppWidgetManager.getInstance(this)
        if (!mgr.isRequestPinAppWidgetSupported || hasAnyPinnedWidget()) return null
        val uiPrefs = getSharedPreferences("hawa_ui_prefs", Context.MODE_PRIVATE)
        if (uiPrefs.getBoolean("widget_banner_dismissed", false)) return null

        val dp = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1B2030"))
                cornerRadius = 16 * dp
                setStroke((1 * dp).toInt(), Color.parseColor("#33FFFFFF"))
            }
            elevation = 8 * dp
        }

        val label = TextView(this).apply {
            text = "🌤️ Pasang Widget Cuaca di layar utama"
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val pinBtn = TextView(this).apply {
            text = "Pasang"
            setTextColor(Color.parseColor("#070A14"))
            textSize = 12.5f
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7DD3FC"))
                cornerRadius = 10 * dp
            }
            setOnClickListener {
                requestPinWidget(HawaClockWidget::class.java)
                uiPrefs.edit().putBoolean("widget_banner_dismissed", true).apply()
                container.removeView(card)
            }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 14f
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener {
                uiPrefs.edit().putBoolean("widget_banner_dismissed", true).apply()
                container.removeView(card)
            }
        }

        card.addView(label)
        card.addView(pinBtn)
        card.addView(closeBtn)

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            setMargins((14 * dp).toInt(), 0, (14 * dp).toInt(), (14 * dp).toInt())
        }
        card.layoutParams = lp
        return card
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingOpenSection = intent?.getStringExtra(WeatherAlertWorker.EXTRA_OPEN_SECTION)

        // Set matching dark status bar color
        window.statusBarColor = Color.parseColor("#070A14")

        // Initialize Native Google Sign-In Client
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.google_web_client_id))
            .requestEmail()
            .requestProfile()
            .build()
        googleSignInClient = GoogleSignIn.getClient(this, gso)

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.allowFileAccessFromFileURLs = true
            settings.allowUniversalAccessFromFileURLs = true
            settings.setGeolocationEnabled(true)
            settings.mediaPlaybackRequiresUserGesture = false
            settings.setSupportMultipleWindows(true)
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT

            // Register native bridge for seamless 1-tap Google Sign-In
            addJavascriptInterface(WebAppInterface(this@MainActivity), "Android")

            // Remove "; wv" marker so Google OAuth does not block or degrade WebView
            val defaultUa = settings.userAgentString
            settings.userAgentString = defaultUa.replace("; wv", "")

            // Accept cookies (required for Google OAuth session & Turso API cookies)
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)
            cookieManager.flush()

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val urlStr = request.url.toString()
                    if (urlStr.startsWith("intent:")) {
                        return try {
                            val intent = Intent.parseUri(urlStr, Intent.URI_INTENT_SCHEME)
                            startActivity(intent)
                            true
                        } catch (e: Exception) {
                            android.util.Log.e("HawaWeb", "Failed to handle intent: ${e.message}")
                            false
                        }
                    }
                    if (urlStr.startsWith("file:///android_asset/") ||
                        urlStr.startsWith("https://accounts.google.com") ||
                        urlStr.contains("naufalputra.my.id") ||
                        urlStr.contains("hawa") ||
                        urlStr.startsWith("https://lh3.googleusercontent.com")) {
                        return false
                    }
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                        true
                    } catch (e: Exception) {
                        false
                    }
                }
                override fun onPageFinished(view: WebView, url: String) {
                    android.util.Log.i("HawaWeb", "PAGE_FINISHED $url")
                    if (pendingOpenSection == "radar") {
                        pendingOpenSection = null
                        view.postDelayed({
                            view.evaluateJavascript(
                                "window.scrollToRadarSection && window.scrollToRadarSection()",
                                null
                            )
                        }, 600)
                    }
                }
                override fun onReceivedError(
                    view: WebView, req: WebResourceRequest,
                    err: WebResourceError,
                ) {
                    android.util.Log.e("HawaWeb", "PAGE_ERROR ${req.url} ${err.description}")
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String,
                    callback: android.webkit.GeolocationPermissions.Callback
                ) {
                    callback.invoke(origin, true, false)
                }

                override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                    android.util.Log.i("HawaWeb", "CONSOLE ${m.messageLevel()} ${m.message()}")
                    return true
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?
                ): Boolean {
                    val popupDialog = android.app.Dialog(this@MainActivity, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
                    val popupWeb = WebView(this@MainActivity).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = settings.userAgentString.replace("; wv", "")
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val urlStr = request.url.toString()
                                if (urlStr.startsWith("https://accounts.google.com") || urlStr.contains("hawa") || urlStr.contains("naufalputra.my.id")) {
                                    return false
                                }
                                return try {
                                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                                    true
                                } catch (e: Exception) {
                                    false
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onCloseWindow(window: WebView?) {
                                popupDialog.dismiss()
                            }
                        }
                    }
                    popupDialog.setContentView(popupWeb)
                    popupDialog.show()
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                    transport?.webView = popupWeb
                    resultMsg?.sendToTarget()
                    return true
                }
            }

            loadUrl("file:///android_asset/index.html")
        }

        // Request location + notification permissions after initial UI renders to reduce first-open friction
        val permissions = mutableListOf(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        web.postDelayed({
            if (!isFinishing && !isDestroyed) {
                locationPermissionLauncher.launch(permissions.toTypedArray())
            }
        }, 1200)

        // Schedule background weather summary & rain alert worker
        WeatherAlertWorker.schedule(this)

        // Wrap WebView in FrameLayout container so WindowInsets (status bar / punch hole / navigation bar)
        // are physically applied to the container, preventing status bar collision with the header
        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#131416"))
            addView(web, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }

        buildWidgetPromoBanner(container)?.let { container.addView(it) }

        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(container)
        ViewCompat.requestApplyInsets(container)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra(WeatherAlertWorker.EXTRA_OPEN_SECTION) == "radar" && ::web.isInitialized) {
            web.post {
                web.evaluateJavascript("window.scrollToRadarSection && window.scrollToRadarSection()", null)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh home screen widgets automatically when app is active
        HawaWidget.refreshAll(this)
        HawaClockWidget.refreshAll(this)
    }
}
