package app.openshortcuts.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A newer OpenShortcuts release on GitHub. */
data class AppRelease(val version: String, val apkUrl: String, val pageUrl: String)

object Updates {
    private const val REPO = "egagofur/OpenShortcuts"
    private const val APK_NAME = "OpenShortcuts.apk"
    private const val CHECK_EVERY_MS = 24L * 3600_000L
    private const val PREFS = "updates"

    /** The newest release, when it is newer than this install. Null when up to date or offline. */
    suspend fun newerThanInstalled(ctx: Context): AppRelease? = withContext(Dispatchers.IO) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("lastCheck", 0L) < CHECK_EVERY_MS) return@withContext null
        prefs.edit().putLong("lastCheck", now).apply()
        val release = runCatching { fetchLatest() }.getOrNull() ?: return@withContext null
        val installed = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: return@withContext null
        if (!isNewer(release.version, installed)) return@withContext null
        if (prefs.getString("dismissed", null) == release.version) return@withContext null
        release
    }

    fun dismiss(ctx: Context, version: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("dismissed", version).apply()
    }

    private fun fetchLatest(): AppRelease? {
        val conn = (URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 6_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OpenShortcuts-Android")
        }
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name").removePrefix("v")
            val page = json.optString("html_url")
            val assets = json.optJSONArray("assets") ?: return null
            var apk: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") == APK_NAME) apk = a.optString("browser_download_url")
            }
            if (tag.isBlank() || apk.isNullOrBlank()) return null
            return AppRelease(tag, apk, page)
        } finally {
            conn.disconnect()
        }
    }

    /** True when [candidate] is a higher dotted version than [installed], e.g. 0.5.0 > 0.4.0. */
    fun isNewer(candidate: String, installed: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Opens the APK download. The phone's browser downloads it, then the user taps it to install. */
    fun download(ctx: Context, release: AppRelease) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.apkUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Asks once a day (at most) whether to download a newer release. "Later" hides that version. */
@Composable
fun UpdatePrompt() {
    val ctx = LocalContext.current
    val view = LocalView.current
    var release by remember { mutableStateOf<AppRelease?>(null) }
    LaunchedEffect(Unit) { release = Updates.newerThanInstalled(ctx) }

    release?.let { r ->
        DuoDialog(onDismiss = { Updates.dismiss(ctx, r.version); release = null }) {
            DialogTitle("OpenShortcuts ${r.version} is out", "You have an older version. Download the new APK from GitHub now?")
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Update", Modifier.fillMaxWidth()) {
                view.confirm()
                Updates.download(ctx, r)
                release = null
            }
            Spacer(Modifier.height(8.dp))
            QuietButton("Later", Modifier.fillMaxWidth()) {
                Updates.dismiss(ctx, r.version)
                release = null
            }
        }
    }
}
