import java.util.Base64
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.volt.autoscan"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.volt.autoscan"
        minSdk = 24
        targetSdk = 36
        versionCode = 4
        versionName = "3.0.0"
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    signingConfigs {
        // Release signing is configured only from real, user-supplied secrets. Never create or
        // guess a keystore here: without these variables the release APK stays unsigned.
        // Supported inputs:
        //   keystore.properties   gitignored local file (storeFile/storePassword/keyAlias/keyPassword)
        //   VOLT_KEYSTORE_BASE64  base64-encoded .jks (written to build/signing/, never committed)
        //   VOLT_KEYSTORE_PATH    path to an existing .jks
        //   else ~/keystores/volt-autoscan.jks when present
        // plus VOLT_KEYSTORE_PASSWORD and optional VOLT_KEY_ALIAS / VOLT_KEY_PASSWORD.
        // Environment variables take precedence over keystore.properties.
        val propsFile = rootProject.file("keystore.properties").takeIf { it.isFile }
        val props = Properties().apply {
            if (propsFile != null) propsFile.inputStream().use { input -> load(input) }
        }
        fun propValue(name: String): String? = props.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
        val storePass = System.getenv("VOLT_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
            ?: propValue("storePassword")
        val aliasName = System.getenv("VOLT_KEY_ALIAS")?.takeIf { it.isNotBlank() }
            ?: propValue("keyAlias") ?: "volt-autoscan"
        val keyPass = System.getenv("VOLT_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
            ?: propValue("keyPassword") ?: storePass
        val base64 = System.getenv("VOLT_KEYSTORE_BASE64")?.trim()?.takeIf { it.isNotEmpty() }
        val envPath = System.getenv("VOLT_KEYSTORE_PATH")?.trim()?.takeIf { it.isNotEmpty() }
            ?: propValue("storeFile")?.let { raw ->
                val f = File(raw)
                if (f.isAbsolute) raw else File(propsFile?.parentFile ?: rootProject.projectDir, raw).path
            }
        val keystoreFile: File? = when {
            base64 != null -> {
                require(storePass != null) { "VOLT_KEYSTORE_BASE64 is set but VOLT_KEYSTORE_PASSWORD is missing" }
                val decoded = try {
                    Base64.getMimeDecoder().decode(base64)
                } catch (e: IllegalArgumentException) {
                    throw GradleException("VOLT_KEYSTORE_BASE64 is not valid Base64", e)
                }
                val out = layout.buildDirectory.dir("signing").get().asFile
                out.mkdirs()
                File(out, "volt-autoscan-release.jks").apply { writeBytes(decoded) }
            }
            envPath != null -> {
                if (storePass == null) {
                    // A keystore.properties file without a password is incomplete, not an error for debug builds.
                    null
                } else {
                    val file = File(envPath)
                    require(file.isFile) { "Keystore path does not point to a file: $envPath" }
                    file
                }
            }
            storePass != null -> File(System.getProperty("user.home"), "keystores/volt-autoscan.jks").takeIf { it.isFile }
            else -> null
        }
        if (keystoreFile != null && storePass != null && keyPass != null) {
            create("release") {
                storeFile = keystoreFile
                storePassword = storePass
                keyAlias = aliasName
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
        disable += setOf(
            "OldTargetApi", "GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable",
            "SetTextI18n", "Autofill", "ClickableViewAccessibility"
        )
    }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/LICENSE*") }
}

dependencies {
    implementation(project(":core-obd"))
    implementation(project(":core-fuel"))
    implementation(project(":core-data"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    // Real org.json for JVM catalogue tests; android.jar stubs return null under isReturnDefaultValues.
    testImplementation("org.json:json:20240303")
}
