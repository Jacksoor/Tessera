package app.tessera.logic.category

/**
 * Canonical categories used for suggestions. Tabs are matched to these by name/synonyms.
 * [defaultTabName] and [synonyms] are matching keys; the app shows its own translated tab names.
 */
enum class AppCategory(val defaultTabName: String, val synonyms: List<String>) {
    GAMES("Games", listOf("game", "games", "spiele", "spiel", "gaming", "play")),
    MUSIC("Music", listOf("music", "audio", "musik", "podcast", "podcasts", "radio", "sound")),
    VIDEO("Video", listOf("video", "videos", "tv", "movies", "film", "filme", "streaming", "entertainment", "unterhaltung")),
    PHOTOS("Photos", listOf("photo", "photos", "foto", "fotos", "camera", "kamera", "images", "bilder", "gallery", "galerie")),
    SOCIAL("Social", listOf("social", "soziale", "sozial", "chat", "messaging", "messenger", "communication", "kommunikation", "nachrichten")),
    NEWS("News", listOf("news", "nachrichten", "zeitung", "reading", "lesen", "magazines")),
    TRAVEL("Travel", listOf("maps", "travel", "navigation", "karten", "reisen", "transport", "mobility", "mobilität", "verkehr")),
    PRODUCTIVITY("Productivity", listOf("productivity", "produktivität", "work", "arbeit", "office", "büro", "business", "tools", "werkzeuge")),
    FINANCE("Finance", listOf("finance", "finanzen", "banking", "bank", "money", "geld", "payment")),
    SHOPPING("Shopping", listOf("shopping", "einkaufen", "shop", "store", "food", "essen", "delivery")),
    HEALTH("Health", listOf("health", "gesundheit", "fitness", "sport", "sports")),
    UTILITIES("Utilities", listOf("utilities", "system", "tools", "werkzeuge", "tools & system", "dienstprogramme", "settings")),
    ACCESSIBILITY("Accessibility", listOf("accessibility", "bedienungshilfen")),
}

/** Minimal app description (independent from Android types). */
data class AppDescriptor(
    val packageName: String,
    val label: String,
    /** `ApplicationInfo.category`, or -1 / null when undefined. */
    val androidCategory: Int? = null,
)

data class TabDescriptor(
    val id: Long,
    val name: String,
    /** Package names of apps currently in this tab. */
    val memberPackages: Set<String>,
    val sensitive: Boolean = false,
)

enum class SuggestionSource { SIBLING_PACKAGES, ANDROID_CATEGORY, PACKAGE_PATTERN, LABEL_PATTERN }

data class TabSuggestion(
    /** Existing tab to put the app in, or null if [category] has no matching tab yet. */
    val tabId: Long?,
    /** Category the suggestion is based on (null for sibling-based suggestions). */
    val category: AppCategory?,
    /** Name to show / to create the tab with if [tabId] is null. */
    val tabName: String,
    val confidence: Float,
    val source: SuggestionSource,
)

/**
 * Heuristics for "which drawer tab should this new app go into?". Order of evidence:
 * 1. apps from the same vendor (package prefix) already sorted into a tab → that tab;
 * 2. `ApplicationInfo.category` declared by the app;
 * 3. well-known package-name / label keywords.
 * Sensitive tabs are never suggested.
 */
object Categorizer {

    // ApplicationInfo.CATEGORY_* constants (API 26+)
    const val CATEGORY_UNDEFINED = -1
    const val CATEGORY_GAME = 0
    const val CATEGORY_AUDIO = 1
    const val CATEGORY_VIDEO = 2
    const val CATEGORY_IMAGE = 3
    const val CATEGORY_SOCIAL = 4
    const val CATEGORY_NEWS = 5
    const val CATEGORY_MAPS = 6
    const val CATEGORY_PRODUCTIVITY = 7
    const val CATEGORY_ACCESSIBILITY = 8

    fun fromAndroidCategory(category: Int?): AppCategory? = when (category) {
        CATEGORY_GAME -> AppCategory.GAMES
        CATEGORY_AUDIO -> AppCategory.MUSIC
        CATEGORY_VIDEO -> AppCategory.VIDEO
        CATEGORY_IMAGE -> AppCategory.PHOTOS
        CATEGORY_SOCIAL -> AppCategory.SOCIAL
        CATEGORY_NEWS -> AppCategory.NEWS
        CATEGORY_MAPS -> AppCategory.TRAVEL
        CATEGORY_PRODUCTIVITY -> AppCategory.PRODUCTIVITY
        CATEGORY_ACCESSIBILITY -> AppCategory.ACCESSIBILITY
        else -> null
    }

    /** Keyword → category; matched against package segments and the label (lower case). */
    private val keywords: List<Pair<Regex, AppCategory>> = listOf(
        "game|games|gaming|unity3d|supercell|king\\.|rovio|miniclip|gameloft|chess|sudoku|solitaire|puzzle|epicgames|mojang|nintendo|playrix" to AppCategory.GAMES,
        "music|spotify|deezer|soundcloud|tidal|podcast|pocketcasts|audible|shazam|radio|tunein|bandcamp|audio" to AppCategory.MUSIC,
        "youtube|netflix|primevideo|disney|twitch|vimeo|video|player|mediaplayer|vlc|plex|jellyfin|kodi|zdf|ardmediathek|joyn|waipu" to AppCategory.VIDEO,
        "camera|photo|photos|gallery|snapseed|lightroom|instagram\\.layout|vsco|picsart|scanner" to AppCategory.PHOTOS,
        "whatsapp|telegram|signal|threema|messenger|facebook|instagram|twitter|mastodon|tusky|reddit|discord|snapchat|tiktok|zhiliaoapp|linkedin|bluesky|skype|wechat|viber|messaging|social|chat" to AppCategory.SOCIAL,
        "news|tagesschau|spiegel|zeit|faz|sueddeutsche|bbc|nytimes|guardian|flipboard|feedly|rss|newsreader|kindle" to AppCategory.NEWS,
        "maps|navigation|navi|waze|transit|db\\.navigator|bahn|uber|bolt|lyft|flixbus|citymapper|komoot|airbnb|booking|tripadvisor|lufthansa|ryanair|flight|travel|osmand|here\\.app|parking|lime|sixt|freenow|mytaxi" to AppCategory.TRAVEL,
        "office|docs|sheets|slides|keep|notes|todo|tasks|calendar|mail|gmail|outlook|drive|dropbox|onedrive|notion|evernote|slack|teams|zoom|webex|trello|jira|confluence|onenote|excel|powerpoint|pdf|acrobat|obsidian|joplin|authenticator|1password|bitwarden|keepass|vpn" to AppCategory.PRODUCTIVITY,
        "bank|banking|sparkasse|comdirect|dkb|ing\\.|n26|revolut|paypal|wallet|finanz|finance|trade|traderepublic|scalable|crypto|coinbase|binance|klarna|vivid|commerzbank|volksbank|vr\\.|postbank|consorsbank|money" to AppCategory.FINANCE,
        "shop|shopping|amazon\\.mshop|amazon|ebay|kleinanzeigen|zalando|otto|aliexpress|temu|shein|wish|ikea|lieferando|wolt|deliveroo|ubereats|rewe|lidl|aldi|edeka|kaufland|dm\\.|rossmann|payback|idealo|vinted|etsy|store" to AppCategory.SHOPPING,
        "health|fitness|fit|strava|runtastic|adidas\\.running|garmin|fitbit|samsung\\.health|withings|sleep|calm|headspace|yoga|workout|medic|doctolib|erezept|tk\\.|aok|barmer|period|clue" to AppCategory.HEALTH,
        "settings|launcher|filemanager|files|calculator|calc|clock|deskclock|weather|wetter|flashlight|torch|keyboard|inputmethod|backup|cleaner|battery|wifi|bluetooth|nfc|contacts|dialer|phone|sms|mms|documentsui|packageinstaller|recorder|compass|qr|barcode|tools|termux|adb|shizuku" to AppCategory.UTILITIES,
    ).map { (pattern, cat) -> Regex("(^|[._\\s-])($pattern)") to cat }

    /** Best category guess from metadata alone (no tab context). */
    fun categorize(app: AppDescriptor): Pair<AppCategory, SuggestionSource>? {
        fromAndroidCategory(app.androidCategory)?.let { return it to SuggestionSource.ANDROID_CATEGORY }
        val pkg = app.packageName.lowercase()
        keywords.firstOrNull { it.first.containsMatchIn(pkg) }?.let { return it.second to SuggestionSource.PACKAGE_PATTERN }
        val label = app.label.lowercase()
        keywords.firstOrNull { it.first.containsMatchIn(label) }?.let { return it.second to SuggestionSource.LABEL_PATTERN }
        return null
    }

    /**
     * Finds the tab that represents [category] (by name or synonym), skipping sensitive tabs.
     * [localName] is the category's tab name in the user's language; it matches too.
     */
    fun tabFor(
        category: AppCategory,
        tabs: List<TabDescriptor>,
        localName: (AppCategory) -> String = AppCategory::defaultTabName,
    ): TabDescriptor? {
        val candidates = tabs.filter { !it.sensitive }
        fun norm(s: String) = s.lowercase().trim()
        fun words(s: String) = norm(s).split(Regex("[^\\p{L}]+")).filter { it.isNotBlank() }.toSet()
        val names = setOf(norm(category.defaultTabName), norm(localName(category)))
        candidates.firstOrNull { norm(it.name) in names }?.let { return it }
        // A tab named after another category belongs to that one, even when its name is also one of
        // this category's synonyms (German "Nachrichten" is News, not messaging; "Tools" is Utilities).
        val others = AppCategory.entries.filter { it != category }
            .flatMap { listOf(norm(it.defaultTabName), norm(localName(it))) }.toSet()
        val open = candidates.filter { norm(it.name) !in others }
        open.firstOrNull { norm(it.name) in category.synonyms }?.let { return it }
        // partial: "Games & Fun" contains "games", "Juegos y más" the local name "Juegos"
        val keys = category.synonyms.toSet() + words(localName(category))
        return open.firstOrNull { t -> keys.any { it in words(t.name) } }
    }

    /** Vendor prefix: first two package segments, or three for very generic ones (com.google.android). */
    fun vendorPrefix(pkg: String): String {
        val parts = pkg.split('.')
        val generic = setOf("com.google", "com.android", "com.samsung", "org.mozilla", "com.microsoft")
        val two = parts.take(2).joinToString(".")
        return if (two in generic && parts.size > 3) parts.take(4).joinToString(".") else two
    }

    /**
     * Suggests a tab for [app]. Returns null if nothing sensible is known. [localName] names a
     * category's new tab in the user's language (the app passes its translations).
     */
    fun suggest(
        app: AppDescriptor,
        tabs: List<TabDescriptor>,
        localName: (AppCategory) -> String = AppCategory::defaultTabName,
    ): TabSuggestion? {
        val open = tabs.filter { !it.sensitive }
        // 1. siblings from the same vendor already sorted
        val vendor = vendorPrefix(app.packageName)
        val votes = open.associateWith { t ->
            t.memberPackages.count { it != app.packageName && vendorPrefix(it) == vendor }
        }.filterValues { it > 0 }
        if (votes.isNotEmpty()) {
            val (tab, n) = votes.maxBy { it.value }
            val total = votes.values.sum()
            val share = n.toFloat() / total
            if (share >= 0.6f) {
                return TabSuggestion(tab.id, null, tab.name, (0.55f + 0.1f * n).coerceAtMost(0.9f) * share, SuggestionSource.SIBLING_PACKAGES)
            }
        }
        // 2./3. metadata
        val (category, source) = categorize(app) ?: return null
        val tab = tabFor(category, open, localName)
        val conf = when (source) {
            SuggestionSource.ANDROID_CATEGORY -> 0.8f
            SuggestionSource.PACKAGE_PATTERN -> 0.6f
            else -> 0.4f
        }
        return TabSuggestion(tab?.id, category, tab?.name ?: localName(category), conf, source)
    }
}
