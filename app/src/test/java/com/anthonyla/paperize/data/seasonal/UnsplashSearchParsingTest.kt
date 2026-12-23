package com.anthonyla.paperize.data.seasonal

import org.junit.Assert.assertEquals
import org.junit.Test

class UnsplashSearchParsingTest {
    @Test fun `search results keep credit links and request a portrait-sized jpg`() {
        val body = """
            {"total": 1, "results": [{
              "id": "abc", "width": 4000,
              "urls": {"raw": "https://images.unsplash.com/photo-1?ixid=x", "regular": "r"},
              "links": {"html": "https://unsplash.com/photos/abc", "download_location": "https://api.unsplash.com/photos/abc/download?ixid=x"},
              "user": {"name": "Ana", "links": {"html": "https://unsplash.com/@ana"}}
            }]}
        """.trimIndent()
        val photo = parseSearch(body).single()
        assertEquals("https://images.unsplash.com/photo-1?ixid=x&fm=jpg&q=85&w=2000&fit=max", photo.imageUrl)
        assertEquals("https://api.unsplash.com/photos/abc/download?ixid=x", photo.downloadLocation)
        assertEquals("Ana", photo.photographer)
        assertEquals("https://unsplash.com/@ana", photo.photographerUrl)
        assertEquals("https://unsplash.com/photos/abc", photo.photoUrl)
    }
}
