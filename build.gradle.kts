plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.devtools.ksp) apply false
    alias(libs.plugins.hilt.android) apply false
}

subprojects {
    tasks.withType<Test>().configureEach {
        // Some tests read files of the repository that Gradle does not know about, so CI runs every test every time.
        val onCi = providers.environmentVariable("GITHUB_ACTIONS").isPresent
        outputs.doNotCacheIf("tests always run on CI") { onCi }
        addTestListener(
            object : TestListener {
                override fun beforeSuite(suite: TestDescriptor) {}

                override fun beforeTest(testDescriptor: TestDescriptor) {}

                override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {}

                override fun afterSuite(suite: TestDescriptor, result: TestResult) {
                    if (suite.parent != null && suite.className != null && result.testCount > 0) {
                        val durationMs = result.endTime - result.startTime
                        logger.lifecycle(
                            "[{}] {} -> {} ({} tests, {} failed, {} ms)",
                            path,
                            suite.className,
                            result.resultType,
                            result.testCount,
                            result.failedTestCount,
                            durationMs,
                        )
                    }
                }
            },
        )
    }
}
