package io.fastpix.app.ui.main

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import io.fastpix.app.databinding.ActivityVideoListScreenBinding
import java.util.UUID

class VideoListScreen : AppCompatActivity() {
    private val binding: ActivityVideoListScreenBinding by lazy { ActivityVideoListScreenBinding.inflate(layoutInflater) }
    private val videoAdapter by lazy {
        VideoAdapter()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        actionBar?.hide()
        supportActionBar?.hide()
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        videoAdapter.passDataToAdapter(dummyData)
        binding.recyclerView.adapter = videoAdapter
        bindPlaybackOptions()

        videoAdapter.onVideoClick = click@{ video ->
            if (video?.id == CUSTOM_ADS_ENTRY_ID) {
                startActivity(Intent(this, AdBuilderActivity::class.java))
                return@click
            }
            val intent = Intent(this, VideoPlayerActivity::class.java)
            intent.putExtra("video_model", video)
            val index = dummyData.filter { it.id != CUSTOM_ADS_ENTRY_ID }.indexOfFirst { it.id == video?.id }
            intent.putExtra("current_index", if (index >= 0) index else 0)
            intent.putParcelableArrayListExtra("video_list", ArrayList(dummyData.filter { it.id != CUSTOM_ADS_ENTRY_ID }))
            startActivity(intent)
        }
    }

    /** Saved as they change; the player applies them to every view it starts */
    private fun bindPlaybackOptions() {
        val options = PlaybackTestOptions(this)
        binding.autoPlaySwitch.isChecked = options.autoPlay
        binding.startMutedSwitch.isChecked = options.startMuted
        binding.loopSwitch.isChecked = options.loop
        binding.controlsSwitch.isChecked = options.controlsOn
        binding.autoPlaySwitch.setOnCheckedChangeListener { _, checked -> options.autoPlay = checked }
        binding.startMutedSwitch.setOnCheckedChangeListener { _, checked -> options.startMuted = checked }
        binding.loopSwitch.setOnCheckedChangeListener { _, checked -> options.loop = checked }
        binding.controlsSwitch.setOnCheckedChangeListener { _, checked -> options.controlsOn = checked }
    }

    companion object {
        val viewerId = UUID.randomUUID().toString()
    }
}