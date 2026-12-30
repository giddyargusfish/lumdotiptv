package tv.lumdot.iptv.record

import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.source.Source
import tv.lumdot.iptv.source.Xtream

/** The stream link for a scheduled recording, found without loading the provider's catalog. */
object RecordingLink {
    fun of(profile: Profile, job: Job): String {
        val source = Source.of(profile)
        // An Xtream link follows from the channel id and the current login.
        if (source is Xtream) return source.liveUrl(job.itemId)
        // A recording booked by an older version kept no link, so only the catalog can supply it.
        if (job.link.isEmpty()) return fromCatalog(source, job)
        val radio = profile.type == SourceType.STALKER && job.itemId.startsWith("radio-")
        return source.resolve(Item(job.itemId, Kind.LIVE, job.detail, url = job.link, radio = radio))
    }

    /** A playlist link can expire. Read the playlist again only after the server has refused the booked one. */
    fun renewed(profile: Profile, job: Job): String? =
        if (profile.type == SourceType.XTREAM || profile.type == SourceType.STALKER || job.link.isEmpty()) null
        else fromCatalog(Source.of(profile), job)

    private fun fromCatalog(source: Source, job: Job): String =
        source.resolve(source.load().of(Kind.LIVE).first { it.id == job.itemId })
}
