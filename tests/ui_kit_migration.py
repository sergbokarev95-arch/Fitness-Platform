"""Contract checks for the pinned kit and shared UI foundation (not a device test)."""
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
KIT = ROOT / "android/glassui/src/main/java"
APP = ROOT / "android/app/src/main/java/ru/trenday/app"

class UiKitMigration(unittest.TestCase):
    def test_pinned_hybrid_components_and_shared_action(self):
        self.assertIn("8fd10e6450b6f54212483593e6122ef97a26eba9", (ROOT / "android/glassui/SOURCE.md").read_text())
        self.assertTrue((KIT / "dev/appleuikit/glass/HybridCompactPopover.kt").is_file())
        self.assertIn("hybridMotion=true", (APP / "TrenGlassAppearance.kt").read_text())
        source = (KIT / "dev/appleuikit/glass/Glass.kt").read_text()
        self.assertIn("hybridMotion=theme.hybridMotion", source)
        self.assertIn("spring(0.6f, 256f", (KIT / "com/kyant/backdrop/catalog/utils/InteractiveHighlight.kt").read_text())

    def test_shared_palette(self):
        p = json.loads((ROOT / "shared/design-tokens.json").read_text())
        self.assertEqual(p["day"]["bg"], "#ECECEE")
        self.assertEqual(p["night"]["bg"], "#121315")
        self.assertEqual(p["day"]["accent"], "#D91E25")
        self.assertEqual(p["night"]["accent"], "#D91E25")
        self.assertEqual(p["day"]["text"], "#171717")

    def test_web_dialog_uses_same_curve(self):
        kotlin = (KIT / "dev/appleuikit/glass/HybridGlassPopup.kt").read_text()
        css = (ROOT / "pwa/account.css").read_text()
        samples = re.search(r"dialogSamples = floatArrayOf\(([^)]+)\)", kotlin).group(1).replace("f", "")
        self.assertIn("linear(" + samples + "),ease-out", css)

    def test_android_modal_uses_kit_dialog_motion(self):
        source = (APP / "TrenPopupDialog.kt").read_text()
        self.assertIn("hybridDialogOpenSpec", source)
        self.assertIn("hybridDialogCloseSpec", source)
        self.assertIn("Dialog(onDismissRequest=", source)

    def test_compact_menu_is_wired_to_actual_controls(self):
        popup = (APP / "TrenAnchoredPopup.kt").read_text()
        compact = (KIT / "dev/appleuikit/glass/HybridCompactPopover.kt").read_text()
        shell = (APP / "MainActivity.kt").read_text()
        choices = (APP / "NativeClientCardSection.kt").read_text()
        self.assertIn("HybridGlassPopup(visible=visible", popup)
        self.assertIn("presentation=presentation,durationScale=.67f", popup)
        self.assertIn("TrenPopupWindowEffects(blur=false,dim=0f)", popup)
        self.assertIn("copy(enabled=false,popupControls=true)", popup)
        self.assertIn("onClosed={pending?.invoke()}", popup)
        self.assertIn("if(!visible) finished()", compact)
        self.assertIn("TrenAnchoredPopup(groupMenuAnchor", shell)
        self.assertIn("trenMenuAnchor{groupMenuAnchor=it}", shell)
        self.assertIn("if(entries.size<=5)TrenAnchoredPopup", choices)
        self.assertIn("ChoiceWheel(entries.map{it.value},choice)", choices)

    def test_controls_share_hybrid_material_without_losing_gestures(self):
        palette = json.loads((ROOT / "shared/design-tokens.json").read_text())
        self.assertEqual(palette["day"]["switch-off"], "#C6C5C9")
        self.assertEqual(palette["night"]["switch-off"], "#34353B")
        self.assertEqual(palette["night"]["segment-thumb"], "#404040")
        glass = (KIT / "dev/appleuikit/glass/Glass.kt").read_text()
        self.assertEqual(glass.count("accentOverride=theme.accent,trackOverride=theme.controlTrack"), 2)
        self.assertIn("hybridMotion=theme.hybridMotion,lensFillOverride=theme.dockLens", glass)
        components = KIT / "com/kyant/backdrop/catalog/components"
        for name in ("LiquidToggle", "LiquidSlider"):
            source = (components / (name + ".kt")).read_text()
            self.assertIn("liquidHorizontalGesture(", source)
            self.assertIn("trackOverride", source)
        dock = (components / "LiquidBottomTabs.kt").read_text()
        self.assertIn("onReselect", dock)
        self.assertIn("pressedScale = if (hybridMotion) 72f / 56f", dock)
        springs = (KIT / "com/kyant/backdrop/catalog/utils/DampedDragAnimation.kt").read_text()
        self.assertIn("spring(0.85f, 246.74f", springs)
        self.assertIn("spring(0.85f, 986.96f", springs)
        self.assertIn("reelSelection", (APP / "TimeWheelField.kt").read_text())
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn("--td-switch-on:var(--accent)", css)
        self.assertIn("--td-reel-selection:rgba(0,0,0,.05)", css)

    def test_input_and_disclosure_use_shared_material_and_motion(self):
        glass = (KIT / "dev/appleuikit/glass/Glass.kt").read_text()
        search = glass.split("fun GlassSearch(", 1)[1].split("/** Segmented", 1)[0]
        self.assertIn("glassSurface(backdrop,theme)", search)
        self.assertIn("expandHorizontally(tween(ms))", search)
        self.assertIn("shrinkHorizontally(tween(ms/2))", search)
        controls = (APP / "TrenAppleControls.kt").read_text()
        self.assertIn("theme.fieldFill else theme.card", controls)
        self.assertIn("onFocusChanged{focused=it.isFocused}", controls)
        auth = (APP / "NativeSessionUi.kt").read_text()
        self.assertIn("TrenFormField(value,change", auth)
        self.assertIn("PasswordVisualTransformation()", auth)
        for screen in ("NativeRequestsPanel.kt", "NativeDraftEditor.kt"):
            self.assertIn("HybridDisclosure(", (APP / screen).read_text())
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn("background:var(--field-fill)", css)
        self.assertIn("grid-template-rows 201ms", css)
        js = (ROOT / "pwa/account.js").read_text()
        self.assertEqual(js.count("bindKitSearch("), 3) # definition + two real callers

    def test_calendar_and_request_control_migration(self):
        requests = (APP / "NativeRequestsPanel.kt").read_text()
        self.assertIn('TrenSegments(listOf("Эта неделя","Следующая"),weekIndex,enabled)', requests)
        self.assertIn('?:-1', requests)
        month = (APP / "DiaryMonth.kt").read_text()
        self.assertIn("combinedClickable(interactionSource=null,indication=null", month)
        self.assertIn("onLongClick={inspect(d)}", month)
        self.assertIn("tween(hybridDisclosureDuration())", month)
        self.assertIn('TrenChoiceOption(TrenCalendarText.week(week)', (APP / "NativeWeekArchiveButton.kt").read_text())
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn('.kit-segments[data-selected="-1"]::before{visibility:hidden}', css)
        self.assertNotIn('.request-weeks button[aria-pressed=true]{background:var(--accent)', css)

    def test_client_card_ledger_and_attendance_share_kit(self):
        overview = (APP / "ClientOverview.kt").read_text()
        self.assertIn("leadingIcon=page.icon,trailingValue=value", overview)
        self.assertNotIn(".clickable(", overview)
        ledger = (APP / "ClientLedger.kt").read_text()
        self.assertIn('CardChoice("Период посещаемости"', ledger)
        self.assertIn("HybridDisclosure(open)", ledger)
        self.assertIn("tween(hybridDisclosureDuration())", ledger)
        js = (ROOT / "pwa/account.js").read_text()
        self.assertIn('profileChoice("Период посещаемости"', js)
        self.assertIn('content.inert=!expanded', js)
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn(":is(.request-answer-toggle,.ledger-toggle,.workout-toggle)[aria-expanded=true]+.request-answer-clip", css)
        self.assertIn(".ledger-item .td-icon{width:15px;height:15px;color:var(--muted);transition:transform 201ms}", css)

    def test_training_catalogue_and_execution_share_kit(self):
        exercise = (APP / "NativeExerciseDialog.kt").read_text()
        self.assertIn('TrenNavigationRow(item.optString("name")', exercise)
        program = (APP / "NativeProgramDialog.kt").read_text()
        self.assertIn('CardChoice("История тренировок"', program)
        self.assertIn("HybridDisclosure(open)", program)
        self.assertIn("multiple=true,grouped=true", program)
        self.assertIn('fontFeatureSettings="tnum"', program)
        js = (ROOT / "pwa/account.js").read_text()
        self.assertIn("kitArchiveTabs(p.archive", js)
        self.assertIn("kitArchiveTabs(p.oldTemplates", js)
        self.assertIn("kitDisclosure(title,active&&i===0)", js)
        self.assertIn('profileChoice("История тренировок"', js)
        css = (ROOT / "pwa/account.css").read_text()
        self.assertNotIn(".workout-options button[aria-pressed=true]{background:var(--accent)", css)
        self.assertIn(".workout-timer strong{width:100%;font-size:var(--td-type-heading)", css)

    def test_chat_notification_and_settings_controls_share_kit(self):
        chat = (APP / "NativeChatPanel.kt").read_text()
        self.assertIn("TrenAnchoredPopup(menuAnchor,dev.appleuikit.glass.HybridPresentation.Popover", chat)
        self.assertIn(".trenMenuAnchor{menuAnchor=it}", chat)
        self.assertIn("TrenCompactMenuRow(label,{exit{menu=false;go()}}", chat)
        self.assertNotIn("if(menu&&!removed)CalendarPopup", chat)
        self.assertIn("DiaryGroup(rows)", (APP / "NativeNotificationCenter.kt").read_text())
        self.assertIn("chat!=savedChat||schedule!=savedSchedule", (APP / "NativePushSettings.kt").read_text())
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn("[data-compact=true]::backdrop{background:transparent;backdrop-filter:none", css)
        js = (ROOT / "pwa/account.js").read_text()
        self.assertIn("sourceRect.top-height-4", js)
        self.assertIn('el("push-chat").checked===pushPrefs?.chat', js)

    def test_pwa_reuses_choice_overlay_without_destroying_parent(self):
        js = (ROOT / "pwa/account.js").read_text()
        html = (ROOT / "pwa/account.html").read_text()
        css = (ROOT / "pwa/account.css").read_text()
        self.assertIn('openOverlay(el("group-action-menu"),el("group-add-open"))', js)
        self.assertIn('openOverlay(menu,row)', js)
        self.assertIn('dialog.append(cancel);openOverlay(dialog,button)', js)
        self.assertIn('results,"Все категории","choice-picker"', js)
        self.assertIn('id="choice-picker"', html)
        self.assertIn('for(const id of ["choice-picker","payment-picker"])if(el(id).open)', js)
        self.assertIn('[data-compact=true])::backdrop', css)
        self.assertIn('profileChoice("Показатель",measurementLabels', js)
        self.assertNotIn('selected?"primary":"secondary"', js[js.index('function renderClientCard'):js.index('function renderClientCard')+2000])

    def test_schedule_and_tariff_use_shared_controls(self):
        draft = (APP / "NativeDraftEditor.kt").read_text()
        self.assertIn('CardChoice("Длительность",durations.associate', draft)
        self.assertIn('TrenChoiceOption(p.getString("name"),id in selectedIds', draft)
        self.assertNotIn("primary=id in selected", draft)
        self.assertIn("closePopup=false", draft)
        self.assertIn("TrenGlassAction(onClick=onClick,enabled=!busy,selectionFill=chosen", (APP / "NativeScheduleDraft.kt").read_text())
        js = (ROOT / "pwa/account.js").read_text()
        html = (ROOT / "pwa/account.html").read_text()
        self.assertIn('profileChoice("Обычные тренировки"', js)
        self.assertIn('id="tariff-mode" name="mode" type="hidden"', html)
        self.assertIn('profileChoice("Длительность тренировки"', js)
        self.assertIn('profileChoice(title,items,String(value??"")', js)
        self.assertNotIn('document.createElement("select")', js)

if __name__ == "__main__":
    unittest.main()
