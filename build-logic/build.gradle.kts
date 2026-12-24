plugins {
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(17)
}

// The message syntax has one implementation. It checks the English texts at build time, and language packs on the phone.
kotlin.sourceSets.main { kotlin.srcDir("../core/src/main/kotlin/com/shlok/ezer/core/general/text") }

// compileOnly: the root build already loads these plugins, and a second copy would clash.
dependencies {
    compileOnly(libs.gradle.android)
    compileOnly(libs.gradle.kotlin)
    implementation(libs.snakeyaml.engine)
    testImplementation(libs.junit)
}

gradlePlugin {
    plugins {
        fun plugin(id: String, type: String) = register(id) { this.id = id; implementationClass = type }
        plugin("ezer.android.application", "AndroidApplicationPlugin")
        plugin("ezer.android.library", "AndroidLibraryPlugin")
        plugin("ezer.android.feature", "AndroidFeaturePlugin")
        plugin("ezer.compose", "ComposePlugin")
        plugin("ezer.hilt", "HiltPlugin")
        plugin("ezer.screen-tests", "ScreenTestsPlugin")
        plugin("ezer.jvm.library", "JvmLibraryPlugin")
    }
}
