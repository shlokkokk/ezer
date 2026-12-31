plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
}

android {
    namespace = "com.shlok.ezer.design"
    testFixtures { enable = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.zxing.core)
    testFixturesImplementation(platform(libs.compose.bom))
    testFixturesImplementation(libs.compose.ui)
    testFixturesImplementation(libs.compose.material3)
    testFixturesImplementation(libs.compose.ui.test.junit4)
    testFixturesImplementation(libs.junit)
    testFixturesImplementation(libs.roborazzi)
    testFixturesImplementation(libs.roborazzi.compose)
    testImplementation(testFixtures(project(":platform")))
}
