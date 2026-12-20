package ru.trenday.app

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Source-level architecture contract, not a substitute for a physical gesture test. */
class TrenGlassActionContractTest {
    private val root: File = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .first { File(it, "android/app/src/main/java/ru/trenday/app/TrenAppleControls.kt").isFile }
    private fun source(path: String) = File(root, path).readText()

    @Test fun allActionsDelegateToKitWithoutASeparateSilhouette() {
        val app = source("android/app/src/main/java/ru/trenday/app/TrenAppleControls.kt")
        val adapter = app.substringAfter("internal fun TrenGlassAction(").substringBefore("internal fun TrenTextButton(")
        assertTrue(adapter.contains("GlassButton(backdrop="))
        assertTrue(adapter.contains("modifier=modifier"))
        for (forbidden in listOf(".border(", ".background(", ".shadow(", ".graphicsLayer", "Box(", "LiquidButton(")) {
            assertFalse("App action must not paint or animate a second layer: " + forbidden, adapter.contains(forbidden))
        }
        for (name in listOf("TrenTextButton", "TrenGlassIconButton", "ShellButton")) {
            assertTrue(app.substringAfter("internal fun "+name+"(").substringBefore("\n}").contains("TrenGlassAction("))
        }
    }

    @Test fun opticalBranchUsesOriginalKitPrimitiveAndNoExternalPaint() {
        val kit = source("android/glassui/src/main/java/dev/appleuikit/glass/Glass.kt")
        val action = kit.substringAfter("if(enabled && theme.useOptics()) {").substringBefore("} else {")
        assertTrue(action.contains("LiquidButton(onClick=onClick,backdrop=backdrop,modifier=modifier,"))
        for (forbidden in listOf(".border(", ".background(", ".shadow(", ".graphicsLayer", "Box(")) {
            assertFalse(action.contains(forbidden))
        }
    }

    @Test fun dayEditorUsesOnePopupLayerAndStackedKitActions() {
        val editor = source("android/app/src/main/java/ru/trenday/app/MainActivity.kt").substringAfter("private fun DayExceptionDialog(")
        assertTrue(editor.contains("GlassPopup(backdrop,theme"))
        assertTrue(editor.contains("LocalTrenControlBackdrop provides popup"))
        assertTrue(editor.contains("GlassButtonStyle.Primary"))
        assertTrue(editor.indexOf("GlassButtonStyle.Primary") < editor.indexOf("GlassButtonStyle.Cancel"))
        val lens = source("android/glassui/src/main/java/dev/appleuikit/glass/LiquidSegments.kt")
        assertTrue(lens.contains("lerp(thumbColor, pressedFill, progress)"))
        assertTrue(lens.contains("if(lightDay) Color(0xFFE6E6EB)"))
    }

    @Test fun groupActionsUseTheKitWithoutDividers() {
        val dir = "android/app/src/main/java/ru/trenday/app/"
        val actions = source(dir+"NativeGroupActions.kt")
        val settings = source(dir+"NativeGroupSettings.kt")
        val member = settings.substringAfter("internal fun NativeMemberDialog(")
        assertTrue(actions.contains("GlassPopup(backdrop,theme"))
        assertTrue(actions.contains("LocalTrenControlBackdrop provides popup"))
        for (block in listOf(actions.substringAfter("internal fun GroupActionDialog(").substringBefore("internal fun NativeInvitationDialog("),
            actions.substringAfter("internal fun NativeInvitationDialog("), member)) {
            assertTrue(block.contains("GroupGlassPopup(backdrop,"))
            assertFalse(block.contains("Divider("))
            assertFalse(block.contains("TrenPopupDialog("))
        }
        val done = settings.indexOf("ShellButton(\"Готово\"")
        assertTrue(done > settings.indexOf("Сохранить тарифы"))
        assertTrue(settings.indexOf("Данные сохранены") > done)
    }
}
