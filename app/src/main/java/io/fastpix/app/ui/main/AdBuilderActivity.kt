package io.fastpix.app.ui.main

import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * QA's ad setup for HLS interstitials: any number of breaks, each a preroll, a midroll at a chosen
 * time or a postroll, named by one ad stream URL (X-ASSET-URI) or an asset list URL (X-ASSET-LIST).
 * Play writes the playlist and opens it in the player; the setup is kept for the next run
 */
class AdBuilderActivity : AppCompatActivity() {

    private lateinit var breaksContainer: LinearLayout
    private val rows = mutableListOf<BreakRow>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Custom ads"
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        content.addView(text(
            "Content: Apple's interstitial sample, ${CustomAds.CONTENT_DURATION_SEC.toInt()}s. " +
                "Breaks at the same position and time play back to back as one pod. " +
                "Play limit is optional: the break stops after that many seconds; without it the ads play in full. " +
                "It applies to ad stream URLs only; asset lists play in full (needs Media3 1.12). " +
                "Skip after is optional: a Skip button appears that many seconds into each ad of the break (5 s if empty), and skips that ad; the break goes on with its next ad. " +
                "Asset list: give its URL (.json), or one ad stream URL (.m3u8) per line and the app makes the list, " +
                "reading each stream's length; its ads then skip after the break's Skip after time. " +
                "Asset list with one ad: ${CustomAds.ONE_AD_ASSET_LIST}",
        ))
        breaksContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(breaksContainer)
        content.addView(button("+ Add break") { addRow(CustomAdBreak(BreakPosition.MIDROLL, 30.0, AdSource.ASSET_URI, "")) })
        content.addView(button("Reset to defaults") { showBreaks(CustomAds.DEFAULT_BREAKS) })
        content.addView(button("Play") { play() })
        val scroll = ScrollView(this).apply { addView(content) }
        setContentView(scroll)
        keepClearOfSystemBars(scroll)
        showBreaks(CustomAds.load(this))
    }

    /**
     * The app targets SDK 36, so from Android 15 the window is drawn edge to edge: without this the
     * setup starts under the status bar and the action bar covers its first lines
     */
    private fun keepClearOfSystemBars(scroll: ScrollView) {
        // The insets passed to the content already include the action bar below the status bar
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    override fun onPause() {
        super.onPause()
        CustomAds.save(this, rows.map { it.read() })
    }

    private fun showBreaks(breaks: List<CustomAdBreak>) {
        rows.clear()
        breaksContainer.removeAllViews()
        breaks.forEach(::addRow)
    }

    private fun addRow(adBreak: CustomAdBreak) {
        val row = BreakRow(adBreak)
        rows += row
        breaksContainer.addView(row.view)
        renumber()
    }

    private fun removeRow(row: BreakRow) {
        rows -= row
        breaksContainer.removeView(row.view)
        renumber()
    }

    private fun renumber() = rows.forEachIndexed { index, row -> row.title.text = "Break ${index + 1}" }

    private fun play() {
        val breaks = rows.map { it.read() }
        CustomAds.validate(breaks)?.let {
            AlertDialog.Builder(this).setTitle("Can't play this setup").setMessage(it).setPositiveButton("OK", null).show()
            return
        }
        CustomAds.save(this, breaks)
        val streams = CustomAds.streamsToMeasure(breaks)
        if (streams.isEmpty()) {
            open(CustomAds.writePlaylist(this, breaks))
            return
        }
        // An asset list must give each ad's length: read from the streams' playlists, off the main thread
        val progress = AlertDialog.Builder(this).setMessage("Reading the ad streams' lengths…").setCancelable(false).show()
        Thread {
            val seconds = mutableMapOf<String, Double>()
            val failure = streams.firstNotNullOfOrNull { url ->
                try {
                    seconds[url] = HlsDuration.fetch(this, url)
                    null
                } catch (e: Exception) {
                    "Couldn't read the length of\n$url\n\n${e.message ?: e.javaClass.simpleName}"
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                progress.dismiss()
                if (failure != null) {
                    AlertDialog.Builder(this).setTitle("Can't play this setup").setMessage(failure).setPositiveButton("OK", null).show()
                } else {
                    open(CustomAds.writePlaylist(this, breaks, seconds))
                }
            }
        }.start()
    }

    private fun open(uri: Uri) {
        val video = DummyData(CustomAds.VIDEO_ID, uri.toString(), title = "Custom ads", hasAds = true)
        startActivity(
            Intent(this, VideoPlayerActivity::class.java)
                .putExtra("video_model", video)
                .putExtra("current_index", 0)
                .putParcelableArrayListExtra("video_list", arrayListOf(video)),
        )
    }

    /** One break's fields */
    private inner class BreakRow(adBreak: CustomAdBreak) {
        val title = TextView(this@AdBuilderActivity).apply {
            setTypeface(typeface, Typeface.BOLD)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        private val position = spinner(BreakPosition.entries.map { it.label }, adBreak.position.ordinal)
        private val start = field("Starts at (seconds)", adBreak.startSec.takeIf { it > 0 }?.let(::plain), decimal = true)
        private val source = spinner(AdSource.entries.map { it.label }, adBreak.source.ordinal)
        private val url = field("URL", adBreak.url, decimal = false)
        private val duration = field("Play limit in seconds (optional)", adBreak.durationSec?.let(::plain), decimal = true)
        private val skipAfter = field("Skip after, in seconds (optional)", adBreak.skipAfterSec?.let(::plain), decimal = true)
        private val startGroup = labeled("Starts at (seconds into the content)", start)

        val view = LinearLayout(this@AdBuilderActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(8))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title)
                addView(Button(context).apply {
                    text = "Remove"
                    setOnClickListener { removeRow(this@BreakRow) }
                })
            })
            addView(labeled("Position", position))
            addView(startGroup)
            addView(labeled("Source", source))
            addView(labeled("URL (ad stream: .m3u8; asset list: .json, or .m3u8 URLs separated by commas)", url))
            addView(labeled("Play limit in seconds (optional). Ad stream URLs only; asset lists need Media3 1.12", duration))
            addView(labeled("Skip button after, in seconds (optional; 0 = skippable at once). Empty = after 5 s, the app's default", skipAfter))
        }

        init {
            position.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, index: Int, id: Long) {
                    startGroup.visibility = if (BreakPosition.entries[index] == BreakPosition.MIDROLL) View.VISIBLE else View.GONE
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        fun read() = CustomAdBreak(
            position = BreakPosition.entries[position.selectedItemPosition],
            startSec = start.text.toString().toDoubleOrNull() ?: 0.0,
            source = AdSource.entries[source.selectedItemPosition],
            url = url.text.toString().trim(),
            durationSec = duration.text.toString().toDoubleOrNull(),
            skipAfterSec = skipAfter.text.toString().toDoubleOrNull(),
        )
    }

    private fun spinner(labels: List<String>, selected: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, labels)
        setSelection(selected)
    }

    private fun field(hint: String, value: String?, decimal: Boolean) = EditText(this).apply {
        this.hint = hint
        setText(value.orEmpty())
        inputType = if (decimal) {
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        if (!decimal) isSingleLine = false
    }

    private fun text(value: String) = TextView(this).apply { text = value }

    /** A field with its name above it, so it stays readable once filled */
    private fun labeled(label: String, field: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(8), 0, 0)
        addView(TextView(context).apply {
            text = label
            textSize = 12f
        })
        addView(field)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun plain(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
