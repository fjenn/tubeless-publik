// SPDX-License-Identifier: GPL-3.0-or-later
// publik edition: Sign in with publik inside the app (publik/README.md). Runs publik/webview (the
// publik-webview helper, a small wry window next to the app's other resources) with publik's embed page;
// it answers "done" once the page reached /embed/done, or "closed". Without the helper the gate falls
// back to the browser, as publik's module does for a UI with no web view.
package app.tubeless.desktop.publik

import java.io.File

object PublikWebView {
    private val windows = System.getProperty("os.name").startsWith("Windows")
    private val name = if (windows) "publik-webview.exe" else "publik-webview"

    /** The helper, or null (then the sign-in opens in the browser). */
    val exe: File? by lazy { find() }

    private fun find(): File? {
        System.getenv("PUBLIK_WEBVIEW")?.let(::File)?.takeIf { it.canExecute() }?.let { return it }
        System.getProperty("compose.application.resources.dir")?.let { File(it, name) }?.takeIf { it.isFile }?.let { f ->
            if (f.canExecute()) return f
            // packaged without its exec bit (and in a folder the user can't change, e.g. /opt): a runnable copy
            val copy = File(app.tubeless.desktop.desktopCacheDir(), "bin/$name")
            runCatching {
                if (!copy.isFile || copy.length() != f.length()) { copy.parentFile.mkdirs(); f.copyTo(copy, overwrite = true) }
                copy.setExecutable(true, true)
            }
            if (copy.canExecute()) return copy
        }
        // run from Gradle / the repo: publik/webview/target/release
        var d: File? = File("").absoluteFile
        while (d != null) {
            val f = File(d, "publik/webview/target/release/$name")
            if (f.canExecute()) return f
            d = d.parentFile
        }
        return null
    }

    /** Where the window goes: centred over the app's window (logical points), when it is on screen. */
    private fun at(): String? {
        val f = java.awt.Window.getWindows().firstOrNull { it.isShowing && it is java.awt.Frame } ?: return null
        val x = (f.x + (f.width - 480) / 2).coerceAtLeast(0)
        val y = (f.y + (f.height - 720) / 2).coerceAtLeast(0)
        return "$x,$y"
    }

    /**
     * Shows [url] and waits until the person is through ("done") or closed the window ("closed"); null when
     * the helper could not run. Blocking: call it off the UI thread.
     */
    fun signIn(url: String): String? {
        val exe = exe ?: return null
        val args = mutableListOf(exe.absolutePath, url)
        at()?.let { args += listOf("--at", it) }
        val appDir = System.getenv("APPDIR")?.takeIf { File(it, "usr/lib").isDirectory }
        // inside the AppImage: the WebKitGTK it carries, with the sign-in window's environment (make-appimage.sh)
        val cmd = if (appDir != null && !windows) listOf(
            "bash", "-c",
            "APPDIR=\"\$1\"; export APPDIR; shift; for h in \"\$APPDIR\"/apprun-hooks/*.sh; do [ -f \"\$h\" ] && . \"\$h\"; done; " +
                "LD_LIBRARY_PATH=\"\$APPDIR/usr/lib\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}\"; export LD_LIBRARY_PATH; " +
                "WEBKIT_DISABLE_COMPOSITING_MODE=1; export WEBKIT_DISABLE_COMPOSITING_MODE; cd \"\$APPDIR/usr\" || exit 1; exec \"\$@\"",
            "publik-webview", appDir,
        ) + args else args
        return try {
            val p = ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out.lines().map { it.trim() }.lastOrNull { it == "done" || it == "closed" } ?: if (p.exitValue() == 0) "closed" else null
        } catch (e: Exception) {
            null
        }
    }
}
