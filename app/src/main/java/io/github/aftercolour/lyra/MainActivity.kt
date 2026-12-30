package io.github.aftercolour.lyra

import android.Manifest
import android.app.KeyguardManager
import android.app.UiModeManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import io.github.aftercolour.lyra.ui.BrowserScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

private const val PAGE = "page"

open class MainActivity : ComponentActivity() {
    private lateinit var browser: Browser

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (!uploadsGone) uploads.deleteRecursively()
        uploadsGone = true
        val site = if (this is AppActivity) SiteApp.from(intent) ?: return finish() else null
        browser = Browser(this, site)
        // A recreated activity still has the intent that it has already opened.
        // So has one that Android starts again after an update, or the user from the list of recent apps.
        val isNew = savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 && (site != null ||
            (application as LyraApp).updater.isFirst(intent))
        if (site != null) browser.startApp(savedInstanceState?.getString(PAGE)) else browser.start(link = isNew && (linkFrom(intent) != null || intent.isSearch))
        if (isNew) openFrom(intent)
        setContent {
            // Lyra can be killed while it is on the screen, so the tabs are written soon after they change.
            LaunchedEffect(Unit) {
                snapshotFlow { browser.session() to browser.history.version }.collectLatest {
                    delay(1000)
                    browser.save()
                }
            }
            LaunchedEffect(Unit) {
                snapshotFlow { browser.media.params() }.collectLatest { if (it != null) runCatching { setPictureInPictureParams(it) } }
            }
            BackHandler(enabled = browser.canGoBack) { if (!browser.back()) moveTaskToBack(true) }
            BrowserScreen(browser)
        }
    }

    // The copies of the files that the pages of this run upload.
    private val uploads by lazy { File(cacheDir, "uploads") }
    private var onFiles: ((Array<String>?) -> Unit)? = null
    private var onPermission: ((Boolean) -> Unit)? = null
    private var needsAll = false

    private val files = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val answer = onFiles ?: return@registerForActivityResult
        onFiles = null
        val data = result.data
        val chosen = data?.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } } ?: listOfNotNull(data?.data)
        if (chosen.isEmpty()) answer(null)
        // WebKit reads files by their paths, which other apps do not give.
        else thread {
            val copies = runCatching { chosen.map(::copied).toTypedArray() }.getOrNull()
            runOnUiThread { answer(copies) }
        }
    }
    private var onVpn: ((Boolean) -> Unit)? = null
    private val vpnQuestion = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onVpn?.invoke(result.resultCode == RESULT_OK)
        onVpn = null
    }

    /** Android asks the user whether Lyra may have a VPN. */
    fun askVpn(question: Intent, answer: (Boolean) -> Unit) {
        onVpn = answer
        try { vpnQuestion.launch(question) } catch (_: ActivityNotFoundException) { onVpn = null; answer(false) }
    }

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (result.resultCode == RESULT_OK && !said.isNullOrEmpty()) browser.open(said)
    }

    val canListen by lazy { canListen(this) }

    /** Searches what the user says to the app that the phone has for that. */
    fun listen() {
        try { speech.launch(listeningFor(getString(R.string.search_hint))) } catch (_: ActivityNotFoundException) {}
    }

    private val role = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { checkDefault() }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        onPermission?.invoke(if (needsAll) granted.values.all { it } else granted.values.any { it })
        onPermission = null
    }

    private fun copied(uri: Uri): String {
        // Only what other apps offer: never a path, which could be one of Lyra's own files.
        require(uri.scheme == "content" && uri.authority?.startsWith(packageName) != true)
        val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        val file = File(File(uploads, UUID.randomUUID().toString()).apply { mkdirs() }, safeName(name))
        checkNotNull(contentResolver.openInputStream(uri)).use { from -> file.outputStream().use { from.copyTo(it) } }
        return file.path
    }

    fun chooseFiles(types: Array<String>, several: Boolean, answer: (Array<String>?) -> Unit) {
        onFiles?.invoke(null)
        onFiles = answer
        val intent = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(types.singleOrNull() ?: "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, several)
        if (types.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, types)
        try {
            files.launch(intent)
        } catch (_: ActivityNotFoundException) {
            onFiles = null
            answer(null)
        }
    }

    private var onDocument: ((Uri) -> Unit)? = null
    private val document = registerForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) onDocument?.invoke(uri)
        onDocument = null
    }

    private val table = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) onDocument?.invoke(uri)
        onDocument = null
    }

    private val plain = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) onDocument?.invoke(uri)
        onDocument = null
    }

    /** Lets the user say where the file goes. */
    fun createFile(name: String, onCreated: (Uri) -> Unit) {
        onDocument = onCreated
        try { (if (name.endsWith(".csv")) table else if (name.endsWith(".txt")) plain else document).launch(name) } catch (_: ActivityNotFoundException) { onDocument = null }
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun askLocation(answer: (Boolean) -> Unit) =
        ask(answer, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun askCamera(answer: (Boolean) -> Unit) = ask(answer, Manifest.permission.CAMERA)

    fun askNotifications(answer: (Boolean) -> Unit) {
        // The user can turn them off without taking the permission, and Android 12 has none.
        val on = (application as LyraApp).notifications.areOn
        if (on || Build.VERSION.SDK_INT < 33) answer(on) else ask(answer, Manifest.permission.POST_NOTIFICATIONS)
    }

    fun showNotificationSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) }
    }

    fun showFloatingSettings() {
        runCatching { startActivity(Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", Uri.fromParts("package", packageName, null))) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // The window that is closed stops, and the one that gets its size back does not.
        browser.media.floating(isInPictureInPictureMode, closed = !isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        // The user had left Lyra for that window, which anyone can make large again.
        if (!isInPictureInPictureMode) browser.privateLock.shut()
    }

    private fun ask(answer: (Boolean) -> Unit, vararg wanted: String) {
        if (wanted.any(::has)) return answer(true)
        onPermission?.invoke(false)
        needsAll = false
        onPermission = answer
        permissions.launch(arrayOf(*wanted))
    }

    internal fun hasAll(wanted: List<String>) = wanted.all(::has)

    /** Asks for what a page has no use of a part of. */
    internal fun askAll(wanted: List<String>, answer: (Boolean) -> Unit) {
        if (hasAll(wanted)) return answer(true)
        onPermission?.invoke(false)
        needsAll = true
        onPermission = answer
        permissions.launch(wanted.toTypedArray())
    }

    fun showAppSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
    }

    /** Asks for something that Lyra can do without, the first time only. */
    fun askOnce(permission: String) {
        val asked = getSharedPreferences("asked", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < 33 || has(permission) || asked.getBoolean(permission, false) || onPermission != null) return
        asked.edit().putBoolean(permission, true).apply()
        permissions.launch(arrayOf(permission))
    }

    fun copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

    /** Android does not show it as it is copied, and neither do keyboards that heed that. */
    fun copySecret(text: String) {
        val clip = ClipData.newPlainText(null, text)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    /** Has Android make sure that it is the owner of the phone, as far as it has a lock. */
    fun confirmUser(title: Int, then: () -> Unit) {
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) return then()
        BiometricPrompt.Builder(this).setTitle(getString(title)).setConfirmationRequired(false)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = then()
            })
    }

    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    fun shareCrashReport() {
        thread(name = "CrashReport") {
            val report = CrashReport.collect(this)
            runOnUiThread { if (!isDestroyed) share(report) }
        }
    }

    /** Android keeps the theme for the app, and shows it and its pages in it. */
    fun setTheme() {
        val dark = browser.looks.forcedDark ?: when (browser.settings.theme) {
            THEME_LIGHT -> false
            THEME_DARK -> true
            else -> null
        }
        getSystemService(UiModeManager::class.java).setApplicationNightMode(when (dark) {
            false -> UiModeManager.MODE_NIGHT_NO
            true -> UiModeManager.MODE_NIGHT_YES
            null -> UiModeManager.MODE_NIGHT_AUTO
        })
    }

    var isDefaultBrowser by mutableStateOf(false)
        private set

    private fun checkDefault() {
        isDefaultBrowser = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_BROWSER)
    }

    fun askToBeDefault() {
        val roles = getSystemService(RoleManager::class.java)
        runCatching {
            if (roles.isRoleAvailable(RoleManager.ROLE_BROWSER)) role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER))
            else startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    /** Lyra has shown something of another app, and waits for what the user chooses there. */
    private var awaitsAnswer = false

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        if (requestCode >= 0) awaitsAnswer = true
    }

    /** For what does not come back as a result, such as the print dialog. */
    fun expectAnswer() { awaitsAnswer = true }

    override fun onResume() {
        super.onResume()
        awaitsAnswer = false
    }

    override fun onStart() {
        super.onStart()
        browser.privateLock.came()
        checkDefault()
        browser.vpn.setVisible(true)
        if (browser.site == null) browser.sync.setVisible(true)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        browser.applyToPages()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent) {
        if (intent.action == DownloadService.ACTION_DOWNLOADS) browser.screen = Screen.DOWNLOADS
        if (intent.action == Media.ACTION_OPEN) return browser.media.open()
        if (intent.action == Calls.ACTION_OPEN) return browser.calls.open()
        intent.takeIf { it.action == SiteNotifications.ACTION_OPEN }?.getStringExtra(SiteNotifications.OF_WORKER)?.let { return browser.openNotification(JSONObject(it)) }
        if (intent.action == SiteNotifications.ACTION_OPEN) return browser.openNotification(intent.identifier.orEmpty(), intent.dataString)
        if (intent.action == ExtensionCalls.ACTION_OPEN) return browser.openExtensionNotification(intent.data?.schemeSpecificPart.orEmpty(), intent.identifier.orEmpty())
        if (browser.site != null) return
        if (intent.isSearch) browser.startSearch()
        if (intent.action == SearchWidget.ACTION_SPEAK) listen()
        linkFrom(intent)?.let(browser::openLink)
    }

    private val Intent.isSearch get() = action == SearchWidget.ACTION_SEARCH || action == SearchWidget.ACTION_SPEAK

    /** Other apps may open web pages only. */
    private fun linkFrom(intent: Intent): String? =
        intent.data?.takeIf { intent.action == Intent.ACTION_VIEW && it.scheme?.lowercase() in setOf("http", "https") }?.toString()

    override fun onStop() {
        // Android soon stops an app that is not on the screen, in the middle of a word.
        browser.speaker.pause()
        browser.privateLock.left(awaitsAnswer)
        browser.save()
        browser.vpn.setVisible(false)
        if (browser.site == null) browser.sync.setVisible(false)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::browser.isInitialized && browser.site != null) outState.putString(PAGE, browser.selected?.url)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) browser.freeAllHiddenPages()
    }

    companion object {
        // Another window may still send some.
        private var uploadsGone = false
    }

    override fun onDestroy() {
        if (::browser.isInitialized) browser.destroy()
        super.onDestroy()
    }
}
