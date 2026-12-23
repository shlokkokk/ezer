plugins {
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(17)
}

// compileOnly: the root build already loads these plugins, and a second copy would clash.
dependencies {
    compileOnly(libs.gradle.android)
    compileOnly(libs.gradle.kotlin)
}

gradlePlugin {
    plugins {
        fun plugin(id: String, type: String) = register(id) { this.id = id; implementationClass = type }
        plugin("ezer.android.application", "AndroidApplicationPlugin")
        plugin("ezer.android.library", "AndroidLibraryPlugin")
        plugin("ezer.android.feature", "AndroidFeaturePlugin")
        plugin("ezer.compose", "ComposePlugin")
        plugin("ezer.hilt", "HiltPlugin")
        plugin("ezer.jvm.library", "JvmLibraryPlugin")
    }
}
