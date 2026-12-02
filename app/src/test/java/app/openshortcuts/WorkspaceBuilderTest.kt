package app.openshortcuts

import app.openshortcuts.engine.AdapterEngine
import app.openshortcuts.engine.DemoApi
import app.openshortcuts.model.AuthKind
import app.openshortcuts.model.Tint
import app.openshortcuts.model.WidgetType
import app.openshortcuts.model.WorkspaceAdapter
import app.openshortcuts.model.WorkspaceTemplates
import app.openshortcuts.ui.formatConfirmMessage
import app.openshortcuts.ui.parseCommitSummary
import app.openshortcuts.ui.parseDiffFileSummary
import app.openshortcuts.ui.reorderTarget
import app.openshortcuts.ui.resolveDetailSubEndpoint
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

class WorkspaceBuilderTest {
    private fun repoFile(relative: String): File = File("../$relative").takeIf { it.exists() } ?: File(relative)
    private fun template(key: String) = WorkspaceAdapter.fromJson(JSONObject(repoFile("marketplace/workspaces/$key.osadapter").readText()))

    @Test
    fun templatesParseAndHaveNoPersonalHosts() {
        WorkspaceTemplates.keys.forEach { key ->
            val a = template(key)
            assertEquals(key, a.id)
            assertTrue("$key has tabs", a.tabs.isNotEmpty() && a.tabs.all { it.widgets.isNotEmpty() })
            val text = repoFile("marketplace/workspaces/$key.osadapter").readText().lowercase()
            assertFalse("$key carries a token", "\"token\":" in text)
            assertTrue("$key points at a public host", a.baseUrl in setOf("demo://local", "https://api.github.com", "https://gitlab.com/api/v4"))
        }
    }

    @Test
    fun uniqueIdsNeverOverwrite() {
        assertEquals("github", WorkspaceTemplates.uniqueId("github", emptySet()))
        assertEquals("github-2", WorkspaceTemplates.uniqueId("github", setOf("github")))
        assertEquals("github-3", WorkspaceTemplates.uniqueId("github", setOf("github", "github-2")))
        assertEquals("team-tracker", WorkspaceTemplates.uniqueId("  Team Tracker! ", emptySet()))
        assertEquals("workspace", WorkspaceTemplates.uniqueId("???", emptySet()))
    }

    @Test
    fun instantiateRenamesDuplicates() {
        val t = template("github")
        val first = WorkspaceTemplates.instantiate(t, emptyList())
        val second = WorkspaceTemplates.instantiate(t, listOf(first))
        assertEquals("GitHub", first.name)
        assertEquals("github-2", second.id)
        assertEquals("GitHub 2", second.name)
        val other = WorkspaceTemplates.instantiate(t, listOf(first.copy(id = "x", name = "GitHub Enterprise")))
        assertEquals("GitHub", other.name)
    }

    @Test
    fun blankWorkspaceStartsWithOneEmptyTab() {
        val a = WorkspaceTemplates.blank("Team tracker", "https://api.example.com/v1/", AuthKind.PRIVATE_TOKEN, emptyList())
        assertEquals("https://api.example.com/v1", a.baseUrl)
        assertEquals("PRIVATE-TOKEN", a.authHeader)
        assertEquals("", a.authPrefix)
        assertEquals(1, a.tabs.size)
        assertTrue(a.tabs.single().widgets.isEmpty())
        val roundTrip = WorkspaceAdapter.fromJson(a.toJson())
        assertEquals(a.tabs.single().label, roundTrip.tabs.single().label)
    }

    @Test
    fun baseUrlValidation() {
        assertTrue(WorkspaceTemplates.isValidBaseUrl("https://api.example.com"))
        assertTrue(WorkspaceTemplates.isValidBaseUrl("http://192.168.1.5:8080/api"))
        assertFalse(WorkspaceTemplates.isValidBaseUrl("https://"))
        assertFalse(WorkspaceTemplates.isValidBaseUrl("api.example.com"))
        assertFalse(WorkspaceTemplates.isValidBaseUrl("https://api example.com"))
    }

    @Test
    fun demoDataFillsThisWeekAndAddsUp() {
        val thu = LocalDate.of(2026, 11, 26)
        val entries = DemoApi.entries(thu)
        assertEquals(entries.map { it.toString() }, DemoApi.entries(thu).map { it.toString() })
        assertTrue(entries.first().getString("started_at").matches(Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}.*""")))
        val days = entries.mapNotNull { AdapterEngine.toLocalDate(it.getString("started_at")) }
        assertTrue(days.all { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY && !it.isAfter(thu) })
        assertTrue(days.any { it == thu })
        val summary = DemoApi.respond("GET", "/summary", null, thu).body as JSONObject
        val week = entries.filter { !AdapterEngine.toLocalDate(it.getString("started_at"))!!.isBefore(thu.with(DayOfWeek.MONDAY)) }
            .sumOf { it.getDouble("hours") }
        assertEquals(Math.round(week * 10) / 10.0, summary.getJSONObject("data").getDouble("week_hours"), 0.001)
    }

    @Test
    fun demoTimerSkipsDoubleStart() = runBlocking {
        val demo = template("demo")
        val start = demo.actionById("start_timer")!!
        DemoApi.respond("POST", "/timer/stop", null)
        assertEquals("Start Timer done", AdapterEngine.runCall(demo, start, mapOf("description" to "Write docs")).message)
        assertEquals("Skipped Start Timer: it's already running.", AdapterEngine.runCall(demo, start, emptyMap()).message)
        DemoApi.respond("POST", "/timer/stop", null)
        Unit
    }

    @Test
    fun demoWidgetsReadTheirData() {
        val demo = template("demo")
        val days = demo.tabs.first().widgets.first { it.id == "days" }
        assertEquals(WidgetType.BAR_CHART, days.type)
        val body = DemoApi.respond("GET", days.endpoint!!, null).body
        assertTrue(AdapterEngine.extractList(body, days.itemsPath).isNotEmpty())
    }

    @Test
    fun reorderLandsOnTheNearestSlot() {
        assertEquals(0, reorderTarget(0, 10f, 100f, 4))
        assertEquals(1, reorderTarget(0, 60f, 100f, 4))
        assertEquals(3, reorderTarget(0, 900f, 100f, 4))
        assertEquals(0, reorderTarget(2, -260f, 100f, 4))
        assertEquals(2, reorderTarget(2, 0f, 0f, 4))
    }

    @Test
    fun gitLabMrTabsExposeApproveMergeCommentAndCloseGatedByCanMerge() {
        val gitlab = template("gitlab")
        assertTrue(gitlab.tokenHint.contains("api", ignoreCase = true) && !gitlab.tokenHint.contains("read_api", ignoreCase = true))
        val mrTabs = listOf("mrs", "reviews").map { id -> gitlab.tabs.first { it.id == id } }
        val canMergeTrue = JSONObject("""{"user":{"can_merge":true}}""")
        val canMergeFalse = JSONObject("""{"user":{"can_merge":false}}""")
        mrTabs.forEach { tab ->
            val widget = tab.widgets.first()
            assertTrue("${tab.id} has swipe approve", widget.rowActions.any { it.endpoint.endsWith("/approve") && it.method == "POST" })
            val actions = widget.detail?.actions.orEmpty()
            assertEquals(listOf("approve_mr", "merge_mr", "comment_mr", "close_mr"), actions.map { it.id })
            val merge = actions.first { it.id == "merge_mr" }
            assertEquals("PUT", merge.method)
            assertTrue("${tab.id} merge has confirmMessage", !merge.confirmMessage.isNullOrBlank())
            assertEquals(listOf("user.can_merge"), merge.showIf)
            assertTrue(merge.showIf.all { AdapterEngine.extractBool(canMergeTrue, it) })
            assertFalse(merge.showIf.all { AdapterEngine.extractBool(canMergeFalse, it) })
        }
        val roundTrip = WorkspaceAdapter.fromJson(gitlab.toJson())
        assertEquals(gitlab.toJson().toString(), roundTrip.toJson().toString())
    }

    @Test
    fun gitLabAlignsBadgesFieldsIssuesAndKeepsLocalAdaptersGitignored() {
        val gitlab = template("gitlab")
        val mrs = gitlab.tabs.first { it.id == "mrs" }.widgets.first()
        val reviews = gitlab.tabs.first { it.id == "reviews" }.widgets.first()
        assertEquals("detailed_merge_status", mrs.badgePath)
        assertEquals("detailed_merge_status", reviews.badgePath)
        assertEquals(Tint.Green, reviews.badgeTints["mergeable"])
        assertEquals(Tint.Red, reviews.badgeTints["conflict"])
        assertTrue(reviews.detail?.fields?.any { it.path == "target_branch" } == true)
        assertTrue(reviews.detail?.fields?.any { it.path == "detailed_merge_status" } == true)

        val issues = gitlab.tabs.first { it.id == "issues" }.widgets.first()
        assertEquals(listOf("comment_issue", "close_issue"), issues.detail?.actions?.map { it.id }.orEmpty())
        assertEquals("/projects/{{project_id}}/issues/{{iid}}/notes", issues.detail?.actions?.first { it.id == "comment_issue" }?.endpoint)
        assertEquals("PUT", issues.detail?.actions?.first { it.id == "close_issue" }?.method)

        val gitignore = repoFile(".gitignore").readText()
        assertTrue("local-adapters/ remains ignored", "local-adapters/" in gitignore)
        val stracode = WorkspaceAdapter.fromJson(template("stracode").toJson())
        assertEquals("make a stracode card", stracode.tabs.first().widgets.first().title.lowercase())
        assertEquals(listOf("username"), stracode.inputs.map { it.key })

        val localDot = repoFile("local-adapters/gitlab-dot.osadapter")
        if (localDot.exists()) {
            val dot = WorkspaceAdapter.fromJson(JSONObject(localDot.readText()))
            val dotReviews = dot.tabs.first { it.id == "review_mrs" }.widgets.first()
            assertEquals("detailed_merge_status", dotReviews.badgePath)
            assertEquals(Tint.Green, dotReviews.badgeTints["mergeable"])
            assertEquals(listOf("approve_mr", "merge_mr", "comment_mr", "close_mr"), dotReviews.detail?.actions?.map { it.id }.orEmpty())
            assertEquals(listOf("user.can_merge"), dotReviews.detail?.actions?.first { it.id == "merge_mr" }?.showIf)
            val dotIssues = dot.tabs.first { it.id == "my_issues" }.widgets.first()
            assertEquals(listOf("comment_issue", "close_issue"), dotIssues.detail?.actions?.map { it.id }.orEmpty())
        }
    }

    @Test
    fun gitHubMergePrHandlesNullMergeableDefaultsMethodAndSurfacesServerErrors() = runBlocking {
        val github = template("github")
        val prItemWithNullMergeable = JSONObject("""{"repo":{"permissions":{"push":true}},"mergeable":null,"pull_request":{"url":"https://api.github.com/repos/o/r/pulls/1"}}""")
        listOf("prs", "reviews").forEach { tabId ->
            val actions = github.tabs.first { it.id == tabId }.widgets.first().detail?.actions.orEmpty()
            val merge = actions.first { it.id == "merge_pr" }
            assertEquals("$tabId merge_pr showIf", listOf("repo.permissions.push"), merge.showIf)
            assertTrue("$tabId visible when mergeable is null", merge.showIf.all { AdapterEngine.extractBool(prItemWithNullMergeable, it) })
            val methodParam = merge.params.firstOrNull { it.key == "merge_method" }
            assertEquals("merge", methodParam?.default)
            assertEquals(listOf("merge", "squash", "rebase"), methodParam?.choices)
            val body = AdapterEngine.interpolateJson(merge.bodyTemplate.orEmpty(), prItemWithNullMergeable, mapOf("merge_method" to methodParam!!.default))
            assertEquals("merge", JSONObject(body).getString("merge_method"))
        }

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/repos/o/r/pulls/1/merge") { ex ->
            val bytes = """{"message":"Pull Request is not mergeable"}""".toByteArray()
            ex.sendResponseHeaders(405, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val localGitHub = github.copy(baseUrl = "http://127.0.0.1:${server.address.port}")
            val mergeAction = github.tabs.first { it.id == "reviews" }.widgets.first().detail!!.actions.first { it.id == "merge_pr" }
            val item = JSONObject("""{"pull_request":{"url":"http://127.0.0.1:${server.address.port}/repos/o/r/pulls/1"}}""")
            val res = AdapterEngine.runAction(localGitHub, mergeAction, mapOf("merge_method" to "squash"), item)
            assertFalse(res.ok)
            assertEquals(405, res.statusCode)
            assertEquals("Pull Request is not mergeable", res.message)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun gitHubPrAndIssueDetailsLoadCommentsAndExposeIssueActions() {
        val github = template("github")
        listOf("prs", "reviews", "issues").forEach { tabId ->
            val detail = github.tabs.first { it.id == tabId }.widgets.first().detail!!
            assertEquals("$tabId commentsEndpoint", "{{comments_url}}", detail.commentsEndpoint)
            assertEquals("$tabId commentAuthorPath", "user.login", detail.commentAuthorPath)
        }
        val issueActions = github.tabs.first { it.id == "issues" }.widgets.first().detail!!.actions
        assertEquals(listOf("comment_issue", "close_issue"), issueActions.map { it.id })
        val comment = issueActions.first { it.id == "comment_issue" }
        assertEquals("POST", comment.method)
        assertEquals("{{comments_url}}", comment.endpoint)
        val close = issueActions.first { it.id == "close_issue" }
        assertEquals("PATCH", close.method)
        assertEquals("{{url}}", close.endpoint)
        assertTrue(!close.confirmMessage.isNullOrBlank())
        val issueItem = JSONObject("""{"url":"https://api.github.com/repos/o/r/issues/7","comments_url":"https://api.github.com/repos/o/r/issues/7/comments"}""")
        assertEquals("https://api.github.com/repos/o/r/issues/7", AdapterEngine.interpolateUrl(close.endpoint, issueItem, emptyMap()))
    }

    @Test
    fun detailParsersSupportGitHubCommitsDiffsBinaryNullPatchAndSubEndpointGuard() {
        val github = template("github")
        listOf("prs", "reviews").forEach { tabId ->
            val detail = github.tabs.first { it.id == tabId }.widgets.first().detail!!
            assertEquals("{{pull_request.url}}/commits", detail.commitsEndpoint)
            assertEquals("{{pull_request.url}}/files", detail.changesEndpoint)
        }
        val issueDetail = github.tabs.first { it.id == "issues" }.widgets.first().detail!!
        assertEquals(null, issueDetail.commitsEndpoint)
        assertEquals(null, issueDetail.changesEndpoint)

        val ghCommit = JSONObject("""{"sha":"abcdef123456","author":null,"commit":{"message":"Fix merge button\n\nDetailed body","author":{"name":"Ega","date":"2026-12-01T10:00:00Z"}}}""")
        val parsedCommit = parseCommitSummary(ghCommit)
        assertEquals("abcdef12", parsedCommit.sha)
        assertEquals("Fix merge button", parsedCommit.title)
        assertEquals("Ega", parsedCommit.author)
        assertEquals("2026-12-01T10:00:00Z", parsedCommit.date)

        val ghCommitFallbackLogin = JSONObject("""{"sha":"1234567890","author":{"login":"octocat"},"commit":{"message":"Single line","author":{"date":"2026-12-01T11:00:00Z"}}}""")
        assertEquals("octocat", parseCommitSummary(ghCommitFallbackLogin).author)

        val glCommit = JSONObject("""{"short_id":"11223344","title":"GL title","message":"GL title\nmore","author_name":"GitLab User","authored_date":"2026-12-01T12:00:00Z"}""")
        val parsedGl = parseCommitSummary(glCommit)
        assertEquals("11223344", parsedGl.sha)
        assertEquals("GL title", parsedGl.title)
        assertEquals("GitLab User", parsedGl.author)

        val ghAdded = JSONObject("""{"filename":"src/App.kt","status":"added","patch":"@@ -0,0 +1 @@\n+hi"}""")
        val ghRemoved = JSONObject("""{"filename":"old.kt","status":"removed","patch":"@@ -1 +0,0 @@\n-bye"}""")
        val ghRenamedBinary = JSONObject("""{"filename":"img/logo.png","status":"renamed","patch":null}""")
        assertEquals("NEW", parseDiffFileSummary(ghAdded).statusLabel)
        assertEquals("src/App.kt", parseDiffFileSummary(ghAdded).path)
        assertEquals("DEL", parseDiffFileSummary(ghRemoved).statusLabel)
        val binary = parseDiffFileSummary(ghRenamedBinary)
        assertEquals("REN", binary.statusLabel)
        assertEquals("", binary.diff)

        val detailOnlyItem = JSONObject("""{"id":1}""")
        val mergedItem = JSONObject("""{"id":1,"pull_request":{"url":"https://api.github.com/repos/o/r/pulls/1"}}""")
        assertEquals(null, resolveDetailSubEndpoint("{{pull_request.url}}/commits", detailOnlyItem))
        assertEquals("https://api.github.com/repos/o/r/pulls/1/commits", resolveDetailSubEndpoint("{{pull_request.url}}/commits", mergedItem))
        assertEquals(null, resolveDetailSubEndpoint("/projects/{{project_id}}/merge_requests/{{iid}}/notes", JSONObject("""{"iid":5}""")))
    }

    @Test
    fun confirmMessageInterpolatesFieldsAndDetailSubEndpointsWorkEndToEndOverHttp() = runBlocking {
        val prRaw = JSONObject("""{"title":"Fix merge button","base":{"ref":"main"}}""")
        assertEquals("Merge “Fix merge button” into main?", formatConfirmMessage("Merge “{{title}}” into {{base.ref}}?", prRaw))
        assertEquals("Merge “{{title}}” into {{base.ref}}?", formatConfirmMessage("Merge “{{title}}” into {{base.ref}}?", null))
        assertEquals(null, formatConfirmMessage(null, prRaw))

        val github = template("github")
        val prDetail = github.tabs.first { it.id == "reviews" }.widgets.first().detail!!
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/repos/o/r/pulls/9") { ex ->
            val b = """{"id":9,"title":"Add feature","mergeable":null,"base":{"ref":"main","repo":{"url":"$base/repos/o/r"}}}""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.createContext("/repos/o/r") { ex ->
            val b = """{"permissions":{"push":true}}""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.createContext("/repos/o/r/issues/9/comments") { ex ->
            val b = """[{"user":{"login":"reviewer"},"body":"LGTM","created_at":"2026-12-01T10:00:00Z"}]""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.createContext("/repos/o/r/pulls/9/commits") { ex ->
            val b = """[{"sha":"deadbeef1234","author":null,"commit":{"message":"Ship fix\n\nBody","author":{"name":"Dev","date":"2026-12-01T10:00:00Z"}}}]""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.createContext("/repos/o/r/pulls/9/files") { ex ->
            val b = """[{"filename":"bin/app.png","status":"added","patch":null}]""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.start()
        try {
            val localAdapter = github.copy(baseUrl = base)
            val initial = JSONObject("""{"title":"Add feature","comments_url":"$base/repos/o/r/issues/9/comments","pull_request":{"url":"$base/repos/o/r/pulls/9"}}""")
            val fetched = AdapterEngine.fetchDetail(localAdapter, prDetail.endpoint!!, initial).getOrThrow()
            val merged = JSONObject(initial.toString()).also { m -> fetched.keys().forEach { k -> m.put(k, fetched.opt(k)) } }
            prDetail.merge.forEach { (k, ep) ->
                resolveDetailSubEndpoint(ep, merged)?.let { resolved ->
                    AdapterEngine.fetchDetail(localAdapter, resolved, merged).onSuccess { merged.put(k, it) }
                }
            }
            val visibleIds = prDetail.actions.filter { a -> a.showIf.all { AdapterEngine.extractBool(merged, it) } }.map { it.id }
            assertTrue("merge_pr visible when mergeable=null and push=true", "merge_pr" in visibleIds)
            val comments = AdapterEngine.fetchComments(localAdapter, resolveDetailSubEndpoint(prDetail.commentsEndpoint!!, merged)!!, merged).getOrThrow()
            assertEquals("reviewer", AdapterEngine.extractString(comments.single(), prDetail.commentAuthorPath))
            val commits = AdapterEngine.fetchArray(localAdapter, resolveDetailSubEndpoint(prDetail.commitsEndpoint!!, merged)!!, merged).getOrThrow()
            assertEquals("Ship fix", parseCommitSummary(commits.single()).title)
            val files = AdapterEngine.fetchArray(localAdapter, resolveDetailSubEndpoint(prDetail.changesEndpoint!!, merged)!!, merged).getOrThrow()
            val fileSummary = parseDiffFileSummary(files.single())
            assertEquals("NEW", fileSummary.statusLabel)
            assertEquals("", fileSummary.diff)

            val glAdapter = template("gitlab").copy(baseUrl = base)
            server.createContext("/projects/7/merge_requests/3/changes") { ex ->
                val b = """{"changes":[{"new_path":"README.md","diff":"@@ -1 +1 @@\n+ok","new_file":false}]}""".toByteArray()
                ex.sendResponseHeaders(200, b.size.toLong())
                ex.responseBody.use { it.write(b) }
            }
            val glItem = JSONObject("""{"project_id":7,"iid":3}""")
            val glFiles = AdapterEngine.fetchArray(glAdapter, "/projects/{{project_id}}/merge_requests/{{iid}}/changes", glItem).getOrThrow()
            assertEquals("README.md", parseDiffFileSummary(glFiles.single()).path)
            assertEquals("MOD", parseDiffFileSummary(glFiles.single()).statusLabel)
        } finally {
            server.stop(0)
        }
    }
}
