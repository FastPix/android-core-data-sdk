package io.fastpix.app.ui.main

import android.os.Parcelable
import kotlinx.parcelize.Parcelize


/** Apple's HLS interstitials sample: a preroll, a two-ad pod at 0:25 and a midroll at 0:55 */
const val VIDEO_WITH_ADS_URL =
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/interstitial-sample/mvp_interstitial_sample.m3u8"

/** The same content with a preroll and a midroll at 0:20 that both fail to load (HTTP 404) */
const val VIDEO_WITH_BROKEN_ADS_URL = "asset:///broken_ads.m3u8"

/** The same content with a preroll from an asset list (two ads) and a single-asset midroll at 0:20 */
const val VIDEO_WITH_PREROLL_ASSET_LIST_URL = "asset:///preroll_asset_list.m3u8"

/**
 * Google's public IMA sample of a skippable preroll: a 10s ad with a Skip button after 5s and a
 * "Learn more" click-through, for testing adSkipped and adClick
 */
const val SKIPPABLE_IMA_AD_TAG_URL =
    "https://pubads.g.doubleclick.net/gampad/ads?iu=/21775744923/external/single_preroll_skippable" +
        "&sz=640x480&ciu_szs=300x250%2C728x90&gdfp_req=1&output=vast&unviewed_position_start=1" +
        "&env=vp&impl=s&correlator="

/** The list entry that opens the custom ads setup instead of a video */
const val CUSTOM_ADS_ENTRY_ID = "custom-ads-builder"

val dummyData = listOf<DummyData>(
    // QA sets up their own breaks (pre, mid, post; ad stream URL or asset list) and plays them
    DummyData(
        CUSTOM_ADS_ENTRY_ID,
        "Set up preroll, midroll and postroll breaks from ad URLs or asset lists",
        title = "Custom ads (build your own)",
    ),
    // For testing ad tracking
    DummyData(
        "apple-interstitial-sample",
        VIDEO_WITH_ADS_URL,
        title = "Video with Ads",
        hasAds = true,
    ),
    // For testing adRequest and adResponse on a preroll, and a seek past a midroll
    DummyData(
        "preroll-asset-list-sample",
        VIDEO_WITH_PREROLL_ASSET_LIST_URL,
        title = "Video with preroll asset list",
        hasAds = true,
    ),
    // For testing adSkipped (Skip, after 5s) and adClick ("Learn more") on an IMA ad
    DummyData(
        "ima-skippable-sample",
        "https://stream.fastpix.io/d3fcdcdd-0608-4767-888d-c7dd5c077a04.m3u8",
        title = "Video with skippable IMA ad",
        imaAdTagUrl = SKIPPABLE_IMA_AD_TAG_URL,
    ),
    // For testing ad error tracking
    DummyData(
        "broken-ads-sample",
        VIDEO_WITH_BROKEN_ADS_URL,
        title = "Video with broken Ads",
        hasAds = true,
    ),
    DummyData(
        "Broken Video",
        "https://stream.fastpix.io/d81105da-c78a-482e-b1dc-d89e10d8d682.m3u8",
    ),
    DummyData(
        "1349e431-5f41-437b-b44a-25c098e6c1c4",
        "https://stream.fastpix.co/1349e431-5f41-437b-b44a-25c098e6c1c4.m3u8",
    ),
    DummyData(
        "d3fcdcdd-0608-4767-888d-c7dd5c077a04",
        "https://stream.fastpix.io/d3fcdcdd-0608-4767-888d-c7dd5c077a04.m3u8",
    ),
    DummyData(
        "Multiple Default Audio",
        "https://stream.fastpix.io/6a49da1a-6c3e-4c2b-96d2-a0606b8e252a.m3u8",
    ),
    DummyData(
        "Multiple Audio Tracks",
        "https://stream.fastpix.io/2125094c-db43-4748-90e1-18539f2ccf98.m3u8",
    ),
    DummyData(
        "Sprite Sheet",
        "https://stream.fastpix.io/ca854fd4-a3d0-4525-bd43-80de50887e1a.m3u8",
    ),
    DummyData(
        "Vertical Video",
        "https://stream.fastpix.io/b7aeedfa-715f-4cc8-b568-237dfb889131.m3u8",
    ),
    DummyData(
        "3ad91e5f-0f45-403f-bda0-2a668a3581ee",
        "https://stream.fastpix.io/3ad91e5f-0f45-403f-bda0-2a668a3581ee.m3u8",
    ),
    DummyData(
        "46c09d0c-d97a-44b2-9737-c5e6daf30a41",
        "https://stream.fastpix.io/46c09d0c-d97a-44b2-9737-c5e6daf30a41.m3u8",
    ),
    DummyData(
        "f19268f5-9719-403f-87c9-b604fb3bdce3",
        "https://stream.fastpix.io/f19268f5-9719-403f-87c9-b604fb3bdce3.m3u8",
    ),
)


@Parcelize
data class DummyData(
    var id: String,
    var url: String,
    /** Shown in the list and reported as the video title; the ID when null */
    var title: String? = null,
    /** The playlist carries HLS interstitials, played through HlsInterstitialsAdsLoader */
    var hasAds: Boolean = false,
    /** An IMA ad tag (VAST or VMAP) to play this video's ads through IMA */
    var imaAdTagUrl: String? = null,
) : Parcelable