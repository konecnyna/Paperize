package com.anthonyla.paperize.data.seasonal

import com.anthonyla.paperize.domain.source.screenImageUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnsplashSearchParsingTest {
    @Test fun `search results keep credit links and request a portrait-sized jpg`() {
        val body = """
            {"total": 1, "results": [{
              "id": "abc", "width": 4000,
              "color": "#262626",
              "urls": {"raw": "https://images.unsplash.com/photo-1?ixid=x", "regular": "r", "thumb": "https://images.unsplash.com/photo-1?w=200"},
              "links": {"html": "https://unsplash.com/photos/abc", "download_location": "https://api.unsplash.com/photos/abc/download?ixid=x"},
              "user": {"name": "Ana", "links": {"html": "https://unsplash.com/@ana"}}
            }]}
        """.trimIndent()
        val photo = parseSearch(body).single()
        assertEquals("https://images.unsplash.com/photo-1?ixid=x&fm=jpg&q=85&w=2000&fit=max", screenImageUrl(photo.rawUrl))
        assertEquals("https://images.unsplash.com/photo-1?w=200", photo.thumbUrl)
        assertEquals("#262626", photo.color)
        assertEquals("https://api.unsplash.com/photos/abc/download?ixid=x", photo.downloadLocation)
        assertEquals("Ana", photo.photographer)
        assertEquals("https://unsplash.com/@ana", photo.photographerUrl)
        assertEquals("https://unsplash.com/photos/abc", photo.photoUrl)
    }

    @Test fun `a result without colour or thumbnail still parses`() {
        val body = """
            {"results": [{
              "id": "abc",
              "urls": {"raw": "https://images.unsplash.com/photo-1"},
              "links": {"html": "h", "download_location": "d"},
              "user": {"name": "Ana", "links": {"html": "u"}}
            }]}
        """.trimIndent()
        val photo = parseSearch(body).single()
        assertNull(photo.color)
        assertEquals("https://images.unsplash.com/photo-1", photo.thumbUrl)
        assertEquals("https://images.unsplash.com/photo-1?fm=jpg&q=85&w=2000&fit=max", screenImageUrl(photo.rawUrl))
    }
}
