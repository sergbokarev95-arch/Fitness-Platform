# Third-party notices

## Kyant0/AndroidLiquidGlass

Copyright 2025 Kyant. Licensed under Apache License, Version 2.0.
Source: https://github.com/Kyant0/AndroidLiquidGlass/tree/eed7fca895bd947ad2af53fc87279613b2e14abc
Release tag: 1.0.1
Imported catalog files:
- catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidButton.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidToggle.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidSlider.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidBottomTab.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/utils/InteractiveHighlight.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/utils/DampedDragAnimation.kt
- catalog/src/main/java/com/kyant/backdrop/catalog/utils/DragGestureInspector.kt

Apple UI Kit 0.1.4 modifies only theme/optics parameters in LiquidButton, LiquidToggle, LiquidSlider and LiquidBottomTabs. Original spring and gesture implementations retained. LiquidBottomTab and the three utility files are unchanged except provenance headers.

Runtime dependencies: Backdrop 1.0.1, Continuous Capsule 2.1.1 (Kyant). See their upstream license notices. No Glasskey source code imported.

Apple UI Kit 0.1.12: dev/appleuikit/glass/LiquidSegments.kt is a compact adaptation of the above LiquidBottomTabs implementation. Original DampedDragAnimation and InteractiveHighlight are reused without modification.
