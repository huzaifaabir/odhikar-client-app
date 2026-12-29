package news.odhikar.client

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ContextMenu
import android.content.ClipboardManager
import android.content.ClipData
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.app.Activity
import android.content.ContentValues
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var offlinePanel: LinearLayout
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val site = "https://odhikar.news/"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep the Android status-bar safe area white while the app is open.
        // The splash artwork remains a separate gradient view below the status bar.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(true)
        }
        window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            window.attributes = attrs
        }
        val root = FrameLayout(this)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.mediaPlaybackRequiresUserGesture = true
            addJavascriptInterface(DownloadBridge(), "OdhikarDownload")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    val scheme = uri.scheme ?: return false
                    if (scheme == "http" || scheme == "https") {
                        if (uri.host == "odhikar.news" || uri.host?.endsWith(".odhikar.news") == true) return false
                        openExternal(uri)
                        return true
                    }
                    openExternal(uri)
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) { super.onPageFinished(view, url); installDownloadHandler() }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && !isOnline()) showOffline()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    this@MainActivity.progress.progress = newProgress
                    this@MainActivity.progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = callback
                    return try {
                        startActivityForResult(params.createIntent(), FILE_REQUEST)
                        true
                    } catch (_: ActivityNotFoundException) {
                        fileCallback = null
                        false
                    }
                }
            }
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                if (url.startsWith("blob:") || url.startsWith("data:")) evaluateJavascript("window.__odhikarDownloadUrl && window.__odhikarDownloadUrl(" + org.json.JSONObject.quote(url) + ");", null)
                else enqueueDownload(url, userAgent, contentDisposition, mimeType)
            })
        }

        registerForContextMenu(webView)

        offlinePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(32, 32, 32, 32)
            addView(TextView(this@MainActivity).apply {
                text = "ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না।"
                textSize = 17f
                gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = "আবার চেষ্টা করুন"
                textSize = 16f
                gravity = Gravity.CENTER
                setPadding(24, 24, 24, 24)
                setOnClickListener { loadHome() }
            })
        }

        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(progress, FrameLayout.LayoutParams(-1, 4, Gravity.TOP))
        root.addView(offlinePanel, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        showSplash(root)

        if (savedInstanceState != null) webView.restoreState(savedInstanceState) else loadHome()
    }


    override fun onCreateContextMenu(menu: ContextMenu, v: View, menuInfo: ContextMenu.ContextMenuInfo?) {
        super.onCreateContextMenu(menu, v, menuInfo)
        if (v !== webView) return
        val hit = webView.hitTestResult ?: return
        val imageUrl = hit.extra?.takeIf { it.isNotBlank() } ?: return
        if (hit.type != WebView.HitTestResult.IMAGE_TYPE &&
            hit.type != WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) return

        menu.setHeaderTitle("ছবি")
        menu.add("ছবি ডাউনলোড করুন").setOnMenuItemClickListener {
            if (imageUrl.startsWith("blob:") || imageUrl.startsWith("data:")) {
                webView.evaluateJavascript(
                    "window.__odhikarDownloadUrl && window.__odhikarDownloadUrl(" +
                        org.json.JSONObject.quote(imageUrl) + ");", null
                )
            } else {
                enqueueDownload(imageUrl, webView.settings.userAgentString, null, "image/*")
            }
            true
        }
        menu.add("ছবির লিংক কপি করুন").setOnMenuItemClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("ছবির লিংক", imageUrl))
            Toast.makeText(this, "ছবির লিংক কপি হয়েছে", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showSplash(root: FrameLayout) {
        // Keep system bars white at all times; the splash gradient stays inside app content.
        window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val splash = FrameLayout(this).apply { background = getDrawable(R.drawable.splash_gradient) }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.splash_logo_asset)
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = 0f; scaleX = 0.72f; scaleY = 0.72f
        }
        splash.addView(logo, FrameLayout.LayoutParams(dp(270), dp(191), Gravity.CENTER))
        root.addView(splash, FrameLayout.LayoutParams(-1, -1))
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(650).setInterpolator(AccelerateDecelerateInterpolator()).start()
        Handler(Looper.getMainLooper()).postDelayed({
            splash.animate().alpha(0f).setDuration(350).withEndAction {
                root.removeView(splash)
                // Re-assert white system bars after the splash view is removed.
                window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
                window.statusBarColor = Color.WHITE
                window.navigationBarColor = Color.WHITE
                window.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }.start()
        }, 1250)
    }

    private fun installDownloadHandler() {
        val js = """(function(){if(window.__odhikarDownloadInstalled)return;window.__odhikarDownloadInstalled=true;
        function save(b,n){var r=new FileReader();r.onloadend=function(){OdhikarDownload.saveDataUrl(r.result,n||'odhikar-photocard.png');};r.readAsDataURL(b);}
        window.__odhikarDownloadUrl=function(u){if(u.indexOf('data:')===0){OdhikarDownload.saveDataUrl(u,'odhikar-download.png');return;}
        fetch(u).then(function(x){return x.blob();}).then(function(b){save(b,'odhikar-photocard.png');}).catch(function(){});};
        document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a[download]');if(!a)return;
        var u=a.href||'';if(u.indexOf('blob:')===0||u.indexOf('data:')===0){e.preventDefault();e.stopPropagation();window.__odhikarDownloadUrl(u);}},true);})();"""
        webView.evaluateJavascript(js, null)
    }

    inner class DownloadBridge {
        @JavascriptInterface fun saveDataUrl(dataUrl: String, suggestedName: String) {
            Thread {
                try {
                    val i = dataUrl.indexOf(','); require(i >= 0)
                    val bytes = Base64.decode(dataUrl.substring(i + 1), Base64.DEFAULT)
                    val name = suggestedName.replace(Regex("[^a-zA-Z0-9._-]"), "_").let { if (it.contains('.')) it else "$it.png" }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, name)
                            put(MediaStore.Downloads.MIME_TYPE, if (dataUrl.startsWith("data:image/jpeg")) "image/jpeg" else "image/png")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("create failed")
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("write failed")
                        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                    } else {
                        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                        FileOutputStream(File(dir, name)).use { it.write(bytes) }
                    }
                    runOnUiThread { Toast.makeText(this@MainActivity, "ডাউনলোড সম্পন্ন হয়েছে", Toast.LENGTH_LONG).show() }
                } catch (_: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "ডাউনলোড করা যায়নি। আবার চেষ্টা করুন।", Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }

    @Deprecated("Back navigation compatibility")
    override fun onBackPressed() {
        if (::offlinePanel.isInitialized && offlinePanel.visibility == View.VISIBLE) {
            offlinePanel.visibility = View.GONE
        } else if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun loadHome() {
        offlinePanel.visibility = View.GONE
        if (isOnline()) webView.loadUrl(site) else showOffline()
    }

    private fun showOffline() {
        offlinePanel.visibility = View.VISIBLE
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun enqueueDownload(url: String, userAgent: String?, disposition: String?, mime: String?) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
            val cookies = CookieManager.getInstance().getCookie(url)
            if (!cookies.isNullOrEmpty()) request.addRequestHeader("Cookie", cookies)
            if (!userAgent.isNullOrEmpty()) request.addRequestHeader("User-Agent", userAgent)
            request.addRequestHeader("Referer", site)
            val name = URLUtil.guessFileName(url, disposition, mime)
            request.setTitle(name)
            request.setDescription("Odhikar News থেকে ডাউনলোড হচ্ছে")
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(this, "ডাউনলোড শুরু হয়েছে — Downloads ফোল্ডার দেখুন", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, "ডাউনলোড করা যায়নি। আবার চেষ্টা করুন।", Toast.LENGTH_LONG).show()
        }
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "এই লিংক খোলার অ্যাপ পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Activity result compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_REQUEST) {
            val result = if (resultCode == RESULT_OK) WebChromeClient.FileChooserParams.parseResult(resultCode, data) else null
            fileCallback?.onReceiveValue(result)
            fileCallback = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    companion object { private const val FILE_REQUEST = 7104 }
}
