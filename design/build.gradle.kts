plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
}

android {
    namespace = "com.shlok.ezer.design"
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
    testImplementation(testFixtures(project(":platform")))
}
