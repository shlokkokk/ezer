plugins {
    id("ezer.android.library")
    id("ezer.compose")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.task"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(libs.okhttp.mockwebserver)
}
