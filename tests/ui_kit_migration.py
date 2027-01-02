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

if __name__ == "__main__":
    unittest.main()
