package app.tubeless.android

import app.tubeless.Legacy
import app.tubeless.engine.YouTube
import app.tubeless.cast.Lan as NearLan
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import android.app.UiModeManager
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import okhttp3.Request
import app.tubeless.engine.Net
import app.tubeless.engine.Cipher
import app.tubeless.engine.Sabr
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import app.tubeless.data.Store
import app.tubeless.ui.AppState
import app.tubeless.ui.Platform
import app.tubeless.ui.VideoPlayer
import app.tubeless.ui.Caster
import app.tubeless.cast.GoogleCast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import okio.Path
import okio.Path.Companion.toOkioPath
import kotlin.math.roundToInt

class TubeApp : Application() {
    lateinit var platform: AndroidPlatform
        private set
    private val stateLazy = lazy {
        AppState(platform, Store(platform.dataDir)).also {
            // the YouTube account (S3): Google sign-in in SignInActivity, cookies under a Keystore key
            app.tubeless.ui.installAccounts(it, KeystoreSecrets(this), AndroidSignIn(this))
            // phone settings (background play, picture-in-picture: ui/MobilePrefs.kt)
            app.tubeless.ui.MobilePrefs.register(it)
        }
    }
    val state: AppState by stateLazy
    /** the state once built; null while AppState is still being made (platform getters read settings through this:
     *  reading [state] from inside AppState's own constructor re-entered the lazy and recursed until a stack overflow) */
    val stateIfReady: AppState? get() = if (stateLazy.isInitialized()) stateLazy.value else null

    override fun onCreate() {
        super.onCreate()
        platform = AndroidPlatform(this)
        // smoke/E2E log (scripts/smoke/android.sh): on only when <data>/e2e.jsonl exists (put there with `adb shell run-as`)
        File(platform.dataDir.toString(), "e2e.jsonl").takeIf { it.exists() }?.let { app.tubeless.ui.E2E.path = it.path }
    }
}

val Context.tube: TubeApp get() = applicationContext as TubeApp

/** the release key's certificate (~/.android-keys/tubeless-release.jks, alias tubeless): Tubeless-release-*.apk and Tubeless-android.apk */
private const val RELEASE_KEY_SHA256 = "7ed9688c4204426295f9f0c7fcc5a25972d972b1ffe47f9e9f478d745fd7d8b9"

class AndroidPlatform(private val app: Application) : Platform {
    override val name = "android"

    // the TV client's locked links (videos made for kids...): opened by yt-dlp's solver in a hidden WebView
    init {
        Cipher.solver = WebSolver(app)
        // what nothing else plays: SABR from a hidden page on www.youtube.com, its formats kept in the cache while they play
        Sabr.dir = java.io.File(app.cacheDir, "sabr").apply { deleteRecursively() }
        Sabr.host = WebSabr(app)
        YouTube.prewarm(4_000)
        Sabr.only = runCatching {
            app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA).metaData?.get("tubeless.sabrOnly")?.toString() == "true"
        }.getOrDefault(false)
    }

    /** the certificate this copy is signed with is the release key's (its SHA-256, as apksigner prints it) */
    override val releaseKey: Boolean by lazy {
        runCatching {
            val pm = app.packageManager
            val certs = if (Build.VERSION.SDK_INT >= 28)
                pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
            else @Suppress("DEPRECATION") pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNATURES).signatures
            certs.orEmpty().any { s ->
                java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } == RELEASE_KEY_SHA256
            }
        }.getOrDefault(false)
    }
    override val dataDir: Path = File(app.filesDir, "tubeless").also { now ->
        // installs from before the rename: the old folder moves over once
        val old = File(app.filesDir, Legacy.DATA_DIR)
        if (!now.exists() && old.isDirectory) old.renameTo(now)
    }.toOkioPath()
    override val cacheDir: Path = app.cacheDir.toOkioPath()
    /** a TV says so by its UI mode (Android TV, Google TV) or the leanback feature */
    private val isTv: Boolean by lazy {
        (app.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    override val weak: Boolean by lazy {
        Runtime.getRuntime().maxMemory() <= 300L * 1024 * 1024 ||
            (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
    }
    // Settings → TV mode can force it either way (a TV box that doesn't say it is one)
    override val tv: Boolean
        get() = when ((app as TubeApp).stateIfReady?.store?.settings?.value?.tvMode ?: 0) {
            1 -> true
            2 -> false
            else -> isTv
        }
    // a TV has a remote, not a touch screen: it gets the wide layout and the keyboard player
    override val touch: Boolean get() = !tv
    val androidPlayer by lazy {
        AndroidPlayer.longBuffer = (app as TubeApp).stateIfReady?.store?.settings?.value?.longBuffer ?: false
        AndroidPlayer(app)
    }
    override val player: VideoPlayer get() = androidPlayer

    /** lets multicast packets in while looking for Cast devices (Android drops them otherwise) */
    private val multicastLock by lazy {
        (app.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
            .createMulticastLock("tubeless-cast").apply { setReferenceCounted(false) }
    }
    override val caster: Caster by lazy {
        GoogleCast(
            CoroutineScope(SupervisorJob() + Dispatchers.Main),
            awake = { d -> CastService.set(app, d) },
            multicast = { on -> runCatching { if (on) multicastLock.acquire() else multicastLock.release() } },
        )
    }

    /** nearby devices: lets the other devices' hellos in, as for Cast */
    private val nearLock by lazy {
        (app.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
            .createMulticastLock("tubeless-near").apply { setReferenceCounted(false) }
    }
    override val nearby: app.tubeless.ui.Nearby by lazy {
        NearLan { on -> runCatching { if (on) nearLock.acquire() else nearLock.release() } }
    }

    /** set by the activity: runs file pickers and full screen, which need an Activity */
    var activity: MainActivity? = null
    /** voice search: Android's SpeechRecognizer (AndroidSpeech); none where the phone has no recognition service */
    override val speech: app.tubeless.ui.Speech? by lazy {
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(app)) AndroidSpeech(app) { activity } else null
    }

    override fun share(title: String, url: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, url)
        val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { app.startActivity(chooser); true } catch (e: ActivityNotFoundException) { false }
    }

    override fun openExternal(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {}
    }

    override fun saveFile(name: String, mime: String, bytes: ByteArray, done: (Boolean) -> Unit) {
        activity?.saveFile(name, mime, bytes, done) ?: done(false)
    }

    override fun openTextFile(done: (String?) -> Unit) {
        activity?.openTextFile(done) ?: done(null)
    }

    override fun openTextFiles(done: (List<Pair<String, String>>) -> Unit) {
        activity?.openTextFiles(done) ?: done(emptyList())
    }

    override fun statusBarDark(on: Boolean?) {
        activity?.setStatusBarDark(on)
    }

    override fun setImmersive(on: Boolean) {
        activity?.setHideBars(on)
    }

    override val canPip: Boolean
        get() = !tv && android.os.Build.VERSION.SDK_INT >= 26 &&
            app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    override fun startPip() { activity?.startPip() }
    override val linkSettings: Boolean get() = !tv && android.os.Build.VERSION.SDK_INT >= 31
    override fun openLinkSettings() {
        runCatching {
            app.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                android.net.Uri.parse("package:" + app.packageName)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun setFullscreen(on: Boolean) {
        activity?.setFullscreen(on)
        // brightness set by the gesture lasts while in full screen; out of it the system's applies again
        if (!on) activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
    }

    private val audio by lazy { app.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    /** this window's brightness; until the gesture sets one it follows the system setting */
    private val haptics by lazy { Haptics(app) }
    override fun vibrate(type: androidx.compose.ui.hapticfeedback.HapticFeedbackType) = haptics.play(type)

    override fun brightness(): Float? {
        val w = activity?.window ?: return null
        val own = w.attributes.screenBrightness
        if (own >= 0) return own
        return runCatching { Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
    }

    override fun setBrightness(v: Float) {
        val w = activity?.window ?: return
        w.attributes = w.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    override fun mediaVolume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    override fun setMediaVolume(v: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v.coerceIn(0f, 1f) * max).roundToInt(), 0)
    }

    /** downloads the APK into the cache and hands it to the system installer (same signing key, so it updates in place) */
    override fun installUpdate(url: String, progress: (Float) -> Unit, done: (Boolean) -> Unit): Boolean {
        val main = Handler(Looper.getMainLooper())
        Thread {
            val ok = runCatching {
                val dir = File(app.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val apk = File(dir, "Tubeless.apk")
                Net.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    require(r.isSuccessful) { "HTTP ${r.code}" }
                    val body = r.body ?: error("empty")
                    val total = body.contentLength().takeIf { it > 0 } ?: -1
                    body.byteStream().use { inp ->
                        apk.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var got = 0L
                            var shown = -1
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n); got += n
                                val pct = if (total > 0) (got * 100 / total).toInt() else 0
                                if (pct != shown) { shown = pct; main.post { progress(pct / 100f) } }
                            }
                        }
                    }
                }
                val uri = FileProvider.getUriForFile(app, app.packageName + ".updates", apk)
                main.post { progress(1f) }
                app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            main.post { done(ok) }
        }.start()
        return true
    }

    /** Roboto (YouTube's typeface), one variable font file for every weight (assets: common/fonts) */
    override val font: androidx.compose.ui.text.font.FontFamily? by lazy {
        runCatching {
            androidx.compose.ui.text.font.FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
                androidx.compose.ui.text.font.Font("RobotoVariable.ttf", app.assets, androidx.compose.ui.text.font.FontWeight(w),
                    variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
            })
        }.getOrNull()
    }

    override fun wallpaperColors(dark: Boolean): ColorScheme? =
        if (Build.VERSION.SDK_INT < 31) null else if (dark) dynamicDarkColorScheme(app) else dynamicLightColorScheme(app)

    /** YTDLnis and Seal take a shared link and download it; the first one installed gets it */
    override fun externalDownload(url: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        val pm = app.packageManager
        for (pkg in listOf("com.deniscerri.ytdl", "com.junkfood.seal", "com.junkfood.seal.foss")) {
            val target = Intent(send).setPackage(pkg)
            if (pm.queryIntentActivities(target, 0).isEmpty()) continue
            return try { app.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: ActivityNotFoundException) { false }
        }
        return false
    }

    override val knowsMetered = true
    override fun metered(): Boolean =
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
}
