package com.anthonyla.paperize.domain.source

fun interface GlareMeter {
    suspend fun measure(uri: String): Float?
}
