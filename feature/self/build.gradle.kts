plugins {
    id("ezer.android.library")
    id("ezer.compose")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.feature.self"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":contracts"))
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(testFixtures(project(":task")))
    testImplementation(libs.okhttp.mockwebserver)
}
