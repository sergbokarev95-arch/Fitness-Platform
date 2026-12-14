package ru.trenday.app

/** Keep the dock close to the gesture handle without covering button navigation. */
internal object TrenShellLayout {
    const val dayBackground = 0xFFFFFFFF
    const val daySurface = 0xFFF5F5F5
    fun dockBottomDp(navigationBottom: Float, tappableBottom: Float): Float =
        if (tappableBottom > 0f) maxOf(navigationBottom, tappableBottom) + 4f
        else maxOf(4f, navigationBottom - 8f)
}
