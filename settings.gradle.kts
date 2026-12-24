pluginManagement {
    includeBuild("build-logic")
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    val gcs = "https://maven-central.storage-download.googleapis.com/maven2/"
    val ci = System.getenv("CI") == "true"
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        if (ci) maven(gcs)
        mavenCentral()
        if (!ci) maven(gcs)
    }
}
rootProject.name = "Ezer"
include(":core", ":platform", ":contracts", ":design", ":data", ":device", ":voice", ":task", ":feature:about", ":feature:tools", ":feature:memory", ":feature:channels", ":feature:mcp", ":feature:miniapp", ":feature:browser", ":feature:proactive", ":feature:setup", ":feature:self", ":feature:voice", ":feature:task", ":feature:capsule", ":feature:calls", ":feature:settings", ":feature:chat", ":app")
