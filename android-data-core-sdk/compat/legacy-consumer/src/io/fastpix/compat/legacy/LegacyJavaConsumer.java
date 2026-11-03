package io.fastpix.compat.legacy;

import io.fastpix.data.domain.SDKConfiguration;
import io.fastpix.data.domain.listeners.PlayerListener;
import io.fastpix.data.domain.model.BandwidthModel;
import io.fastpix.data.domain.model.CustomDataDetails;
import io.fastpix.data.domain.model.ErrorModel;
import io.fastpix.data.domain.model.PlayerDataDetails;
import io.fastpix.data.domain.model.VideoDataDetails;

/**
 * A Java integration written against SDK 1.3.1 and compiled against 1.3.1 only.
 * Java cannot use Kotlin default arguments, so it calls the full constructors.
 */
public final class LegacyJavaConsumer {

    private LegacyJavaConsumer() {}

    public static String run() {
        LegacyJavaListener listener = new LegacyJavaListener();
        VideoDataDetails video = new VideoDataDetails("video-1", "Title", null, null, null, "series",
                null, null, null, null, null, null, null, null, null);
        CustomDataDetails custom = new CustomDataDetails("c1", null, null, null, null, null, null, null, null, null);
        SDKConfiguration config = new SDKConfiguration(new PlayerDataDetails("player", "1.0"), "ws",
                null, video, listener, true, custom);
        ErrorModel error = new ErrorModel("1", "message");
        error.setErrorMessage("changed");
        BandwidthModel bandwidth = new BandwidthModel("r1", null, null, null, null, null, null, null,
                null, null, null, null);
        return config.getWorkspaceId() + "," + config.getEnableLogging() + "," + video.getVideoSeries() + ","
                + error.getErrorMessage() + "," + bandwidth.getRequestId() + "," + (config.getPlayerListener() == listener);
    }

    /** The 24 PlayerListener methods of SDK 1.3.1, and nothing else */
    public static final class LegacyJavaListener implements PlayerListener {
        @Override public Integer playerHeight() { return 720; }
        @Override public Integer playerWidth() { return 1280; }
        @Override public Integer videoSourceWidth() { return 1920; }
        @Override public Integer videoSourceHeight() { return 1080; }
        @Override public Integer playHeadTime() { return 0; }
        @Override public String mimeType() { return "application/x-mpegURL"; }
        @Override public Integer sourceFps() { return 24; }
        @Override public String sourceAdvertisedBitrate() { return "1500000"; }
        @Override public Integer sourceAdvertiseFrameRate() { return 24; }
        @Override public Integer sourceDuration() { return 60000; }
        @Override public Boolean isPause() { return false; }
        @Override public Boolean isAutoPlay() { return false; }
        @Override public Boolean preLoad() { return false; }
        @Override public Boolean isBuffering() { return false; }
        @Override public String playerCodec() { return null; }
        @Override public String sourceHostName() { return "stream.example.com"; }
        @Override public Boolean isLive() { return false; }
        @Override public String sourceUrl() { return "https://stream.example.com/a.m3u8"; }
        @Override public Boolean isFullScreen() { return false; }
        @Override public BandwidthModel getBandWidthData() { return new BandwidthModel(); }
        @Override public ErrorModel getPlayerError() { return new ErrorModel(); }
        @Override public String getVideoCodec() { return "avc1.64001f"; }
        @Override public String getSoftwareName() { return "legacy"; }
        @Override public String getSoftwareVersion() { return "1.3.1"; }
    }
}
