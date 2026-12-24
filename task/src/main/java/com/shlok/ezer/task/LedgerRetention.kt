package com.shlok.ezer.task

internal const val LEDGER_MAX_ENDED = 500

internal fun <K, V> retainRecent(
    records: Map<K, V>,
    maxEnded: Int,
    justSaved: Collection<K>,
    isEnded: (V) -> Boolean,
): LinkedHashMap<K, V> {
    val ended = records.filterValues(isEnded).keys
    val excess = ended.size - maxEnded
    if (excess <= 0) return LinkedHashMap(records)
    val keep = justSaved.toHashSet()
    val dropped = ended.asSequence().filter { it !in keep }.take(excess).toHashSet()
    return LinkedHashMap<K, V>().apply {
        records.forEach { (id, value) -> if (id !in dropped) put(id, value) }
    }
}
