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
        assertTrue(controls.contains("if(theme.popupControls)Color.Unspecified else if(LocalTrenCardContent.current)trenInsetFill() else theme.card"))
        assertTrue(controls.contains("TrenChoiceOption(label,selected,onClick,enabled)"))
        val wheels=source("android/app/src/main/java/ru/trenday/app/TimeWheelField.kt")
        assertTrue(wheels.contains("setTextSize(textSize)"))
        assertTrue(wheels.contains("TrenDesignTokens.typeHeading.sp.toPx()"))
        assertTrue(wheels.contains("TrenValueRow(label,"))
        val hub=source("android/app/src/main/java/ru/trenday/app/NativeTrainingHub.kt")
        assertTrue(hub.contains("Column(verticalArrangement=Arrangement.spacedBy(0.dp))"))
    }

    @Test fun monthCalendarFillsSystemInsetsAndKeepsNeutralCompactGlassFooter(){
        val month=source("android/app/src/main/java/ru/trenday/app/DiaryMonth.kt")
        assertTrue(month.contains("decorFitsSystemWindows=false"))
        assertTrue(month.contains("TrenFullScreenWindow()"))
        assertTrue(month.contains("Modifier.align(Alignment.BottomCenter)"))
        assertTrue(month.contains("LocalTrenControlBackdrop provides calendarBackdrop"))
        assertTrue(month.contains("glass=true,compact=false"))
        assertTrue(month.contains("minHeight=TrenDesignTokens.compactActionHeight.dp"))
        assertTrue(month.contains("PaddingValues(bottom=56.dp)"))
    }

    @Test fun searchAndLongSelectKeepTheirDistinctControls(){
        val controls=source("android/app/src/main/java/ru/trenday/app/TrenAppleControls.kt")
        val kit=source("android/glassui/src/main/java/dev/appleuikit/glass/Glass.kt")
        val choices=source("android/app/src/main/java/ru/trenday/app/NativeClientCardSection.kt")
        val payment=source("android/app/src/main/java/ru/trenday/app/NativePaymentsDialog.kt")
        val search=kit.substringAfter("@Composable fun GlassSearch(").substringBefore("/** Segmented")
        assertTrue(search.contains(".glassSurface(backdrop,theme).heightIn(min=48.dp)"))
        assertFalse(search.contains("theme.copy("))
        val screen=source("android/app/src/main/java/ru/trenday/app/NativeExerciseDialog.kt")
        assertTrue(screen.contains("searchBackdrop,theme,Modifier.weight(1f)"))
        assertTrue(source("android/app/src/main/java/ru/trenday/app/NativeProgramDialog.kt").contains("GlassSearch(query,{query=it},searchBackdrop,theme,"))
        assertTrue(controls.contains("val useGlass=glass && !theme.popupControls"))
        assertTrue(controls.contains("if(outlined)Modifier.border(.8.dp,theme.separator,shape)"))
        assertTrue(choices.contains("if(entries.size<=5)TrenAnchoredPopup"))
        assertTrue(choices.contains("ChoiceWheel(entries.map{it.value},choice)"))
        assertTrue(payment.contains("SettingsPanel(padding=0.dp,spacing=0.dp)"))
    }

    @Test fun modalGlassHasNoRectangularBackingOrDetachedTopLine(){
        val popup=source("android/app/src/main/java/ru/trenday/app/TrenPopupDialog.kt")
        val kit=source("android/glassui/src/main/java/dev/appleuikit/glass/Glass.kt")
        val material=kit.substringAfter("fun Modifier.windowPopupSurface(").substringBefore(" * Fixed frosted material")
        assertTrue(material.contains("drawRoundRect(theme.popupFill"))
        assertTrue(popup.contains("windowPopupSurface(LocalTrenGlassTheme.current)"))
        assertTrue(popup.contains("dim:Float=GlassPopupDim"))
        assertTrue(kit.contains("const val GlassPopupDim = .30f"))
        assertTrue(material.contains(".clip(capsule)"))
        assertFalse(material.contains(".shadow("))
        assertFalse(popup.substringAfter("internal fun CalendarPopup(").substringBefore("internal fun DiaryDialog(").contains("Surface("))
        assertFalse(popup.contains("popupTopRim"))
        assertFalse(kit.contains("popupTopRim"))
        assertFalse(source("pwa/account.css").contains("--td-popup-glint"))
    }

    @Test fun dayEditorUsesOnePopupLayerAndStackedKitActions() {
        val editor = source("android/app/src/main/java/ru/trenday/app/MainActivity.kt").substringAfter("private fun DayExceptionDialog(")
        assertTrue(editor.contains("CalendarPopup(onClose="))
        assertTrue(editor.contains("Column(Modifier.fillMaxWidth().verticalScroll"))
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
        assertTrue(menu.contains("TrenAnchoredPopup(groupMenuAnchor,"))
        assertTrue(menu.contains("openGroupAction(\"invite\")"))
        assertTrue(menu.contains("if(account.canCreateGroup)"))
        assertTrue(menu.contains("openGroupAction(\"create\")"))
    }

    @Test fun groupActionsUseTheKitWithoutDividers() {
        val dir = "android/app/src/main/java/ru/trenday/app/"
        val actions = source(dir+"NativeGroupActions.kt")
        val settings = source(dir+"NativeGroupSettings.kt")
        val member = settings.substringAfter("internal fun NativeMemberDialog(")
        assertTrue(actions.contains("DiaryDialog(onDismissRequest=onDismiss"))
        assertTrue(actions.contains("Column(Modifier.fillMaxWidth()"))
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
    @Test fun profileUsesGroupedAccountAndRoleScopedServiceRows(){
        val shell=source("android/app/src/main/java/ru/trenday/app/MainActivity.kt")
        val profile=shell.substringAfter("Text(account.name,color=ink,fontSize=TrenDesignTokens.typeHeading.sp").substringBefore("if(busy)item{LinearProgressIndicator")
        assertTrue(profile.contains("EditAccountName(token,account.name"))
        assertTrue(profile.contains("NativeRecoveryCreateSection(token,foreground,isOffline,enabled=!busy)"))
        assertTrue(profile.contains("TrenDestination(\"Вступить по приглашению\""))
        assertTrue(profile.contains("TrenNavigationGroup(*destinations.toTypedArray())"))
        assertTrue(profile.contains("if(group?.role==\"trainer\")add(TrenDestination(\"Справочник упражнений\""))
        assertTrue(profile.contains("if(account.canCreateGroup)add(TrenDestination(\"Техническая поддержка\""))
        assertTrue(profile.contains("ShellButton(\"Выйти из аккаунта\""))
        assertTrue(shell.contains("val profileGrid=!settingsOpen&&selected==4"))
        assertTrue(shell.contains("TrenNavigationRow(\"Изменить ФИО\",{open=true},enabled=enabled,grouped=true,gridAligned=true)"))
        val recovery=source("android/app/src/main/java/ru/trenday/app/NativeRecoveryUi.kt")
        assertTrue(recovery.contains("TrenNavigationRow(\"Резервный код восстановления\""))
        assertFalse(recovery.contains("ShellButton(\"Резервный код восстановления\""))
    }

}
