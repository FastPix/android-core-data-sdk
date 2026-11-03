package io.fastpix.data.compat;

import static org.junit.Assert.assertNull;

import io.fastpix.data.domain.listeners.PlayerListener;
import io.fastpix.data.domain.model.BandwidthModel;
import io.fastpix.data.domain.model.ErrorModel;

import org.junit.Test;

/**
 * A Java integration that implements only the original PlayerListener methods.
 * It must keep compiling as new methods with defaults are added.
 */
public class JavaPlayerListenerCompatTest {

    static class LegacyJavaListener implements PlayerListener {
        @Override public Integer playerHeight() { return null; }
        @Override public Integer playerWidth() { return null; }
        @Override public Integer videoSourceWidth() { return null; }
        @Override public Integer videoSourceHeight() { return null; }
        @Override public Integer playHeadTime() { return null; }
        @Override public String mimeType() { return null; }
        @Override public Integer sourceFps() { return null; }
        @Override public String sourceAdvertisedBitrate() { return null; }
        @Override public Integer sourceAdvertiseFrameRate() { return null; }
        @Override public Integer sourceDuration() { return null; }
        @Override public Boolean isPause() { return null; }
        @Override public Boolean isAutoPlay() { return null; }
        @Override public Boolean preLoad() { return null; }
        @Override public Boolean isBuffering() { return null; }
        @Override public String playerCodec() { return null; }
        @Override public String sourceHostName() { return null; }
        @Override public Boolean isLive() { return null; }
        @Override public String sourceUrl() { return null; }
        @Override public Boolean isFullScreen() { return null; }
        @Override public BandwidthModel getBandWidthData() { return new BandwidthModel(); }
        @Override public ErrorModel getPlayerError() { return new ErrorModel(); }
        @Override public String getVideoCodec() { return null; }
        @Override public String getSoftwareName() { return null; }
        @Override public String getSoftwareVersion() { return null; }
    }

    @Test
    public void newMethodsHaveDefaultsForJavaImplementers() {
        PlayerListener listener = new LegacyJavaListener();
        assertNull(listener.isMuted());
        assertNull(listener.volumeLevel());
        assertNull(listener.audioCodec());
        assertNull(listener.currentAd());
    }
}
