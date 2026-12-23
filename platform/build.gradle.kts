plugins {
    id("ezer.android.library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.platform"
    testFixtures { enable = true }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testFixturesImplementation(testFixtures(project(":core")))
    testFixturesImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
