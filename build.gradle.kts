plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
    id("org.jetbrains.kotlin.kapt") version "2.0.21" apply false
}

// Convenience alias: the requested `./gradlew testDebugUnitTest` command should also run the
// pure-JVM :core-fuel tests, whose Gradle task is named `test` rather than `testDebugUnitTest`.
tasks.register("testDebugUnitTest") {
    group = "verification"
    description = "Runs all JVM unit tests, including :core-fuel:test."
    dependsOn(":core-fuel:test")
}
