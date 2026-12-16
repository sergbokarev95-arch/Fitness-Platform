plugins { id("com.android.library"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "dev.appleuikit.glass"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
    api("io.github.kyant0:backdrop:1.0.1")
    implementation("io.github.kyant0:capsule:2.1.1")
    api("androidx.compose.foundation:foundation:1.9.5")
    api("androidx.compose.animation:animation:1.9.5")
    api("androidx.compose.material3:material3:1.4.0")
    api("androidx.compose.material:material-icons-core:1.7.8")
}
