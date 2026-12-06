package app.openshortcuts

import app.openshortcuts.engine.WrappedMetric
import app.openshortcuts.engine.WrappedSource
import app.openshortcuts.engine.WrappedStats
import app.openshortcuts.model.WorkspaceAdapter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class WrappedStatsTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(s: String) = Instant.parse(s)

    @Test
    fun countsStreakBestMonthDayAndPeakHour() {
        val activity = listOf(
            "2026-03-02T02:00:00Z", "2026-03-03T02:00:00Z", "2026-03-04T02:00:00Z", // Mon–Wed, 09:00 local
            "2026-03-04T03:00:00Z", "2026-07-15T02:30:00Z",
            "2025-12-31T10:00:00Z", // last year: ignored
        ).map(::at)
        val s = WrappedStats.from(2026, zone, "Ada Lovelace", "ada", "acme", "", activity, listOf(WrappedMetric("Commits", 42)), "Top projects", emptyList())
        assertEquals(5, s.contributions)
        assertEquals(4, s.activeDays)
        assertEquals(3, s.streak)
        assertEquals("March", s.bestMonth)
        assertEquals("Wednesday", s.bestDay)
        assertEquals(9, s.peakHour)
        assertEquals("AL", s.initials)
        assertEquals("in Code", s.headline)
        assertEquals("MAR", s.peakMonthShort)
        assertEquals("The Rising Star", s.persona)
    }

    @Test
    fun emptyYearIsAFreshStart() {
        val s = WrappedStats.from(2026, zone, "", "ada", "", "", emptyList(), emptyList(), "Top", emptyList())
        assertEquals("—", s.bestMonth)
        assertEquals("The Fresh Start", s.persona)
        assertEquals(0L, s.hero.value)
        assertEquals("A", s.initials)
    }

    @Test
    fun topGroupsUseShortNames() {
        assertEquals("web-app", WrappedStats.shortName("team/sub/web-app!12"))
        assertEquals("repo", WrappedStats.shortName("owner/repo#4"))
        val s = WrappedStats.from(2026, zone, "", "", "", "", emptyList(), emptyList(), "Top",
            listOf("a/x!1", "a/x!2", "a/x!3", "b/y!1", "c/z#2", "c/z#3"))
        assertEquals(listOf("x", "z", "y"), s.top.map { it.name })
        assertEquals(50, s.top.first().pct)
    }

    @Test
    fun widgetTotalsCountOrSum() {
        val a = WorkspaceAdapter.fromJson(JSONObject("""{"format":"openshortcuts-adapter","version":2,"id":"w","name":"W","baseUrl":"https://x.test",
          "tabs":[{"id":"t","label":"T","widgets":[{"id":"wr","type":"wrapped_card","title":"Wrapped","endpoint":"/user","titlePath":"username",
            "subtitlePath":"name","itemsEndpoint":"/events","metaPath":"created_at","brand":"acme","topEndpoint":"/mrs","groupPath":"references.full",
            "metrics":[{"label":"Commits","endpoint":"/pushes","valuePath":"push_data.commit_count","pages":50},{"label":"MRs merged","endpoint":"/mrs"}]}]}]}"""))
        val w = a.tabs[0].widgets[0]
        assertEquals(mapOf("/user" to 1, "/events" to 1, "/pushes" to 50, "/mrs" to 1), WrappedSource.endpoints(w))
        val data = mapOf(
            "/user" to JSONObject().put("username", "ada").put("name", "Ada"),
            "/events" to JSONArray().put(JSONObject().put("created_at", "2026-05-01T03:00:00Z")),
            "/pushes" to JSONArray().put(JSONObject().put("push_data", JSONObject().put("commit_count", 3)))
                .put(JSONObject().put("push_data", JSONObject().put("commit_count", 4))),
            "/mrs" to JSONArray().put(JSONObject().put("references", JSONObject().put("full", "g/app!1"))),
        )
        val s = WrappedSource.stats(w, data, zone, 2026)
        assertEquals("ada", s.handle)
        assertEquals(listOf(7L, 1L), s.metrics.map { it.value })
        assertEquals("app", s.top.single().name)
        assertEquals(1, s.contributions)
    }

    @Test
    fun totalsSkipOtherYearsExcludedItemsAndCapOutliers() {
        val a = WorkspaceAdapter.fromJson(JSONObject("""{"format":"openshortcuts-adapter","version":2,"id":"w","name":"W","baseUrl":"https://x.test",
          "tabs":[{"id":"t","label":"T","widgets":[{"id":"wr","type":"wrapped_card","title":"Wrapped","endpoint":"/user","itemsEndpoint":"/events",
            "topEndpoint":"/mrs","groupPath":"references.full",
            "metrics":[{"label":"Commits","endpoint":"/pushes","valuePath":"push_data.commit_count","excludePath":"push_data.action",
                        "excludeValues":["created"],"maxPerItem":50},
                       {"label":"MRs merged","endpoint":"/mrs","datePath":"merged_at"}]}]}]}"""))
        val w = a.tabs[0].widgets[0]
        fun push(action: String, n: Int) = JSONObject().put("push_data", JSONObject().put("action", action).put("commit_count", n))
        fun mr(at: String, ref: String) = JSONObject().put("merged_at", at).put("references", JSONObject().put("full", ref))
        val data = mapOf(
            "/user" to JSONObject(), "/events" to JSONArray(),
            "/pushes" to JSONArray().put(push("pushed", 3)).put(push("created", 9000)).put(push("pushed", 400)),
            "/mrs" to JSONArray().put(mr("2026-02-01T00:00:00Z", "g/a!1")).put(mr("2024-02-01T00:00:00Z", "g/old!2")),
        )
        val s = WrappedSource.stats(w, data, zone, 2026)
        assertEquals(listOf(53L, 1L), s.metrics.map { it.value })
        assertEquals(listOf("a"), s.top.map { it.name })
        val back = WorkspaceAdapter.fromJson(a.toJson()).tabs[0].widgets[0].metrics[0]
        assertEquals(listOf("created"), back.excludeValues)
        assertEquals(50L, back.maxPerItem)
    }
}
