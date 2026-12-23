plugins {
    id("ezer.android.library")
    id("ezer.compose")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.voice"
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
    testImplementation(files("../app/libs/sherpa-onnx-2.0.3-static.aar"))
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(libs.okhttp.mockwebserver)
}
