# Parameters

Generated from `FastPixParameterKey` by `ParameterTablesTest`. Do not edit by hand.

151 parameters: 141 supported, 10 excluded, 0 deferred.

| Parameter | Wire key | Type | Source | Events | Stripped on viewCompleted | Omission | Android | Minimum platform |
|---|---|---|---|---|---|---|---|---|
| `application_name` | `apna` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `application_version` | `apvn` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `page_type` | `paty` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `content_id` | `ctid` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `device_id` | `deid` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `page_title` | `patt` | string | host | viewBegin, viewCompleted | no | omit_if_blank | excluded | — |
| `page_referrer_url` | `parfur` | string | host | viewBegin, viewCompleted | no | omit_if_blank | excluded | — |
| `page_site_domain` | `pasidn` | string | host | viewBegin, viewCompleted | no | omit_if_blank | excluded | — |
| `viewer_plan` | `vipk` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `viewer_plan_category` | `vipkcg` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `viewer_plan_status` | `vipkss` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `viewer_timezone_name` | `vitzna` | string | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `viewer_connection_speed` | `vicisf` | string | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `viewer_device_orientation` | `videor` | string | measured | pulse, viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `viewer_browser_width` | `vibrwt` | integer | measured | viewBegin, viewCompleted | no | omit_if_null | excluded | — |
| `viewer_browser_height` | `vibrht` | integer | measured | viewBegin, viewCompleted | no | omit_if_null | excluded | — |
| `viewer_cookies_enabled` | `vicjen` | boolean | measured | viewBegin, viewCompleted | no | omit_if_null | excluded | — |
| `viewer_dnt_on` | `vidton` | boolean | host | viewBegin, viewCompleted | no | omit_if_null | excluded | — |
| `video_brand` | `vdbd` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_affiliate` | `vdaf` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_creator_id` | `vdcwid` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_description` | `vddc` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_media_tags` | `vdmets` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_codec` | `vdcc` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_audio_codec` | `vdaocc` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_dynamic_range_type` | `vddyrgty` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `video_source_domain` | `vdsodn` | string | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_drm_level` | `vedmle` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `view_cdn_edge_pop` | `vecnegpf` | string | host | viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `view_cdn_origin` | `vecnog` | string | host | viewBegin, viewCompleted | no | omit_if_blank | excluded | — |
| `player_muted` | `plmu` | boolean | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_default_muted_on` | `pldfmuon` | boolean | measured | viewBegin | yes | omit_if_null | supported | — |
| `player_volume_level` | `plvole` | decimal | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_playback_rate` | `plpbre` | decimal | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_default_playback_rate` | `pldfpbre` | decimal | measured | viewBegin | yes | omit_if_null | supported | — |
| `player_loop_on` | `pllpon` | boolean | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_controls_on` | `plcvon` | boolean | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_is_pip` | `plispx` | boolean | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_subtitles_on` | `plsbon` | boolean | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_subtitles_language_code` | `plsblncd` | string | measured | viewBegin, then on change | yes | omit_if_blank | supported | — |
| `player_audio_language_code` | `plaolncd` | string | measured | viewBegin, then on change | yes | omit_if_blank | supported | — |
| `player_viewable_on` | `plvbon` | boolean | measured | viewBegin, then on change | yes | omit_if_null | excluded | — |
| `player_viewable_percentage` | `plvbpg` | integer | measured | viewBegin, then on change | yes | omit_if_null | excluded | — |
| `video_source_buffer_length` | `vdsobflg` | duration_ms | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `video_source_stream_protocol` | `vdsosmpc` | string | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_program_date_time` | `plpmdati` | epoch_ms | measured | viewBegin, then on change | yes | omit_if_null | supported | — |
| `player_poster` | `plpo` | string | host | error, viewBegin, viewCompleted | no | omit_if_blank | supported | — |
| `view_initial_bitrate` | `veiabi` | integer | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_fps` | `veiafs` | decimal | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_source_height` | `veiasoht` | integer | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_source_width` | `veiasowt` | integer | measured | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_source_codec` | `veiasocc` | string | measured | pulse, viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_audio_codec` | `veiaaocc` | string | measured | pulse, viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_initial_dynamic_range_type` | `veiadyrgty` | string | measured | pulse, viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `video_source_rendition_name` | `vdsornna` | string | measured | variantChanged | no | omit_if_blank | supported | — |
| `video_source_audio_codec` | `vdsoaocc` | string | measured | variantChanged | no | omit_if_null | supported | — |
| `video_source_audio_bitrate` | `vdsoaobi` | integer | measured | requestCompleted, variantChanged | no | omit_if_null | supported | — |
| `video_source_dynamic_range_type` | `vdsodyrgty` | string | measured | variantChanged | no | omit_if_null | supported | — |
| `video_source_bitrate_shift` | `vdsobish` | integer | measured | variantChanged | no | omit_if_null | supported | — |
| `view_rendition_upshift_count` | `vernufco` | integer | measured | variantChanged, viewCompleted | no | seeded_zero | supported | — |
| `view_rendition_downshift_count` | `verndsco` | integer | measured | variantChanged, viewCompleted | no | seeded_zero | supported | — |
| `video_source_playing_time` | `vdsopnti` | duration_ms | measured | variantChanged, viewCompleted | no | omit_if_null | supported | — |
| `view_last_rendition_changed_time` | `velarnchti` | epoch_ms | measured | variantChanged, viewCompleted | no | omit_if_null | supported | — |
| `view_paused_duration` | `vepudu` | duration_ms | measured | viewCompleted | no | seeded_zero | supported | — |
| `view_content_paused_duration` | `vectpudu` | duration_ms | measured | viewCompleted | no | seeded_zero | supported | — |
| `view_played_count` | `vepyco` | integer | measured | play, viewCompleted | no | seeded_zero | supported | — |
| `view_event_count` | `veevco` | integer | measured | viewCompleted | no | seeded_zero | supported | — |
| `view_max_playhead_position` | `vemaphps` | integer | measured | ended, pause, pulse, viewCompleted | no | omit_if_null | supported | — |
| `view_last_rebuffer_start_time` | `velarbstti` | epoch_ms | measured | buffering, viewCompleted | no | omit_if_null | supported | — |
| `view_playback_failed` | `vepbfa` | boolean | measured | error, viewCompleted | no | omit_if_null | supported | — |
| `view_playback_business_exception` | `vepbbuxc` | boolean | measured | error, viewCompleted | no | omit_if_null | supported | — |
| `view_startup_business_exception` | `vespbuxc` | boolean | measured | error, viewCompleted | no | omit_if_null | supported | — |
| `player_error_severity` | `plersy` | string | host | error | no | omit_if_null | supported | — |
| `player_error_business_exception` | `plerbuxc` | boolean | host | error | no | omit_if_null | supported | — |
| `player_error_context` | `plercx` | string | host | error | no | omit_if_blank | supported | — |
| `request_cmcd_bitrate` | `rqmcbi` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_max_bitrate` | `rqmcmabi` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_buffer_length` | `rqmcbflg` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_buffer_starvation` | `rqmcbftr` | boolean | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_throughput` | `rqmcth` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_requested_throughput` | `rqmcrdth` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_deadline` | `rqmcdd` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_object_type` | `rqmcobty` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_object_duration` | `rqmcobdu` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_next_object` | `rqmcnxob` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_next_range` | `rqmcnxrg` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_content_id` | `rqmcctid` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_session_id` | `rqmcsnid` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_stream_format` | `rqmcsmfm` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_stream_type` | `rqmcsmty` | string | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_startup` | `rqmcsp` | boolean | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_playback_rate` | `rqmcpbre` | decimal | measured | request events, in full | no | omit_if_null | supported | — |
| `request_cmcd_version` | `rqmcvn` | integer | measured | request events, in full | no | omit_if_null | supported | — |
| `view_ad_id` | `veadid` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_creative_id` | `veadcrid` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_advertiser_name` | `veaddvna` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_partner` | `veadrt` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_deal_id` | `veaddlid` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_click_url` | `veadlkur` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_skip_time_offset` | `veadkptiof` | decimal | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_wrapper_id` | `veadwrid` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_wrapper_creative_ids` | `veadwrcrdi` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_wrapper_systems` | `veadwrym` | string | host | viewBegin, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_break_id` | `veadbkid` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_break_position` | `veadbkps` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_time_offset` | `veadtiof` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_tag_url` | `veadtaur` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_system` | `veadys` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_asset_id` | `veadasid` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_asset_url` | `veadasur` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_asset_hostname` | `veadashn` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_asset_index` | `veadasix` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_asset_duration` | `veadasdu` | duration_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_duration` | `veaddu` | duration_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_attempt_count` | `veadatco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_impression_count` | `veadimco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_break_count` | `veadbkco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_error_count` | `veaderco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_break_error_count` | `veadbkerco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_startup_error_count` | `veadsperco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_exit_before_start_count` | `veadxtbostco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_rebuffer_count` | `veadrbco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_rebuffer_duration` | `veadrbdu` | duration_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_playing_time` | `veadpnti` | duration_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_error_code` | `veadercd` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_error_message` | `veaderms` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_error_source` | `veaderso` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_has_ad` | `vehaad` | boolean | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_is_ad_playing` | `veisadpn` | boolean | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_requested` | `veperd` | boolean | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_played` | `vepepy` | boolean | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_request_time` | `veperqti` | epoch_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_load_time` | `vepeloti` | duration_ms | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_asset_hostname` | `vepeashn` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_tag_hostname` | `vepetahn` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_request_count` | `veadrqco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_request_id` | `veadrqid` | string | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_response_count` | `veadrpco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_complete_count` | `veadcpco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_error_fatal` | `veaderft` | boolean | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_preroll_request_count` | `veperqco` | integer | measured | viewBegin, then on change; viewCompleted | no | omit_if_null | supported | — |
| `view_ad_attempt_id` | `veadatid` | string | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_resumed` | `veadrz` | boolean | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_outcome` | `veadoc` | string | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_break_end_reason` | `veadbkedrr` | string | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_skip_count` | `veadkpco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_pause_count` | `veadpzco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_canceled_count` | `veadclco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_abandoned_count` | `veadabco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_timed_out_count` | `veadtmouco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
| `view_ad_unknown_count` | `veadukco` | integer | measured | adBreakEnd, adBreakStart, adBuffered, adBuffering, adClick, adEnded, adError, adFirstQuartile, adImpression, adMidpoint, adPause, adPlay, adPlaying, adRequest, adResponse, adSkipped, adThirdQuartile, prerollRequested, prerollScheduled, viewCompleted | no | omit_if_null | supported | — |
