plugins {
    id("com.android.application"); id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization"); id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.vmw"; compileSdk = 35
    defaultConfig {
        applicationId = "dev.vmw"; minSdk = 29; targetSdk = 35; versionCode = 1; versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.so" } } // .so распаковываются в nativeLibraryDir
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

// Скачивает QEMU (сборка Termux под Android arm64) и noVNC перед сборкой, если их ещё нет
val qemuLib = File(projectDir, "src/main/jniLibs/arm64-v8a/libqemu_x86_64.so")
val novncHtml = File(projectDir, "src/main/assets/novnc/vnc.html")
val fetchQemu by tasks.registering(Exec::class) {
    workingDir = rootProject.projectDir
    commandLine("python3", "tools/fetch_qemu.py")
    onlyIf { !qemuLib.exists() || !novncHtml.exists() }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchQemu) }
