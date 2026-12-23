plugins {
    id("ezer.android.library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.platform"
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.okhttp.mockwebserver)
}
