package app.frequencymobile.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val REPO = "liongalahad/GTA-Radio"
private const val DAY = 86_400_000L
private const val LAST_CHECK = "checked"
private val versionPattern = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:[- ](alpha|beta|rc)[ .-]*(\d*))?""", RegexOption.IGNORE_CASE)

private fun version(value: String): List<Int>? {
    val match = versionPattern.matchEntire(value.removeSuffix("-debug")) ?: return null
    val (major, minor, patch, phase, number) = match.destructured
    val rank = listOf("alpha", "beta", "rc", "").indexOf(phase.lowercase())
    return listOf(major, minor, patch, rank.toString(), number.ifEmpty { "0" }).map {
        it.toIntOrNull() ?: return null
    }
}

internal fun isNewer(tag: String, installed: String): Boolean {
    val remote = version(tag) ?: return false
    val local = version(installed) ?: return false
    for (i in remote.indices) if (remote[i] != local[i]) return remote[i] > local[i]
    return false
}

internal fun releaseLink(tag: String, assets: List<String>): String {
    require(versionPattern.matches(tag))
    val base = "https://github.com/$REPO/releases"
    val apk = assets.singleOrNull { it.matches(Regex("""[a-zA-Z0-9._-]+-universal\.apk""")) }
    return if (apk == null) "$base/tag/$tag" else "$base/download/$tag/$apk"
}

internal fun automaticUpdateCheckDue(now: Long, lastAttempt: Long): Boolean =
    lastAttempt == 0L || lastAttempt - now >= DAY || now - lastAttempt >= DAY

private data class Release(val tag: String, val link: String)

private fun latestRelease(): Release {
    val connection = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 6000
        connection.readTimeout = 8000
        connection.setRequestProperty("User-Agent", "GTA-Radio/${BuildConfig.VERSION_CODE}")
        check(connection.responseCode == 200)
        val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        val tag = json.getString("tag_name")
        val assets = json.getJSONArray("assets")
        val names = List(assets.length()) { assets.getJSONObject(it).getString("name") }
        return Release(tag, releaseLink(tag, names))
    } finally {
        connection.disconnect()
    }
}

// The foreground phone activity owns the prompt. Never check from the car service.
internal class ReleaseCheck(private val activity: Activity) {
    private val scope = MainScope()
    private val prefs by lazy { activity.getSharedPreferences("updates", Context.MODE_PRIVATE) }
    private var foreground = false
    private var checking = false
    private var manual = false
    private var pendingRelease: Release? = null
    private var prompt: AlertDialog? = null

    fun start() {
        foreground = true
        val pending = pendingRelease
        pendingRelease = null
        if (pending != null) showUpdate(pending) else checkNow(false)
    }

    fun checkNow(requested: Boolean) {
        if (!foreground || prompt != null) return
        if (requested) {
            manual = true
            toast("Checking for updates…")
        }
        if (checking) return
        val now = System.currentTimeMillis()
        if (!requested && !automaticUpdateCheckDue(now, prefs.getLong(LAST_CHECK, 0))) return
        checking = true
        prefs.edit().putLong(LAST_CHECK, now).apply()
        scope.launch {
            val release = withContext(Dispatchers.IO) {
                try { latestRelease() } catch (_: Exception) { null }
            }
            checking = false
            val notify = manual
            manual = false
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (release == null) {
                if (foreground && notify) toast("Couldn’t check GitHub for updates. Try again later.")
                return@launch
            }
            if (!isNewer(release.tag, BuildConfig.VERSION_NAME)) {
                if (foreground && notify) toast("GTA Radio is up to date")
                return@launch
            }
            if (foreground) showUpdate(release) else pendingRelease = release
        }
    }

    private fun showUpdate(release: Release) {
        val page = releaseLink(release.tag, emptyList())
        val builder = AlertDialog.Builder(activity)
            .setTitle("GTA Radio ${release.tag} is available")
            .setMessage("You have ${BuildConfig.VERSION_NAME}. Get the update from GitHub.")
            .setNegativeButton("Later", null)
            .setOnDismissListener { prompt = null }
        if (release.link == page) {
            builder.setPositiveButton("View release") { _, _ -> openGitHub(page) }
        } else {
            builder.setPositiveButton("Download APK") { _, _ -> openGitHub(release.link) }
            builder.setNeutralButton("View release") { _, _ -> openGitHub(page) }
        }
        prompt = builder.show()
    }

    private fun openGitHub(link: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (_: ActivityNotFoundException) {
            toast("No browser available to open GitHub")
        }
    }

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()

    fun stop() {
        foreground = false
        manual = false
        prompt?.dismiss()
        prompt = null
    }

    fun destroy() {
        scope.cancel()
    }
}
