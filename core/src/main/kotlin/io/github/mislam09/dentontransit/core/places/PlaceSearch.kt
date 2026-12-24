package io.github.mislam09.dentontransit.core.places

import java.text.Normalizer
import java.util.Locale

/** Text that search matches: [name] ranks above [keywords], and [priority] breaks ties, lowest first. */
data class Searchable<T>(val item: T, val name: String, val keywords: List<String> = emptyList(), val priority: Int = 0)

/**
 * Matches every word of the query against the start of a word in a name or keyword, so "bonnie uni" finds
 * "NB Bonnie Brae @ University". A stop code or route code typed in full comes first. Most of DCTA's stop names leave out
 * "Street", so entries that match without it, or without an "and" or "at", come last.
 */
class PlaceSearch<T>(entries: List<Searchable<T>>) {
    private class Entry<T>(val source: Searchable<T>) {
        val name = source.name.searchWords()
        val keywords = source.keywords.flatMap(String::searchWords)
        val exact = (source.keywords + source.name).mapTo(HashSet(), String::normalized)
    }

    private val entries = entries.map(::Entry)

    fun search(query: String, limit: Int = Int.MAX_VALUE): List<T> {
        val words = query.searchWords()
        if (words.isEmpty()) return emptyList()
        val whole = query.normalized()
        val essential = words.filterNot(String::isFiller).takeIf { it.isNotEmpty() && it.size < words.size }
        return entries
            .mapNotNull { entry ->
                val rank = rank(entry, words, whole)
                    ?: essential?.let { rank(entry, it, it.joinToString(" ")) }?.plus(WITHOUT_FILLERS)
                rank?.let { it to entry.source }
            }
            .sortedWith(compareBy({ it.first }, { it.second.priority }, { it.second.name }))
            .take(limit)
            .map { it.second.item }
    }

    private fun rank(entry: Entry<T>, words: List<String>, whole: String): Int? = when {
        whole in entry.exact || whole.replace(" ", "") in entry.exact -> 0
        words.zip(entry.name).count { (word, name) -> name.startsWith(word) } == words.size -> 1
        words.all { word -> entry.name.any { it.startsWith(word) } } -> 2
        words.all { word -> (entry.name + entry.keywords).any { it.startsWith(word) } } -> 3
        else -> null
    }

    private companion object {
        const val WITHOUT_FILLERS = 4
    }
}

/** Includes "street" while it is still being typed. */
private fun String.isFiller(): Boolean = this == "and" || this == "at" || (length > 1 && "street".startsWith(this))

private val COMBINING_MARKS = Regex("\\p{Mn}+")
private val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

private fun String.normalized(): String = searchWords().joinToString(" ")

private fun String.searchWords(): List<String> =
    Normalizer.normalize(replace("'", "").replace("\u2019", ""), Normalizer.Form.NFD)
        .replace(COMBINING_MARKS, "")
        .lowercase(Locale.ROOT)
        .split(SEPARATORS)
        .filter(String::isNotEmpty)
