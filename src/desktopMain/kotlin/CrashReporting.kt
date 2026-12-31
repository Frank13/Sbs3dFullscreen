import io.sentry.KeyValueCollectionBehavior
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import kotlinx.coroutines.CoroutineExceptionHandler
import java.io.File

/**
 * Crash/error reporting to Sentry (there is no Crashlytics SDK for desktop JVM apps), plus a
 * local ~/sbs3dViewer-crash.log for every caught crash. Gated on the same consent as
 * Analytics.kt - the consent dialog already covers "errors encountered" - and nothing is ever
 * sent when the DSN isn't configured (same local.properties mechanism as GA4's credentials).
 *
 * Three entry points catch what would otherwise kill the app or a window:
 * - [install]'s default uncaught-exception handler: any thread (VLC/JNA callbacks, AWT, ...).
 * - [coroutineHandler]: added to this app's long-lived background CoroutineScopes.
 * - Main.kt's LocalWindowExceptionHandlerFactory: Compose composition/layout/draw/input errors,
 *   which it recovers from by resetting to the Welcome screen in a fresh window.
 */
object CrashReporting {
    private val dsn = System.getProperty("sentry.dsn").orEmpty()

    // The user profile root, which MSIX doesn't virtualize unlike AppData.
    private val crashLogFile = File(System.getProperty("user.home"), "sbs3dViewer-crash.log")
    private const val MaxCrashLogBytes = 1_000_000L

    private val userHome = System.getProperty("user.home").orEmpty()

    // Absolute Windows paths (drive-letter, incl. file:/C:/... URIs, and UNC) up to the end of the
    // line or a quote: the consent dialog promises no filenames are sent, and exception messages
    // (FileNotFoundException, ImageIO, ...) routinely embed the full path of the photo involved.
    private val pathRegex = Regex("""[A-Za-z]:[\\/][^\r\n"'<>|?*]*|\\\\[^\s\\]+\\[^\r\n"'<>|?*]*""")

    private val userName = System.getProperty("user.name").orEmpty()

    // Bare filenames of the media/playlist files this app handles ("Cannot decode IMG_1234.jpg"),
    // which carry no drive letter for pathRegex to catch. Limited to these extensions so class
    // names like java.lang.String in exception messages are left readable.
    private val fileNameRegex = Regex(
        """[^\s\\/:"'<>|?*]+\.(?:${(PhotoExtensions + VideoExtensions + setOf("png", "json", "zip")).joinToString("|")})\b""",
        RegexOption.IGNORE_CASE,
    )

    @Volatile
    private var started = false

    /** Called first thing in main(): installs the global handler and starts Sentry if allowed. */
    fun install() {
        // Loads now the classes the check uses (Kotlin stdlib's included), while the jars are
        // still intact: by the time it's needed, they may no longer be readable.
        val _ = runCatching { isAppReplacedWhileRunning(ClassNotFoundException("warm-up", java.util.zip.ZipException("warm-up"))) }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            report(throwable, source = "thread:${thread.name}")
            // A background thread dying doesn't take the JVM down, so there's nothing else to
            // recover here - just keep whatever handler was installed before (if any) informed.
            previous?.uncaughtException(thread, throwable)
        }
        if (Analytics.consentGranted) start()
    }

    /** Mirrors Analytics.setConsent, so answering the consent dialog takes effect immediately. */
    fun onConsentChanged(granted: Boolean) {
        if (granted) start() else stop()
    }

    val coroutineHandler = CoroutineExceptionHandler { _, throwable ->
        report(throwable, source = "coroutine")
    }

    /** Logs [throwable] locally and, with consent, sends it to Sentry. Never throws. */
    fun report(throwable: Throwable, source: String) {
        val appReplaced = runCatching { isAppReplacedWhileRunning(throwable) }.getOrDefault(false)
        val _ = runCatching {
            // Appended (several crashes per run are possible now that most are survivable), but
            // restarted once it grows past this so a crash loop can't fill the disk.
            if (crashLogFile.length() > MaxCrashLogBytes) crashLogFile.delete()
            val tag = if (appReplaced) "$source, app files replaced while running" else source
            crashLogFile.appendText("--- ${java.time.LocalDateTime.now()} [$tag]\n${throwable.stackTraceToString()}\n")
        }
        if (appReplaced) {
            // Not a bug: nothing to send to Sentry, just tell the user and quit.
            quitAfterAppReplaced()
            return
        }
        if (!started || isKnownHarmlessJdkGlitch(throwable)) return
        val _ = runCatching {
            Sentry.captureException(throwable) { scope -> scope.setTag("source", source.substringBefore(':')) }
        }
    }

    /** Blocks up to [timeoutMillis] so a report captured right before the process exits still goes out. */
    fun flush(timeoutMillis: Long = 2_000) {
        if (started) { val _ = runCatching { Sentry.flush(timeoutMillis) } }
    }

    // The jar this class was loaded from, and its size/date at startup (CrashReporting is
    // initialized first thing in main()). Null under `./gradlew run` (classes directory).
    private val appJar: File? = runCatching {
        File(CrashReporting::class.java.protectionDomain.codeSource.location.toURI()).takeIf { it.isFile }
    }.getOrNull()
    private val appJarStamp: Pair<Long, Long>? = appJar?.let { it.lastModified() to it.length() }

    private fun appJarChanged(): Boolean {
        val jar = appJar ?: return false
        return !jar.isFile || (jar.lastModified() to jar.length()) != appJarStamp
    }

    /**
     * True when [throwable] comes from the app's own jars being replaced or deleted under the
     * running JVM, by an update (MSI/EXE/Store) or an uninstall: the JVM keeps reading the jars it
     * opened at startup, so the next class it loads lazily fails with "invalid LOC header" (the
     * jar's bytes changed under it) or ClassNotFoundException/NoClassDefFoundError (the jar is
     * gone). The app never reads zip files itself, so a ZipException can only come from its jars.
     */
    private fun isAppReplacedWhileRunning(throwable: Throwable): Boolean {
        val chain = generateSequence(throwable) { it.cause }.take(16).toList()
        val brokenJar = chain.any { e ->
            e is java.util.zip.ZipException &&
                e.message.orEmpty().let { "LOC header" in it || "CEN header" in it || "END header" in it }
        }
        if (brokenJar) return true
        val missingClass = chain.any { it is ClassNotFoundException || it is NoClassDefFoundError }
        return missingClass && appJarChanged()
    }

    /**
     * JDK bugs that the event loop survives, with no visible effect, kept out of Sentry (they
     * still go to the local crash log):
     * - JFileChooser's FilePane repaints the selected rows on focus change through
     *   `list.repaint(list.getCellBounds(i, i))`. While the chooser's background loader is
     *   refilling the folder's list model, the selection can still hold indices past its end, so
     *   getCellBounds returns null and repaint throws a NullPointerException. The modal dialog's
     *   event loop catches it and goes on; only that one highlight repaint is lost.
     */
    private fun isKnownHarmlessJdkGlitch(throwable: Throwable): Boolean {
        if (throwable !is NullPointerException) return false
        return throwable.stackTrace.take(4).any {
            it.className.startsWith("sun.swing.FilePane") && it.methodName == "repaintListSelection"
        }
    }

    @Volatile
    private var quitting = false

    /**
     * Tells the user to restart, then ends the process. Can't use Compose or the strings.xml
     * resources: both are loaded from the very jars that just broke, so the message is hardcoded
     * and shown with Swing, from the JDK runtime. The caller's thread is parked unless it's the EDT
     * (the window handler runs mid-frame on it), so a startup crash doesn't go on to show its own
     * crash report.
     */
    private fun quitAfterAppReplaced() {
        if (!quitting) {
            quitting = true
            val french = java.util.Locale.getDefault().language == "fr"
            val message = if (french) {
                "SBS 3D Viewer a été mis à jour ou désinstallé pendant son exécution et doit se fermer.\nVeuillez le relancer."
            } else {
                "SBS 3D Viewer was updated or uninstalled while it was running and needs to close.\nPlease restart it."
            }
            javax.swing.SwingUtilities.invokeLater {
                val _ = runCatching {
                    javax.swing.JOptionPane.showMessageDialog(
                        null, message, "SBS 3D Viewer", javax.swing.JOptionPane.INFORMATION_MESSAGE
                    )
                }
                // halt, not exit: shutdown hooks could need more classes from the broken jars.
                Runtime.getRuntime().halt(0)
            }
        }
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            val _ = runCatching { Thread.sleep(Long.MAX_VALUE) }
        }
    }

    private fun start() {
        if (started || dsn.isBlank()) return
        val _ = runCatching {
            Sentry.init { options ->
                options.dsn = dsn
                options.release = "sbs3dViewer@${System.getProperty("app.version").orEmpty()}"
                // Set by the jpackage launcher only, so `./gradlew run` crashes stay out of the
                // production view in Sentry.
                options.environment = if (System.getProperty("jpackage.app-path") != null) "production" else "development"
                // Replaces the deprecated sendDefaultPii = false, so the IP address/user is never
                // attached. PRIVACY.md relies on this. Once any dataCollection field is set, every
                // unset one defaults to *on*, so each one that could carry PII is pinned off here.
                options.dataCollection.userInfo = false
                options.dataCollection.filePaths = false
                options.dataCollection.cookies = KeyValueCollectionBehavior.off()
                options.dataCollection.httpBodies = emptySet()
                // Default would attach the machine's hostname, which is often the user's name.
                options.isAttachServerName = false
                // install() above already owns the default handler and reports through report().
                options.isEnableUncaughtExceptionHandler = false
                options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> scrub(event) }
            }
            started = true
        }
    }

    private fun stop() {
        if (!started) return
        started = false
        val _ = runCatching { Sentry.close() }
    }

    private fun scrub(event: SentryEvent): SentryEvent {
        event.exceptions?.forEach { it.value = it.value?.let(::scrub) }
        event.message?.let { message ->
            message.formatted = message.formatted?.let(::scrub)
            message.message = message.message?.let(::scrub)
        }
        // None are added today, but anything added later must not bypass the scrubbing.
        event.breadcrumbs?.forEach { breadcrumb -> breadcrumb.message = breadcrumb.message?.let(::scrub) }
        return event
    }

    /**
     * Strips the user's home dir, absolute paths, media file names and the Windows account name.
     * Also used by the startup crash report (FeedbackScreen), so a trace mailed through the contact
     * form leaks no more than what Sentry gets.
     */
    fun scrub(text: String): String {
        val withoutHome = if (userHome.isNotBlank()) text.replace(userHome, "<home>", ignoreCase = true) else text
        val withoutPaths = fileNameRegex.replace(pathRegex.replace(withoutHome, "<path>"), "<file>")
        // Last, and only as a whole word: a short Windows account name ("al") would otherwise
        // also mangle unrelated words.
        return if (userName.isNotBlank()) {
            withoutPaths.replace(Regex("""\b${Regex.escape(userName)}\b""", RegexOption.IGNORE_CASE), "<user>")
        } else withoutPaths
    }
}
