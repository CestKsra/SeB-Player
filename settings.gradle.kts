pluginManagement {
    repositories {
        val localMaven = java.io.File("/home/hatch/workspace/tools/build-cache/maven-local")
        if (localMaven.exists()) maven { url = uri(localMaven) }
        google(); mavenCentral(); gradlePluginPortal()
    }
    // Plugin marker artifacts are not in the offline cache; map plugin ids
    // to the cached implementation modules (same artifacts eas/android uses
    // via buildscript classpath).
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "com.android.application" ->
                    useModule("com.android.tools.build:gradle:${requested.version}")
                "org.jetbrains.kotlin.android" ->
                    useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
                "org.jetbrains.kotlin.plugin.compose" ->
                    useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${requested.version}")
            }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val localMaven = java.io.File("/home/hatch/workspace/tools/build-cache/maven-local")
        if (localMaven.exists()) maven { url = uri(localMaven) }
        google(); mavenCentral()
        maven { url = uri("https://dl.frostwire.com/maven"); content { includeGroup("com.frostwire") } }
    }
}
rootProject.name = "SeB Player"
include(":app")
