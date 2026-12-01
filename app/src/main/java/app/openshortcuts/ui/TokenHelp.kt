package app.openshortcuts.ui

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import app.openshortcuts.model.WorkspaceAdapter
import java.net.URI

/** Helps a user make an access token and bring it back from the browser. */
object TokenHelp {
    /**
     * The page where this API's personal access token is made, or null when we don't know one.
     * GitHub (and Stracode, which runs on GitHub) and GitLab, including self-hosted GitLab.
     */
    fun pageFor(adapter: WorkspaceAdapter): String? {
        val uri = runCatching { URI(adapter.baseUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val scheme = uri.scheme ?: "https"
        return when {
            host == "api.github.com" ->
                "https://github.com/settings/tokens/new?description=OpenShortcuts&scopes=repo,read:user,read:org"
            uri.path.orEmpty().contains("/api/v4") ->
                "$scheme://$host/-/user_settings/personal_access_tokens?name=OpenShortcuts&scopes=read_api"
            else -> null
        }
    }

    /** Looks like a personal access token: no spaces, a known prefix or a long opaque string. */
    fun looksLikeToken(raw: String?): Boolean {
        val t = raw?.trim() ?: return false
        if (t.length !in 20..255 || t.any { it.isWhitespace() }) return false
        return t.startsWith("ghp_") || t.startsWith("github_pat_") || t.startsWith("glpat-") ||
            Regex("[A-Za-z0-9_.\\-]{24,}").matches(t)
    }

    /** Current clipboard text, or null. Android lets an app read it while it is in front. */
    fun clipboardText(ctx: Context): String? {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0)?.coerceToText(ctx)?.toString()
    }

    fun open(ctx: Context, url: String) {
        runCatching {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
