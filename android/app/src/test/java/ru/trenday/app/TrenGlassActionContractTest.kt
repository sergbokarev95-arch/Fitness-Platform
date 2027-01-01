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
        val action = kit.substringAfter("if(enabled && theme.useOptics() && style!=GlassButtonStyle.Primary) {").substringBefore("} else {")
        assertTrue(action.contains("LiquidButton(onClick=onClick,backdrop=backdrop,modifier=modifier,"))
        for (forbidden in listOf(".border(", ".background(", ".shadow(", ".graphicsLayer", "Box(")) {
            assertFalse(action.contains(forbidden))
        }
    }

    @Test fun pageBackOnlyStartsAtEdge(){
        assertTrue(pageBackStartsAtEdge(0f,24f))
        assertTrue(pageBackStartsAtEdge(24f,24f))
        assertFalse(pageBackStartsAtEdge(25f,24f))
        assertFalse(pageBackStartsAtEdge(180f,24f))
        assertFalse(source("android/app/src/main/java/ru/trenday/app/ClientSheet.kt").contains("if(nested)Orientation.Horizontal"))
    }

    @Test fun semanticActionsAndDateControlsUseOnePalette(){
        val controls=source("android/app/src/main/java/ru/trenday/app/TrenAppleControls.kt")
        val kit=source("android/glassui/src/main/java/dev/appleuikit/glass/Glass.kt")
        assertTrue(kit.contains("val primary=theme.accent"))
        assertTrue(kit.contains("style!=GlassButtonStyle.Primary"))
        assertTrue(controls.contains("if(theme.popupControls||LocalTrenCardContent.current)trenInsetFill() else theme.card"))
        assertTrue(controls.contains("TrenChoiceOption(label,selected,onClick,enabled)"))
        val wheels=source("android/app/src/main/java/ru/trenday/app/TimeWheelField.kt")
        assertTrue(wheels.contains("setTextSize(textSize)"))
        assertTrue(wheels.contains("TrenDesignTokens.typeHeading.sp.toPx()"))
        assertTrue(wheels.contains("TrenValueRow(label,"))
        val hub=source("android/app/src/main/java/ru/trenday/app/NativeTrainingHub.kt")
        assertTrue(hub.contains("Column(verticalArrangement=Arrangement.spacedBy(0.dp))"))
    }

    @Test fun modalGlassHasNoRectangularBackingOrDetachedTopLine(){
        val popup=source("android/app/src/main/java/ru/trenday/app/TrenPopupDialog.kt")
        val kit=source("android/glassui/src/main/java/dev/appleuikit/glass/Glass.kt")
        val material=popup.substringAfter("internal fun Modifier.popupGlass()").substringBefore("internal val LocalTrenPopupExit")
        assertTrue(material.contains("drawRoundRect(fill"))
        assertTrue(material.contains(".clip(capsule)"))
        assertFalse(material.contains(".shadow("))
        assertFalse(popup.substringAfter("internal fun CalendarPopup(").substringBefore("internal fun DiaryDialog(").contains("Surface("))
        assertFalse(popup.contains("popupTopRim"))
        assertFalse(kit.contains("popupTopRim"))
        assertFalse(source("pwa/account.css").contains("--td-popup-glint"))
    }

    @Test fun dayEditorUsesOnePopupLayerAndStackedKitActions() {
        val editor = source("android/app/src/main/java/ru/trenday/app/MainActivity.kt").substringAfter("private fun DayExceptionDialog(")
        assertTrue(editor.contains("GlassPopup(backdrop,theme"))
        assertTrue(editor.contains("LocalTrenControlBackdrop provides popup"))
        assertTrue(editor.contains("primary=intervals.isNotEmpty(),danger=intervals.isEmpty()"))
        assertTrue(editor.indexOf("primary=intervals.isNotEmpty()") < editor.indexOf("ShellButton(\"Отмена\""))
        val lens = source("android/glassui/src/main/java/dev/appleuikit/glass/LiquidSegments.kt")
        assertTrue(lens.contains("lerp(thumbColor, pressedFill, progress)"))
        assertTrue(lens.contains("if(lightDay) Color(0xFFE6E6EB)"))
    }

    @Test fun trainerGroupFloatingActionsUseApprovedControls(){
        val shell=source("android/app/src/main/java/ru/trenday/app/MainActivity.kt")
        val floating=shell.substringAfter("if(!settingsOpen&&selected==3&&group?.role==\"trainer\"){").substringBefore("if(!settingsOpen&&selected!=2)key(dockReset)")
        assertTrue(floating.contains("Alignment.BottomCenter"))
        assertTrue(floating.contains("Alignment.BottomEnd"))
        assertTrue(floating.contains("TrenGlassAction(onClick={groupSettings=trainerDetail}"))
        assertTrue(floating.contains("glass=true"))
        assertTrue(floating.contains("TrenGlassIconButton(onClick={openGroupAction(\"menu\")}"))
        val menu=shell.substringAfter("if(action==\"menu\"){").substringBefore("else if(action==\"invite\")")
        assertTrue(menu.contains("GroupGlassPopup(backdrop,"))
        assertTrue(menu.contains("openGroupAction(\"invite\")"))
        assertTrue(menu.contains("if(account.canCreateGroup)"))
        assertTrue(menu.contains("openGroupAction(\"create\")"))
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
