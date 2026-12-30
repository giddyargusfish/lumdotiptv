package tv.lumdot.iptv.source

import org.json.JSONObject
import tv.lumdot.iptv.data.*
import java.net.URLEncoder

/** Optional metadata with the user's own key. Titles are only searched with, never rewritten. */
class Tmdb(private val key: String) {
    private fun get(path: String, query: String = ""): JSONObject {
        // TMDB issues a short API key and a long read token; accept either.
        val token = key.length > 40
        val url = "https://api.themoviedb.org/3/$path?language=en-US$query" + if (token) "" else "&api_key=$key"
        return JSONObject(Http.text(url, if (token) mapOf("Authorization" to "Bearer $key") else emptyMap()))
    }

    fun test() { get("configuration") }

    fun info(item: Item, base: Info): Info {
        val type = if (item.kind == Kind.MOVIE) "movie" else "tv"
        val year = base.year.ifEmpty { item.year }
        val title = searchTitle(item.name)
        val results = get("search/$type", "&query=${URLEncoder.encode(title, "UTF-8")}").getJSONArray("results")
        if (results.length() == 0) return base
        val dateKey = if (type == "movie") "release_date" else "first_air_date"
        val match = (0 until results.length()).map { results.getJSONObject(it) }
            .let { all -> all.firstOrNull { year.isNotEmpty() && it.optString(dateKey).startsWith(year) } ?: all.first() }
        val d = get("$type/${match.getInt("id")}", "&append_to_response=credits")
        val cast = d.optJSONObject("credits")?.optJSONArray("cast")
        val genres = d.optJSONArray("genres")
        val runtime = d.optInt("runtime")
        fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
        return Info(
            plot = d.str("overview").ifEmpty { base.plot },
            cast = cast?.let { a -> (0 until minOf(5, a.length())).joinToString { a.getJSONObject(it).getString("name") } } ?: base.cast,
            genre = genres?.let { a -> (0 until minOf(2, a.length())).joinToString { a.getJSONObject(it).getString("name") } } ?: base.genre,
            duration = if (runtime > 0) "${runtime / 60} h ${runtime % 60} min" else base.duration,
            rating = d.optDouble("vote_average", 0.0).let { if (it > 0) "%.1f".format(java.util.Locale.US, it) else base.rating },
            year = d.str(dateKey).take(4).ifEmpty { year },
            poster = d.str("poster_path").let { if (it.isEmpty()) base.poster else "https://image.tmdb.org/t/p/w500$it" },
            fromTmdb = true,
        )
    }

    companion object {
        /** Drops bracketed tags, a leading "XX |" tag and a trailing year, for the search query only. */
        fun searchTitle(name: String) = name
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace(Regex("""^\s*[A-Z]{2,4}\s*[|:-]\s+"""), "")
            .replace(Regex("""\s(19|20)\d{2}\s*$"""), "")
            .trim().ifEmpty { name }
    }
}
