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


## Liquid Glass UI / tab bar motion — Hybrid alpha.1

Native Kotlin adaptation of selected timing/motion parameters and dialog easing samples from bilalgursen/liquid-glass (commit 64e81488d06060c6e5d3a4625a25d8fcf31afc0b). No WebGL renderer is imported. The centered dialog uses its published sampled easing; the anchored menu is a native geometry approximation. Tab bar spring periods are from glass-tab-bar-motion.ts (also acknowledges unzoid/liquid-glass). Original Backdrop optics retained.

MIT License

Copyright (c) 2026 Bilal Abdullah Gürşen

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.


Tab bar source notice:
MIT License
Copyright (c) 2026 Glass HQ
Copyright (c) 2026 unzoid
Copyright (c) 2026 ktiays (UiUi)
Copyright (c) 2025-2026 ktiays (IPR)
Copyright (c) 2024-Present ktiays (Respring)
Permission is hereby granted, free of charge, to any person obtaining a copy of this software
and associated documentation files (the "Software"), to deal in the Software without
restriction, including without limitation the rights to use, copy, modify, merge, publish,
distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the
Software is furnished to do so, subject to the following conditions:
The above copyright notice and this permission notice shall be included in all copies or
substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING
BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
