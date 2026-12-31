plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.voice"
    testFixtures { enable = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    // Only to compile: the app packs the speech engine, so it is in the APK once.
    compileOnly(files("../app/libs/sherpa-onnx-2.0.3-static.aar"))
    testFixturesImplementation(project(":core"))
    testFixturesImplementation(project(":platform"))
    testFixturesImplementation(project(":contracts"))
    testFixturesImplementation(project(":design"))
    testFixturesImplementation(project(":data"))
    testFixturesImplementation(project(":device"))
    testFixturesImplementation(libs.androidx.activity.compose)
    testFixturesImplementation(libs.androidx.core)
    testFixturesImplementation(libs.kotlinx.coroutines.android)
    testFixturesImplementation(libs.kotlinx.serialization.json)
    testFixturesImplementation(libs.okhttp)
    testFixturesCompileOnly(files("../app/libs/sherpa-onnx-2.0.3-static.aar"))
    testFixturesImplementation(platform(libs.compose.bom))
    testFixturesImplementation(libs.compose.ui)
    testImplementation(files("../app/libs/sherpa-onnx-2.0.3-static.aar"))
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":design")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(libs.okhttp.mockwebserver)
}
