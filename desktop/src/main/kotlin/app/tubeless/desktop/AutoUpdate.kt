// The desktop app updates itself, the way Chrome, Spotify and Discord do (Sparkle / Squirrel / AppImageUpdate
// in spirit, done here in a few hundred lines): a newer GitHub release is downloaded in the background
// (resumable, temp file then rename), checked against the release's SHA256SUMS and GitHub's own digest, and
// made ready next to the installed copy. It goes in when the app quits; if it is still waiting at the next
// start, it goes in before the window shows. Nothing to click, nothing interrupts what plays.
//   macOS    the universal DMG: mounted read-only, codesign --verify --deep --strict, the same Team ID as this
//            app, spctl (notarized); the new Tubeless.app is copied beside the installed one and the two are
//            swapped by rename after the app quits. Not from a DMG / App Translocation / a folder it can't write.
//   Windows  the per-user MSI (same upgradeUuid: an in-place upgrade, no UAC): msiexec /qn after the app quits.
//   Linux    an AppImage: the new one beside $APPIMAGE (same permissions), renamed over it after the app quits.
//            A .deb: the apt source its postinst adds updates it (packaging/linux/apt-repo.sh); without that,
//            the dialog shows the one line that installs it.
// Tests: TUBELESS_UPDATE_FEED (a folder with the files + SHA256SUMS [+ VERSION], or a releases JSON address),
// TUBELESS_UPDATE_VERSION (pretend to be this version), TUBELESS_UPDATE_TARGET (the install to replace),
// TUBELESS_UPDATE_TEAM (the Team ID to expect when the running app has none). Log: <cache>/updates/update.log
package app.tubeless.desktop

import app.tubeless.engine.Remote
import app.tubeless.engine.UpdateFiles
import app.tubeless.engine.UpdateFiles.Kind
import app.tubeless.ui.Updater
import app.tubeless.ui.VERSION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.Properties
import java.util.concurrent.TimeUnit

object AutoUpdate : Updater {
    private val osName = System.getProperty("os.name")
    private val mac = osName.startsWith("Mac")
    private val win = osName.startsWith("Windows")
    private val arch = System.getProperty("os.arch")

    /** <cache>/updates: downloads, the waiting update's record, the log */
    var dir: File = File(System.getProperty("java.io.tmpdir"), "Tubeless-updates")
        private set
    private val record get() = File(dir, "staged.properties")

    /** Main.kt: the same way out as closing the window (the library saved, the player stopped) */
    var quit: (() -> Unit)? = null
    @Volatile private var relaunch = false
    @Volatile private var hooked = false

    fun log(msg: String) {
        runCatching { dir.mkdirs(); File(dir, "update.log").appendText("${java.time.LocalDateTime.now()} $msg\n") }
    }

    override val version: String = env("TUBELESS_UPDATE_VERSION") ?: app.tubeless.Brand.PUBLIK_VERSION ?: VERSION // publik edition: publik-version.txt

    /** how and where this copy is installed: [target] the .app, Tubeless.exe or the AppImage; [why] when it can't update itself */
    data class Install(val kind: Kind, val target: File?, val why: String = "")

    val install: Install by lazy { detect().also { log("install: ${it.kind} ${it.target ?: ""} ${it.why}") } }

    private fun detect(): Install {
        val forced = env("TUBELESS_UPDATE_TARGET")?.let(::File)
        val exe = forced?.path ?: System.getProperty("jpackage.app-path") ?: ProcessHandle.current().info().command().orElse("")
        return when {
            mac -> {
                val app = forced ?: Regex("""^(.*?\.app)/Contents/MacOS/[^/]+$""").find(exe)?.groupValues?.get(1)?.let(::File)
                when {
                    app == null || !File(app, "Contents/Info.plist").isFile -> Install(Kind.NONE, null, "not an app bundle")
                    // Gatekeeper's read-only random copy of an app opened from Downloads or a DMG
                    app.path.contains("/AppTranslocation/") -> Install(Kind.NONE, null, "translocated")
                    !Files.isWritable(app.toPath()) || !Files.isWritable(app.parentFile.toPath()) -> Install(Kind.NONE, null, "folder not writable")
                    else -> Install(Kind.MAC_APP, app)
                }
            }
            win -> {
                val f = File(exe)
                val folder = f.parentFile
                when {
                    !f.name.equals("Tubeless.exe", ignoreCase = true) -> Install(Kind.NONE, null, "not the installed app")
                    folder == null || !Files.isWritable(folder.toPath()) -> Install(Kind.NONE, null, "folder not writable")
                    forced == null && !perUserMsi(folder) -> Install(Kind.NONE, null, "not a per-user MSI install (portable zip or per-machine)")
                    else -> Install(Kind.WIN_MSI, f)
                }
            }
            else -> {
                val img = forced ?: System.getenv("APPIMAGE")?.let(::File)
                when {
                    img != null && img.isFile -> if (Files.isWritable(img.toPath()) && Files.isWritable(img.parentFile.toPath())) Install(Kind.APPIMAGE, img)
                        else Install(Kind.NONE, null, "AppImage folder not writable")
                    exe.startsWith("/opt/tubeless/") -> Install(Kind.DEB, null, "deb: apt updates it")
                    else -> Install(Kind.NONE, null, "not an AppImage or .deb")
                }
            }
        }
    }

    /** Windows: the per-user MSI put it in this user's %LOCALAPPDATA% (perUserInstall), so msiexec needs no UAC.
     *  Windows Installer doesn't always list a per-user product under HKCU's uninstall key (found on Windows 11), so
     *  the folder decides; an HKCU or HKLM uninstall entry whose InstallLocation is this folder also counts. */
    private fun perUserMsi(folder: File): Boolean = runCatching {
        val dir = folder.canonicalPath.trimEnd('\\')
        val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { File(it).canonicalPath.trimEnd('\\') }
        if (local != null && dir.startsWith(local + "\\", ignoreCase = true)) return@runCatching true
        listOf("HKCU", "HKLM").any { hive ->
            val (code, out) = run(listOf("reg", "query", "$hive\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall", "/s", "/v", "InstallLocation"), 15)
            code == 0 && out.lineSequence().any { it.contains("InstallLocation") && it.trim().trimEnd('\\').endsWith(dir, ignoreCase = true) } &&
                dir.startsWith(System.getProperty("user.home").trimEnd('\\') + "\\", ignoreCase = true)
        }
    }.getOrDefault(false)

    /** macOS: the Team ID the new app must be signed with: this app's own (TUBELESS_UPDATE_TEAM only when it has none) */
    val expectedTeam: String? by lazy { install.target?.takeIf { mac }?.let(::teamOf) ?: env("TUBELESS_UPDATE_TEAM") }

    override val auto: Boolean get() = when (install.kind) {
        Kind.MAC_APP -> expectedTeam != null
        Kind.WIN_MSI, Kind.APPIMAGE -> true
        else -> false
    }

    override val managed: Boolean get() = install.kind == Kind.DEB &&
        (File("/etc/apt/sources.list.d/tubeless.list").exists() || File("/etc/apt/sources.list.d/tubeless.sources").exists())

    /** the file to look for: this install's, or (when it can't update itself) the one the dialog offers */
    private val pickKind: Kind get() = install.kind.takeIf { it != Kind.NONE } ?: when {
        mac -> Kind.MAC_APP
        win -> Kind.WIN_MSI
        System.getenv("APPIMAGE") != null -> Kind.APPIMAGE
        else -> Kind.NONE
    }

    override fun pick(name: String) = UpdateFiles.matches(name, pickKind, arch)

    override val ready: String? get() = readRecord()?.getProperty("version")?.takeIf { Remote.newer(it, version) }

    override fun note(r: Remote.Release): String? {
        if (install.kind != Kind.DEB) return null
        val url = r.download ?: return null
        return "curl -fLo /tmp/tubeless.deb $url && sudo apt install /tmp/tubeless.deb"
    }

    override fun restart() {
        relaunch = true
        log("restart asked")
        (quit ?: { kotlin.system.exitProcess(0) })()
    }

    // ------------------------------------------------------------------ start

    /**
     * At start, before any window: [cache] is the app's cache folder. An update still waiting goes in now
     * (true: the helper is running, quit at once and it opens the new version); a finished or stale one is
     * cleaned up; otherwise one downloaded earlier goes in at quit.
     */
    fun init(cache: File): Boolean {
        dir = File(cache, "updates").apply { mkdirs() }
        File(dir, "update.log").takeIf { it.length() > 512_000 }?.delete()
        val rec = readRecord()
        val v = rec?.getProperty("version")
        if (rec == null || v == null || !Remote.newer(v, version) || !File(rec.getProperty("staged") ?: "").exists() ||
            rec.getProperty("target") != install.target?.path) {
            if (rec != null) log("cleaning up update record for $v (running $version)")
            cleanup(keep = null)
            return false
        }
        cleanup(keep = v)
        if (env("TUBELESS_UPDATE_AT_START") != "0" && auto) {
            log("$v was waiting: putting it in before the window shows")
            if (apply(again = true)) return true
        }
        hook()
        return false
    }

    /** removes downloads and staged copies other than [keep]'s */
    private fun cleanup(keep: String?) {
        val rec = readRecord()
        val keepFiles = if (keep != null && rec != null) setOfNotNull(rec.getProperty("file"), rec.getProperty("staged")) else emptySet()
        dir.listFiles()?.forEach { f ->
            if (f.name == "update.log" || f.name == "staged.properties" || f.path in keepFiles) return@forEach
            if (f.name.endsWith(".sh") || f.name.endsWith(".ps1") || f.name.endsWith(".part") || f.name.startsWith("Tubeless") || f.name.startsWith("mnt")) {
                // a broken-off download goes on next time (a week at most)
                if (f.name.endsWith(".part") && System.currentTimeMillis() - f.lastModified() < 7 * 86_400_000L) return@forEach
                f.deleteRecursively()
            }
        }
        if (keep == null) {
            record.delete()
            install.target?.let { t ->
                if (install.kind == Kind.MAC_APP) File(t.parentFile, STAGE_DIR).deleteRecursively()
                if (install.kind == Kind.APPIMAGE) t.parentFile.listFiles()?.filter { it.name.startsWith(".${t.name}.update") }?.forEach { it.delete() }
            }
        }
    }

    // ------------------------------------------------------------------ download, check, stage

    override suspend fun stage(r: Remote.Release): Boolean = withContext(Dispatchers.IO) {
        runCatching { stageNow(r) }.onFailure { log("stage ${r.version} failed: $it") }.getOrDefault(false)
    }

    private fun stageNow(r: Remote.Release): Boolean {
        val inst = install
        val target = inst.target ?: return false
        val name = UpdateFiles.pick(r.assets.map { it.name }, inst.kind, arch) ?: error("no file for ${inst.kind} $arch in ${r.version}")
        val asset = r.assets.first { it.name == name }
        val sumsFile = r.assets.firstOrNull { it.name == "SHA256SUMS" || it.name == "SHA256SUMS.txt" }
        val sums = sumsFile?.let { UpdateFiles.parseSums(String(fetch(it.url), Charsets.UTF_8)) }
        val sha = UpdateFiles.expectedSha(name, sums, asset.digest) ?: error("no matching SHA-256 for $name (SHA256SUMS ${sums?.get(name)}, GitHub ${asset.digest})")
        readRecord()?.getProperty("version")?.let { if (it != r.version) cleanup(keep = null) }
        log("downloading $name (${asset.size} bytes)")
        val file = download(asset.url, asset.size, File(dir, name), sha)
        log("downloaded and checked $name")
        val staged = when (inst.kind) {
            Kind.MAC_APP -> stageMac(file, target, r.version)
            Kind.WIN_MSI -> file
            Kind.APPIMAGE -> stageAppImage(file, target, r.version)
            else -> return false
        }
        val p = Properties()
        p["version"] = r.version; p["kind"] = inst.kind.name; p["file"] = file.path; p["staged"] = staged.path
        p["target"] = target.path; p["attempts"] = "0"
        writeRecord(p)
        hook()
        log("${r.version} ready: goes in when the app quits")
        return true
    }

    private val http by lazy {
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()
    }

    private fun fetch(url: String): ByteArray {
        if (url.startsWith("file:")) return File(URI(url)).readBytes()
        val r = http.send(HttpRequest.newBuilder(URI(url)).header("User-Agent", "Tubeless-updater").timeout(Duration.ofSeconds(60)).build(),
            HttpResponse.BodyHandlers.ofByteArray())
        if (r.statusCode() != 200) throw IOException("HTTP ${r.statusCode()} for $url")
        return r.body()
    }

    /**
     * [url] into [out], whose SHA-256 must be [sha]: into <out>.part first (a broken download goes on from
     * where it stopped, with a Range request), renamed to [out] only once it checks out. Four tries.
     */
    fun download(url: String, size: Long, out: File, sha: String, tries: Int = 4): File {
        out.parentFile.mkdirs()
        if (out.isFile && sha256(out) == sha) return out
        val part = File(out.path + ".part")
        var last: Exception? = null
        for (attempt in 0 until tries) {
            try {
                if (url.startsWith("file:")) Files.copy(File(URI(url)).toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING)
                else {
                    val have = if (part.isFile) part.length() else 0L
                    if (size <= 0 || have < size) {
                        val b = HttpRequest.newBuilder(URI(url)).header("User-Agent", "Tubeless-updater").timeout(Duration.ofSeconds(60))
                        if (have > 0) b.header("Range", "bytes=$have-")
                        val r = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream())
                        val append = when (r.statusCode()) {
                            206 -> true
                            200 -> false
                            else -> { r.body().close(); if (r.statusCode() == 416) part.delete(); throw IOException("HTTP ${r.statusCode()}") }
                        }
                        r.body().use { inp -> FileOutputStream(part, append).use { o -> inp.copyTo(o, 256 * 1024) } }
                    }
                }
                val got = sha256(part)
                if (got == sha) {
                    Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    return out
                }
                log("checksum mismatch for ${out.name}: $got, want $sha")
                part.delete()
                last = IOException("checksum mismatch")
            } catch (e: Exception) {
                last = e
                log("download try ${attempt + 1} failed: $e")
            }
            if (attempt < tries - 1) Thread.sleep(2_000L shl attempt)
        }
        throw last ?: IOException("download failed")
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private const val STAGE_DIR = ".tubeless-update"

    /** the DMG mounted read-only, its app checked, then copied to <apps folder>/.tubeless-update/Tubeless.app */
    private fun stageMac(dmg: File, target: File, v: String): File {
        val team = expectedTeam ?: error("no Team ID to check against")
        val mnt = Files.createTempDirectory(dir.toPath(), "mnt").toFile()
        try {
            val (code, out) = run(listOf("hdiutil", "attach", "-nobrowse", "-readonly", "-noautoopen", "-mountpoint", mnt.path, dmg.path), 300)
            if (code != 0) error("hdiutil attach: $out")
            val app = mnt.listFiles()?.firstOrNull { it.name.endsWith(".app") && !Files.isSymbolicLink(it.toPath()) } ?: error("no app in the DMG")
            verifyMac(app, team, v)
            val stageDir = File(target.parentFile, STAGE_DIR)
            stageDir.deleteRecursively()
            stageDir.mkdirs()
            val staged = File(stageDir, target.name)
            val (c2, o2) = run(listOf("ditto", app.path, staged.path), 600)
            if (c2 != 0) error("ditto: $o2")
            // checked by us already: no "downloaded from the internet" question at its first start (as Sparkle does)
            run(listOf("xattr", "-dr", "com.apple.quarantine", staged.path), 120)
            // the copy that goes in must pass exactly what Gatekeeper checks, or it is never put in place
            // (a bundle with a changed file inside shows "Tubeless is damaged" instead of opening)
            val (c3, o3) = run(listOf("codesign", "--verify", "--deep", "--strict", staged.path), 600)
            if (c3 != 0) { stageDir.deleteRecursively(); error("the copy does not verify: $o3") }
            val (c4, o4) = run(listOf("spctl", "--assess", "--type", "execute", staged.path), 120)
            if (c4 != 0) { stageDir.deleteRecursively(); error("the copy is not accepted by Gatekeeper: $o4") }
            return staged
        } finally {
            run(listOf("hdiutil", "detach", mnt.path, "-force"), 60)
            mnt.delete()
        }
    }

    /** signed by [team], intact, Gatekeeper-accepted (notarized), the right app and version */
    fun verifyMac(app: File, team: String, v: String) {
        val (c1, o1) = run(listOf("codesign", "--verify", "--deep", "--strict", app.path), 600)
        if (c1 != 0) error("codesign --verify: $o1")
        val t = teamOf(app)
        if (t != team) error("Team ID $t, expected $team")
        val (_, info) = run(listOf("codesign", "-dv", app.path), 60)
        if (!info.lines().any { it.trim() == "Identifier=dev.tubeless.app" }) error("not dev.tubeless.app: $info")
        val (c2, o2) = run(listOf("spctl", "--assess", "--type", "execute", app.path), 120)
        if (c2 != 0) error("spctl: $o2")
        val (_, pv) = run(listOf("/usr/libexec/PlistBuddy", "-c", "Print :CFBundleShortVersionString", File(app, "Contents/Info.plist").path), 30)
        val got = pv.trim()
        // the bundle's version: 0.x.y was 1.x.y inside (desktop/build.gradle.kts)
        val v3 = v.split('.').take(3).joinToString(".") // publik edition: a publik-only release (1.0.8.1) carries a 1.0.8 bundle
        if (got != v && got != v3 && got != "1." + v.substringAfter('.')) error("the app says $got, the release $v")
    }

    fun teamOf(app: File): String? {
        val (_, out) = run(listOf("codesign", "-dv", "--verbose=2", app.path), 60)
        return out.lines().firstOrNull { it.startsWith("TeamIdentifier=") }?.substringAfter('=')?.trim()?.takeIf { it.isNotEmpty() && it != "not set" }
    }

    /** the new AppImage beside the old one (same folder: one rename puts it in), with the old one's permissions */
    private fun stageAppImage(file: File, target: File, v: String): File {
        val staged = File(target.parentFile, ".${target.name}.update-$v")
        Files.copy(file.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
        runCatching { Files.setPosixFilePermissions(staged.toPath(), Files.getPosixFilePermissions(target.toPath())) }
            .onFailure { staged.setExecutable(true, false) }
        if (staged.length() != file.length()) error("copy incomplete")
        file.delete()
        return staged
    }

    // ------------------------------------------------------------------ apply

    private fun hook() {
        if (hooked) return
        hooked = true
        Runtime.getRuntime().addShutdownHook(Thread({ runCatching { apply(relaunch) }.onFailure { log("apply at quit: $it") } }, "tubeless-update"))
    }

    /**
     * Starts the helper that waits for this process to end and then puts the waiting update in place
     * ([again]: and opens the new version). False when there is nothing to do or it was tried too often.
     */
    fun apply(again: Boolean, pid: Long = ProcessHandle.current().pid()): Boolean {
        val p = readRecord() ?: return false
        val v = p.getProperty("version") ?: return false
        val staged = File(p.getProperty("staged") ?: return false)
        val target = File(p.getProperty("target") ?: return false)
        if (!staged.exists() || !Remote.newer(v, version)) return false
        val tries = (p.getProperty("attempts")?.toIntOrNull() ?: 0) + 1
        if (tries > 3) {
            log("$v failed to go in 3 times: given up (the dialog offers it)")
            cleanup(keep = null)
            return false
        }
        p["attempts"] = tries.toString()
        writeRecord(p)
        val kind = Kind.valueOf(p.getProperty("kind"))
        log("applying $v ($kind, try $tries, reopen=$again)")
        val pb = if (kind == Kind.WIN_MSI) {
            val ps1 = File(dir, "apply.ps1").apply { writeText(WIN_SCRIPT) }
            ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", ps1.path,
                pid.toString(), staged.path, target.path, target.parentFile.path.trimEnd('\\'), if (again) "1" else "0", record.path, File(dir, "msiexec.log").path)
        } else {
            val sh = File(dir, "apply.sh").apply { writeText(SH_SCRIPT); setExecutable(true) }
            ProcessBuilder("/bin/sh", sh.path, pid.toString(), kind.name, staged.path, target.path, if (again) "1" else "0", record.path)
        }
        if (kind == Kind.APPIMAGE) scrubAppImageEnv(pb.environment())
        val logFile = File(dir, "update.log")
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile)).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(nullFile()))
        pb.start()
        return true
    }

    private fun nullFile() = File(if (win) "NUL" else "/dev/null")

    /** the new AppImage opens with its own environment, not the old one's (mounted under APPDIR, gone by then) */
    fun scrubAppImageEnv(e: MutableMap<String, String>) {
        val appdir = e["APPDIR"]
        for (k in listOf("APPDIR", "APPIMAGE", "ARGV0", "OWD", "TUBELESS_SIGNIN_HELPER")) e.remove(k)
        if (appdir.isNullOrEmpty()) return
        for (k in e.keys.toList()) {
            val v = e[k] ?: continue
            if (!v.contains(appdir)) continue
            val kept = v.split(':').filterNot { it.contains(appdir) }.joinToString(":")
            if (kept.isEmpty()) e.remove(k) else e[k] = kept
        }
    }

    private fun readRecord(): Properties? = record.takeIf { it.isFile }?.let { f -> runCatching { Properties().apply { f.reader().use { load(it) } } }.getOrNull() }
    private fun writeRecord(p: Properties) {
        val tmp = File(dir, "staged.properties.tmp")
        tmp.writer().use { p.store(it, "Tubeless update waiting to go in") }
        Files.move(tmp.toPath(), record.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun run(cmd: List<String>, timeoutS: Long): Pair<Int, String> {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectInput(ProcessBuilder.Redirect.from(nullFile())).start()
        val out = StringBuilder()
        val reader = Thread { runCatching { out.append(p.inputStream.bufferedReader().readText()) } }.apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) { p.destroyForcibly(); return -1 to "timed out: $cmd" }
        reader.join(2000)
        return p.exitValue() to out.toString()
    }

    // macOS + Linux: wait for the app to end, swap by rename (rolled back if the second rename fails), reopen
    internal val SH_SCRIPT = """
        #!/bin/sh
        # Tubeless updater (desktop/AutoUpdate.kt): pid kind new target reopen record
        pid="${'$'}1"; kind="${'$'}2"; new="${'$'}3"; dst="${'$'}4"; again="${'$'}5"; rec="${'$'}6"
        i=0
        while kill -0 "${'$'}pid" 2>/dev/null; do i=${'$'}((i+1)); [ ${'$'}i -gt 900 ] && { echo "apply: app still running"; exit 1; }; sleep 0.1; done
        ok=0
        if [ "${'$'}kind" = MAC_APP ]; then
          stage="${'$'}(dirname "${'$'}new")"; old="${'$'}stage/old.app"
          rm -rf "${'$'}old"
          if mv "${'$'}dst" "${'$'}old"; then
            if mv "${'$'}new" "${'$'}dst"; then ok=1; else mv "${'$'}old" "${'$'}dst"; fi
            # the app in place must still verify (Gatekeeper would call it damaged), else the old one goes back
            if [ ${'$'}ok = 1 ] && [ -z "${'$'}TUBELESS_UPDATE_NO_VERIFY" ] && ! codesign --verify --deep --strict "${'$'}dst" 2>/dev/null; then
              echo "apply: new app does not verify, putting the old one back"
              rm -rf "${'$'}dst" && mv "${'$'}old" "${'$'}dst"; ok=0
            fi
          fi
          [ ${'$'}ok = 1 ] && rm -rf "${'$'}stage" && touch "${'$'}dst"
        else
          mv -f "${'$'}new" "${'$'}dst" && ok=1
        fi
        if [ ${'$'}ok = 1 ]; then rm -f "${'$'}rec"; echo "${'$'}(date) apply: in place: ${'$'}dst"; else echo "${'$'}(date) apply: FAILED for ${'$'}dst"; fi
        if [ "${'$'}again" = 1 ]; then
          if [ "${'$'}kind" = MAC_APP ]; then
            if [ -n "${'$'}JAVA_TOOL_OPTIONS" ]; then open -n --env "JAVA_TOOL_OPTIONS=${'$'}JAVA_TOOL_OPTIONS" "${'$'}dst"; else open -n "${'$'}dst"; fi
          else
            nohup "${'$'}dst" >/dev/null 2>&1 &
          fi
        fi
    """.trimIndent() + "\n"

    // Windows: wait for the app to end, upgrade with the per-user MSI silently (no UI, no UAC), reopen
    private val WIN_SCRIPT = """
        param([string]${'$'}procId, [string]${'$'}msi, [string]${'$'}exe, [string]${'$'}installDir, [string]${'$'}again, [string]${'$'}rec, [string]${'$'}log)
        try { Wait-Process -Id ([int]${'$'}procId) -Timeout 90 -ErrorAction SilentlyContinue } catch {}
        Start-Sleep -Milliseconds 500
        ${'$'}a = @('/i', ('"' + ${'$'}msi + '"'), '/qn', '/norestart', ('INSTALLDIR="' + ${'$'}installDir + '"'), '/l*v', ('"' + ${'$'}log + '"'))
        ${'$'}p = Start-Process -FilePath 'msiexec.exe' -ArgumentList ${'$'}a -Wait -PassThru -WindowStyle Hidden
        "${'$'}(Get-Date) apply: msiexec exit ${'$'}(${'$'}p.ExitCode)"
        if (${'$'}p.ExitCode -eq 0 -or ${'$'}p.ExitCode -eq 3010) {
          Remove-Item -Force -ErrorAction SilentlyContinue ${'$'}rec
          Remove-Item -Force -ErrorAction SilentlyContinue ${'$'}msi
        }
        if (${'$'}again -eq '1') { Start-Process -FilePath ${'$'}exe }
    """.trimIndent() + "\r\n"

    // ------------------------------------------------------------------ test feed

    /** TUBELESS_UPDATE_FEED: Remote's releases list from a local folder or another address (tests) */
    fun installFeed() {
        val f = env("TUBELESS_UPDATE_FEED") ?: return
        log("update feed: $f")
        Remote.feed = if (f.startsWith("http://") || f.startsWith("https://")) ({ withContext(Dispatchers.IO) { String(fetch(f), Charsets.UTF_8) } })
        else ({ withContext(Dispatchers.IO) { feedJson(File(f)) } })
    }

    /**
     * A folder as one GitHub release: its files as the assets (file: links), the version from its VERSION
     * file or the file names ("Tubeless-1.0.4-..."); GitHub's JSON shape, so Remote reads it as it reads GitHub.
     */
    fun feedJson(folder: File): String {
        val files = folder.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && it.name != "VERSION" }.orEmpty().sortedBy { it.name }
        val v = File(folder, "VERSION").takeIf { it.isFile }?.readText()?.trim()
            ?: files.firstNotNullOfOrNull { Regex("""^Tubeless-(\d+\.\d+\.\d+)-""").find(it.name)?.groupValues?.get(1) }
            ?: error("no version in $folder")
        return buildJsonArray {
            addJsonObject {
                put("tag_name", "v$v"); put("draft", false); put("html_url", folder.toURI().toString())
                put("body", "### What's new\n- Test feed $v")
                putJsonArray("assets") {
                    for (a in files) addJsonObject {
                        put("name", a.name); put("browser_download_url", a.toURI().toString()); put("size", a.length())
                    }
                }
            }
        }.toString()
    }
}
