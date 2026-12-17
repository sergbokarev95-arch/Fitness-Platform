# Apple UI Kit 0.1.12

Originally vendored `glassui/` source from [Apple-UI-Kit](https://github.com/sergbokarev95-arch/Apple-UI-Kit/tree/1bc25667529578bd0765e00c7090195efa5a8d1a/glassui), commit `1bc25667529578bd0765e00c7090195efa5a8d1a`. License and third-party notices accompany the module and APK. TrenDay integration lives in the app module. Local 0.0.71 adaptations: LiquidButton accepts adaptive size/padding, LiquidSlider and LiquidToggle use a whole-control horizontal gesture with accumulated displacement and safe cancellation. The pinned optical effects, spring/deformation implementation and dock remain unchanged. Preserve these narrow adaptations when updating the upstream kit.


0.0.72: approved GlassButton now has a content-slot overload reusing its exact style values and the original LiquidButton motion. App adapters supply only content, action, dimensions and semantic colour. No outer border, visible separate plate, shadow or app-local press/deformation animation is allowed. Separate windows use a colour-only sampling pass, not a second on-screen capsule. Original dock/slider/toggle code is untouched by this correction.
