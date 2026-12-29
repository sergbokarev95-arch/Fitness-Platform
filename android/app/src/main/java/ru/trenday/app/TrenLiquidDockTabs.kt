package ru.trenday.app

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/** TrenDay four-tab order, labels and glyph identifiers. */
internal data class TrenLiquidDockTab(val glyph: String, val label: String)

internal object TrenLiquidDockTabs {
    // Resting selection stays 52dp inside a 56dp bar.
    // During flight it grows uniformly: 52dp * 1.30 = 67.6dp,
    // roughly 5.8dp above and below the dock.
    const val dockHeightDp = 56f
    const val restingLensHeightDp = 52f
    const val movingScale = 1.30f
    const val repeatTapScale = 1.06f

    fun scaleAt(progress: Float): Float =
        1f + (movingScale - 1f) * progress.coerceIn(0f, 1f)

    // Shared brand text red; lighter at night for legibility on the glass lens.
    fun activeInk(dark: Boolean): Color =
        if (dark) Color(TrenDesignTokens.nightAccentText) else Color(TrenDesignTokens.dayAccentText)

    // A dragged lens must stay within the real four-slot dock and commit
    // exactly ONE destination only when the finger is released.
    fun clampedPosition(position: Float): Float =
        if (position.isFinite()) position.coerceIn(0f, (items.size - 1).toFloat())
        else 0f

    fun destinationForDrag(position: Float): Int =
        clampedPosition(position).roundToInt().coerceIn(0, items.lastIndex)
    val items = listOf(
        TrenLiquidDockTab("calendar", "Дневник"),
        TrenLiquidDockTab("workouts", "Тренировки"),
        TrenLiquidDockTab("group", "Группа"),
        TrenLiquidDockTab("profile", "Профиль")
    )

    private val clientItems = items.map {
        if (it.glyph == "group") TrenLiquidDockTab("card", "Анкета") else it
    }
    fun forRole(client: Boolean) = if (client) clientItems else items

    // Internal screen IDs stay stable for history, requests and offline state.
    private val screenIds = listOf(0, 5, 3, 4)
    fun screenForDock(index: Int): Int = screenIds.getOrNull(index) ?: 0
    fun dockForScreen(screen: Int): Int = screenIds.indexOf(if (screen == 1) 0 else screen).coerceAtLeast(0)
    fun titleForScreen(screen: Int): String = when(screen){1->"Заявки";2->"Чат";else->items[dockForScreen(screen)].label}
}
