package com.hatsyrei.maidnative.domain.tools

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchTest {

    // android.text.Html is a stub in unit tests.
    private val toText = { html: String -> FetchUrl.tidy(html.replace(Regex("<[^>]*>"), " ")) }

    private fun links(html: String, page: String = "https://search.example.org/html/?q=cats", max: Int = 10) =
        WebSearch.links(html, page.toHttpUrl(), max, toText)

    @Test
    fun `query fills the placeholder, encoded for a path or a query`() {
        assertEquals(
            "https://searx.example/search?q=cats%20%26%20dogs%3F&format=json",
            WebSearch.url("https://searx.example/search?q={query}&format=json", "cats & dogs?").toString(),
        )
        assertEquals("https://example.org/search/a%20b", WebSearch.url(" https://example.org/search/{query} ", "a b").toString())
        assertNull(WebSearch.url("https://example.org/search?q=", "a"))
        assertNull(WebSearch.url("ftp://example.org/?q={query}", "a"))
    }

    @Test
    fun `redirect links are unwrapped and repeats make one result with the text after it`() {
        val html = """
            <a href="/settings">Settings</a>
            <div><a href="//search.example.org/l/?uddg=https%3A%2F%2Fcats.example%2Fa&amp;rut=x">Cats and more</a>
            <a href="//search.example.org/l/?uddg=https%3A%2F%2Fcats.example%2Fa&amp;rut=x">cats.example/a</a>
            <a href="//search.example.org/l/?uddg=https%3A%2F%2Fcats.example%2Fa&amp;rut=x">All about <b>cats</b>.</a></div>
            <div><a href='https://dogs.example/b#top'>Dogs</a> Not cats.</div>
            <a href="https://web.archive.org/web/2024/https://dogs.example/b">cached</a>
            <a href="https://cats.example/a">Cats again</a>
            <a href="javascript:void(0)">More</a>
        """.trimIndent()
        val results = links(html)
        assertEquals(2, results.size)
        assertEquals(WebSearch.Result("Cats and more", "https://cats.example/a", "All about cats ."), results[0])
        assertEquals(WebSearch.Result("Dogs", "https://dogs.example/b", "Not cats."), results[1])
    }

    @Test
    fun `links back to the engine's own site are navigation`() {
        val html = """
            <a href="https://www.engine.co.uk/images?q=cats">Images</a>
            <a href="https://maps.engine.co.uk/">Maps</a>
            <a href="/url?q=https://cats.example/&amp;sa=U">Cats</a>
            <a href="https://other.co.uk/">Other</a>
        """.trimIndent()
        val results = links(html, page = "https://www.engine.co.uk/search?q=cats")
        assertEquals(listOf("https://cats.example/", "https://other.co.uk/"), results.map { it.url })
        assertEquals(1, links(html, page = "https://www.engine.co.uk/search?q=cats", max = 1).size)
    }

    @Test
    fun `searxng json is read, other json is not`() {
        val json = """{"results":[
            {"url":"https://cats.example/","title":"Cats","content":"About cats."},
            {"url":"https://cats.example/","title":"Cats twice"},
            {"url":"not a url","title":"Bad"},
            {"url":"https://dogs.example/","title":""}
        ]}"""
        val results = WebSearch.json(json, 10)!!
        assertEquals(
            listOf(
                WebSearch.Result("Cats", "https://cats.example/", "About cats."),
                WebSearch.Result("dogs.example", "https://dogs.example/", ""),
            ),
            results,
        )
        assertNull(WebSearch.json("""{"answer":1}""", 10))
        assertNull(WebSearch.json("plain text", 10))
    }

    @Test
    fun `the active engine falls back to the first, and plain http follows the setting`() {
        val a = SearchEngine("a", "A", "https://a.example/?q={query}")
        val b = SearchEngine("b", "B", "http://192.168.1.5:8888/search?q={query}")
        assertEquals(b, WebSearch.active(listOf(a, b), "b"))
        assertEquals(a, WebSearch.active(listOf(a, b), "gone"))
        assertNull(WebSearch.active(emptyList(), "a"))
        assertTrue(WebSearch.of(b, allowCleartext = false).isEmpty())
        assertEquals(1, WebSearch.of(b, allowCleartext = true).size)
        assertEquals(listOf(a, b), WebSearch.decode(WebSearch.encode(listOf(a, b))))
    }

    @Test
    fun `a missing query comes back as an error`() = runBlocking {
        val tool = WebSearch(SearchEngine("a", "A", "https://a.example/?q={query}"))
        for (args in listOf("{}", """{"query":"  "}""", """{"query":"x","max_results":0}""")) {
            val result = JSONObject(Tools.run(ToolCall("1", "web_search", args), listOf(tool)))
            assertTrue(args, result.has("error"))
        }
    }
}
