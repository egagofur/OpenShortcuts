package app.openshortcuts.engine

import app.openshortcuts.model.WorkspaceAdapter
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * A year in review straight from GitLab's API, worked out the way a careful server would:
 * commits are matched to your own email addresses across every branch and every merge request you
 * authored, each change counted once (merge commits, squash commits and cherry-picks skipped), and
 * languages weighted by your commits per project. Read-only GETs, six at a time.
 */
object GitLabWrapped {
    enum class Role(val key: String) { Engineer("engineer"), Qa("qa"), Pm("pm");
        companion object { fun from(k: String) = entries.firstOrNull { it.key == k } ?: Engineer }
    }

    private class Api(val adapter: WorkspaceAdapter, val onProgress: (AdapterEngine.PageProgress) -> Unit) {
        val gate = Semaphore(6)
        val calls = AtomicInteger()
        val items = AtomicInteger()
        private fun tick(n: Int) {
            onProgress(AdapterEngine.PageProgress(calls.incrementAndGet(), items.addAndGet(n), 0))
        }
        suspend fun all(path: String, maxPages: Int): Result<List<JSONObject>> {
            val sep = if ('?' in path) "&" else "?"
            return AdapterEngine.fetchAll(adapter, "$path${sep}per_page=100", maxPages, gate).map { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            }.also { r -> tick(r.getOrNull()?.size ?: 0) }
        }
        /** Like [all], but a project you can't read (gone, private) is just empty. */
        suspend fun allOrEmpty(path: String, maxPages: Int) = all(path, maxPages).getOrDefault(emptyList())
        suspend fun one(path: String): JSONObject? = AdapterEngine.fetchOne(adapter, path, gate).getOrNull().also { tick(0) } as? JSONObject
        suspend fun oneAny(path: String): Any? = AdapterEngine.fetchOne(adapter, path, gate).getOrNull().also { tick(0) }
    }

    private fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k, "")

    suspend fun build(
        adapter: WorkspaceAdapter,
        role: Role,
        zone: ZoneId,
        brand: String,
        headline: String,
        year: Int = LocalDate.now(zone).year,
        onProgress: (AdapterEngine.PageProgress) -> Unit,
    ): WrappedStats = coroutineScope {
        val api = Api(adapter, onProgress)
        val me = api.one("/user") ?: error("Couldn't read your GitLab profile. Check the token.")
        val userId = me.opt("id")?.toString().orEmpty()
        val offset = OffsetDateTime.of(year, 1, 1, 0, 0, 0, 0, zone.rules.getOffset(Instant.now())).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME).substring(19)
        val from = "$year-01-01T00:00:00$offset"
        val to = "$year-12-31T23:59:59$offset"
        // Sent as they are, like the web version does, so GitLab reads the same window.
        val events = api.all("/users/$userId/events?after=${year - 1}-12-31&before=${year + 1}-01-01&sort=asc", 200).getOrThrow()

        val pushCommits = HashMap<Long, Int>()
        var pushed = 0
        var approvals = 0
        val activity = ArrayList<Instant>()
        for (e in events) {
            val at = AdapterEngine.parseInstantOrNull(e.str("created_at")) ?: continue
            val local = at.atZone(zone)
            if (local.year != year) continue
            // One contribution per event, like GitLab's own calendar.
            activity += at
            val pid = e.optLong("project_id", 0)
            if (e.str("action_name").startsWith("pushed")) {
                val n = e.optJSONObject("push_data")?.optInt("commit_count", 0) ?: 0
                pushed += n
                if (pid > 0) pushCommits.merge(pid, n, Int::plus)
            }
            if (e.str("action_name") == "approved") approvals++
        }

        var hero: WrappedMetric
        var second: WrappedMetric? = null
        var sharesTitle = ""
        var shares: List<WrappedShare> = emptyList()
        val extra = HashMap<String, Long>()

        when (role) {
            Role.Engineer -> {
                val authoredJob = async { api.allOrEmpty("/merge_requests?scope=all&author_id=$userId&created_after=$from&created_before=$to", 30) }
                val reviewedJob = async { api.allOrEmpty("/merge_requests?scope=all&reviewer_id=$userId&created_after=$from&created_before=$to", 30) }
                val authored = authoredJob.await()
                val reviewed = reviewedJob.await()
                val emails = userEmails(api, me)
                val own = authoredCommits(api, pushCommits.keys.toList(), emails, from, to, authored)
                val commits = own?.total ?: pushed
                hero = WrappedMetric("Commits", commits.toLong())
                second = WrappedMetric("MRs merged", authored.count { it.str("state") == "merged" }.toLong())
                extra["reviews"] = reviewed.size.toLong()
                extra["mrsOpened"] = authored.size.toLong()
                sharesTitle = "Top languages"
                shares = languageShares(api, own?.perProject?.takeIf { it.isNotEmpty() } ?: pushCommits)
            }
            Role.Qa, Role.Pm -> {
                val issues = api.allOrEmpty("/issues?scope=all&author_id=$userId&created_after=$from&created_before=$to", 20)
                if (role == Role.Qa) {
                    val labels = LinkedHashMap<String, Int>()
                    issues.forEach { i -> i.optJSONArray("labels")?.let { a -> for (k in 0 until a.length()) labels.merge(a.optString(k), 1, Int::plus) } }
                    val bugs = issues.count { i ->
                        val a = i.optJSONArray("labels") ?: JSONArray()
                        (0 until a.length()).any { Regex("bug|defect|regression", RegexOption.IGNORE_CASE).containsMatchIn(a.optString(it)) }
                    }
                    hero = WrappedMetric("Cards created", issues.size.toLong())
                    extra["issuesClosed"] = events.count { it.str("action_name") == "closed" && it.str("target_type") == "Issue" }.toLong()
                    extra["projectsTested"] = issues.map { it.optLong("project_id") }.toSet().size.toLong()
                    second = WrappedMetric("Bugs found", bugs.toLong())
                    sharesTitle = "Top labels"
                    // Scoped labels ("priority::critical") read by their last segment.
                    val top = labels.entries.sortedByDescending { it.value }.take(5)
                    val total = top.sumOf { it.value }.coerceAtLeast(1)
                    shares = top.map { WrappedShare(it.key.substringAfterLast("::").ifBlank { it.key }, it.value, (it.value * 100f / total).roundToInt()) }
                } else {
                    val managed = api.allOrEmpty("/projects?membership=true&min_access_level=40&simple=true&last_activity_after=$from&order_by=last_activity_at", 5)
                    val milestones = managed.take(25).map { p ->
                        async { api.allOrEmpty("/projects/${p.optLong("id")}/milestones?updated_after=$from", 2).count { it.str("created_at").startsWith("$year") } }
                    }.awaitAll().sum()
                    hero = WrappedMetric("Projects managed", managed.size.toLong())
                    second = WrappedMetric("Milestones", milestones.toLong())
                    extra["approvals"] = approvals.toLong()
                    extra["issues"] = issues.size.toLong()
                }
            }
        }

        val stats = WrappedStats.from(
            year, zone, name = me.str("name"), handle = me.str("username"), brand = brand, headline = headline,
            activity = activity, metrics = listOfNotNull(hero, second), topTitle = sharesTitle, groups = emptyList(),
        )
        stats.copy(top = shares, persona = persona(role, stats, extra))
    }

    private suspend fun userEmails(api: Api, me: JSONObject): List<String> {
        val extra = api.oneAny("/user/emails") as? JSONArray
        val all = listOf(me.str("email"), me.str("commit_email"), me.str("public_email")) +
            (0 until (extra?.length() ?: 0)).map { extra!!.optJSONObject(it)?.str("email").orEmpty() }
        return all.filter { '@' in it }.map { it.lowercase() }.distinct()
    }

    private class Own(val total: Int, val perProject: Map<Long, Int>)

    private val mergeTitle = Regex("^Merge (branch|remote-tracking branch) '")

    /**
     * Commits you authored in the window: every branch of the projects you pushed to, plus every merge
     * request you authored (squash merges keep the branch commits only on the MR). Each change counts
     * once, matched on author email, date and title so promotions and cherry-picks aren't counted twice.
     * Null when there's nothing to match on.
     */
    private suspend fun authoredCommits(api: Api, projectIds: List<Long>, emails: List<String>, since: String, until: String, mrs: List<JSONObject>): Own? = coroutineScope {
        if (emails.isEmpty() || (projectIds.isEmpty() && mrs.isEmpty())) return@coroutineScope null
        val mine = emails.toSet()
        val enc = { v: String -> java.net.URLEncoder.encode(v, "UTF-8") }
        val branch = projectIds.flatMap { id -> emails.map { email ->
            async { id to api.allOrEmpty("/projects/$id/repository/commits?all=true&since=${enc(since)}&until=${enc(until)}&author=${enc(email)}", 20) }
        } }
        val viaMr = mrs.map { mr ->
            async { mr to api.allOrEmpty("/projects/${mr.optLong("project_id")}/merge_requests/${mr.optLong("iid")}/commits", 5) }
        }
        val branchResults = branch.awaitAll()
        val mrResults = viaMr.awaitAll()

        val start = OffsetDateTime.parse(since).toInstant()
        val end = OffsetDateTime.parse(until).toInstant()
        val squashed = mrs.mapNotNull { it.optString("squash_commit_sha").takeIf { s -> s.isNotBlank() && s != "null" } }.toSet()
        val seen = HashSet<String>()
        val perProject = HashMap<Long, Int>()
        fun isMerge(c: JSONObject) = (c.optJSONArray("parent_ids")?.length() ?: 0) > 1 || mergeTitle.containsMatchIn(c.optString("title"))
        fun key(c: JSONObject): String {
            val d = c.optString("authored_date")
            return if (d.isNotBlank() && d != "null") "${c.optString("author_email").lowercase()}|${d.take(19)}|${c.optString("title").trim()}" else c.optString("id")
        }
        fun count(pid: Long, c: JSONObject) {
            if (c.optString("author_email").lowercase() !in mine || isMerge(c) || c.optString("id") in squashed) return
            if (!seen.add(key(c))) return
            perProject.merge(pid, 1, Int::plus)
        }
        for ((mr, commits) in mrResults) {
            val pid = mr.optLong("project_id")
            for (c in commits) {
                val at = AdapterEngine.parseInstantOrNull(c.optString("authored_date")) ?: continue
                if (at < start || at > end) continue
                count(pid, c)
            }
        }
        for ((pid, commits) in branchResults) commits.forEach { count(pid, it) }
        Own(seen.size, perProject)
    }

    /** Languages of your top ten projects, weighted by how many of your commits each holds. */
    private suspend fun languageShares(api: Api, commitsPerProject: Map<Long, Int>): List<WrappedShare> = coroutineScope {
        val projects = commitsPerProject.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(10)
        val weighted = HashMap<String, Double>()
        projects.map { (id, commits) -> async { api.one("/projects/$id/languages")?.let { it to commits } } }.awaitAll().filterNotNull()
            .forEach { (langs, commits) -> langs.keys().forEach { name -> weighted.merge(name, langs.optDouble(name, 0.0) / 100.0 * commits, Double::plus) } }
        val total = weighted.values.sum()
        if (total <= 0) return@coroutineScope emptyList()
        weighted.entries.sortedByDescending { it.value }.take(5)
            .map { WrappedShare(it.key, it.value.roundToInt(), (it.value / total * 100).roundToInt().coerceAtLeast(1)) }
    }

    /** The same rules as the web version, per role. */
    private fun persona(role: Role, s: WrappedStats, extra: Map<String, Long>): String {
        if (s.contributions == 0) return "The Fresh Start"
        val night = s.peakHour >= 21 || s.peakHour < 4
        val weekend = s.bestDay == "Saturday" || s.bestDay == "Sunday"
        val second = s.metrics.getOrNull(1)?.value ?: 0
        return when (role) {
            Role.Engineer -> {
                val reviews = extra["reviews"] ?: 0
                when {
                    reviews > (extra["mrsOpened"] ?: 0) && reviews >= 20 -> "The Code Guardian"
                    night -> "The Night Owl"
                    weekend -> "The Weekend Warrior"
                    s.streak >= 20 -> "The Unstoppable"
                    second >= 100 -> "The Shipper"
                    else -> "The 10x Teammate"
                }
            }
            Role.Qa -> when {
                second >= 100 -> "The Bug Hunter"
                (extra["issuesClosed"] ?: 0) > s.hero.value -> "The Gatekeeper"
                (extra["projectsTested"] ?: 0) >= 8 -> "The Explorer"
                night -> "The Night Tester"
                else -> "The Quality Keeper"
            }
            Role.Pm -> when {
                s.hero.value >= 8 -> "The Orchestrator"
                second >= 30 -> "The Milestone Machine"
                s.streak >= 20 -> "The Steady Captain"
                else -> "The Navigator"
            }
        }
    }
}
