package ru.trenday.app

/** Keep the dock close to the gesture handle without covering button navigation. */
internal object TrenShellLayout {
    const val dayBackground = TrenDesignTokens.dayBg
    const val daySurface = TrenDesignTokens.daySurface
    const val dockSideInsetDp = 18f
    fun dockSideDp(leftSafe: Float, rightSafe: Float): Float = maxOf(dockSideInsetDp, leftSafe, rightSafe)
    fun dockBottomDp(navigationBottom: Float, tappableBottom: Float): Float =
        if (tappableBottom > 0f) maxOf(navigationBottom, tappableBottom) + 4f
        else maxOf(4f, navigationBottom - 14f)
}
