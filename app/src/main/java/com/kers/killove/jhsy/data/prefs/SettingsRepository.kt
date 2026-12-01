package com.kers.killove.jhsy.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.kers.killove.jhsy.domain.AppSettings
import com.kers.killove.jhsy.domain.CacheRetention
import com.kers.killove.jhsy.domain.BgMode
import com.kers.killove.jhsy.domain.CategoryMode
import com.kers.killove.jhsy.domain.SearchSorting
import com.kers.killove.jhsy.domain.Purity
import com.kers.killove.jhsy.domain.TranslateProvider
import com.kers.killove.jhsy.domain.WallpaperFitMode
import com.kers.killove.jhsy.domain.OrientationFilter
import com.kers.killove.jhsy.domain.ResolutionMode
import com.kers.killove.jhsy.domain.UiTextColor
import com.kers.killove.jhsy.domain.WallpaperTarget
import com.kers.killove.jhsy.domain.CloudBackupProvider
import com.kers.killove.jhsy.domain.CardStyle
import com.kers.killove.jhsy.domain.ProxyType
import com.kers.killove.jhsy.domain.ProxySelectMode
import com.kers.killove.jhsy.data.remote.ProxyHttp
import com.kers.killove.jhsy.util.ProcessBridgePrefs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "wallpaperc_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        val INTERVAL = intPreferencesKey("interval_minutes")
        val CACHE_RETENTION = stringPreferencesKey("cache_retention")
        val PURITY = stringPreferencesKey("purity")
        val PURITY_FILTER = booleanPreferencesKey("purity_filter_enabled")
        val CATEGORY = stringPreferencesKey("category_mode")
        val SORTING = stringPreferencesKey("sorting")
        val TARGET = stringPreferencesKey("target")
        val RES_MODE = stringPreferencesKey("res_mode")
        val MIN_W = intPreferencesKey("min_width")
        val MIN_H = intPreferencesKey("min_height")
        val FGS = booleanPreferencesKey("use_fgs")
        val SKIP_OFF = booleanPreferencesKey("skip_screen_off")
        val ORIENT_FILTER = stringPreferencesKey("orientation_filter")
        val ASPECT_RATIO_ON = booleanPreferencesKey("aspect_ratio_filter")
        val ASPECT_RATIO_MIN = floatPreferencesKey("aspect_ratio_min")
        val ASPECT_RATIO_MAX = floatPreferencesKey("aspect_ratio_max")
        val FIT_MODE = stringPreferencesKey("fit_mode")
        val ISOLATE_HL = booleanPreferencesKey("isolate_home_lock")
        val POWER_SAVE = booleanPreferencesKey("power_save")
        val POWER_SAVE_TH = intPreferencesKey("power_save_threshold")
        val SUPER_SERVICE = booleanPreferencesKey("super_service")
        val TRANS_PROVIDER = stringPreferencesKey("translate_provider")
        val TRANS_KEY = stringPreferencesKey("translate_api_key")
        val TRANS_SECRET = stringPreferencesKey("translate_secret")
        val TRANS_REGION = stringPreferencesKey("translate_region")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val TRANS_AI_MODE = booleanPreferencesKey("translate_ai_mode")
        val TRANS_AI_KEY = stringPreferencesKey("translate_ai_api_key")
        val TRANS_AI_BASE = stringPreferencesKey("translate_ai_base_url")
        val TRANS_AI_MODEL = stringPreferencesKey("translate_ai_model")
        val DUAL_TRANSLATE = booleanPreferencesKey("dual_channel_translate")
        val MODEL_TRANSLATE_LIMIT = intPreferencesKey("model_translate_daily_limit")
        val AI_PROVIDERS = stringPreferencesKey("ai_providers_json")
        val AI_MODELS = stringPreferencesKey("ai_models_json")
        val AI_PROJECTS = stringPreferencesKey("ai_project_groups_json")
        val PAST_LIFE = booleanPreferencesKey("past_life_enabled")
        val PAST_LIFE_DEEP = booleanPreferencesKey("past_life_deep_explore")
        val PAST_LIFE_SPLIT = booleanPreferencesKey("past_life_isolate_split")
        val UI_SCRIM = floatPreferencesKey("ui_scrim_alpha")
        val UI_CARD = floatPreferencesKey("ui_card_alpha")
        val UI_TEXT = stringPreferencesKey("ui_text_color")
        val UI_TEXT_HEX = stringPreferencesKey("ui_text_color_hex")
        val UI_CONTROL_TEXT_HEX = stringPreferencesKey("ui_control_text_color_hex")
        val CARD_STYLE = stringPreferencesKey("card_style")
        val API_KEYS = stringPreferencesKey("api_keys")
        val API_KEY_INDEX = intPreferencesKey("api_key_index")
        val KEYWORDS = stringPreferencesKey("keywords")
        val KEYWORDS_ZH = stringPreferencesKey("keywords_chinese")
        val KEYWORDS_URL = stringPreferencesKey("keywords_remote_url")
        val KEYWORD_FILTERS = stringPreferencesKey("keyword_filters")
        val USE_KEYWORDS = booleanPreferencesKey("use_keywords")
        val JUMP_MODE = booleanPreferencesKey("jump_mode")
        val JUMP_KEYWORDS = stringPreferencesKey("jump_keywords")
        val JUMP_KEYWORD_INDEX = intPreferencesKey("jump_keyword_index")
        val NATURAL_LAW = booleanPreferencesKey("natural_law_enabled")
        val NATURAL_LAW_RETAINED = stringPreferencesKey("natural_law_retained_keywords")
        val NATURAL_LAW_RECOMMENDED = stringPreferencesKey("natural_law_recommended_keywords")
        val ANNIHILATION_MODE = booleanPreferencesKey("annihilation_mode")
        val ANNIHILATION_EPOCH = intPreferencesKey("annihilation_epoch")
        val ILLUSION_MODE = booleanPreferencesKey("illusion_mode")
        val NET_FALLBACK = booleanPreferencesKey("network_fallback")
        val FALLBACK_API = stringPreferencesKey("fallback_api_url")
        val LOCAL_FALLBACK = booleanPreferencesKey("local_fallback")
        val FORCE_LOCAL = booleanPreferencesKey("force_local")
        val LOCAL_DIR = stringPreferencesKey("local_fallback_dir")
        val LOCAL_DIR_URI = stringPreferencesKey("local_fallback_dir_uri")
        val LEAP_MODE = booleanPreferencesKey("leap_mode_enabled")
        val BG_API = stringPreferencesKey("bg_api_url")
        val BG_LOCAL = stringPreferencesKey("bg_local_path")
        val BG_MODE = stringPreferencesKey("bg_mode")
        val LAST_CAT = stringPreferencesKey("last_category")
        val KEYWORD_INDEX = intPreferencesKey("keyword_index")
        val LAST_CHANGE_AT = longPreferencesKey("last_change_at")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_ENABLED = booleanPreferencesKey("pin_enabled")
        val PATTERN_HASH = stringPreferencesKey("pattern_hash")
        val BIOMETRIC_UNLOCK = booleanPreferencesKey("biometric_unlock")
        val ACCEL_MODE = booleanPreferencesKey("accel_mode")
        val ACCEL_PRIVACY = booleanPreferencesKey("accel_privacy")
        val ACCEL_NODES_URL = stringPreferencesKey("accel_nodes_url")
        val PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")
        val PROXY_HOST = stringPreferencesKey("proxy_host")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val PROXY_USER = stringPreferencesKey("proxy_user")
        val PROXY_PASS = stringPreferencesKey("proxy_pass")
        val PROXY_TYPE = stringPreferencesKey("proxy_type")
        val PROXY_SUB = stringPreferencesKey("proxy_sub_url")
        val PROXY_NODES = stringPreferencesKey("proxy_nodes_json")
        val PROXY_NODE_ID = stringPreferencesKey("proxy_selected_node")
        val PROXY_SEL_MODE = stringPreferencesKey("proxy_select_mode")
        val PROXY_AUTO_IV = intPreferencesKey("proxy_auto_test_interval")
        val PROXY_LAST_TEST = longPreferencesKey("proxy_last_auto_test")
        val SUPER_PROXY = booleanPreferencesKey("super_proxy")
        val SUPER_PROXY_BIN = stringPreferencesKey("super_proxy_bin")
        val SUPER_PROXY_CFG = stringPreferencesKey("super_proxy_cfg")
        val SUPER_PROXY_SUB = stringPreferencesKey("super_proxy_sub")
        val SUPER_PROXY_ARGS = stringPreferencesKey("super_proxy_args")
        val SUPER_PROXY_PORT = intPreferencesKey("super_proxy_port")
        val BLACKLIST = stringPreferencesKey("blacklist_packages")
        val OVERVIEW_MINIMAL = booleanPreferencesKey("overview_minimal")
        val BRAIN_DUMP = booleanPreferencesKey("brain_dump_mode")
        val BRAIN_DUMP_BACKUP = stringPreferencesKey("brain_dump_backup")
        val SHOW_WALLPAPER_PREVIEW = booleanPreferencesKey("show_wallpaper_preview")
        val CHANGE_COUNT = longPreferencesKey("change_count")
        val LOCAL_FB_CACHE = booleanPreferencesKey("local_fb_use_cache")
        val LOCAL_FB_SKIP = intPreferencesKey("local_fb_cache_skip")
        val CLOUD_PROVIDER = stringPreferencesKey("cloud_backup_provider")
        val CLOUD_URL = stringPreferencesKey("cloud_backup_url")
        val CLOUD_USER = stringPreferencesKey("cloud_backup_user")
        val CLOUD_PASS = stringPreferencesKey("cloud_backup_pass")
        val CLOUD_PATH = stringPreferencesKey("cloud_backup_path")
        val CLOUD_ORIENT = booleanPreferencesKey("cloud_backup_orient")
        val CLOUD_WIFI = booleanPreferencesKey("cloud_backup_wifi")
        val LOC_AVOID = booleanPreferencesKey("location_avoid")
        val LOC_RADIUS = intPreferencesKey("location_avoid_radius")
        val AMAP_KEY = stringPreferencesKey("amap_api_key")
        val AVOID_LOCS = stringPreferencesKey("avoidance_locations")
        val LOC_FALLBACK = booleanPreferencesKey("location_fallback")
        val LOC_EXTREME = booleanPreferencesKey("location_extreme")
        val LOC_SAVED_PURITY = stringPreferencesKey("location_saved_purity")
        val LOC_SAVED_FORCE = booleanPreferencesKey("location_saved_force")
        val LOC_IN_ZONE = booleanPreferencesKey("location_in_zone")
        val DESTINY_ENABLED = booleanPreferencesKey("destiny_enabled")
        val DESTINY_RULES = stringPreferencesKey("destiny_rules_json")
        val GIT_SYNC_ENABLED = booleanPreferencesKey("git_sync_enabled")
        val GIT_USER = stringPreferencesKey("git_user_name")
        val GIT_EMAIL = stringPreferencesKey("git_user_email")
        val GIT_TOKEN = stringPreferencesKey("git_token")
        val GIT_REPO = stringPreferencesKey("git_repo")
        val GIT_REPO_CUSTOM = booleanPreferencesKey("git_repo_custom")
        val GIT_BRANCH = stringPreferencesKey("git_branch")
        val GIT_INTERVAL = intPreferencesKey("git_upload_interval")
        val GIT_LAST_UP = longPreferencesKey("git_last_upload")
        val GIT_LAST_DOWN = longPreferencesKey("git_last_download")
        val GIT_S_BASIC = booleanPreferencesKey("git_sync_basic")
        val GIT_S_KEYS = booleanPreferencesKey("git_sync_api_keys")
        val GIT_S_KW = booleanPreferencesKey("git_sync_keywords")
        val GIT_S_JUMP = booleanPreferencesKey("git_sync_jump")
        val GIT_S_DEST = booleanPreferencesKey("git_sync_destiny")
        val GIT_S_BLACK = booleanPreferencesKey("git_sync_blacklist")
        val GIT_S_LOC = booleanPreferencesKey("git_sync_location")
        val GIT_S_PROXY = booleanPreferencesKey("git_sync_proxy")
        val GIT_S_TRANS = booleanPreferencesKey("git_sync_translate")
        val GIT_S_UI = booleanPreferencesKey("git_sync_ui")
        val DATA_SAVER = booleanPreferencesKey("data_saver")
        val LEGACY_API_KEY = stringPreferencesKey("api_key")
        val LEGACY_FALLBACK = booleanPreferencesKey("fallback")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { p ->
        val keysRaw = SecretCodec.decrypt(p[Keys.API_KEYS] ?: p[Keys.LEGACY_API_KEY] ?: "")
        AppSettings(
            enabled = p[Keys.ENABLED] ?: false,
            intervalMinutes = p[Keys.INTERVAL] ?: 10,
            cacheRetention = CacheRetention.fromCode(p[Keys.CACHE_RETENTION] ?: "7d"),
            purity = Purity.fromCode(p[Keys.PURITY] ?: "110"),
            purityFilterEnabled = p[Keys.PURITY_FILTER] ?: false,
            sorting = SearchSorting.fromCode(p[Keys.SORTING] ?: "random"),
            gitSyncEnabled = p[Keys.GIT_SYNC_ENABLED] ?: false,
            gitUserName = p[Keys.GIT_USER] ?: "",
            gitUserEmail = p[Keys.GIT_EMAIL] ?: "",
            gitToken = SecretCodec.decrypt(p[Keys.GIT_TOKEN] ?: ""),
            gitRepoCustom = p[Keys.GIT_REPO_CUSTOM] ?: false,
            gitRepo = p[Keys.GIT_REPO] ?: "",
            gitBranch = p[Keys.GIT_BRANCH] ?: "main",
            gitUploadIntervalMinutes = (p[Keys.GIT_INTERVAL] ?: 0).coerceIn(0, 24 * 60),
            gitLastUploadAt = p[Keys.GIT_LAST_UP] ?: 0L,
            gitLastDownloadAt = p[Keys.GIT_LAST_DOWN] ?: 0L,
            gitSyncBasic = p[Keys.GIT_S_BASIC] ?: true,
            gitSyncApiKeys = p[Keys.GIT_S_KEYS] ?: false,
            gitSyncKeywords = p[Keys.GIT_S_KW] ?: true,
            gitSyncJump = p[Keys.GIT_S_JUMP] ?: true,
            gitSyncDestiny = p[Keys.GIT_S_DEST] ?: true,
            gitSyncBlacklist = p[Keys.GIT_S_BLACK] ?: true,
            gitSyncLocation = p[Keys.GIT_S_LOC] ?: true,
            gitSyncProxy = p[Keys.GIT_S_PROXY] ?: false,
            gitSyncTranslate = p[Keys.GIT_S_TRANS] ?: false,
            gitSyncUi = p[Keys.GIT_S_UI] ?: true,
            destinyEnabled = p[Keys.DESTINY_ENABLED] ?: false,
            destinyRulesJson = p[Keys.DESTINY_RULES] ?: "[]",
            categoryMode = CategoryMode.fromCode(p[Keys.CATEGORY] ?: "lh"),
            target = runCatching {
                WallpaperTarget.valueOf(p[Keys.TARGET] ?: "Both")
            }.getOrDefault(WallpaperTarget.Both),
            resolutionMode = ResolutionMode.entries
                .find { it.code == (p[Keys.RES_MODE] ?: "zsy") }
                ?: ResolutionMode.Device,
            minWidth = p[Keys.MIN_W] ?: 1080,
            minHeight = p[Keys.MIN_H] ?: 1920,
            useForegroundService = p[Keys.FGS] ?: false,
            skipWhenScreenOff = p[Keys.SKIP_OFF] ?: false,
            orientationFilter = OrientationFilter.fromCode(p[Keys.ORIENT_FILTER] ?: "none"),
            aspectRatioFilterEnabled = p[Keys.ASPECT_RATIO_ON] ?: false,
            aspectRatioMin = p[Keys.ASPECT_RATIO_MIN] ?: 0f,
            aspectRatioMax = p[Keys.ASPECT_RATIO_MAX] ?: 0f,
            fitMode = WallpaperFitMode.fromCode(p[Keys.FIT_MODE] ?: "fill"),
            isolateHomeLock = p[Keys.ISOLATE_HL] ?: false,
            powerSaveEnabled = p[Keys.POWER_SAVE] ?: false,
            powerSaveBatteryThreshold = (p[Keys.POWER_SAVE_TH] ?: 20).coerceIn(5, 50),
            superServiceEnabled = p[Keys.SUPER_SERVICE] ?: false,
            translateProvider = TranslateProvider.fromCode(p[Keys.TRANS_PROVIDER] ?: "off"),
            translateApiKey = SecretCodec.decrypt(p[Keys.TRANS_KEY] ?: ""),
            translateSecret = SecretCodec.decrypt(p[Keys.TRANS_SECRET] ?: ""),
            translateRegion = p[Keys.TRANS_REGION] ?: "global",
            aiEnabled = p[Keys.AI_ENABLED] ?: (p[Keys.TRANS_AI_MODE] ?: false),
            translateAiMode = p[Keys.TRANS_AI_MODE] ?: false,
            translateAiApiKey = SecretCodec.decrypt(p[Keys.TRANS_AI_KEY] ?: ""),
            translateAiBaseUrl = p[Keys.TRANS_AI_BASE] ?: "https://api.openai.com/v1",
            translateAiModel = p[Keys.TRANS_AI_MODEL] ?: "gpt-4o-mini",
            dualChannelTranslate = p[Keys.DUAL_TRANSLATE] ?: false,
            modelTranslateDailyLimit = (p[Keys.MODEL_TRANSLATE_LIMIT] ?: 0).coerceAtLeast(0),
            aiProvidersJson = SecretCodec.decrypt(p[Keys.AI_PROVIDERS] ?: "[]"),
            aiModelsJson = SecretCodec.decrypt(p[Keys.AI_MODELS] ?: "[]"),
            aiProjectGroupsJson = SecretCodec.decrypt(p[Keys.AI_PROJECTS] ?: ""),
            pastLifeEnabled = p[Keys.PAST_LIFE] ?: false,
            pastLifeDeepExplore = p[Keys.PAST_LIFE_DEEP] ?: false,
            pastLifeIsolateSplit = p[Keys.PAST_LIFE_SPLIT] ?: false,
            uiScrimAlpha = (p[Keys.UI_SCRIM] ?: 0.52f).coerceIn(0.15f, 0.85f),
            uiCardAlpha = (p[Keys.UI_CARD] ?: 0.28f).coerceIn(0f, 0.7f),
            uiTextColor = UiTextColor.fromCode(p[Keys.UI_TEXT] ?: "white"),
            uiTextColorHex = p[Keys.UI_TEXT_HEX] ?: "",
            uiControlTextColorHex = p[Keys.UI_CONTROL_TEXT_HEX] ?: "",
            cardStyle = CardStyle.fromCode(p[Keys.CARD_STYLE] ?: "none"),
            apiKeys = splitLines(keysRaw),
            apiKeyIndex = p[Keys.API_KEY_INDEX] ?: 0,
            keywords = splitLines(p[Keys.KEYWORDS] ?: ""),
            keywordsChinese = splitLines(p[Keys.KEYWORDS_ZH] ?: ""),
            keywordsRemoteUrl = SecretCodec.decrypt(p[Keys.KEYWORDS_URL] ?: ""),
            keywordFilters = splitLines(p[Keys.KEYWORD_FILTERS] ?: ""),
            useKeywords = p[Keys.USE_KEYWORDS] ?: true,
            jumpModeEnabled = p[Keys.JUMP_MODE] ?: false,
            jumpKeywords = splitLines(p[Keys.JUMP_KEYWORDS] ?: ""),
            jumpKeywordIndex = p[Keys.JUMP_KEYWORD_INDEX] ?: 0,
            naturalLawEnabled = p[Keys.NATURAL_LAW] ?: false,
            naturalLawRetainedKeywords = splitLines(p[Keys.NATURAL_LAW_RETAINED] ?: ""),
            naturalLawRecommendedKeywords = splitLines(p[Keys.NATURAL_LAW_RECOMMENDED] ?: ""),
            annihilationModeEnabled = p[Keys.ANNIHILATION_MODE] ?: false,
            annihilationEpoch = (p[Keys.ANNIHILATION_EPOCH] ?: 1).coerceAtLeast(1),
            illusionModeEnabled = p[Keys.ILLUSION_MODE] ?: false,
            networkFallbackEnabled = p[Keys.NET_FALLBACK] ?: p[Keys.LEGACY_FALLBACK] ?: true,
            fallbackApiUrl = SecretCodec.decrypt(p[Keys.FALLBACK_API] ?: ""),
            localFallbackEnabled = p[Keys.LOCAL_FALLBACK] ?: true,
            forceLocalMode = p[Keys.FORCE_LOCAL] ?: false,
            localFallbackDir = p[Keys.LOCAL_DIR] ?: "",
            localFallbackDirUri = p[Keys.LOCAL_DIR_URI] ?: "",
            leapModeEnabled = p[Keys.LEAP_MODE] ?: false,
            bgApiUrl = SecretCodec.decrypt(p[Keys.BG_API] ?: ""),
            bgLocalPath = p[Keys.BG_LOCAL] ?: "",
            bgMode = BgMode.fromCode(p[Keys.BG_MODE] ?: "auto"),
            lastCategory = p[Keys.LAST_CAT] ?: "zr",
            keywordIndex = p[Keys.KEYWORD_INDEX] ?: 0,
            lastChangeAt = p[Keys.LAST_CHANGE_AT] ?: 0L,
            pinHash = p[Keys.PIN_HASH] ?: "",
            pinEnabled = p[Keys.PIN_ENABLED] ?: false,
            patternHash = p[Keys.PATTERN_HASH] ?: "",
            biometricUnlockEnabled = p[Keys.BIOMETRIC_UNLOCK] ?: false,
            accelModeEnabled = p[Keys.ACCEL_MODE] ?: false,
            accelPrivacyAccepted = p[Keys.ACCEL_PRIVACY] ?: false,
            accelNodesRemoteUrl = SecretCodec.decrypt(p[Keys.ACCEL_NODES_URL] ?: ""),
            proxyEnabled = p[Keys.PROXY_ENABLED] ?: false,
            proxyType = ProxyType.fromCode(p[Keys.PROXY_TYPE] ?: "http"),
            proxyHost = p[Keys.PROXY_HOST] ?: "",
            proxyPort = p[Keys.PROXY_PORT] ?: 0,
            proxyUser = p[Keys.PROXY_USER] ?: "",
            proxyPassword = SecretCodec.decrypt(p[Keys.PROXY_PASS] ?: ""),
            proxySubUrl = SecretCodec.decrypt(p[Keys.PROXY_SUB] ?: ""),
            proxyNodesJson = SecretCodec.decrypt(p[Keys.PROXY_NODES] ?: "[]"),
            proxySelectedNodeId = p[Keys.PROXY_NODE_ID] ?: "",
            proxySelectMode = ProxySelectMode.fromCode(p[Keys.PROXY_SEL_MODE] ?: "manual"),
            proxyAutoTestIntervalMinutes = (p[Keys.PROXY_AUTO_IV] ?: 30).coerceIn(5, 180),
            proxyLastAutoTestAt = p[Keys.PROXY_LAST_TEST] ?: 0L,
            superProxyEnabled = p[Keys.SUPER_PROXY] ?: false,
            superProxyBinPath = p[Keys.SUPER_PROXY_BIN] ?: "",
            superProxyConfigPath = p[Keys.SUPER_PROXY_CFG] ?: "",
            superProxySubUrl = SecretCodec.decrypt(p[Keys.SUPER_PROXY_SUB] ?: ""),
            superProxyArgs = p[Keys.SUPER_PROXY_ARGS] ?: "",
            superProxyLocalPort = (p[Keys.SUPER_PROXY_PORT] ?: 17890).coerceIn(1025, 65535),
            // 黑名单：标记文件存在则只认文件（空文件=空名单）；否则首次用 DataStore 迁移
            blacklistPackages = if (ProcessBridgePrefs.blacklistFileExists(context)) {
                ProcessBridgePrefs.readBlacklist(context)
            } else {
                splitLines(p[Keys.BLACKLIST] ?: "")
                    .filter { ProcessBridgePrefs.isValidPackageName(it) }
            },
            overviewMinimalMode = p[Keys.OVERVIEW_MINIMAL] ?: false,
            brainDumpMode = p[Keys.BRAIN_DUMP] ?: false,
            showWallpaperPreview = p[Keys.SHOW_WALLPAPER_PREVIEW] ?: true,
            changeCount = p[Keys.CHANGE_COUNT] ?: 0L,
            localFallbackUseCache = p[Keys.LOCAL_FB_CACHE] ?: true,
            localFallbackCacheSkipNewest = (p[Keys.LOCAL_FB_SKIP] ?: 3).coerceIn(0, 50),
            cloudBackupProvider = CloudBackupProvider.fromCode(p[Keys.CLOUD_PROVIDER] ?: "off"),
            cloudBackupUrl = p[Keys.CLOUD_URL] ?: "",
            cloudBackupUser = SecretCodec.decrypt(p[Keys.CLOUD_USER] ?: ""),
            cloudBackupPassword = SecretCodec.decrypt(p[Keys.CLOUD_PASS] ?: ""),
            cloudBackupPath = p[Keys.CLOUD_PATH] ?: "/jhsy_backup/",
            cloudBackupOrientSplit = p[Keys.CLOUD_ORIENT] ?: false,
            cloudBackupWifiOnly = p[Keys.CLOUD_WIFI] ?: true,
            locationAvoidEnabled = p[Keys.LOC_AVOID] ?: false,
            locationAvoidRadiusMeters = (p[Keys.LOC_RADIUS] ?: 10).coerceIn(5, 500),
            amapApiKey = SecretCodec.decrypt(p[Keys.AMAP_KEY] ?: ""),
            // 避让：文件存在则一律以文件为准（含 []），删除立刻对 :svc 生效
            avoidanceLocationsJson = ProcessBridgePrefs.effectiveAvoidLocationsJson(
                context,
                p[Keys.AVOID_LOCS] ?: "[]"
            ),
            locationFallbackEnabled = p[Keys.LOC_FALLBACK] ?: true,
            locationExtremeFallbackEnabled = p[Keys.LOC_EXTREME] ?: false,
            locationSavedPurity = p[Keys.LOC_SAVED_PURITY] ?: "",
            locationSavedForceLocal = p[Keys.LOC_SAVED_FORCE] ?: false,
            // 无避让点时不允许「在区内」为 true（读路径纠偏，防幽灵绿色模式）
            locationInAvoidZone = run {
                val rawIn = p[Keys.LOC_IN_ZONE] ?: false
                if (!rawIn) false
                else {
                    val j = ProcessBridgePrefs.effectiveAvoidLocationsJson(
                        context, p[Keys.AVOID_LOCS] ?: "[]"
                    )
                    val hasPts = runCatching {
                        org.json.JSONArray(j).length() > 0
                    }.getOrDefault(false)
                    rawIn && hasPts && (p[Keys.LOC_AVOID] ?: false)
                }
            },
            dataSaverEnabled = p[Keys.DATA_SAVER] ?: false
        )
    }

    suspend fun save(settings: AppSettings) {
        // 无避让点或关闭定位避让：强制清除「在区内」残留，避免绿色模式幽灵生效
        var settings = settings
        val locsEmpty = runCatching {
            val j = ProcessBridgePrefs.effectiveAvoidLocationsJson(context, settings.avoidanceLocationsJson)
            settings.copy(avoidanceLocationsJson = j).avoidanceLocations().isEmpty()
        }.getOrDefault(settings.avoidanceLocations().isEmpty())
        if ((!settings.locationAvoidEnabled || locsEmpty) && settings.locationInAvoidZone) {
            val restored = if (settings.locationSavedPurity.isNotBlank()) {
                com.kers.killove.jhsy.domain.Purity.fromCode(settings.locationSavedPurity)
            } else settings.purity
            settings = settings.copy(
                locationInAvoidZone = false,
                purity = restored,
                forceLocalMode = settings.locationSavedForceLocal,
                locationSavedPurity = "",
                locationSavedForceLocal = false,
                avoidanceLocationsJson = if (locsEmpty) "[]" else settings.avoidanceLocationsJson
            )
        }
        // 黑名单以本次传入列表为准（用户取消勾选必须能删掉），写 DataStore 后 sync 会整文件覆盖桥接文件
        context.dataStore.edit { p ->
            p[Keys.ENABLED] = settings.enabled
            p[Keys.INTERVAL] = settings.intervalMinutes.coerceIn(5, 180)
            p[Keys.CACHE_RETENTION] = settings.cacheRetention.code
            p[Keys.PURITY] = settings.purity.code
            p[Keys.PURITY_FILTER] = settings.purityFilterEnabled
            p[Keys.SORTING] = settings.sorting.code
            p[Keys.GIT_SYNC_ENABLED] = settings.gitSyncEnabled
            p[Keys.GIT_USER] = settings.gitUserName
            p[Keys.GIT_EMAIL] = settings.gitUserEmail
            p[Keys.GIT_TOKEN] = SecretCodec.encrypt(settings.gitToken)
            p[Keys.GIT_REPO_CUSTOM] = settings.gitRepoCustom
            p[Keys.GIT_REPO] = settings.gitRepo
            p[Keys.GIT_BRANCH] = settings.gitBranch
            p[Keys.GIT_INTERVAL] = settings.gitUploadIntervalMinutes.coerceIn(0, 24 * 60)
            p[Keys.GIT_LAST_UP] = settings.gitLastUploadAt
            p[Keys.GIT_LAST_DOWN] = settings.gitLastDownloadAt
            p[Keys.GIT_S_BASIC] = settings.gitSyncBasic
            p[Keys.GIT_S_KEYS] = settings.gitSyncApiKeys
            p[Keys.GIT_S_KW] = settings.gitSyncKeywords
            p[Keys.GIT_S_JUMP] = settings.gitSyncJump
            p[Keys.GIT_S_DEST] = settings.gitSyncDestiny
            p[Keys.GIT_S_BLACK] = settings.gitSyncBlacklist
            p[Keys.GIT_S_LOC] = settings.gitSyncLocation
            p[Keys.GIT_S_PROXY] = settings.gitSyncProxy
            p[Keys.GIT_S_TRANS] = settings.gitSyncTranslate
            p[Keys.GIT_S_UI] = settings.gitSyncUi
            p[Keys.DESTINY_ENABLED] = settings.destinyEnabled
            p[Keys.DESTINY_RULES] = settings.destinyRulesJson
            p[Keys.CATEGORY] = settings.categoryMode.code
            p[Keys.TARGET] = settings.target.name
            p[Keys.RES_MODE] = settings.resolutionMode.code
            p[Keys.MIN_W] = settings.minWidth
            p[Keys.MIN_H] = settings.minHeight
            p[Keys.FGS] = settings.useForegroundService
            p[Keys.SKIP_OFF] = settings.skipWhenScreenOff
            p[Keys.ORIENT_FILTER] = settings.orientationFilter.code
            p[Keys.ASPECT_RATIO_ON] = settings.aspectRatioFilterEnabled
            p[Keys.ASPECT_RATIO_MIN] = settings.aspectRatioMin
            p[Keys.ASPECT_RATIO_MAX] = settings.aspectRatioMax
            p[Keys.FIT_MODE] = settings.fitMode.code
            p[Keys.ISOLATE_HL] = settings.isolateHomeLock
            p[Keys.POWER_SAVE] = settings.powerSaveEnabled
            p[Keys.POWER_SAVE_TH] = settings.powerSaveBatteryThreshold.coerceIn(5, 50)
            p[Keys.SUPER_SERVICE] = settings.superServiceEnabled
            p[Keys.TRANS_PROVIDER] = settings.translateProvider.code
            p[Keys.TRANS_KEY] = SecretCodec.encrypt(settings.translateApiKey)
            p[Keys.TRANS_SECRET] = SecretCodec.encrypt(settings.translateSecret)
            p[Keys.TRANS_REGION] = settings.translateRegion
            p[Keys.AI_ENABLED] = settings.aiEnabled
            p[Keys.TRANS_AI_MODE] = settings.translateAiMode
            p[Keys.TRANS_AI_KEY] = SecretCodec.encrypt(settings.translateAiApiKey)
            p[Keys.TRANS_AI_BASE] = settings.translateAiBaseUrl
            p[Keys.TRANS_AI_MODEL] = settings.translateAiModel
            p[Keys.DUAL_TRANSLATE] = settings.dualChannelTranslate
            p[Keys.MODEL_TRANSLATE_LIMIT] = settings.modelTranslateDailyLimit.coerceAtLeast(0)
            p[Keys.AI_PROVIDERS] = SecretCodec.encrypt(settings.aiProvidersJson)
            p[Keys.AI_MODELS] = SecretCodec.encrypt(settings.aiModelsJson)
            p[Keys.AI_PROJECTS] = SecretCodec.encrypt(settings.aiProjectGroupsJson)
            p[Keys.PAST_LIFE] = settings.pastLifeEnabled
            p[Keys.PAST_LIFE_DEEP] = settings.pastLifeDeepExplore
            p[Keys.PAST_LIFE_SPLIT] = settings.pastLifeIsolateSplit
            p[Keys.UI_SCRIM] = settings.uiScrimAlpha.coerceIn(0.15f, 0.85f)
            p[Keys.UI_CARD] = settings.uiCardAlpha.coerceIn(0f, 0.7f)
            p[Keys.UI_TEXT] = settings.uiTextColor.code
            p[Keys.UI_TEXT_HEX] = settings.uiTextColorHex
            p[Keys.UI_CONTROL_TEXT_HEX] = settings.uiControlTextColorHex
            p[Keys.CARD_STYLE] = settings.cardStyle.code
            p[Keys.API_KEYS] = SecretCodec.encrypt(settings.apiKeys.joinToString("\n"))
            p[Keys.API_KEY_INDEX] = settings.apiKeyIndex
            p[Keys.KEYWORDS] = settings.keywords.joinToString("\n")
            p[Keys.KEYWORDS_ZH] = settings.keywordsChinese.joinToString("\n")
            p[Keys.KEYWORDS_URL] = SecretCodec.encrypt(settings.keywordsRemoteUrl)
            p[Keys.KEYWORD_FILTERS] = settings.keywordFilters.joinToString("\n")
            p[Keys.USE_KEYWORDS] = settings.useKeywords
            p[Keys.JUMP_MODE] = settings.jumpModeEnabled
            p[Keys.JUMP_KEYWORDS] = settings.jumpKeywords.joinToString("\n")
            p[Keys.JUMP_KEYWORD_INDEX] = settings.jumpKeywordIndex
            p[Keys.NATURAL_LAW] = settings.naturalLawEnabled
            p[Keys.NATURAL_LAW_RETAINED] = settings.naturalLawRetainedKeywords.joinToString("\n")
            p[Keys.NATURAL_LAW_RECOMMENDED] = settings.naturalLawRecommendedKeywords.joinToString("\n")
            p[Keys.ANNIHILATION_MODE] = settings.annihilationModeEnabled
            p[Keys.ANNIHILATION_EPOCH] = settings.annihilationEpoch.coerceAtLeast(1)
            p[Keys.ILLUSION_MODE] = settings.illusionModeEnabled
            p[Keys.NET_FALLBACK] = settings.networkFallbackEnabled
            p[Keys.FALLBACK_API] = SecretCodec.encrypt(settings.fallbackApiUrl)
            p[Keys.LOCAL_FALLBACK] = settings.localFallbackEnabled
            p[Keys.FORCE_LOCAL] = settings.forceLocalMode
            p[Keys.LOCAL_DIR] = settings.localFallbackDir
            p[Keys.LOCAL_DIR_URI] = settings.localFallbackDirUri
            p[Keys.LEAP_MODE] = settings.leapModeEnabled
            p[Keys.BG_API] = SecretCodec.encrypt(settings.bgApiUrl)
            p[Keys.BG_LOCAL] = settings.bgLocalPath
            p[Keys.BG_MODE] = settings.bgMode.code
            p[Keys.LAST_CAT] = settings.lastCategory
            p[Keys.KEYWORD_INDEX] = settings.keywordIndex
            p[Keys.LAST_CHANGE_AT] = settings.lastChangeAt
            p[Keys.PIN_HASH] = settings.pinHash
            p[Keys.PIN_ENABLED] = settings.pinEnabled
            p[Keys.PATTERN_HASH] = settings.patternHash
            p[Keys.BIOMETRIC_UNLOCK] = settings.biometricUnlockEnabled
            p[Keys.ACCEL_MODE] = settings.accelModeEnabled
            p[Keys.ACCEL_PRIVACY] = settings.accelPrivacyAccepted
            p[Keys.ACCEL_NODES_URL] = SecretCodec.encrypt(settings.accelNodesRemoteUrl)
            p[Keys.PROXY_ENABLED] = settings.proxyEnabled
            p[Keys.PROXY_HOST] = settings.proxyHost
            p[Keys.PROXY_PORT] = settings.proxyPort
            p[Keys.PROXY_USER] = settings.proxyUser
            p[Keys.PROXY_PASS] = SecretCodec.encrypt(settings.proxyPassword)
            p[Keys.PROXY_TYPE] = settings.proxyType.code
            p[Keys.PROXY_SUB] = SecretCodec.encrypt(settings.proxySubUrl)
            p[Keys.PROXY_NODES] = SecretCodec.encrypt(settings.proxyNodesJson)
            p[Keys.PROXY_NODE_ID] = settings.proxySelectedNodeId
            p[Keys.PROXY_SEL_MODE] = settings.proxySelectMode.code
            p[Keys.PROXY_AUTO_IV] = settings.proxyAutoTestIntervalMinutes.coerceIn(5, 180)
            p[Keys.PROXY_LAST_TEST] = settings.proxyLastAutoTestAt
            p[Keys.SUPER_PROXY] = settings.superProxyEnabled
            p[Keys.SUPER_PROXY_BIN] = settings.superProxyBinPath
            p[Keys.SUPER_PROXY_CFG] = settings.superProxyConfigPath
            p[Keys.SUPER_PROXY_SUB] = SecretCodec.encrypt(settings.superProxySubUrl)
            p[Keys.SUPER_PROXY_ARGS] = settings.superProxyArgs
            p[Keys.SUPER_PROXY_PORT] = settings.superProxyLocalPort.coerceIn(1025, 65535)
            p[Keys.BLACKLIST] = settings.blacklistPackages.joinToString("\n")
            p[Keys.OVERVIEW_MINIMAL] = settings.overviewMinimalMode
            p[Keys.BRAIN_DUMP] = settings.brainDumpMode
            p[Keys.SHOW_WALLPAPER_PREVIEW] = settings.showWallpaperPreview
            p[Keys.CHANGE_COUNT] = settings.changeCount
            p[Keys.LOCAL_FB_CACHE] = settings.localFallbackUseCache
            p[Keys.LOCAL_FB_SKIP] = settings.localFallbackCacheSkipNewest.coerceIn(0, 50)
            p[Keys.CLOUD_PROVIDER] = settings.cloudBackupProvider.code
            p[Keys.CLOUD_URL] = settings.cloudBackupUrl
            p[Keys.CLOUD_USER] = SecretCodec.encrypt(settings.cloudBackupUser)
            p[Keys.CLOUD_PASS] = SecretCodec.encrypt(settings.cloudBackupPassword)
            p[Keys.CLOUD_PATH] = settings.cloudBackupPath
            p[Keys.CLOUD_ORIENT] = settings.cloudBackupOrientSplit
            p[Keys.CLOUD_WIFI] = settings.cloudBackupWifiOnly
            p[Keys.LOC_AVOID] = settings.locationAvoidEnabled
            p[Keys.LOC_RADIUS] = settings.locationAvoidRadiusMeters.coerceIn(5, 500)
            p[Keys.AMAP_KEY] = SecretCodec.encrypt(settings.amapApiKey)
            p[Keys.AVOID_LOCS] = settings.avoidanceLocationsJson
            p[Keys.LOC_FALLBACK] = settings.locationFallbackEnabled
            p[Keys.LOC_EXTREME] = settings.locationExtremeFallbackEnabled
            p[Keys.LOC_SAVED_PURITY] = settings.locationSavedPurity
            p[Keys.LOC_SAVED_FORCE] = settings.locationSavedForceLocal
            p[Keys.LOC_IN_ZONE] = settings.locationInAvoidZone
            p[Keys.DATA_SAVER] = settings.dataSaverEnabled
        }
        ProcessBridgePrefs.sync(context, settings)
        ProxyHttp.applySettings(context, settings)
    }

    suspend fun setLastCategory(code: String) {
        context.dataStore.edit { it[Keys.LAST_CAT] = code }
    }

    suspend fun setKeywordIndex(index: Int) {
        context.dataStore.edit { it[Keys.KEYWORD_INDEX] = index }
    }

    suspend fun setJumpKeywordIndex(index: Int) {
        context.dataStore.edit { it[Keys.JUMP_KEYWORD_INDEX] = index }
        try {
            val p = context.dataStore.data.first()
            val list = splitLines(p[Keys.JUMP_KEYWORDS] ?: "")
            val retained = splitLines(p[Keys.NATURAL_LAW_RETAINED] ?: "")
            val recommended = splitLines(p[Keys.NATURAL_LAW_RECOMMENDED] ?: "")
            ProcessBridgePrefs.writeJumpKeywords(
                context, list, index = index, retained = retained, recommended = recommended
            )
        } catch (_: Exception) {
        }
    }

    suspend fun setAnnihilationEpoch(epoch: Int) {
        context.dataStore.edit { it[Keys.ANNIHILATION_EPOCH] = epoch.coerceAtLeast(1) }
    }

    suspend fun setJumpKeywords(list: List<String>) {
        context.dataStore.edit {
            it[Keys.JUMP_KEYWORDS] = list.joinToString("\n")
            it[Keys.JUMP_KEYWORD_INDEX] = 0
        }
        // :svc 写入后主进程 DataStore 不实时刷新，文件桥接供 UI 立即更新
        val retained = try {
            context.dataStore.data.first().let { p ->
                splitLines(p[Keys.NATURAL_LAW_RETAINED] ?: "")
            }
        } catch (_: Exception) { emptyList() }
        val recommended = try {
            context.dataStore.data.first().let { p ->
                splitLines(p[Keys.NATURAL_LAW_RECOMMENDED] ?: "")
            }
        } catch (_: Exception) { emptyList() }
        ProcessBridgePrefs.writeJumpKeywords(
            context, list, index = 0, retained = retained, recommended = recommended
        )
    }

    suspend fun setNaturalLawEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NATURAL_LAW] = enabled }
    }

    suspend fun setNaturalLawParts(retained: List<String>, recommended: List<String>) {
        context.dataStore.edit {
            it[Keys.NATURAL_LAW_RETAINED] = retained.joinToString("\n")
            it[Keys.NATURAL_LAW_RECOMMENDED] = recommended.joinToString("\n")
        }
        try {
            val p = context.dataStore.data.first()
            val list = splitLines(p[Keys.JUMP_KEYWORDS] ?: "")
            val idx = p[Keys.JUMP_KEYWORD_INDEX] ?: 0
            ProcessBridgePrefs.writeJumpKeywords(
                context, list, index = idx, retained = retained, recommended = recommended
            )
        } catch (_: Exception) {
        }
    }

    suspend fun setApiKeyIndex(index: Int) {
        context.dataStore.edit { it[Keys.API_KEY_INDEX] = index }
    }

    suspend fun setLastChangeAt(ts: Long) {
        context.dataStore.edit { it[Keys.LAST_CHANGE_AT] = ts }
    }

    suspend fun incrementChangeCount() {
        context.dataStore.edit { p ->
            p[Keys.CHANGE_COUNT] = (p[Keys.CHANGE_COUNT] ?: 0L) + 1L
        }
    }

    companion object {
        fun splitLines(raw: String): List<String> =
            raw.split('\n', ',', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
    }

    suspend fun saveBrainDumpBackup(json: String) {
        context.dataStore.edit { it[Keys.BRAIN_DUMP_BACKUP] = json }
    }

    suspend fun loadBrainDumpBackup(): String? {
        val p = context.dataStore.data.first()
        val s = p[Keys.BRAIN_DUMP_BACKUP] ?: return null
        return s.ifBlank { null }
    }

    suspend fun clearBrainDumpBackup() {
        context.dataStore.edit { it.remove(Keys.BRAIN_DUMP_BACKUP) }
    }
}
