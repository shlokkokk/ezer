plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
}

android {
    namespace = "com.shlok.ezer.feature.about"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(project(":data"))
}
