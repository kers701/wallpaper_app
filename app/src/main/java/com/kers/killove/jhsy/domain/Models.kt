package com.kers.killove.jhsy.domain

enum class CategoryMode(val code: String, val label: String) {
    Zr("zr", "仅真人"),
    Dm("dm", "仅动漫"),
    Rotate("lh", "真人/动漫轮换");

    companion object {
        fun fromCode(code: String): CategoryMode =
            entries.find { it.code == code } ?: Rotate
    }
}

/** Wallhaven API sorting 参数。 */
enum class SearchSorting(val code: String, val label: String) {
    Relevance("relevance", "相关性"),
    Random("random", "随机"),
    Views("views", "浏览量"),
    Favorites("favorites", "收藏数"),
    Toplist("toplist", "排行榜");

    companion object {
        fun fromCode(code: String): SearchSorting =
            entries.find { it.code.equals(code.trim(), ignoreCase = true) } ?: Random
    }
}

enum class WallpaperTarget(val label: String) {
    Home("仅桌面"),
    Lock("仅锁屏"),
    Both("桌面+锁屏")
}

enum class ResolutionMode(val code: String, val label: String) {
    Device("zsy", "设备自适应"),
    Min15k("1.5k", "最低 1500×1500"),
    Custom("zdy", "自定义")
}

/**
 * Wallhaven 纯度三比特：SFW / Sketchy / NSFW（保守级 / 模糊级 / 限制级）。
 * 代码位序：第1位 SFW、第2位 Sketchy、第3位 NSFW。
 */
enum class Purity(
    val code: String,
    val label: String,
    val sfw: Boolean,
    val sketchy: Boolean,
    val nsfw: Boolean
) {
    SfwOnly("100", "仅保守级", true, false, false),
    SketchyOnly("010", "仅模糊级", false, true, false),
    NsfwOnly("001", "仅限制级", false, false, true),
    SfwSketchy("110", "保守+模糊", true, true, false),
    SfwNsfw("101", "保守+限制", true, false, true),
    SketchyNsfw("011", "模糊+限制", false, true, true),
    All("111", "全部级别", true, true, true);

    /** 兼容旧名称 */
    companion object {
        val R8 = SfwOnly
        val R13 = SfwSketchy
        val R18 = All
        val Only13 = SketchyOnly
        val Only18 = NsfwOnly
        val R18D = SketchyNsfw

        fun fromCode(code: String): Purity {
            val c = code.trim().padStart(3, '0').take(3)
            return entries.find { it.code == c } ?: SfwSketchy
        }

        /** 由三个开关组合；全关返回 null（表示未选） */
        fun fromFlags(sfw: Boolean, sketchy: Boolean, nsfw: Boolean): Purity? {
            if (!sfw && !sketchy && !nsfw) return null
            val code = "${if (sfw) '1' else '0'}${if (sketchy) '1' else '0'}${if (nsfw) '1' else '0'}"
            return fromCode(code)
        }

        /** 完全随机（至少一档开启） */
        fun randomAny(): Purity = entries.random()
    }
}

/** 方向过滤：无 / 过滤横屏(只要竖屏) / 过滤竖屏(只要横屏) */
enum class OrientationFilter(val code: String, val label: String) {
    None("none", "无过滤"),
    NoLandscape("no_land", "横屏过滤（仅竖屏）"),
    NoPortrait("no_port", "竖屏过滤（仅横屏）");

    companion object {
        fun fromCode(code: String): OrientationFilter =
            entries.find { it.code == code } ?: None
    }
}

/** 壁纸铺满方式（对齐 Windows 桌面选项） */
enum class WallpaperFitMode(val code: String, val label: String) {
    /** 等比放大至铺满屏幕，多出的边缘不显示（Windows「填充」） */
    Fill("fill", "填充"),
    /** 完整显示，可能留边 */
    Fit("fit", "适应"),
    /** 拉伸到屏幕尺寸（可能变形） */
    Stretch("stretch", "拉伸"),
    /** 以原始像素大小重复绘制（Windows「平铺」） */
    Tile("tile", "平铺"),
    /** 原图居中，超出画布的部分裁掉（Windows「居中」） */
    Center("center", "居中"),
    /** 在整个壁纸画布上显示一张连续图片（Windows「跨区」） */
    Span("span", "跨区");

    companion object {
        fun fromCode(code: String): WallpaperFitMode =
            entries.find { it.code == code } ?: Fill
    }
}

enum class TranslateProvider(val code: String, val label: String) {
    Off("off", "关闭翻译"),
    Google("google", "谷歌翻译"),
    Microsoft("microsoft", "微软翻译"),
    Tencent("tencent", "腾讯翻译");

    companion object {
        fun fromCode(code: String): TranslateProvider =
            entries.find { it.code == code } ?: Off
    }
}

enum class BgMode(val code: String, val label: String) {
    Auto("auto", "系统壁纸/莫奈"),
    Api("api", "API 链接"),
    Local("local", "本地路径"),
    Monet("monet", "莫奈取色");

    companion object {
        fun fromCode(code: String): BgMode =
            entries.find { it.code == code } ?: Auto
    }
}

/** 文字颜色预设 */
enum class UiTextColor(val code: String, val label: String, val argb: Long) {
    White("white", "白色", 0xFFFFFFFF),
    SoftWhite("soft", "柔白", 0xFFE8E8E8),
    LightGray("gray", "浅灰", 0xFFB0B0B0),
    Warm("warm", "暖米", 0xFFFFF3E0),
    Cyan("cyan", "浅青", 0xFFB2EBF2),
    Pink("pink", "浅粉", 0xFFF8BBD0);

    companion object {
        fun fromCode(code: String): UiTextColor =
            entries.find { it.code == code } ?: White
    }
}


/** 更换触发方式 */
enum class TriggerType(val code: String, val label: String) {
    /** App 内「立即更换」或通知「立即更换」 */
    Manual("manual", "手动"),
    /** 前台服务周期到期自动更换 */
    Auto("auto", "定时"),
    /** 亮屏 / 解锁时发现已到期补换 */
    ScreenOn("screen_on", "亮屏补换"),
    /** WorkManager 单次调度补跑 */
    Worker("worker", "调度补跑"),
    /** 开机 / 包替换后调度拉起 */
    Boot("boot", "开机"),
    /** 其它或旧数据 */
    Unknown("unknown", "其它");

    companion object {
        fun fromCode(code: String): TriggerType =
            entries.find { it.code == code }
                ?: when (code) {
                    "manual" -> Manual
                    "auto" -> Auto
                    else -> Unknown
                }
    }
}

/** 云备份提供方 */

/** 板块子主题美化（全局同步到所有页面卡片） */
enum class CardStyle(val code: String, val label: String) {
    None("none", "无"),
    LiquidGlass("liquid_glass", "液态玻璃"),
    GaussianBlur("gaussian_blur", "高斯模糊"),
    Fog("fog", "雾化");

    companion object {
        fun fromCode(code: String): CardStyle =
            entries.find { it.code == code } ?: None
    }
}

enum class CloudBackupProvider(val code: String, val label: String) {
    Off("off", "关闭"),
    WebDav("webdav", "WebDAV"),
    OneDrive("onedrive", "OneDrive"),
    GoogleDrive("gdrive", "Google 云盘");

    companion object {
        fun fromCode(code: String): CloudBackupProvider =
            entries.find { it.code == code } ?: Off
    }
}

/** 定位避让点 */
data class AvoidanceLocation(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double
)


enum class ProxyType(val code: String, val label: String) {
    Http("http", "HTTP"),
    Socks5("socks5", "SOCKS5");
    companion object {
        fun fromCode(c: String) = entries.find { it.code.equals(c, true) } ?: Http
    }
}

enum class ProxySelectMode(val code: String, val label: String) {
    Manual("manual", "手动选择"),
    Auto("auto", "自动优选");
    companion object {
        fun fromCode(c: String) = entries.find { it.code.equals(c, true) } ?: Manual
    }
}

/** 代理节点（HTTP / SOCKS5） */
data class ProxyNode(
    val id: String,
    val name: String,
    val type: ProxyType = ProxyType.Http,
    val host: String,
    val port: Int,
    val user: String = "",
    val password: String = "",
    /** -1 未测；-2 失败；>=0 毫秒 */
    val latencyMs: Long = -1L
)


/** 命运先机：时段内劫持纯度策略 */
enum class DestinyMode(val code: String, val label: String) {
    Health("health", "健康模式"),
    Heartbeat("heartbeat", "心跳模式"),
    User("user", "用户配置"),
    Custom("custom", "自定义劫持");

    companion object {
        fun fromCode(code: String): DestinyMode =
            entries.find { it.code == code } ?: User
    }
}

/**
 * 一条命运先机规则。
 * @param weekdays 1=周一 … 7=周日
 * @param startMinutes / endMinutes 从 0:00 起的分钟数 0～1439；若 end < start 视为跨午夜
 * @param priority 0～999，数字越小优先
 * @param confidence 置信度；同优先级时数字越大越优先；强制切换减 1，拒绝强制加 1
 * @param suppressedUntilEpoch 本时段强制跳过截止时间（毫秒）；0 表示未压制
 * @param remainingUses 生效次数；-1=无限（不衰减）；>0 每完成一个时段周期减 1，到 0 自动删除
 * @param dateRangeEnabled / weekdaysEnabled / timeEnabled 三维开关；匹配顺序：日期→星期→时间
 *   全部关闭则规则无效；关闭时间视为全天；关闭星期不限星期；关闭日期不限年月日
 * @param startYmd / endYmd 闭区间日期 YYYYMMDD；仅 dateRangeEnabled 时参与匹配
 * 冲突判定：先优先级 → 再置信度 → 再修改/创建时间
 */
data class DestinyRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val priority: Int = 100,
    val confidence: Int = 0,
    val startMinutes: Int = 0,
    val endMinutes: Int = 60,
    val weekdays: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    val mode: DestinyMode = DestinyMode.User,
    val customPurityCode: String = "110",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** 强制切换后：当前命中时段结束前不再生效 */
    val suppressedUntilEpoch: Long = 0L,
    /** -1 无限；正整数为剩余生效周期数 */
    val remainingUses: Int = -1,
    val dateRangeEnabled: Boolean = false,
    /** YYYYMMDD，如 20260909 */
    val startYmd: Int = 0,
    val endYmd: Int = 0,
    /** 默认 true，兼容旧配置 */
    val weekdaysEnabled: Boolean = true,
    val timeEnabled: Boolean = true
) {
    fun customPurity(): Purity = Purity.fromCode(customPurityCode)

    fun startLabel(): String = "%02d:%02d".format(startMinutes / 60, startMinutes % 60)
    fun endLabel(): String = "%02d:%02d".format(endMinutes / 60, endMinutes % 60)

    fun isSuppressed(now: Long = System.currentTimeMillis()): Boolean =
        suppressedUntilEpoch > 0L && now < suppressedUntilEpoch

    fun ymdLabel(ymd: Int): String {
        if (ymd < 10000101) return "—"
        val y = ymd / 10000
        val m = (ymd / 100) % 100
        val d = ymd % 100
        return "%d年%d月%d日".format(y, m, d)
    }

    fun dateRangeLabel(): String =
        if (!dateRangeEnabled) "" else "${ymdLabel(startYmd)}～${ymdLabel(endYmd)}"
}


/** 图片缓存与更换记录保留策略（同步生效） */
enum class CacheRetention(val code: String, val label: String, val maxAgeMs: Long) {
    /** 随用随清：几乎不保留历史与缓存文件 */
    Off("off", "关闭（随用随清）", 0L),
    Hours6("6h", "六小时", 6L * 60 * 60 * 1000),
    Day1("1d", "一天", 24L * 60 * 60 * 1000),
    Day3("3d", "三天", 3L * 24 * 60 * 60 * 1000),
    Day7("7d", "七天", 7L * 24 * 60 * 60 * 1000);

    companion object {
        fun fromCode(code: String): CacheRetention =
            entries.find { it.code.equals(code, ignoreCase = true) } ?: Day7
    }
}

data class AppSettings(
    val enabled: Boolean = false,
    val intervalMinutes: Int = 10,
    /** 图片缓存与更换记录保留时长（同步） */
    val cacheRetention: CacheRetention = CacheRetention.Day7,
    val purity: Purity = Purity.R13,
    /** 是否启用纯度筛选；关闭则每次更换在全部合法组合中完全随机 */
    val purityFilterEnabled: Boolean = false,
    val categoryMode: CategoryMode = CategoryMode.Rotate,
    val sorting: SearchSorting = SearchSorting.Random,
    val target: WallpaperTarget = WallpaperTarget.Both,
    val resolutionMode: ResolutionMode = ResolutionMode.Device,
    val minWidth: Int = 1080,
    val minHeight: Int = 1920,
    val useForegroundService: Boolean = false,
    val skipWhenScreenOff: Boolean = false,

    /** 方向过滤（三选一） */
    val orientationFilter: OrientationFilter = OrientationFilter.None,
    /**
     * 宽高比过滤（width/height）。
     * 开启后按 [aspectRatioMin]～[aspectRatioMax] 过滤；≤0 表示该端不限制。
     * 两端都不限制时视为关闭。
     */
    val aspectRatioFilterEnabled: Boolean = false,
    /** 最低宽高比（宽÷高），≤0 不限制 */
    val aspectRatioMin: Float = 0f,
    /** 最高宽高比（宽÷高），≤0 不限制 */
    val aspectRatioMax: Float = 0f,
    /** 壁纸铺满方式 */
    val fitMode: WallpaperFitMode = WallpaperFitMode.Fill,
    /** 桌面/锁屏隔离：先下一张设桌面，再下一张设锁屏（可用不同关键词） */
    val isolateHomeLock: Boolean = false,

    /** 省电模式：电量低于阈值时暂停自动更换，恢复后继续；充电时忽略 */
    val powerSaveEnabled: Boolean = false,
    /** 省电阈值 5～50，默认 20 */
    val powerSaveBatteryThreshold: Int = 20,

    /** 超级服务：独立进程 + Root/无障碍保活 */
    val superServiceEnabled: Boolean = false,

    /** 翻译（仅展示/日志，不改搜索词） */
    val translateProvider: TranslateProvider = TranslateProvider.Off,
    val translateApiKey: String = "",
    val translateSecret: String = "",
    val translateRegion: String = "global",
    /**
     * 启用 AI（前世今生 / 自然法则等非翻译能力）。
     * 与 [translateAiMode] 独立：智能翻译只影响关键词翻译展示。
     */
    val aiEnabled: Boolean = false,
    /** AI 智能翻译：仅影响关键词中文展示/日志，不控制其它 AI 功能 */
    val translateAiMode: Boolean = false,
    val translateAiApiKey: String = "",
    /** OpenAI 兼容接口，如 https://api.openai.com/v1 或中转 */
    val translateAiBaseUrl: String = "https://api.openai.com/v1",
    val translateAiModel: String = "gpt-4o-mini",
    /** 双通道翻译：普通翻译优先，失败再走智能模型（默认 → 兜底） */
    val dualChannelTranslate: Boolean = false,
    /** 双通道下每天最多用模型翻译的词条数；0 = 不限额 */
    val modelTranslateDailyLimit: Int = 0,
    /** 多 AI 提供商配置 JSON */
    val aiProvidersJson: String = "[]",
    /** 模型组 JSON */
    val aiModelsJson: String = "[]",
    /** 项目组 JSON：每个 AI 功能的默认生效模型 + 兜底模型顺序 */
    val aiProjectGroupsJson: String = "",
    /** 前世今生：需跃迁模式；更换后用 AI 描述本次词与前后词关系 */
    val pastLifeEnabled: Boolean = false,
    /** 深入探索：主词+本图/上图标签为辅助词，段落 200～300 字 */
    val pastLifeDeepExplore: Boolean = false,
    /** 前世今生分栏：仅桌面锁屏隔离时可用，桌面/锁屏各三段 */
    val pastLifeIsolateSplit: Boolean = false,

    /** UI 遮罩透明度 0.15～0.85 */
    val uiScrimAlpha: Float = 0.52f,
    /** 卡片半透明程度 0～0.7（越高越不透明） */
    val uiCardAlpha: Float = 0.28f,
    val uiTextColor: UiTextColor = UiTextColor.White,
    /** 普通文字自定义颜色，ARGB 十六进制；空值时兼容 uiTextColor 预设 */
    val uiTextColorHex: String = "",
    /** 按钮与开关文字/控件色，ARGB 十六进制；空值时跟随普通文字 */
    val uiControlTextColorHex: String = "",
    /** 板块美化：液态玻璃 / 高斯模糊 / 雾化 / 无 */
    val cardStyle: CardStyle = CardStyle.None,

    val apiKeys: List<String> = emptyList(),
    val apiKeyIndex: Int = 0,

    val keywords: List<String> = emptyList(),
    /** 中文关键词草稿：同步时经翻译 API 译成英文并追加到 keywords */
    val keywordsChinese: List<String> = emptyList(),
    val keywordsRemoteUrl: String = "",
    /** Wallhaven 搜索排除词；每行一项，支持带空格的词组。 */
    val keywordFilters: List<String> = emptyList(),
    val useKeywords: Boolean = true,

    val jumpModeEnabled: Boolean = false,
    val jumpKeywords: List<String> = emptyList(),
    val jumpKeywordIndex: Int = 0,
    /** 自然法则：AI 推荐词随机替换一半跃迁标签 */
    val naturalLawEnabled: Boolean = false,
    /** 自然法则最近一轮保留的原跃迁词 */
    val naturalLawRetainedKeywords: List<String> = emptyList(),
    /** 自然法则最近一轮 AI 推荐并替换进来的词 */
    val naturalLawRecommendedKeywords: List<String> = emptyList(),
    /** 湮灭模式（仅跃迁开启时有效）：用过的词写入缓存，跃迁提取时排除 */
    val annihilationModeEnabled: Boolean = false,
    /** 当前湮灭纪元（从 1 起；全部命中清空或强制清空时 +1） */
    val annihilationEpoch: Int = 1,
    /**
     * 虚妄模式（需跃迁+湮灭均开启）：
     * 清洗后先虚妄（含本次搜索词者入虚妄），再湮灭；湮灭为最后过滤节点。
     */
    val illusionModeEnabled: Boolean = false,

    val networkFallbackEnabled: Boolean = true,
    val fallbackApiUrl: String = "",

    val localFallbackEnabled: Boolean = true,
    val forceLocalMode: Boolean = false,
    val localFallbackDir: String = "",
    /** 用户通过系统文件夹选择器授权该目录的 SAF tree URI（用于写入上传的壁纸，Android 11+ 需要） */
    val localFallbackDirUri: String = "",

    /** 跃升模式：按 wallpaperc 的 5 种关键词选取逻辑轮换（不影响跃迁/湮灭/虚妄列表） */
    val leapModeEnabled: Boolean = false,

    val bgApiUrl: String = "",
    val bgLocalPath: String = "",
    val bgMode: BgMode = BgMode.Auto,

    val lastCategory: String = "zr",
    val keywordIndex: Int = 0,
    val lastChangeAt: Long = 0L,

    val pinHash: String = "",
    val pinEnabled: Boolean = false,
    /** 图案锁哈希（点序编码后 SHA-256） */
    val patternHash: String = "",
    /** 允许生物识别解锁（指纹/面容，需系统已录入） */
    val biometricUnlockEnabled: Boolean = false,

    /**
     * 加速模式：从内置/配置的中转节点随机选用，仅本应用网络。
     * 与 [proxyEnabled] 互斥；开启前须同意隐私与安全声明。
     */
    val accelModeEnabled: Boolean = false,
    /** 用户已阅读并同意加速模式安全/隐私声明 */
    val accelPrivacyAccepted: Boolean = false,
    /** 可选：远程加速节点 JSON 地址（http/https），启动或开启时拉取 */
    val accelNodesRemoteUrl: String = "",

    /** 代理：HTTP/SOCKS5；开启且填了地址后走代理；失败或未开则系统直连 */
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.Http,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUser: String = "",
    val proxyPassword: String = "",
    /** 订阅链接（http/https），导入后写入 proxyNodesJson */
    val proxySubUrl: String = "",
    val proxyNodesJson: String = "[]",
    val proxySelectedNodeId: String = "",
    val proxySelectMode: ProxySelectMode = ProxySelectMode.Manual,
    /** 自动测速间隔（分钟），5～180 */
    val proxyAutoTestIntervalMinutes: Int = 30,
    val proxyLastAutoTestAt: Long = 0L,

    /**
     * 超级代理（仅本应用）：Root 启动自定义内核，监听 127.0.0.1:superProxyLocalPort。
     * 开启后 ProxyHttp 优先走本地端口，不启用 TUN/全局劫持。
     * 配置优先级：superProxyConfigPath（存在） > superProxySubUrl 自动生成 Clash 默认配置。
     */
    val superProxyEnabled: Boolean = false,
    val superProxyBinPath: String = "",
    /** 用户自定义配置路径；文件存在时优先于订阅自动配置 */
    val superProxyConfigPath: String = "",
    /** 订阅链接（http/https）；无自定义配置时自动生成 Clash Meta 默认 YAML */
    val superProxySubUrl: String = "",
    /** 启动参数，占位符 {bin} {config} {port} {workdir}；空则按内核名猜测 */
    val superProxyArgs: String = "",
    val superProxyLocalPort: Int = 17890,

    /** 前台黑名单包名：这些应用在前台时休眠不换壁纸 */
    val blacklistPackages: List<String> = emptyList(),
    /** 概览页极简模式：只显示概览，隐藏其它页 */
    val overviewMinimalMode: Boolean = false,
    /** 呆瓜模式：临时劫持部分设置，关闭后还原 */
    val brainDumpMode: Boolean = false,
    /** 概览页是否显示当前已应用壁纸预览 */
    val showWallpaperPreview: Boolean = true,
    /** 累计成功更换次数 */
    val changeCount: Long = 0L,

    /** 本地兜底时是否也从 wallpapers 缓存选取（排除最新若干张） */
    val localFallbackUseCache: Boolean = true,
    /** 从缓存选取时跳过最新 N 张 */
    val localFallbackCacheSkipNewest: Int = 3,

    /** 云备份 */
    val cloudBackupProvider: CloudBackupProvider = CloudBackupProvider.Off,
    val cloudBackupUrl: String = "",
    val cloudBackupUser: String = "",
    val cloudBackupPassword: String = "",
    val cloudBackupPath: String = "/jhsy_backup/",
    /** 横屏/竖屏壁纸分离备份（仅 WiFi） */
    val cloudBackupOrientSplit: Boolean = false,
    val cloudBackupWifiOnly: Boolean = true,

    /** 定位避让 */
    val locationAvoidEnabled: Boolean = false,
    /** 触发半径（米），默认 10，可调 5～500 */
    val locationAvoidRadiusMeters: Int = 10,
    val amapApiKey: String = "",
    val avoidanceLocationsJson: String = "[]",
    /** 绿色模式：进入避让区时锁定保守级+模糊级 (110) */
    val locationFallbackEnabled: Boolean = true,
    /** 定位极限回退：进入避让区仅用本地文件换壁纸 */
    val locationExtremeFallbackEnabled: Boolean = false,
    /** 进入避让区前保存的纯度 code，离开后恢复；空表示未锁定 */
    val locationSavedPurity: String = "",
    val locationSavedForceLocal: Boolean = false,
    val locationInAvoidZone: Boolean = false,

    /** 省流量：按当日缓存增量抬高间隔，≥20GB 今日停换 */
    val dataSaverEnabled: Boolean = false,


    // —— Git 云同步（5.0+）——
    val gitSyncEnabled: Boolean = false,
    val gitUserName: String = "",
    val gitUserEmail: String = "",
    val gitToken: String = "",
    /** 是否使用自定义仓库；关闭则使用 {用户名}/wallpaper_back */
    val gitRepoCustom: Boolean = false,
    /** owner/repo 或 https://github.com/owner/repo（仅 gitRepoCustom 时生效） */
    val gitRepo: String = "",
    val gitBranch: String = "main",
    /** 自动上传间隔（分钟）；0=仅手动 */
    val gitUploadIntervalMinutes: Int = 0,
    val gitLastUploadAt: Long = 0L,
    val gitLastDownloadAt: Long = 0L,
    /** 同步范围开关 */
    val gitSyncBasic: Boolean = true,
    val gitSyncApiKeys: Boolean = false,
    val gitSyncKeywords: Boolean = true,
    val gitSyncJump: Boolean = true,
    val gitSyncDestiny: Boolean = true,
    val gitSyncBlacklist: Boolean = true,
    val gitSyncLocation: Boolean = true,
    val gitSyncProxy: Boolean = false,
    val gitSyncTranslate: Boolean = false,
    val gitSyncUi: Boolean = true,

    /** 命运先机总开关 */
    val destinyEnabled: Boolean = false,
    /** 命运先机规则 JSON 数组 */
    val destinyRulesJson: String = "[]"
) {
    fun nextApiKey(): String? {
        val keys = apiKeys.map { it.trim() }.filter { it.isNotEmpty() }
        if (keys.isEmpty()) return null
        return keys[apiKeyIndex.mod(keys.size)]
    }

    fun fallbackApiUrls(): List<String> =
        fallbackApiUrl.split('\n', ',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && (it.startsWith("http://") || it.startsWith("https://")) }

    fun activeKeywords(): List<String> {
        if (!useKeywords) return emptyList()
        if (jumpModeEnabled && jumpKeywords.isNotEmpty()) return jumpKeywords
        return keywords
    }

    fun activeKeywordIndex(): Int {
        return if (jumpModeEnabled && jumpKeywords.isNotEmpty()) jumpKeywordIndex else keywordIndex
    }

    /** 将基础搜索词与 Wallhaven 排除词组合为 q 参数。 */
    fun wallhavenQuery(keyword: String?): String? {
        val base = keyword?.trim().orEmpty()
        val filters = keywordFilters.mapNotNull { raw ->
            val value = raw.trim().removePrefix("-").trim()
            if (value.isEmpty()) null
            else if (value.any(Char::isWhitespace)) {
                "-\"${value.replace("\"", "\\\"")}\""
            } else {
                "-$value"
            }
        }
        return (listOf(base).filter { it.isNotEmpty() } + filters)
            .joinToString(" ")
            .ifBlank { null }
    }

    val filterLandscape: Boolean get() = orientationFilter == OrientationFilter.NoLandscape
    val filterPortrait: Boolean get() = orientationFilter == OrientationFilter.NoPortrait
    val cropFill: Boolean get() = fitMode == WallpaperFitMode.Fill

    /** 宽高比是否落在设定区间内（未开启过滤时恒 true） */
    fun matchesAspectRatio(width: Int, height: Int): Boolean {
        val enabled = aspectRatioFilterEnabled && (aspectRatioMin > 0f || aspectRatioMax > 0f)
        if (!enabled) return true
        if (width <= 0 || height <= 0) return false
        val r = width.toDouble() / height.toDouble()
        if (aspectRatioMin > 0f && r < aspectRatioMin) return false
        if (aspectRatioMax > 0f && r > aspectRatioMax) return false
        return true
    }

    fun aspectRatioFilterLabel(): String {
        if (!aspectRatioFilterEnabled || (aspectRatioMin <= 0f && aspectRatioMax <= 0f)) return "宽高比：不限制"
        val lo = if (aspectRatioMin > 0f) "%.2f".format(aspectRatioMin) else "不限"
        val hi = if (aspectRatioMax > 0f) "%.2f".format(aspectRatioMax) else "不限"
        return "宽高比：$lo～$hi"
    }

    /** 距下次更换剩余分钟；未开启或未换过返回 -1 */
    fun minutesUntilNext(): Int {
        if (!enabled || lastChangeAt <= 0L) return -1
        val intervalMs = intervalMinutes.coerceIn(5, 180) * 60_000L
        val remain = lastChangeAt + intervalMs - System.currentTimeMillis()
        if (remain <= 0) return 0
        return ((remain + 59_999) / 60_000).toInt()
    }

    /** 下次更换时间戳；无效返回 0 */
    fun nextChangeAt(): Long {
        if (!enabled || lastChangeAt <= 0L) return 0L
        return lastChangeAt + intervalMinutes.coerceIn(5, 180) * 60_000L
    }


    fun proxyNodes(): List<ProxyNode> {
        if (proxyNodesJson.isBlank() || proxyNodesJson == "[]") return emptyList()
        return try {
            val arr = org.json.JSONArray(proxyNodesJson)
            val out = mutableListOf<ProxyNode>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val host = o.optString("host")
                val port = o.optInt("port", 0)
                if (host.isBlank() || port !in 1..65535) continue
                out.add(
                    ProxyNode(
                        id = o.optString("id").ifBlank { "${host}_$port" },
                        name = o.optString("name").ifBlank { "$host:$port" },
                        type = ProxyType.fromCode(o.optString("type", "http")),
                        host = host,
                        port = port,
                        user = o.optString("user"),
                        password = o.optString("password"),
                        latencyMs = o.optLong("latencyMs", -1L)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun selectedProxyNode(): ProxyNode? {
        val list = proxyNodes()
        if (list.isEmpty()) return null
        val id = proxySelectedNodeId
        return list.find { it.id == id } ?: list.firstOrNull()
    }

    fun avoidanceLocations(): List<AvoidanceLocation> {
        if (avoidanceLocationsJson.isBlank() || avoidanceLocationsJson == "[]") return emptyList()
        return try {
            val arr = org.json.JSONArray(avoidanceLocationsJson)
            val out = mutableListOf<AvoidanceLocation>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                val name = o.optString("name", id)
                val lat = o.optDouble("lat", Double.NaN)
                val lng = o.optDouble("lng", Double.NaN)
                if (!lat.isNaN() && !lng.isNaN()) {
                    out.add(AvoidanceLocation(id, name, lat, lng))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}


data class WallpaperItem(
    val id: String,
    val pathUrl: String,
    val thumbsUrl: String?,
    val width: Int,
    val height: Int,
    val purity: String,
    val category: String,
    val source: String = "wallhaven",
    val tags: List<String> = emptyList(),
    val fileSize: Long = 0L,
    val prefetchedBytes: ByteArray? = null
)

sealed class ChangeResult {
    data class Success(val item: WallpaperItem, val localPath: String, val detail: String = "") : ChangeResult()
    data class Failure(val message: String) : ChangeResult()
}

/** AI 模型是否已配置（多配置模型组或旧单字段） */
fun AppSettings.aiModelConfigured(): Boolean =
    com.kers.killove.jhsy.domain.AiRouter.hasAnyConfigured(this)

/** AI 功能是否可用（已启用 + 已配置模型）；不含「仅智能翻译」 */
fun AppSettings.aiReady(): Boolean =
    aiEnabled && aiModelConfigured()
