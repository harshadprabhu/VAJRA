package com.vajra.agent

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shows the digital copy of a diagram: drawn with Mermaid (bundled, works offline),
 * with the code editable underneath. Save writes SVG + Mermaid to Downloads/Vajra;
 * Share sends a PNG.
 */
class DiagramActivity : Activity() {

    companion object {
        const val EXTRA_CODE = "code"
    }

    private lateinit var web: WebView
    private lateinit var codeBox: EditText
    private var lastSvg: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Digital copy"
        val pad = (12 * resources.displayMetrics.density).toInt()

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            setBackgroundColor(Color.WHITE)
            addJavascriptInterface(Bridge(), "Vajra")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) = render()
            }
        }
        codeBox = EditText(this).apply {
            setText(intent.getStringExtra(EXTRA_CODE) ?: "flowchart TD\n  A[Start] --> B[End]")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 13f
            minLines = 6
            maxLines = 10
        }
        fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val w = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(button("Redraw") { render() }, w)
        row.addView(button("Save") { save() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(button("Share") { share() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(codeBox)
            addView(row)
        }
        setContentView(root)
        web.loadUrl("file:///android_asset/diagram.html")
    }

    private fun render() {
        // JSONObject.quote makes the code a safe JavaScript string literal.
        web.evaluateJavascript("render(${JSONObject.quote(codeBox.text.toString())})", null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun onRendered(svg: String) { lastSvg = svg }

        @JavascriptInterface
        fun onError(message: String) {
            lastSvg = null
            LogBus.log("Diagram didn't draw: $message")
        }
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    private fun save() {
        val svg = lastSvg
        if (svg == null) { toast("Fix the diagram first, then save"); return }
        val name = "vajra-diagram-${stamp()}"
        val ok = writeDownload("$name.svg", "image/svg+xml", svg.toByteArray()) &&
            writeDownload("$name.mmd", "text/plain", codeBox.text.toString().toByteArray())
        toast(if (ok) "Saved to Downloads/Vajra" else "Couldn't save")
    }

    private fun writeDownload(fileName: String, mime: String, bytes: ByteArray): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Vajra")
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
        return true
    }

    private fun share() {
        if (lastSvg == null) { toast("Fix the diagram first, then share"); return }
        val width = web.width.coerceAtLeast(1)
        val height = (web.contentHeight * resources.displayMetrics.density).toInt().coerceIn(1, 8000)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Color.WHITE); web.draw(this) }
        val f = File(cacheDir, "vajra-diagram-${stamp()}.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                "Share diagram"
            )
        )
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
