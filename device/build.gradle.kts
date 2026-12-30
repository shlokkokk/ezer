plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.device"
    testFixtures { enable = true }
    buildFeatures { aidl = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.xz)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.shizuku.api)
    // A library cannot pack a local AAR. The app adds the same file, so the APK holds it exactly once.
    compileOnly(files("../app/libs/tesseract4android-4.9.0.aar"))
    testFixturesImplementation(project(":core"))
    testFixturesImplementation(platform(libs.compose.bom))
    testFixturesImplementation(libs.compose.ui)
    // Tests only: one test checks the share choice against the real access store.
    testImplementation(project(":data"))
    testImplementation(testFixtures(project(":platform")))
    testImplementation(libs.okhttp.mockwebserver)
}
