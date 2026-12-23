package com.anthonyla.paperize.data.seasonal

import com.anthonyla.paperize.domain.model.SeasonalRule
import com.anthonyla.paperize.domain.model.parseRuleDay
import com.anthonyla.paperize.domain.model.toRuleText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class RuleJson(
    val query: String,
    val from: String,
    val to: String,
    val priority: Int = 0,
    val enabled: Boolean = true
)

private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

fun encodeRules(rules: List<SeasonalRule>): String = json.encodeToString(
    rules.map { RuleJson(it.query, it.from.toRuleText(), it.to.toRuleText(), it.priority, it.enabled) }
)

/**
 * The imported list replaces every rule. A rule with the same query and window as an existing
 * one keeps its id, so its downloaded album stays. Throws [IllegalArgumentException] naming the
 * first bad entry; nothing is imported then.
 */
fun decodeRules(text: String, existing: List<SeasonalRule>, newId: () -> String): List<SeasonalRule> {
    val entries = runCatching { json.decodeFromString<List<RuleJson>>(text) }
        .getOrElse { throw IllegalArgumentException("Not a JSON list of rules", it) }
    return entries.mapIndexed { index, entry ->
        val query = entry.query.trim()
        val from = parseRuleDay(entry.from)
        val to = parseRuleDay(entry.to)
        require(query.isNotEmpty() && from != null && to != null) { "Rule ${index + 1} needs a query and MM-DD days" }
        val id = existing.find { it.query == query && it.from == from && it.to == to }?.id ?: newId()
        SeasonalRule(id, query, from, to, entry.priority, entry.enabled)
    }
}
