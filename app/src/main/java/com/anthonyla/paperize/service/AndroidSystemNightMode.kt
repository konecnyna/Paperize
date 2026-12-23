package com.anthonyla.paperize.service

import android.content.Context
import com.anthonyla.paperize.domain.platform.SystemNightMode
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class AndroidSystemNightMode @Inject constructor(
    @param:ApplicationContext private val context: Context
) : SystemNightMode {
    override fun isActive(): Boolean = context.resources.configuration.isNightModeActive
}
