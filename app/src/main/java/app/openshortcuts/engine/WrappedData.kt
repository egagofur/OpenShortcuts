package app.openshortcuts.engine

import app.openshortcuts.model.DashboardWidget
import app.openshortcuts.model.WorkspaceAdapter
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** One number on a Wrapped card, like "Commits 510". */
data class WrappedMetric(val label: String, val value: Long)

/** A ranked name with its share of the whole, like a project at 42%. */
data class WrappedShare(val name: String, val count: Int, val pct: Int)

/** Everything a Wrapped card shows, worked out on the phone from a workspace's lists. */
data class WrappedStats(
    val year: Int,
    val name: String,
    val handle: String,
    val brand: String,
    val headline: String,
    /** Activity per day of [year], index 0 = 1 January. */
    val calendar: IntArray,
    val monthly: IntArray,
    val contributions: Int,
    val activeDays: Int,
    /** Longest run of active days in a row. */
    val streak: Int,
    /** Full month name, or "—" with no activity. */
    val bestMonth: String,
    val bestDay: String,
    /** The hour most activity happened, 0–23, in the phone's time zone. */
    val peakHour: Int,
    val metrics: List<WrappedMetric>,
    val topTitle: String,
    val top: List<WrappedShare>,
    val persona: String,
) {
    /** The big number: the first metric, or all activity when the card has none. */
    val hero: WrappedMetric get() = metrics.firstOrNull() ?: WrappedMetric("Contributions", contributions.toLong())

    val initials: String get() = name.ifBlank { handle }.split(' ', '.', '_', '-').filter { it.isNotBlank() }
        .take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }

    /** Three-letter month of the busiest month, e.g. "NOV". */
    val peakMonthShort: String get() = if (contributions == 0) "" else
        java.time.Month.of(monthly.indices.maxBy { monthly[it] } + 1).getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()

    companion object {
        /**
         * Works out the card from activity times, totals and group names. [activity] outside [year]
         * is ignored, so a list that reaches back a little further does no harm.
         */
        fun from(
            year: Int,
            zone: ZoneId,
            name: String,
            handle: String,
            brand: String,
            headline: String,
            activity: List<Instant>,
            metrics: List<WrappedMetric>,
            topTitle: String,
            groups: List<String>,
        ): WrappedStats {
            val first = LocalDate.of(year, 1, 1)
            val days = first.lengthOfYear()
            val calendar = IntArray(days)
            val monthly = IntArray(12)
            val weekday = IntArray(7)
            val hours = IntArray(24)
            for (at in activity) {
                val local = at.atZone(zone)
                if (local.year != year) continue
                calendar[local.dayOfYear - 1]++
                monthly[local.monthValue - 1]++
                weekday[local.dayOfWeek.value % 7]++
                hours[local.hour]++
            }
            var streak = 0; var run = 0; var active = 0
            for (c in calendar) {
                if (c > 0) { active++; run++; streak = maxOf(streak, run) } else run = 0
            }
            val total = calendar.sum()
            val bestMonth = if (total == 0) "—" else java.time.Month.of(monthly.indices.maxBy { monthly[it] } + 1)
                .getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            val bestDay = if (total == 0) "—" else DayOfWeek.of(((weekday.indices.maxBy { weekday[it] } + 6) % 7) + 1)
                .getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            val peakHour = if (total == 0) 12 else hours.indices.maxBy { hours[it] }

            val counted = groups.map(::shortName).filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            val sum = counted.values.sum().coerceAtLeast(1)
            val top = counted.entries.sortedByDescending { it.value }.take(3)
                .map { WrappedShare(it.key, it.value, (it.value * 100f / sum).toInt().coerceAtLeast(1)) }

            val stats = WrappedStats(
                year, name, handle, brand, headline.ifBlank { "in Code" }, calendar, monthly, total, active, streak,
                bestMonth, bestDay, peakHour, metrics, topTitle, top, "",
            )
            return stats.copy(persona = persona(stats))
        }

        /** "group/sub/project!12" or "owner/repo#4" → "project" / "repo"; anything else as it is. */
        fun shortName(raw: String): String = raw.trim().substringBefore('!').substringBefore('#').trimEnd('/').substringAfterLast('/')

        /** A one-line title from rules you can explain, never random. */
        fun persona(s: WrappedStats): String = when {
            s.contributions == 0 -> "The Fresh Start"
            s.peakHour >= 21 || s.peakHour < 4 -> "The Night Owl"
            s.bestDay == "Saturday" || s.bestDay == "Sunday" -> "The Weekend Warrior"
            s.streak >= 20 -> "The Unstoppable"
            s.hero.value >= 100 -> "The Shipper"
            s.activeDays >= 150 -> "The Steady Hand"
            else -> "The Rising Star"
        }
    }
}

/** Reads what a wrapped_card widget asks for. */
object WrappedSource {
    /** Every list the card reads, with how many pages each may take. */
    fun endpoints(w: DashboardWidget): Map<String, Int> = buildMap {
        fun add(ep: String, pages: Int) { if (ep.isNotBlank()) put(ep, maxOf(pages, get(ep) ?: 1)) }
        add(w.endpoint.orEmpty(), 1)
        add(w.itemsEndpoint, w.pages)
        w.metrics.forEach { add(it.endpoint, it.pages) }
        add(w.topEndpoint, w.pages)
    }

    /**
     * Fetches the card's lists. Lists already read for this workspace (the dashboard reads the same
     * events) are taken from [cached] unless [refresh] is set.
     */
    suspend fun load(
        adapter: WorkspaceAdapter,
        w: DashboardWidget,
        cached: Map<String, Result<Any?>>,
        refresh: Boolean,
        onProgress: (AdapterEngine.PageProgress) -> Unit,
    ): Result<Map<String, Any?>> = runCatching {
        val all = endpoints(w)
        val have = if (refresh) emptyMap() else all.keys.mapNotNull { ep -> cached[ep]?.getOrNull()?.let { ep to it } }.toMap()
        val need = all.filterKeys { it !in have }
        val progress = HashMap<String, AdapterEngine.PageProgress>()
        val fetched = if (need.isEmpty()) emptyMap() else AdapterEngine.fetchEndpoints(adapter, need.keys, need) { ep, p ->
            synchronized(progress) {
                progress[ep] = p
                onProgress(AdapterEngine.PageProgress(progress.values.sumOf { it.pages }, progress.values.sumOf { it.items }, AdapterEngine.MAX_PAGES))
            }
        }
        // The profile and the activity are needed; a missing total only leaves its tile out.
        listOf(w.endpoint.orEmpty(), w.itemsEndpoint).filter { it.isNotBlank() }.forEach { ep -> fetched[ep]?.getOrThrow() }
        have + fetched.mapNotNull { (ep, r) -> r.getOrNull()?.let { ep to it } }
    }

    fun stats(w: DashboardWidget, data: Map<String, Any?>, zone: ZoneId, year: Int = LocalDate.now(zone).year): WrappedStats {
        val profile = data[w.endpoint.orEmpty()] as? JSONObject
        val activity = AdapterEngine.extractList(data[w.itemsEndpoint], w.itemsPath)
            .mapNotNull { AdapterEngine.parseInstantOrNull(AdapterEngine.extractString(it, w.metaPath.ifBlank { "created_at" })) }
        fun inYear(o: JSONObject, path: String): Boolean = path.isBlank() ||
            AdapterEngine.parseInstantOrNull(AdapterEngine.extractString(o, path))?.atZone(zone)?.year == year
        val metrics = w.metrics.mapNotNull { m ->
            val src = data[m.endpoint] ?: return@mapNotNull null
            val items = AdapterEngine.extractList(src, "").filter { o ->
                inYear(o, m.datePath) &&
                    (m.excludePath.isBlank() || AdapterEngine.extractString(o, m.excludePath) !in m.excludeValues)
            }
            val v = if (m.valuePath.isBlank()) items.size.toLong()
                else items.sumOf { o ->
                    val n = (AdapterEngine.extractNumber(o, m.valuePath) ?: 0.0).toLong().coerceAtLeast(0)
                    if (m.maxPerItem > 0) minOf(n, m.maxPerItem) else n
                }
            WrappedMetric(m.label, v)
        }
        // The top list reads the same list as a total, so it takes that total's year filter too.
        val topDate = w.metrics.firstOrNull { it.endpoint == w.topEndpoint }?.datePath.orEmpty()
        val groups = if (w.topEndpoint.isBlank() || w.groupPath.isBlank()) emptyList()
            else AdapterEngine.extractList(data[w.topEndpoint], "").filter { inYear(it, topDate) }.map { AdapterEngine.extractString(it, w.groupPath) }
        return WrappedStats.from(
            year, zone,
            name = profile?.let { AdapterEngine.extractString(it, w.subtitlePath.ifBlank { "name" }) }.orEmpty(),
            handle = profile?.let { AdapterEngine.extractString(it, w.titlePath) }.orEmpty(),
            brand = w.brand, headline = w.headline, activity = activity, metrics = metrics,
            topTitle = w.topTitle.ifBlank { "Top projects" }, groups = groups,
        )
    }
}
