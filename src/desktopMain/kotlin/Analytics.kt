import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.awt.GraphicsEnvironment
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.prefs.Preferences

/**
 * Whether the user has answered the one-time analytics consent prompt (AnalyticsConsentDialog),
 * and what they answered - same Preferences API as FileChoosers.kt's LastDirectoryPreference.
 */
private object AnalyticsConsentPreference {
    private const val KeyAnswered = "analyticsConsentAnswered"
    private const val KeyGranted = "analyticsConsentGranted"
    private val prefs = Preferences.userNodeForPackage(AppViewModel::class.java)

    fun hasAnswered(): Boolean = prefs.getBoolean(KeyAnswered, false)
    fun isGranted(): Boolean = prefs.getBoolean(KeyGranted, false)

    fun save(granted: Boolean) {
        prefs.putBoolean(KeyAnswered, true)
        prefs.putBoolean(KeyGranted, granted)
    }
}

/** Random per-install id GA4 requires as client_id; generated once and persisted like the pref above. */
private object ClientIdPreference {
    private const val Key = "analyticsClientId"
    private val prefs = Preferences.userNodeForPackage(AppViewModel::class.java)

    /** The id, and whether it was just created (i.e. this is the first event this install ever sends). */
    fun loadOrCreate(): Pair<String, Boolean> {
        prefs.get(Key, null)?.let { return it to false }
        val created = UUID.randomUUID().toString()
        prefs.put(Key, created)
        return created to true
    }
}

/** JSON of a map, list, number, boolean, string or null; the text of anything else. */
internal fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is Map<*, *> -> JsonObject(entries.associate { (key, value) -> key.toString() to value.toJsonElement() })
    is Iterable<*> -> JsonArray(map { it.toJsonElement() })
    is Boolean -> JsonPrimitive(this)
    // NaN and infinity are not valid JSON numbers
    is Number -> if (toDouble().isFinite()) JsonPrimitive(this) else JsonPrimitive(toString())
    else -> JsonPrimitive(toString())
}

/**
 * Sends usage events to Google Analytics 4 via its Measurement Protocol (plain HTTPS POST) -
 * there is no native GA SDK for desktop JVM apps. Nothing is ever sent unless the user granted
 * consent through AnalyticsConsentDialog (shown once, from Main.kt).
 *
 * The stream is a Web stream (measurement_id + client_id), so app-stream-only events such as
 * `screen_view` are not accepted: screens are logged as `page_view` (see [logScreen]).
 */
object Analytics {
    // Read from local.properties (git-ignored) via build.gradle.kts' jvmArgs, same mechanism as
    // app.version - keeps the api secret out of source/git history. Blank when local.properties
    // hasn't been filled in (e.g. a fresh clone), in which case logEvent below just no-ops.
    private val measurementId = System.getProperty("ga.measurementId").orEmpty()
    private val apiSecret = System.getProperty("ga.apiSecret").orEmpty()
    private val isConfigured = measurementId.isNotBlank() && apiSecret.isNotBlank()

    // Plain HttpURLConnection rather than java.net.http.HttpClient: HttpClient opens an NIO
    // Selector, whose Windows wakeup pipe is an AF_UNIX socket that fails to connect on some
    // machines ("Unable to establish loopback connection", seen on Store installs) - and since
    // that happened in this object's initializer, it crashed the app at startup.
    private const val TimeoutMillis = 5_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashReporting.coroutineHandler)

    // One id per app run, not persisted - lets GA4 group the events of a single launch into one
    // session even though Measurement Protocol hits (unlike gtag.js) don't get one automatically.
    private val sessionId = System.currentTimeMillis().toString()

    // Created on the first event actually sent (i.e. after consent), so a freshly created id marks
    // a new user as GA4 sees them: that first request also carries a "first_launch" event (see
    // logEvent). GA4's own first_open/first_visit are reserved and never generated over the
    // Measurement Protocol, so first_launch (to be marked as a key event in GA4 Admin) stands in for
    // "new users". Installs that already have an id don't fire it when they update the app.
    private val clientIdAndIsNew: Pair<String, Boolean> by lazy { ClientIdPreference.loadOrCreate() }
    @Volatile private var firstLaunchPending = true

    // Dev runs (./gradlew run) aren't launched by a jpackage launcher, so this property is unset -
    // same check CrashReporting uses for Sentry's environment. Their events get GA4's debug_mode
    // param, which routes them to DebugView and lets the "Developer traffic" data filter drop them
    // from the real reports.
    private val isDevBuild = System.getProperty("jpackage.app-path") == null

    private val appVersion = System.getProperty("app.version").orEmpty().ifBlank { "unknown" }

    // How this copy was installed: "store" (MSIX, runs from the WindowsApps folder - exactly what
    // DesktopShortcut.isAvailable checks), "installer" (MSI/EXE) or "dev" (./gradlew run).
    private val installSource: String by lazy {
        when {
            isDevBuild -> "dev"
            runCatching { DesktopShortcut.isAvailable }.getOrDefault(false) -> "store"
            else -> "installer"
        }
    }

    /**
     * User-scoped properties sent with every request (GA4 keeps the latest value per user), set by
     * the app as they become known or change - see Main.kt. GA4 limits: names 24 chars, values 36.
     * Each one must be registered as a user-scoped custom dimension in GA4 Admin to show in reports.
     */
    private val userProperties = ConcurrentHashMap<String, String>()

    fun setUserProperty(name: String, value: String?) {
        if (value == null) userProperties.remove(name) else userProperties[name] = value.take(36)
    }

    // The Windows region setting, read from the OS-derived system property rather than
    // Locale.getDefault() (which LocalAppLocale overwrites when the user picks the app language):
    // a privacy-friendly stand-in for the user's country.
    private val osCountry: String? =
        (System.getProperty("user.country.format") ?: System.getProperty("user.country"))
            ?.uppercase()?.takeIf { it.length == 2 }

    // Measurement Protocol hits get no device/geo info from GA4 (there's no browser, and the
    // sender's IP isn't used), so the Tech and geo reports stay empty unless we describe them.
    private val device: Map<String, String> by lazy {
        buildMap {
            put("category", "desktop")
            put("operating_system", "Windows")
            System.getProperty("os.version")?.let { put("operating_system_version", it) }
            val osLanguage = listOfNotNull(System.getProperty("user.language"), osCountry).joinToString("-")
            if (osLanguage.isNotBlank()) put("language", osLanguage)
            primaryScreenResolution()?.let { put("screen_resolution", it) }
        }
    }

    private fun primaryScreenResolution(): String? = try {
        val mode = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode
        "${mode.width}x${mode.height}"
    } catch (_: Throwable) {
        null
    }

    // Opt-in (-Dga.validate=true on a dev run): posts to GA4's validation server instead, which
    // checks the payload (reserved names, too-long values...) and prints its verdict to stdout.
    // Validated events don't reach GA4 at all, not even DebugView.
    private val validate = System.getProperty("ga.validate") == "true"

    var consentGranted: Boolean = AnalyticsConsentPreference.isGranted()
        private set

    val hasAnsweredConsent: Boolean get() = AnalyticsConsentPreference.hasAnswered()

    fun setConsent(granted: Boolean) {
        consentGranted = granted
        AnalyticsConsentPreference.save(granted)
        CrashReporting.onConsentChanged(granted)
    }

    /**
     * Logs a screen as GA4's `page_view`, which feeds the built-in "Pages and screens" report
     * (page_title) - `screen_view` is only accepted from App streams. `screen_name` is kept for
     * continuity with the earlier events.
     */
    fun logScreen(screenName: String) {
        logEvent(
            "page_view",
            mapOf(
                "page_title" to screenName,
                "page_location" to "https://app.sbs3dviewer.local/$screenName",
                "screen_name" to screenName,
            ),
        )
    }

    fun logEvent(name: String, params: Map<String, Any?> = emptyMap()) {
        if (!consentGranted || !isConfigured) return
        // build_type is an explicit, filterable copy of the same dev/packaged split: debug_mode
        // isn't exposed as a dimension in Looker Studio, whereas build_type can be registered in
        // GA4 as an event-scoped custom dimension and filtered on there.
        val commonParams = mapOf(
            "session_id" to sessionId,
            "engagement_time_msec" to "100",
            "build_type" to if (isDevBuild) "dev" else "store",
            // Event-scoped: the version the event happened in (the user property below is the latest one).
            "app_version" to appVersion,
        ) + (if (isDevBuild) mapOf("debug_mode" to 1) else emptyMap())
        val (clientId, isNewClient) = clientIdAndIsNew
        val events = buildList {
            if (isNewClient && firstLaunchPending) {
                firstLaunchPending = false
                add(mapOf("name" to "first_launch", "params" to commonParams))
            }
            add(mapOf("name" to name, "params" to params + commonParams))
        }
        val allUserProperties = userProperties + mapOf("app_version" to appVersion, "install_source" to installSource)
        val body = buildMap {
            put("client_id", clientId)
            put("user_properties", allUserProperties.mapValues { mapOf("value" to it.value) })
            put("device", device)
            osCountry?.let { put("user_location", mapOf("country_id" to it)) }
            put("events", events)
        }
        val json = body.toJsonElement().toString()
        scope.launch {
            try {
                val path = if (validate) "debug/mp/collect" else "mp/collect"
                val url = URI.create("https://www.google-analytics.com/$path?measurement_id=$measurementId&api_secret=$apiSecret").toURL()
                val connection = url.openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = TimeoutMillis
                    connection.readTimeout = TimeoutMillis
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    connection.responseCode
                    if (validate) {
                        val verdict = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                        println("[GA validate] $name -> $verdict")
                    }
                } finally {
                    connection.disconnect()
                }
            } catch (_: Exception) {
                // Best-effort telemetry: a failed send must never surface to the user or crash the app.
            }
        }
    }
}
