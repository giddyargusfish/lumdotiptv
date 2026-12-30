package tv.lumdot.iptv.data

enum class Sort(val label: String) { DEFAULT("Default"), NEWEST("Newest"), OLDEST("Oldest"), AZ("A-Z"), ZA("Z-A") }

object Lists {
    const val RECENTLY_ADDED_LIMIT = 60

    fun sort(items: List<Item>, sort: Sort): List<Item> = when (sort) {
        Sort.DEFAULT -> items
        // Items with no date stay after dated ones in both directions.
        Sort.NEWEST -> items.sortedByDescending { it.added }
        Sort.OLDEST -> items.sortedBy { if (it.added == 0L) Long.MAX_VALUE else it.added }
        Sort.AZ -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        Sort.ZA -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }).reversed()
    }

    fun recentlyAdded(items: List<Item>) = items.filter { it.added > 0 }.sortedByDescending { it.added }.take(RECENTLY_ADDED_LIMIT)

    fun search(items: List<Item>, query: String): List<Item> {
        val q = query.trim()
        return if (q.isEmpty()) items else items.filter { it.name.contains(q, ignoreCase = true) }
    }
}
