package com.faisal.videograbber

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var goButton: Button
    private lateinit var webView: WebView
    private lateinit var detectedTitle: TextView
    private lateinit var videoListView: ListView

    private val videoUrls = mutableListOf<String>()
    private val displayNames = mutableListOf<String>()
    private lateinit var adapter: ArrayAdapter<String>

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        goButton = findViewById(R.id.goButton)
        webView = findViewById(R.id.webView)
        detectedTitle = findViewById(R.id.detectedTitle)
        videoListView = findViewById(R.id.videoListView)

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayNames)
        videoListView.adapter = adapter

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                if (isVideoUrl(url)) {
                    runOnUiThread { addVideoUrl(url) }
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        goButton.setOnClickListener {
            var url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    url = "https://$url"
                }
                videoUrls.clear()
                displayNames.clear()
                adapter.notifyDataSetChanged()
                updateTitle()
                webView.loadUrl(url)
            }
        }

        videoListView.setOnItemClickListener { _, _, position, _ ->
            val videoUrl = videoUrls[position]
            startDownload(videoUrl, "video_${System.currentTimeMillis()}.mp4")
        }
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
            displayNames.add("Video ${videoUrls.size} ($type)")
            adapter.notifyDataSetChanged()
            updateTitle()
        }
    }

    private fun updateTitle() {
        detectedTitle.text = "Detected Videos (${videoUrls.size}) - Tap to Download:"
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
