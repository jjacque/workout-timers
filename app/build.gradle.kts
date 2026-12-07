import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version comes from git tags named vMAJOR.MINOR.PATCH (e.g. v1.2.3):
//   versionName = `git describe` without the leading "v" (v1.2.3 -> 1.2.3, later commits -> 1.2.3-4-gabc1234)
//   versionCode = MAJOR*10000 + MINOR*100 + PATCH of the nearest tag (v1.2.3 -> 10203)
// Without git or tags (e.g. a source zip) it falls back to 0.0.0 / 1. Minor and patch must stay below 100.
val gitDescribe: String? = try {
    providers.exec {
        commandLine("git", "describe", "--tags", "--match", "v[0-9]*.[0-9]*.[0-9]*", "--always")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().ifEmpty { null }
} catch (e: Exception) {
    null
}
val tagMatch = gitDescribe?.let { Regex("""^v(\d+)\.(\d+)\.(\d+)""").find(it) }
val appVersionName = if (tagMatch != null) gitDescribe!!.removePrefix("v") else "0.0.0" + (gitDescribe?.let { "-$it" } ?: "")
val appVersionCode = tagMatch?.destructured?.let { (major, minor, patch) ->
    major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
} ?: 1

android {
    namespace = "com.example.workouttimers"
    compileSdk = 36

    defaultConfig {
        applicationId = "info.jerli.workouttimers"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    // Release signing: put a keystore.properties file at the repo root (git-ignored) with
    // storeFile, storePassword, keyAlias, keyPassword. Without it, assembleRelease produces
    // an UNSIGNED apk.
    val keystoreProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keystoreProps.containsKey("storeFile")) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }

    // Name the release APK after the application id (legacy variant API; AGP 9 removes it).
    applicationVariants.all {
        if (buildType.name == "release") {
            outputs.all {
                (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                    "info.jerli.workouttimers.apk"
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    testImplementation("junit:junit:4.13.2")
}
