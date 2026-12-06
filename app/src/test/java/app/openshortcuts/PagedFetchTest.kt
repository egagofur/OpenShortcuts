package app.openshortcuts

import app.openshortcuts.engine.AdapterEngine
import app.openshortcuts.model.WorkspaceAdapter
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections

/** A paged read asks for up to 50 pages but only reads the ones that exist. */
class PagedFetchTest {
    private lateinit var server: HttpServer
    private val requested = Collections.synchronizedList(mutableListOf<Int>())
    private val queries = Collections.synchronizedList(mutableListOf<String>())
    private var total = 0

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val page = Regex("(?:^|&)page=(\\d+)").find(ex.requestURI.query.orEmpty())?.groupValues?.get(1)?.toInt() ?: 1
            requested += page
            queries += ex.requestURI.rawQuery.orEmpty()
            val from = (page - 1) * 100
            val arr = JSONArray()
            for (i in from until minOf(from + 100, total)) arr.put(JSONObject().put("n", i))
            val bytes = arr.toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun adapter() = WorkspaceAdapter.fromJson(
        JSONObject(
            """{"format":"openshortcuts-adapter","version":2,"id":"p","name":"P","baseUrl":"http://127.0.0.1:${server.address.port}",
            "allowedDomains":[],"authKind":"none","tabs":[{"id":"o","label":"O","widgets":[
              {"id":"h","type":"heatmap_chart","title":"Year","endpoint":"/events?per_page=100","pages":50,"itemsPath":"","metaPath":"t"}]}]}""",
        ),
    )

    @Test
    fun readsPastTheOldTenPageCapAndStopsAtTheLastPage() = runBlocking {
        total = 2_345
        val a = adapter()
        assertEquals(50, a.tabs[0].widgets[0].pages)
        val progress = Collections.synchronizedList(mutableListOf<AdapterEngine.PageProgress>())
        val ep = "/events?per_page=100"
        val res = AdapterEngine.fetchEndpoints(a, setOf(ep), mapOf(ep to 50)) { _, p -> progress += p }[ep]!!
        val arr = res.getOrThrow() as JSONArray
        assertEquals(2_345, arr.length())
        assertEquals(0, arr.getJSONObject(0).getInt("n"))
        assertEquals(2_344, arr.getJSONObject(2_344).getInt("n"))
        // 24 pages hold the data; the wave that finds the end may ask for a few more, never all 50.
        assertTrue("asked for ${requested.max()} pages", requested.max() <= 30)
        assertEquals(2_345, progress.last().items)
        assertTrue(progress.map { it.items }.zipWithNext().all { (x, y) -> y >= x })
    }

    @Test
    fun emptyResultIsEmptyNotAnError() = runBlocking {
        total = 0
        val ep = "/events?per_page=100"
        val res = AdapterEngine.fetchEndpoints(adapter(), setOf(ep), mapOf(ep to 50))[ep]!!
        assertEquals(0, (res.getOrThrow() as JSONArray).length())
        assertTrue(requested.max() <= 6)
    }

    @Test
    fun builtInDatesAreFilledInWidgetEndpoints() = runBlocking {
        total = 150
        val y = java.time.LocalDate.now().year
        val ep = "/events?after={{last_year_end}}&per_page=100"
        val res = AdapterEngine.fetchEndpoints(adapter(), setOf(ep), mapOf(ep to 50))[ep]!!
        assertEquals(150, (res.getOrThrow() as JSONArray).length())
        assertTrue(queries.toString(), queries.all { it.startsWith("after=${y - 1}-12-31&per_page=100&page=") })
    }
}
