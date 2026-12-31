package com.faisal.videograbber

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var goButton: Button
    private lateinit var loadingLayout: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var webView: WebView
    private lateinit var detectedTitle: TextView
    private lateinit var videoListView: ListView

    private val videoUrls = mutableListOf<String>()
    private val displayNames = mutableListOf<String>()
    private lateinit var adapter: ArrayAdapter<String>
    private val handler = Handler(Looper.getMainLooper())
    private var allowedHost: String? = null
    private var autoScanCount = 0

    private val blockedAdKeywords = listOf(
        "asiaso.org", "shonabagh", "doubleclick", "googlesyndication",
        "popads", "popcash", "adsterra", "propellerads", "exoclick",
        "juicyads", "trafficjunky", "show-sb.com", "invoke_layer"
    )

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        goButton = findViewById(R.id.goButton)
        loadingLayout = findViewById(R.id.loadingLayout)
        statusText = findViewById(R.id.statusText)
        webView = findViewById(R.id.webView)
        detectedTitle = findViewById(R.id.detectedTitle)
        videoListView = findViewById(R.id.videoListView)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayNames)
        videoListView.adapter = adapter

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                val host = request.url?.host?.lowercase() ?: return false
                if (isBlockedAd(url)) return true
                if (allowedHost == null || allowedHost!!.contains("tinyurl") || allowedHost!!.contains("bit.ly")) {
                    allowedHost = host
                    return false
                }
                return !host.endsWith(allowedHost!!)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                if (isBlockedAd(url)) {
                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (isVideoUrl(url)) {
                    runOnUiThread { addVideoUrl(url) }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                runAutoTriggerScript()
            }
        }

        goButton.setOnClickListener {
            var url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                allowedHost = Uri.parse(url).host?.lowercase()
                videoUrls.clear()
                displayNames.clear()
                adapter.notifyDataSetChanged()
                updateTitle()

                autoScanCount = 0
                loadingLayout.visibility = View.VISIBLE
                statusText.text = "Processing website & finding videos..."
                goButton.isEnabled = false

                webView.loadUrl(url)

                // সর্বোচ্চ ১৫ সেকেন্ড পর প্রসেসিং বন্ধ করে রেজাল্ট দেখাবে
                handler.removeCallbacksAndMessages(null)
                handler.postDelayed({ finishProcessing() }, 15000)
            }
        }

        videoListView.setOnItemClickListener { _, _, position, _ ->
            val videoUrl = videoUrls[position]
            startDownload(videoUrl, "video_${System.currentTimeMillis()}.mp4")
        }
    }

    // ব্যাকগ্রাউন্ডে পেজের সব ভিডিও ও প্লে বাটনে অটো-ক্লিক/প্লে করবে
    private fun runAutoTriggerScript() {
        val js = """
            (function() {
                document.querySelectorAll('video').forEach(v => {
                    v.muted = true;
                    try { v.play(); } catch(e) {}
                });
                document.querySelectorAll('iframe').forEach(f => {
                    if (f.src) {
                        var s = f.src;
                        if (s.indexOf('autoplay=1') === -1) {
                            f.src = s + (s.indexOf('?') === -1 ? '?' : '&') + 'autoplay=1&mute=1';
                        }
                    }
                });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)

        // ৩ সেকেন্ড পরপর আরও ২ বার চেষ্টা করবে
        if (autoScanCount < 2) {
            autoScanCount++
            handler.postDelayed({ runAutoTriggerScript() }, 3000)
        }
    }

    private fun finishProcessing() {
        loadingLayout.visibility = View.GONE
        goButton.isEnabled = true
        if (videoUrls.isEmpty()) {
            Toast.makeText(this, "No videos found. Check the link and try again.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Found ${videoUrls.size} video(s)! Tap to download.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isBlockedAd(url: String): Boolean {
        val lower = url.lowercase()
        return blockedAdKeywords.any { lower.contains(it) }
    }

    private fun isVideoUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("videoplayback") ||
                lower.contains(".mp4") ||
                lower.contains(".m3u8") ||
                lower.contains(".webm")
    }

    private fun addVideoUrl(url: String) {
        val cleanKey = url.substringBefore("&range=").substringBefore("?range=")
        if (videoUrls.none { it.startsWith(cleanKey) }) {
            videoUrls.add(url)
            val type = if (url.contains("m3u8")) "HLS/m3u8" else "MP4/Stream"
            displayNames.add("Video ${videoUrls.size} ($type)  •  Tap to Download")
            adapter.notifyDataSetChanged()
            updateTitle()
            statusText.text = "Found ${videoUrls.size} video(s)... scanning more"
        }
    }

    private fun updateTitle() {
        detectedTitle.text = "Detected Videos (${videoUrls.size})"
    }

    private fun startDownload(url: String, fileName: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("Downloading video...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrEmpty()) {
                    addRequestHeader("Cookie", cookies)
                }
                addRequestHeader("User-Agent", webView.settings.userAgentString)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Download started!", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
