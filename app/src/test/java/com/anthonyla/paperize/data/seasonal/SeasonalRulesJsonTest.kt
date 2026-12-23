package com.anthonyla.paperize.data.seasonal

import com.anthonyla.paperize.domain.model.defaultSeasonalRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SeasonalRulesJsonTest {
    private var nextId = 0
    private val existing = defaultSeasonalRules { "old${nextId++}" }

    @Test fun `export then import keeps every rule and its id`() {
        val imported = decodeRules(encodeRules(existing), existing) { error("no new ids expected") }
        assertEquals(existing, imported)
    }

    @Test fun `a new rule gets a new id and missing fields take defaults`() {
        val text = """[{"query": "pi day", "from": "03-14", "to": "03-14"}]"""
        val imported = decodeRules(text, existing) { "new" }.single()
        assertEquals("new", imported.id)
        assertEquals(0, imported.priority)
        assertEquals(true, imported.enabled)
    }

    @Test fun `an impossible day rejects the whole import`() {
        val text = """[{"query": "ok", "from": "03-14", "to": "03-14"}, {"query": "bad", "from": "02-30", "to": "03-01"}]"""
        val error = assertThrows(IllegalArgumentException::class.java) { decodeRules(text, existing) { "new" } }
        assertEquals("Rule 2 needs a query and MM-DD days", error.message)
    }
}
