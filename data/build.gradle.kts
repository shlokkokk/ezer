plugins {
    id("ezer.android.library")
    id("ezer.compose")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.data"
    testFixtures { enable = true }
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
    testFixturesImplementation(project(":core"))
    testFixturesImplementation(project(":platform"))
    testFixturesImplementation(project(":contracts"))
    testFixturesImplementation(libs.kotlinx.coroutines.android)
    testFixturesImplementation(platform(libs.compose.bom))
    testFixturesImplementation(libs.compose.ui)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(libs.okhttp.mockwebserver)
}
