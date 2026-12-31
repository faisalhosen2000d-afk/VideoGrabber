package com.faisal.videograbber

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayInputStream

data class VideoItem(
    val url: String,
    val title: String,
    val type: String,
    val pageReferer: String,
    var downloadId: Long = -1L,
    var progress: Int = 0,
    var statusText: String = "Ready to download",
    var isDownloading: Boolean = false,
    var isCompleted: Boolean = false,
    var localUri: Uri? = null
)

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var pasteButton: Button
    private lateinit var goButton: Button
    private lateinit var pageProgressBar: ProgressBar
    private lateinit var webView: WebView
    private lateinit var detectedTitle: TextView
    private lateinit var clearButton: TextView
    private lateinit var videoListView: ListView

    private val videoItems = mutableListOf<VideoItem>()
    private lateinit var adapter: VideoAdapter
    private val handler = Handler(Looper.getMainLooper())
    private var allowedHost: String? = null
    private var currentPageUrl: String = ""

    private val blockedAdKeywords = listOf(
        "asiaso.org", "shonabagh", "doubleclick", "googlesyndication",
        "popads", "popcash", "adsterra", "propellerads", "exoclick",
        "juicyads", "trafficjunky", "show-sb.com", "invoke_layer",
        "adservice", "adsystem", "banner", "popunder", "clickunder"
    )

    private val progressRunnable = object : Runnable {
        override fun run() {
            updateDownloadProgress()
            handler.postDelayed(this, 800)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        pasteButton = findViewById(R.id.pasteButton)
        goButton = findViewById(R.id.goButton)
        pageProgressBar = findViewById(R.id.pageProgressBar)
        webView = findViewById(R.id.webView)
        detectedTitle = findViewById(R.id.detectedTitle)
        clearButton = findViewById(R.id.clearButton)
        videoListView = findViewById(R.id.videoListView)

        adapter = VideoAdapter()
        videoListView.adapter = adapter

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                pageProgressBar.progress = newProgress
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                val host = request.url?.host?.lowercase() ?: return false

                if (isBlockedAd(url)) {
                    Toast.makeText(this@MainActivity, "Blocked ad popup", Toast.LENGTH_SHORT).show()
                    return true
                }

                if (allowedHost == null || allowedHost!!.contains("tinyurl") || allowedHost!!.contains("bit.ly")) {
                    allowedHost = host
                    return false
                }

                if (!host.endsWith(allowedHost!!)) {
                    Toast.makeText(this@MainActivity, "Blocked redirect: $host", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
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
                currentPageUrl = url ?: currentPageUrl
                runAutoDetectScript()
            }
        }

        pasteButton.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (!clipText.isNullOrEmpty()) {
                urlInput.setText(clipText)
            }
        }

        goButton.setOnClickListener {
            var url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                allowedHost = Uri.parse(url).host?.lowercase()
                currentPageUrl = url
                videoItems.clear()
                adapter.notifyDataSetChanged()
                updateTitle()
                webView.loadUrl(url)
            }
        }

        clearButton.setOnClickListener {
            videoItems.clear()
            adapter.notifyDataSetChanged()
            updateTitle()
        }

        handler.post(progressRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun runAutoDetectScript() {
        val js = """
            (function() {
                document.querySelectorAll('video').forEach(v => {
                    v.muted = true;
                    try { v.play(); } catch(e) {}
                });
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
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
        if (videoItems.none { it.url.startsWith(cleanKey) }) {
            val type = if (url.contains("m3u8")) "HLS/m3u8" else "MP4/Stream"
            val item = VideoItem(
                url = url,
                title = "Video ${videoItems.size + 1}",
                type = type,
                pageReferer = currentPageUrl,
                statusText = "$type • Ready to download"
            )
            videoItems.add(item)
            adapter.notifyDataSetChanged()
            updateTitle()
        }
    }

    private fun updateTitle() {
        detectedTitle.text = "Detected Videos (${videoItems.size})"
    }

    private fun startDownload(item: VideoItem) {
        try {
            val ext = if (item.url.contains("m3u8")) "m3u8" else "mp4"
            val fileName = "VideoGrabber_${System.currentTimeMillis()}.$ext"
            val request = DownloadManager.Request(Uri.parse(item.url)).apply {
                setTitle(fileName)
                setDescription("Downloading via VideoGrabber...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

                val cookies = CookieManager.getInstance().getCookie(item.url)
                if (!cookies.isNullOrEmpty()) {
                    addRequestHeader("Cookie", cookies)
                }
                if (item.pageReferer.isNotEmpty()) {
                    addRequestHeader("Referer", item.pageReferer)
                }
                addRequestHeader("User-Agent", webView.settings.userAgentString)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            item.downloadId = dm.enqueue(request)
            item.isDownloading = true
            item.isCompleted = false
            item.progress = 0
            item.statusText = "Starting download..."
            adapter.notifyDataSetChanged()
        } catch (e: Exception) {
            item.statusText = "Error: ${e.message}"
            adapter.notifyDataSetChanged()
        }
    }

    private fun updateDownloadProgress() {
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var changed = false

        for (item in videoItems) {
            if (item.downloadId != -1L && !item.isCompleted) {
                val query = DownloadManager.Query().setFilterById(item.downloadId)
                val cursor: Cursor? = dm.query(query)
                if (cursor != null && cursor.moveToFirst()) {
                    val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val dlIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    val uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)

                    val status = if (statusIdx >= 0) cursor.getInt(statusIdx) else -1
                    val downloaded = if (dlIdx >= 0) cursor.getLong(dlIdx) else 0L
                    val total = if (totalIdx >= 0) cursor.getLong(totalIdx) else -1L

                    val dlMb = String.format("%.1f", downloaded / (1024.0 * 1024.0))

                    when (status) {
                        DownloadManager.STATUS_RUNNING -> {
                            item.isDownloading = true
                            if (total > 0) {
                                item.progress = ((downloaded * 100L) / total).toInt()
                                val totalMb = String.format("%.1f", total / (1024.0 * 1024.0))
                                item.statusText = "Downloading ${item.progress}% ($dlMb / $totalMb MB)"
                            } else {
                                item.statusText = "Downloading... $dlMb MB"
                            }
                            changed = true
                        }
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            item.isDownloading = false
                            item.isCompleted = true
                            item.progress = 100
                            item.statusText = "Completed ($dlMb MB) • Saved in Downloads"
                            if (uriIdx >= 0) {
                                val u = cursor.getString(uriIdx)
                                if (!u.isNullOrEmpty()) item.localUri = Uri.parse(u)
                            }
                            changed = true
                        }
                        DownloadManager.STATUS_FAILED -> {
                            item.isDownloading = false
                            item.statusText = "Download failed. Tap to retry."
                            item.downloadId = -1L
                            changed = true
                        }
                    }
                    cursor.close()
                }
            }
        }
        if (changed) adapter.notifyDataSetChanged()
    }

    private fun openVideo(item: VideoItem) {
        val uri = item.localUri ?: return
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Saved in Downloads folder", Toast.LENGTH_SHORT).show()
        }
    }

    inner class VideoAdapter : BaseAdapter() {
        override fun getCount(): Int = videoItems.size
        override fun getItem(position: Int): Any = videoItems[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@MainActivity)
                .inflate(R.layout.item_video, parent, false)

            val item = videoItems[position]
            val title = view.findViewById<TextView>(R.id.videoTitle)
            val meta = view.findViewById<TextView>(R.id.videoMeta)
            val btn = view.findViewById<Button>(R.id.actionButton)
            val progressBar = view.findViewById<ProgressBar>(R.id.downloadProgress)

            title.text = item.title
            meta.text = item.statusText

            when {
                item.isCompleted -> {
                    btn.text = "Play"
                    btn.isEnabled = true
                    btn.setBackgroundColor(android.graphics.Color.parseColor("#2563EB"))
                    progressBar.visibility = View.GONE
                    btn.setOnClickListener { openVideo(item) }
                }
                item.isDownloading -> {
                    btn.text = "${item.progress}%"
                    btn.isEnabled = false
                    btn.setBackgroundColor(android.graphics.Color.parseColor("#475569"))
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = item.progress
                }
                else -> {
                    btn.text = "Download"
                    btn.isEnabled = true
                    btn.setBackgroundColor(android.graphics.Color.parseColor("#10B981"))
                    progressBar.visibility = View.GONE
                    btn.setOnClickListener { startDownload(item) }
                }
            }
            return view
        }
    }
}
