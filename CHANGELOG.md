# Changelog

All notable changes to this project will be documented in this file.

## [1.3.4]
### Fixed
- `view_ad_playing_time` counts only time an ad is on screen. It also counted the time an ad was loading (from `adPlay` to its first frame) and the whole time of an ad that never loaded, for example 5.4 s for a midroll whose ad failed after `adPlay`.

## [1.3.3]
### Added
- `player_view_count` (`plveco`) on `viewBegin` and `viewCompleted`: the views started on this player, this one included (1 for the first). The first SDK sent it; the rewrite had dropped it.
- `PlayerListener.playerPixelDensity()`: screen pixels per unit of `playerWidth()` and `playerHeight()`, for integrations that report the player's size in dp. It has a default implementation returning `null` (the size is taken as pixels).
- New ad events: `adFirstQuartile`, `adMidpoint`, `adThirdQuartile`, `adSkipped` and `adCanceled`.
- `adClick`: the viewer clicked through the ad, from an ad SDK's click event (`PlayerEventType.adClick`).
- `adBuffering` and `adBuffered`: a stall during an ad is sent as the ad's own events, not as content `buffering` and `buffered`.
- Per-attempt ad tracking, with the attempt id, outcome and break end reason, sent on the ad event beacons, which are now always on.
- `PlayerListener.adPlayheadTime()`: the position within the playing ad. It has a default implementation returning `null`.
- Request timing on `requestCompleted`, so request latency, throughput and average bitrate can be calculated: request start (`rqst`), response start (`rqrpst`), response end (`rqrped`), bytes loaded (`rqbyld`) and the rendition's declared bitrate (`rqlbbi`). Set them on `BandwidthModel` (`requestStart`, `requestResponseStart`, `requestResponseEnd`, `requestBytesLoaded`, `requestLabeledBitrate`); any left `null` are not sent.

### Changed
- Ad event names are camelCase (`adBreakStart`, `adPlay`, `adPlaying`, `adFirstQuartile`, ...). They were all lowercase (`adbreakstart`, ...).
- Ad URLs (`view_ad_asset_url`, `view_ad_tag_url`, `view_ad_click_url`) no longer include userinfo, query or fragment, and token-like path segments are masked.
- `view_ad_error_message` is redacted and capped at 256 characters.

### Fixed
- An ad that errored before `adPlay`, or after its first frame, no longer counts as an extra attempt.
- A repeated `adEnded` for the same ad no longer counts twice.
- A stored event of a type this SDK version does not know, such as one left by a newer SDK after a downgrade, is now uploaded as stored instead of staying at the head of the upload queue. A stored row that is not an event at all is dropped, and the loss is logged.
- `view_ad_playing_time` and `video_source_playing_time` no longer count time spent rebuffering.
- A seek that lands in an ad break (Media3 plays a midroll the seek skipped) sends `seeked` before `adBreakStart`. It sent `seeking` with no `seeked`.
- An ad skipped while paused leaves content paused, and the SDK now sends content's `pause` right after `adBreakEnd`. From that point, the paused time counts in `view_content_paused_duration`. Before, no `pause` was sent, and the paused content time was counted as the ad's pause.
- A request for a break's ad list made before that break starts (Media3 prefetching the next break) no longer changes the view's ad fields (`view_ad_break_id`, `view_ad_time_offset`, `view_ad_break_position`, `view_ad_tag_url`, ...). They keep describing the last break that started. The `adRequest` and `adResponse` events still carry the requested break's fields.
- When a seek jumps past several breaks, Media3 plays only the last one. If an earlier break's ad list fails to load in the background, the SDK no longer reports that failure. It used to send `adBreakStart`, `adError` and `adBreakEnd` at that break's position (for example 0:20 after a seek to 0:55), which made it look like a break the viewer never reached had played. A failure for a later break, such as the next break's ad list failing to prefetch, is still reported after the current break ends.
- Every event sent while an ad break is open reports the break's cue as its playhead, as the break's ad events do. That includes `requestCompleted`, `requestCanceled`, `variantChanged`, `pulse`, and the `adRequest` and `adResponse` of another break's ad list. After a seek into a midroll, these events reported the seek target instead (for example `requestCanceled` at 0:55 between ad events at 0:40).
- `adPlaying` is not sent between `buffering` and `buffered`: an ad whose first frame shows while it is still loading is reported playing once the stall ends.
- Resuming a paused ad sends `adPause`, then `adPlay` and `adPlaying`. `adPlay` was missing.
- Content's startup load after a preroll is not sent as `buffering` and `buffered`; it is startup, as for content without ads.
- A content stall after a midroll counts in the rebuffer count and buffer fill. It was not counted.
- Watch time is measured from the clock. It was counted in 250 ms ticks, which lost the part-tick at every pause and drifted low (82,500 instead of about 86,800 in a QA view).
- Ad events inside a break carry the break's position as their playhead (0 for a preroll, the break time for a midroll, the content duration for a postroll). The last events of a break carried the position content resumes from, such as 20,127 for a break at 20,000. `adRequest`, `adResponse` and `adError` keep the live playhead.
- A preroll that failed and was tried again has `view_preroll_request_time` from the try that played, like `view_preroll_load_time`. It came from the first, failed try. `view_preroll_request_count` counts each try.
- An HLS source without a declared bitrate, such as a single media playlist, now reports its initial rendition (`view_initial_source_width`, `view_initial_source_height`, `view_initial_source_codec`) from the first `variantChanged`. They were never sent.
- Upscaling and downscaling compare the player's size on screen in pixels with the video's pixels, using `playerPixelDensity()`. A player reported in dp read as heavily downscaled: on a 3x screen a full-width 360 dp player showing a 1024 pixel wide video reported a 65% downscale instead of a 5% upscale.
- An ad reached by a seek made while paused is not reported as playing until the viewer presses play. Its first frame showed while paused, so `adPlaying` was sent at once and the stuck-break watchdog ended the break 30 s later with the ad still on screen; the rest of the break was then reported as content.
- A stall before an ad's first frame is the ad loading, not an ad rebuffer: no `adBuffering`/`adBuffered` is sent and `view_ad_rebuffer_count` and duration don't count it, as content's own startup isn't. Stalls after `adPlaying` count as before.
- `video_source_type` is lowercase on `variantChanged` too (e.g. `application/x-mpegurl`), as on `viewBegin` and `error`; one view had two spellings.
- Content playback time (`view_total_content_playback_time`) counts the content played up to each ad break. The stretch since the last pulse was dropped when a break started, up to 10 s per break (8.2 s short in a QA view with a midroll and a postroll). `ended` now sends the same total as `viewCompleted`; it sent `"null"`.
- Watch time keeps running through a seek made during playback. At `seeked` the player is still loading the new position, or the ad the seek landed in, so it read as paused and watch time stopped until the next `playing` (about 1.2 s lost in a QA view where a seek landed in a midroll).
- `view_ad_playing_time` never exceeds the length of the ads played: each ad counts up to its own duration, and the time after an ad's `adEnded` until the next ad's `adPlay` is not counted. Players report playing slightly before an ad's frames start moving, so a QA view reported 25,101 ms for 25,000 ms of ads.
- `view_preroll_asset_hostname` is set for a preroll from an asset list, from its first ad's asset. Only the list's URL is known when such a break starts, so the field stayed null.
- An ad that starts before its asset details are known gets them from its next events: `view_ad_asset_duration` on its quartiles and `adEnded`, and its duration limits its playing time. Media3 starts an asset list's first ad while the list is still a placeholder, so that ad had no asset duration or URL.
- Resuming a paused ad no longer counts toward `view_played_count`. Only the view's own plays count (and its first play, even if it comes inside a preroll). QA saw 4 for a view with one play and three ad resumes.
- A break that ends while the player is still stalled now sends `buffering` once it ends: the viewer is still waiting, now on content. This covers an ad that fails while loading and a break that times out (no progress for 30 s) on an ad that never loads. Before, nothing followed `adBreakEnd`, so the rest of the view counted as playing. The player's own `buffered` ends that rebuffer as usual, not as an `adBuffered` after the break.
- An ad that never shows a frame before its break times out (30 s with no progress) is now an ad error: `adError` is sent just before `adBreakEnd`, with `view_ad_error_code` `ad_startup_timeout` and `view_ad_error_source` `fastpix-sdk`. It counts in `view_ad_error_count`, `view_ad_startup_error_count` and the break error count, not in `view_ad_timed_out_count`. Before, the break only ended as timed out, so a failed ad showed no error. An ad that played and then froze still counts as timed out only.
- An `adError` raised while its break is open carries the break's cue position as its playhead, like the break's other ad events. Before, it carried the live content position (for a seek across a midroll, the seek target). Ad requests, responses, and errors outside a break keep the live position.
- A seek across a midroll now ends at its first ad event, so the order is `seeking` → `seeked` → `adRequest` → `adResponse` → `adBreakStart`, or `seeking` → `seeked` → `adBreakStart` when the break's ad list was prefetched. Before, the seek ended only at `adBreakStart`, after the request and response. `seeked` carries the seek target. The player's own `seeked` for a seek already ended this way is not sent again.
- An ad error that belongs to a different break than the one playing (another break's asset list failing in the background) is no longer counted as an attempt and error of the open break. It is reported after that break ends, as the other break failing before it started, the same as when no break is open.
- A stall that ends in a fatal error now counts in the rebuffer duration up to the error. Before, only `buffered` closed a stall, so a stall ended by an error was counted in `buffer_count` but its time was lost (QA's view bb370ac4: about 2.4 s missing from `buffer_fill`).
- A seek ended by a fatal error (for example a seek made while offline) is now closed: `seeked` is sent just before `error`, at the position the seek was going to, so every `seeking` has a `seeked`. Before, no `seeked` came, so that seek was missing from `view_seeked_count` and `view_seeked_duration`. The SDK also ignored the pause sent after the error, so the time the viewer waited for the retry was missing from `view_paused_duration` and `view_content_paused_duration`. The seek's time counts up to the error.
- Closing or switching a video no longer freezes the app after a lot of viewing. The SDK added an upload job to WorkManager for almost every batch of events and never cleared the finished ones; after thousands of them, `release()` held the main thread for seconds while adding another (an ANR on a test emulator with about 3,500). It now keeps one upload waiting, which sends everything stored, plus one behind an upload already running. Finished ones are cleared, including those left by earlier versions, and no caller waits for WorkManager.
- Events are no longer sent twice when the SDK's two senders (the live one, every 10 s, and the WorkManager upload) run at the same time, or when a video is closed while a batch is being sent. Both senders now take turns, one batch at a time, and a batch already on its way is finished. An upload whose answer never arrives is still sent again.
- A pause that starts within 500 ms after `adBreakEnd` now counts in `view_content_paused_duration`. It was counted as the ad's pause (QA's view 8b4ebb12: content failed to load 31 ms after a break, and the 6.5 s wait for the retry was missing).
- A stall still open when the view ends now counts in the rebuffer duration (`buffer_fill`), up to `viewCompleted`, as an open pause counts in the paused time. Before, only `buffered` or an error closed a stall, so a viewer who left while the video was loading added to `buffer_count` but not to `buffer_fill` (QA's view 220100c0: 0.54 s missing).

### Sample app (Media3 integration)
- `video_source_type` is the stream's type (`application/x-mpegURL` for HLS), from the media item or its URL. It came from the current tracks' container, so fMP4 HLS was sometimes reported as `video/mp4`.
- HLS interstitial quartiles are sent when they're due. Progress was checked on a fixed 250 ms tick, so every quartile came up to 250 ms late (QA saw the first quartile 1.79 s after `adPlaying` for a 6 s ad; it's now about 1.6 s, the rest being the player's start-up latency).
- `view_ad_skip_time_offset` is reported for HLS interstitials: the seconds into the ad after which it can be skipped, from the same skip settings the Skip button uses (the ad's own, else 5 s). It was set only for IMA ads.
- `view_ad_skip_time_offset` is sent in milliseconds (e.g. `2000`), like Web and the other ad times. It was sent in seconds (`2.0`). `AdModel.skipTimeOffset` and `AdDataDetails.skipTimeOffset` still take seconds, as IMA and VAST report them; the SDK converts.
- Skip button for HLS interstitials: "Skip in N", then "Skip ad", from the ad's skip settings (`X-SKIP-CONTROL-OFFSET` and `-DURATION`, or an asset list's `SKIP-CONTROL`). An ad that declares none can be skipped after 5 s (the sample app's default, so every HLS ad can be skipped in testing). Custom ads has a "Skip after" field per break. Skip ends only the ad that is playing: Media3 gives each ad of an asset list the list's skip control, so the break goes on with its next ad, which has its own countdown. Skipping sends `adSkipped`, then the next ad's `adPlay`, or `adBreakEnd` after the last ad.
- Skipping an ad while it's paused resumes playback, as on YouTube and in IMA, where skip means carry on. Media3 alone would leave the player paused. Use `FastPixBaseMedia3Player.skipCurrentAd()` (set `interstitialsAdsLoader` first). The events are `adPause`, `adSkipped`, `adBreakEnd`, then content's `playing`, with no `pause` in between. An app that keeps the player paused after a skip still gets content's `pause` after `adBreakEnd`.
- During an ad the player controls show when the ad starts, then hide on their timer or when the video is tapped, as during content. They stayed on screen for the whole ad and covered the skip button. A tap on an IMA ad (whose ad UI takes the touch) toggles them too, and with the app's own controls a tap on the video now toggles them; it never reached them.
- A skipped ad sends `adSkipped`. It was sent as `adCanceled`, or as nothing when Media3 left the ad before reporting the skip.
- `RequestTiming`: attach it to the player's data source (`DefaultDataSource.Factory.setTransferListener`) and pass it to `FastPixBaseMedia3Player` to report each request's response start. Media3's load events carry the start, end and size but not the first byte.
- Media3 1.11.1 (from 1.8.0), which needs core library desugaring. Interstitials apply `X-PLAYOUT-LIMIT` to ad stream breaks; asset list breaks need Media3 1.12.
- New "Custom ads (build your own)" screen for QA: preroll, midroll and postroll breaks from ad stream URLs or asset lists, with an optional play limit, checked before playing. `asset:///one_ad.json` is a bundled asset list with one ad.
- Custom ads: an asset list break can be given as ad stream URLs (`.m3u8`, separated by commas) instead of a `.json` list URL. On Play the app reads each stream's playlist for its length (the `DURATION` Media3 requires for each ad, and plays it for), writes the asset list, and adds the break's "Skip after" as the list's `SKIP-CONTROL`, because Media3 gives an asset list's ads only the list's own skip control. A stream that can't be read is named in an error before playing.
- New "Video with skippable IMA ad" item, for testing `adSkipped` and `adClick`.
- The IMA ad's "Learn more" click sends `adClick`.
- A break with a single ad stream URL (not an asset list) sends no `adRequest` or `adResponse`, as on Web.
- `adResponse` comes before `adBreakStart` and `adPlay`. It could arrive after them.
- Content sends `playing` after a midroll when it resumes without stalling. It was not sent.
- After a postroll the video ends with `adBreakEnd`, `pause`, `ended`. It sent `buffering`, `buffered`, `playing`, `pause`, `ended`, `pause`.
- The custom ads screen leaves room for the status bar on Android 15 and later, where the app is drawn edge to edge. Its text sat under the status bar and the action bar.
- Playback restarted after an error (the app retrying once the network is back) sends `play` when the retry starts. It was sent only once the preroll's first frame showed, inside the break, where it was not sent, and the time spent loading counted as paused.
- The content playhead is held at the content duration. Media3 reports a little past the end once content ends (98,533 for a 98,431 ms source).
- A failed ad no longer sends an extra `requestFailed` with no URL or host. Media3 repeats the failure as an ad load of its own, which is now skipped; the failure is reported by `adError`.
- `requestFailed` and `requestCanceled` always carry the URL and host. Retries after a DNS failure had none, because the URL was read from the last URL opened rather than the one requested.
- Cancel reasons match what was being loaded: `PlaylistLoadAborted` for playlists, `InitSegmentLoadAborted` for init segments and `FragLoadAborted` for media segments. Every cancel was `FragLoadEmergencyAborted`.
- `view_ad_tag_url` is set only for asset list breaks. An ad stream break reported its stream URL as the tag URL.
- The first content `variantChanged` is sent even when the rendition has no declared bitrate.
- No `pause` is sent after `ended`.
- Reports the screen density as `playerPixelDensity()`, since the player's size is reported in dp.
- Pressing play after a seek made while paused sends `play`. Only `playing` was sent.
- `adPlaying` is sent when the ad starts playing. Media3 shows the first frame while the ad is still loading, so a preroll's `adPlaying` came about 0.3 s early.
- `adPlaying` and the impression wait until the ad's position starts moving. Media3 reports an ad as playing before its frames move: about 0.1 s on most devices, but 0.5 to 0.9 s on QA's OnePlus. So `adPlaying` came that early on every ad there, and `view_ad_playing_time` grew by about 3 s per view. If the ad doesn't move within 3 s, they're sent anyway.
- An IMA ad's `adPlay` carries its VAST details (`view_ad_id`, creative ID, ad system, skip offset, wrappers). Media3 starts the ad about 50 ms before IMA describes it, so `adPlay` had none of them, and could carry the previous ad's. `adPlay` now waits for IMA's details for that same ad (at most 1 s), and any other event sends it first, so event order is unchanged.
- `playing` after an ad break is sent within about 100 ms of content resuming. It waited 300 ms, so its playhead was already about 0.5 s past the resume point.
- A seek that lands in an ad break (Media3 plays the midroll the seek skipped) ends at the ad's start, as the SDK already ends it there. Until then the adapter was still seeking and sent no `buffering`, and `buffering` and `pause` weren't allowed straight after `seeked`. So an ad that never loaded after the seek sent nothing at all. The ad loading is now sent as `buffering` (the SDK's ad startup stall, not a rebuffer), and an ad that loads after a stall sends `playing` once its frames move.
- A seek across a midroll made while another break's asset list was loading left the player waiting forever on the break it landed in (QA's view 705ede4c). Media3 1.11 loads one asset list at a time; when that load ended, it looked only for lists after the seek target, so the landed-on break's list never loaded. The adapter now reloads that list: it marks the break skipped, resets its asset list (`HlsInterstitialsAdsLoader.setWithAssetListReset`) and seeks to the break's cue, where Media3 finds and loads the list. After the break it seeks on to the viewer's target. The break stays open throughout, and neither internal seek is reported. It acts only on a break whose list Media3 never started loading. A list that loaded can still look unavailable in the player's timeline for a moment, and treating that as stuck reloaded it a second time (QA's view c92a4fe7: a second `adRequest`/`adResponse` after `adBreakStart`). Set the loader on the adapter (`interstitialsAdsLoader`) to enable this.
- A break whose asset list starts loading once the player is already in it is no longer closed at that moment as a `completed` break with no ad played.
- Retrying after a fatal error (for example the app re-preparing once the network is back) no longer replays ads already watched (QA's view bb370ac4: the 0:40 break started again on each retry at 1:16, inflating break, attempt and impression counts), and the breaks still to come play as usual. A fatal error releases the media source, and Media3's `HlsInterstitialsAdsLoader` forgets which ads were played. The new `PlayedBreaksAdsLoader` wraps it and marks the watched ads skipped in what the player is given; a break the error cut short goes on with the ad it stopped in. Media3's own `addAdResumptionState` isn't used: with it, the asset list of a break still to come never loads, and the player waits on that break forever.
- An ad that fails to load ahead of its break is reported at the break's cue: `adBreakStart`, `adError` and `adBreakEnd` were sent the moment the load failed, in the middle of content (QA's view 57e54f88: at 0:05, for the 0:20 break). They aren't sent if the ad loads on a later try or the viewer never reaches the break.
- Ads that failed to load while offline are loaded again once the network is back, for breaks still to come (`PlayedBreaksAdsLoader.retryFailedBreaks`). Media3 doesn't try a failed ad again, so a short network loss cost the viewer the next break.
- A break whose ads all failed while the player was in it no longer starts again when the app retries after a fatal error, and an ad that failed no longer counts as watched. Before, the retry opened the break a second time with an `adSkipped` for an ad the viewer never saw. A failed ad also no longer sends `adEnded` or `adSkipped` after its `adError`: Media3 leaves a failed ad as if it had played out or been skipped.
- An ad list that fails to load sends `requestFailed` with the list's URL and the reason, so every failed `adRequest` is closed: `adRequest`, `requestFailed`, then `adRequest` and `adResponse` for the retry. Before, a list that failed while offline and loaded on a later try left its first `adRequest` with no outcome (QA's view e570964d). Ad error counts don't change: `adError` is still sent only if the ads haven't loaded when the viewer reaches the break.
- A pre-roll whose ad list fails is reported as one failed break: `adBreakStart`, `adError`, `adBreakEnd`. Right after the failure the app opened the same break a second time, with `adBreakStart`, `adPlay` and `adBreakEnd` and no ad, so the view had 2 breaks and 2 attempts and half the error percentages (QA's view 220100c0). A break whose list loads on a later try still plays and counts. The same now holds when the list fails before the player has loaded the video (offline from the start): the failure was held as a break of unknown position and dropped, so the pre-roll showed as an `adPlay` with no `adError`.
- A break whose ads failed to load while offline is reported when the viewer closes the player after the video reached it: `adBreakStart`, `adError`, `adBreakEnd` before `viewCompleted`. When the video also stopped right at the break, the failure was held for the retry and cleared when content stopped there with an error, so the break was never reported (QA's view 422337be). The sample app now also releases FastPix before the player and ad loaders, while the ad schedule is still there.
- After a seek into a break that had to be reloaded, content that takes more than 3 seconds to load once the break ends now sends `buffering`, `buffered` and `playing`. It sent none of them, so the view showed no `playing` after the break.

## [1.3.2]
### Added
- New analytics parameters, matching the Web SDK: 141 parameters in total (131 sent on Android, 10 Web-only). The full list, with wire keys and the events each one is sent on, is in [PARAMETERS.md](android-data-core-sdk/PARAMETERS.md).
- `ApplicationDataDetails` (app name and version, page type, content ID, device ID) and `ViewerDataDetails` (plan, plan category, plan status), passed in `SDKConfiguration`.
- `AdDataDetails` in `SDKConfiguration.adData` for VAST ad details (ad ID, creative ID, advertiser, partner, deal ID, click URL, skip offset, wrapper chain).
- New `VideoDataDetails` fields: brand, affiliate, creator ID, description, media tags, declared video and audio codec, dynamic range, DRM level and CDN edge PoP.
- `PlayerDataDetails.playerPoster`.
- `PlayerListener` methods for player state (mute, volume, playback rate, looping, controls, picture-in-picture, subtitles and their language, audio language, buffer length, program date time), the rendition (audio codec, audio bitrate, dynamic range, rendition name) and `currentAd()`. All have default implementations returning `null`, so existing integrations keep compiling.
- `ErrorModel.severity` (`ErrorSeverity.FATAL`, `WARNING`, `INFO`), `ErrorModel.isBusinessException`, and `ErrorModel.errorContext`, sent as `player_error_context` on `error`.
- Playback metrics measured by the SDK: paused time, play count, event count, last rebuffer start time, max playhead position (`view_max_playhead_position`), playback-failed flags, content playing time per rendition, initial rendition (bitrate, FPS, size, codecs, dynamic range), bitrate upshift and downshift counts, and rendition switch time.
- CMCD: all 18 `request_cmcd_*` fields on `requestCompleted`, `requestFailed` and `requestCanceled`, read from headers or query. Use the `CmcdPayload.from(uri, headers)` helper.
- Ad tracking that matches the Web SDK, for client-side ads (Google IMA) and HLS interstitials. New ad events: `adResponse`, `adImpression`, `prerollScheduled`, `prerollRequested`. Ad fields are sent on the content events; ad events are not yet sent as their own beacons.
- Viewer environment: timezone, device orientation (also on `pulse`) and connection speed (`wifi`, `2g`, `3g`, `LTE`, `4g`, `5g`).
- `isTracking(listener)` on `FastPixDataSDK`.

### Changed
- `video_source_audio_bitrate` is also sent on `requestCompleted`, as on Web, so it is reported even when no rendition switch happens.
- A second player's `initialize()` is rejected while one is already tracking.
- `video_source_stream_protocol` reports `PROGRESSIVE` for `.mp4`, `.webm`, `.ogv`, `.mov` and `.m4v` URLs.
- Null and blank values are no longer sent; `0` and `false` are.
- Stored events carry a format version. No Room schema change.

### Fixed
- `enableLogging = false` did not turn logging off.
- Sample app: an unknown source duration was sent as `1`; it is now left out.

### Compatibility
- Source and binary compatible with 1.3.1. Apps compiled against 1.3.1 run unchanged; `BinaryCompatibilityTest` checks this.

## [1.3.1]
### Changed
- Refactored `BaseEvent` from an abstract class to an interface; all event models updated accordingly.
- Centralized event serialization and deserialization in `EventJsonCodec` using a binding-based lookup table, replacing verbose `when` blocks in `EventPersistenceManager` and `EventStore`.
- Refactored `FastPixDataSDK.dispatchEvent` to use a data-driven `eventDispatchTable` for event building and side-effect management.
- Streamlined session recreation logic in `FastPixDataSDK`.
- `DependencyContainer` now uses lazy initialization and safer null handling for service instances.
- Improved `FastPixDataSDK` lifecycle management and event dispatching flow.
- `DeviceInfoUtility.getDeviceName()` now returns `Build.DEVICE` instead of a manufacturer and model string.

### Improved
- Enhanced null safety in `EventDataCalculator` during view metric calculations.
- Structured logging with standardized `TAG` constants in `EventPersistenceManager`, `EventStore`, and related modules.
- Replaced hardcoded strings with private constants for logging levels and shared preference keys.
- Cleaned up internal state management in `NetworkTracker` and `SessionService`.
- Simplified `DeviceInfoUtility` with property-based OS and device type constants.
- Reduced code size and complexity across persistence, storage, and upload pipeline components.

## [1.3.0]
### Added
- Added unit test coverage for session lifecycle and SDK state transitions (`SessionServiceTest` and `SDKStateServiceTest`).
- Added regression tests for duplicate `viewBegin` dispatch prevention and session recovery behavior in `FastPixDataSDKTest`.
- Added test dependencies for MockK, AndroidX core-testing, and coroutine test utilities.

## [1.2.9]
- Introduced `IMMEDIATE_UPLOAD_EVENTS` set containing "viewBegin" and "playerReady".
- Updated `EventDispatcher` to trigger an immediate upload if a critical event is detected in the drained event batch and network is available.

### Fixed
- Prevented duplicate `viewBegin` events from being dispatched for the same active view.
- Fixed session recovery flow to create a fresh view context, re-emit bootstrap events (`playerReady`, `viewBegin`), and re-dispatch the original pending event.
- Improved `SessionService` thread safety for concurrent access by synchronizing session lifecycle operations.

## [1.2.8]
### Added
- Periodic in-process event upload in `EventDispatcher` that pushes pending events to the server every 10 seconds, reducing reliance on WorkManager for timely delivery.
- `getAllSessions` query in `SessionDao` and `EventStore` to retrieve all sessions regardless of status.
- Debug logging for dispatched events in `FastPixDataSDK`.

### Fixed
- Fixed `viewTimeToFirstFrame` calculation in `PlayingEvent` — value is now computed before the sent-flag is updated, ensuring the correct timestamp is captured.
- Sessions are now only deleted after upload when their status is `COMPLETED`, preventing premature removal of active sessions in both `EventUploadWorker` and periodic upload.

### Changed
- `EventUploadWorker` now processes all sessions (not just completed ones), uploading their events while still respecting session lifecycle for deletion.
- Refined pulse event scheduling in `FastPixBaseMedia3Player`: pulse timers are now started on `viewBegin`, `play`, `seeked` (when playing), and `buffering`, and cancelled only when the player is no longer playing after a seek.
- Improved `EventDispatcher` shutdown sequence — cancels upload/pipeline jobs, flushes remaining events, and attempts a final upload before scheduling WorkManager fallback.

## [1.2.7]
## Changed
- Replaced the manual event cleanup logic with a Room-based persistence layer and WorkManager-driven upload pipeline.
- Added `AnalyticsDatabase`, `EventStore`, and associated DAOs/Entities to handle persistent event storage.
- Introduced `EventQueue` for thread-safe in-memory event buffering.
- Implemented `EventUploadWorker` and `EventUploadScheduler` to manage reliable background data synchronization.
- Updated `FastPixAnalytics` and `FastPixDataSDK` to use a new lifecycle-aware state machine (`SdkLifecycleState`).
- Refactored `EventDispatcher` to orchestrate the flow from the in-memory queue to the persistent store and network.
- Updated the default beacon domain from `metrix.ws` to `anlytix.io`.
- Enhanced the `Logger` utility with structured formatting, session/trace tracking, and standardized event labels.
- Updated dependencies for Room, KSP, and Kotlin serialization.

## [1.2.6]
### Improved
- **SDK Version Update**:
- Crash Fix
- Bug Fix

## [1.2.5]
### Improved
- **SDK Version Update**:
- SDK Version Update
- Bug Fix

## [1.2.4]
### Improved
- **SDK Version Update**:
- SDK Version Update

## [1.2.3]
### Improved
- **SDK Version Update**:
- SDK Version Update
- Improve Analytics
- Improved Data

## [1.2.2]
### Improved
- **SDK Version Update**:
- SDK Version Update

## [1.2.1]
### Improved
- **Major Code Optimization and Refactoring**:
- Data Syncing to server by keeping work manager
- Handles app killing scenario also
- Keeps the data in local and removes it after synced to server

## [1.2.0]
### Improved
- **Major Code Optimization and Refactoring**:
- Resolved crash in network monitoring caused by repeated registerNetworkCallback calls
- Ensured network callback lifecycle is safely handled
- Improved stability when tracking connectivity events

## [1.1.0]
### Changed
- **Major Code Optimization and Refactoring**:
- Comprehensive code refactoring for improved maintainability and performance.
- Optimized internal components and dependencies for better efficiency.
- Enhanced code structure and organization across the SDK.
- Improved overall stability and reduced technical debt.

## [1.0.2]
### Added
- **Enhanced Playback Experience and Stability Improvements**:
- Fullscreen Detection: Tracked views only after fullscreen activation.
- Request Event Logging: Enhanced cancellation details and error tracking.
- Playback Stability: Fixed event transitions, seek handling, and playhead updates.
- SDK Version Tracking: Included FastPix SDK name and version in metadata.

## [1.0.1]
### Added
- **Update core files**
  -logic and code updated

## [1.0.0]
### Added
- **Integration with ExoPlayer**:
  - Enabled video performance tracking using FastPix Data SDK, supporting ExoPlayer streams with user engagement metrics, playback quality monitoring, and real-time diagnostics.
  - Provides robust error management and reporting capabilities for seamless ExoPlayer video performance tracking.
  - Allows customizable behavior, including options to disable data collection, respect Do Not Track settings, and configure advanced error tracking with automatic error handling.
  - Includes support for custom metadata, enabling users to pass optional fields such as video_id, video_title, video_duration, and more.
  - Introduced event tracking for onPlayerStateChanged and onTracksChanged to handle seamless metadata updates during playback transitions.
    
