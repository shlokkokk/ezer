plugins {
    id("ezer.android.library")
    id("ezer.compose")
}

android {
    namespace = "com.shlok.ezer.design"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}
