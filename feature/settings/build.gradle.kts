plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.feature.settings"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(project(":task"))
    implementation(project(":voice"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(testFixtures(project(":task")))
    testImplementation(testFixtures(project(":voice")))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(testFixtures(project(":design")))
}
