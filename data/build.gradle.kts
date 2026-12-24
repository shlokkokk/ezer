plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.data"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.protobuf.lite)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(libs.okhttp.mockwebserver)
}
