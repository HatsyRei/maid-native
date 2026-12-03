package com.hatsyrei.maidnative.domain.tools

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.UUID

/** A search URL the user saved; [url] holds [WebSearch.PLACEHOLDER] where the terms go. */
data class SearchEngine(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
) {
    val cleartext: Boolean get() = WebSearch.url(url, "x")?.isHttps == false
}

/**
 * Searches with the engine the user set up. No engine is built in: the app
 * names no search service of its own, so any SearXNG instance or other site
 * that answers a plain GET will do.
 *
 * Result pages are read generically rather than per engine: JSON with a
 * `results` array (SearXNG's `format=json`), or else every link on the page to
 * another site, with the engine's own redirect links unwrapped.
 */
class WebSearch(private val engine: SearchEngine) : Tool {
    override val name = Companion.name
    override val label = Companion.label
    override val summary = Companion.summary
    override val effects = Companion.effects
    override val description =
        "Search the web and return the results as title, url and snippet. Use it to find current " +
            "information or pages about a topic; to read a result in full, fetch its url if a tool " +
            "for that is available. Write the query as you would type it into a search engine."

    override fun parameters(): JSONObject = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put("query", JSONObject().put("type", "string").put("description", "The search terms."))
                .put(
                    "max_results",
                    JSONObject().put("type", "integer").put("minimum", 1).put("maximum", MAX_RESULTS)
                        .put("description", "Most results to return. Defaults to $DEFAULT_RESULTS."),
                ),
        )
        .put("required", JSONArray().put("query"))

    override suspend fun invoke(arguments: JSONObject): String {
        val query = (arguments.opt("query") as? String)?.trim()
        require(!query.isNullOrEmpty()) { "\"query\" is required" }
        val max = arguments.int("max_results", default = DEFAULT_RESULTS, range = 1..MAX_RESULTS)
        val url = url(engine.url, query) ?: throw IllegalArgumentException("The search URL in Settings is not valid")
        return FetchUrl.get(url, "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.5") { response ->
            val page = FetchUrl.page(response)
            val at = response.request.url
            val results = if (page.html) {
                links(page.text, at, max, FetchUrl::htmlToText)
            } else {
                json(page.text, max) ?: throw IllegalArgumentException("The search page is neither HTML nor search-result JSON")
            }
            if (results.isEmpty()) {
                val title = if (page.html) FetchUrl.title(page.text)?.let(FetchUrl::htmlToText) else null
                throw IllegalStateException(
                    "No results found" + (title?.let { " on the page \"$it\"" } ?: "") +
                        ". The engine may have answered with a captcha or consent page.",
                )
            }
            JSONObject()
                .put("query", query)
                .put("results", JSONArray().apply { results.forEach { put(it.toJson()) } })
                .toString()
        }
    }

    data class Result(val title: String, val url: String, val snippet: String) {
        fun toJson(): JSONObject = JSONObject().put("title", title).put("url", url).apply {
            if (snippet.isNotEmpty()) put("snippet", snippet)
        }
    }

    companion object : ToolSwitch {
        override val name = "web_search"
        override val label = "Web search"
        override val summary = "Searches with your engine."
        override val effects = setOf(ToolEffect.NETWORK)

        const val PLACEHOLDER = "{query}"
        private const val DEFAULT_RESULTS = 8
        private const val MAX_RESULTS = 20
        private const val SNIPPET_CHARS = 300

        // A result's snippet is read from the markup after its link; this bounds how far.
        private const val SNIPPET_HTML = 3_000

        /** The engine's URL for [query], or null if [template] has no placeholder or isn't http(s). */
        fun url(template: String, query: String): HttpUrl? {
            val t = template.trim()
            if (PLACEHOLDER !in t) return null
            // %20 rather than +, so the terms also read right in a path.
            val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            return t.replace(PLACEHOLDER, encoded).toHttpUrlOrNull()
        }

        fun isValid(template: String): Boolean = url(template, "x") != null

        /** [id]'s engine; falls back to the first, so adding one or deleting the active one still leaves one set. */
        fun active(engines: List<SearchEngine>, id: String): SearchEngine? =
            engines.firstOrNull { it.id == id } ?: engines.firstOrNull()

        /** The tool for [engine], or none when there is no engine, or it is plain HTTP and that is off. */
        fun of(engine: SearchEngine?, allowCleartext: Boolean): List<Tool> =
            if (engine == null || (engine.cleartext && !allowCleartext)) emptyList() else listOf(WebSearch(engine))

        fun encode(engines: List<SearchEngine>): String = JSONArray().apply {
            engines.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        }.toString()

        fun decode(raw: String?): List<SearchEngine> {
            if (raw.isNullOrEmpty()) return emptyList()
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString("id").ifEmpty { return@mapNotNull null }
                SearchEngine(id, entry.optString("name"), entry.optString("url"))
            }
        }

        /** SearXNG's `format=json`, or anything shaped like it; null when [text] is not that. */
        internal fun json(text: String, max: Int): List<Result>? {
            val array = runCatching { JSONObject(text) }.getOrNull()?.optJSONArray("results") ?: return null
            return (0 until array.length()).asSequence()
                .mapNotNull { array.optJSONObject(it) }
                .mapNotNull { entry ->
                    val url = entry.optString("url").toHttpUrlOrNull() ?: return@mapNotNull null
                    val snippet = listOf("content", "snippet", "description").firstNotNullOfOrNull { key ->
                        entry.optString(key).trim().ifEmpty { null }
                    }.orEmpty()
                    Result(entry.optString("title").trim().ifEmpty { url.host }, url.toString(), snippet.take(SNIPPET_CHARS))
                }
                .distinctBy { it.url }
                .take(max)
                .toList()
        }

        private val OPTIONS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        private val ANCHOR = Regex("""<a\b([^>]*)>(.*?)</a\s*>""", OPTIONS)
        private val HREF = Regex("""\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)

        // A link to a cached or proxied copy carries the original URL in its path.
        private val EMBEDDED_URL = Regex("""/https?:/""", RegexOption.IGNORE_CASE)

        private class Link(val url: HttpUrl?, val title: String, val start: Int, val end: Int)

        /**
         * Results from a search page: its links to other sites, in page order. Repeat links
         * to one URL (title, displayed address, snippet) make one result, whose snippet is
         * the text that follows up to the next link of any kind. [toText] is a parameter for
         * the same reason as in [FetchUrl.read].
         */
        internal fun links(html: String, page: HttpUrl, max: Int, toText: (String) -> String): List<Result> {
            val body = FetchUrl.stripHidden(html)
            val links = ANCHOR.findAll(body).map { match ->
                val href = HREF.find(match.groupValues[1])?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
                val url = href?.let { target(page, unescape(it.trim())) }
                Link(url, if (url == null) "" else toText(match.groupValues[2]), match.range.first, match.range.last + 1)
            }.toList()

            val out = ArrayList<Result>()
            val seen = HashSet<HttpUrl>()
            var i = 0
            while (i < links.size && out.size < max) {
                val first = links[i]
                var next = i + 1
                while (next < links.size && links[next].url == first.url) next++
                val run = links.subList(i, next)
                i = next
                val url = first.url ?: continue
                if (!seen.add(url)) continue
                val title = run.firstOrNull { it.title.isNotBlank() }?.title?.trim() ?: continue
                val end = minOf(links.getOrNull(next)?.start ?: body.length, first.end + SNIPPET_HTML)
                val after = toText(body.substring(first.end, maxOf(first.end, end))).replace('\n', ' ').trim()
                // Engines tend to print the address under the title; the result already carries it.
                val shown = url.toString().substringAfter("://").trimEnd('/')
                val snippet = after.removePrefix(title).trim().removePrefix(shown).trimStart('/').trim()
                out += Result(title, url.toString(), cut(snippet))
            }
            return out
        }

        private fun cut(text: String): String =
            if (text.length <= SNIPPET_CHARS) text else text.take(SNIPPET_CHARS).trimEnd() + "…"

        /** Where [href] on [page] leads, if that is a result: off the engine's own site, once unwrapped. */
        private fun target(page: HttpUrl, href: String): HttpUrl? {
            val url = page.resolve(href) ?: return null
            val target = if (sameSite(url, page)) unwrap(url) ?: return null else url
            if (sameSite(target, page) || EMBEDDED_URL.containsMatchIn(target.encodedPath)) return null
            return target.newBuilder().fragment(null).build()
        }

        /** The address an engine's redirect link (`/l/?uddg=…`, `/url?q=…`) passes on, whatever the parameter's name. */
        private fun unwrap(url: HttpUrl): HttpUrl? =
            (0 until url.querySize).firstNotNullOfOrNull { url.queryParameterValue(it)?.toHttpUrlOrNull() }

        // The app ships without OkHttp's public suffix list, so the site is approximated by
        // the host's last two labels, three for a two-letter country code under a short
        // second level (co.uk, com.au). An IP address is a site of its own.
        internal fun sameSite(a: HttpUrl, b: HttpUrl): Boolean = site(a.host) == site(b.host)

        private fun site(host: String): String {
            val labels = host.split('.')
            if (labels.size <= 2 || labels.last().toIntOrNull() != null || ':' in host) return host
            val keep = if (labels.last().length == 2 && labels[labels.size - 2].length <= 3) 3 else 2
            return labels.takeLast(keep).joinToString(".")
        }

        private val ENTITY = Regex("""&(amp|quot|apos|lt|gt|#39|#x27|#x2F|#47);""", RegexOption.IGNORE_CASE)

        /** The entities that turn up in attribute values; Html.fromHtml is not needed for an href. */
        private fun unescape(text: String): String = ENTITY.replace(text) {
            when (it.groupValues[1].lowercase()) {
                "amp" -> "&"
                "quot" -> "\""
                "apos", "#39", "#x27" -> "'"
                "lt" -> "<"
                "gt" -> ">"
                else -> "/"
            }
        }
    }
}
