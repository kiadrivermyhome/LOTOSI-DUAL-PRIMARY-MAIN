plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val lotosiSourceCommit = providers.gradleProperty("lotosiSourceCommit").orNull
    ?: System.getenv("LOTOSI_SOURCE_COMMIT")
    ?: System.getenv("GITHUB_SHA")
    ?: "UNAVAILABLE"

val lotosiGitHubAppClientId = providers.gradleProperty("lotosiGitHubAppClientId").orNull
    ?: System.getenv("LOTOSI_GITHUB_APP_CLIENT_ID")
    ?: ""
require(lotosiGitHubAppClientId.isBlank() || lotosiGitHubAppClientId.matches(Regex("[A-Za-z0-9]+"))) {
    "LOTOSI GitHub App Client ID must contain only letters and digits."
}

// Shared CI signing is enabled only when all four values are present.
// Local builds without these variables continue to use Android's local debug key.
val sharedDebugKeystorePath =
    providers.environmentVariable("LOTOSI_DEBUG_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
val sharedDebugStorePassword =
    providers.environmentVariable("LOTOSI_SIGNING_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val sharedDebugKeyAlias =
    providers.environmentVariable("LOTOSI_SIGNING_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
val sharedDebugKeyPassword =
    providers.environmentVariable("LOTOSI_SIGNING_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }

val sharedDebugSigningValues = listOf(
    sharedDebugKeystorePath,
    sharedDebugStorePassword,
    sharedDebugKeyAlias,
    sharedDebugKeyPassword
)

/*
 * Production Release signing is independent from the shared Debug signing key.
 * CI supplies the keystore path from a private runner file and credentials via Actions Secrets.
 */
val releaseKeystorePath =
    providers.environmentVariable("LOTOSI_RELEASE_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
val releaseStorePassword =
    providers.environmentVariable("LOTOSI_RELEASE_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
val releaseKeyAlias =
    providers.environmentVariable("LOTOSI_RELEASE_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
val releaseKeyPassword =
    providers.environmentVariable("LOTOSI_RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }

val releaseSigningValues = listOf(
    releaseKeystorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
)
// The path is exported through GITHUB_ENV for later steps; it alone must not
// make unrelated Debug/unit-test Gradle invocations look partially configured.
val hasAnyReleaseSigningValue = listOf(
    releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).any { !it.isNullOrBlank() }
val hasCompleteReleaseSigningValues = releaseSigningValues.all { !it.isNullOrBlank() }

if (hasAnyReleaseSigningValue && !hasCompleteReleaseSigningValues) {
    throw GradleException(
        "Incomplete LOTOSI Release signing configuration. Configure the keystore path, store password, key alias and key password together."
    )
}

val releaseKeystoreFile = releaseKeystorePath?.let { file(it) }
if (hasCompleteReleaseSigningValues && releaseKeystoreFile?.isFile != true) {
    throw GradleException("The configured LOTOSI Release keystore file is missing.")
}
val hasAnySharedDebugSigningValue = sharedDebugSigningValues.any { !it.isNullOrBlank() }
val hasCompleteSharedDebugSigningValues = sharedDebugSigningValues.all { !it.isNullOrBlank() }

if (hasAnySharedDebugSigningValue && !hasCompleteSharedDebugSigningValues) {
    throw GradleException(
        "Incomplete LOTOSI debug signing configuration. Configure the keystore path, store password, key alias and key password together."
    )
}

val sharedDebugKeystoreFile = sharedDebugKeystorePath?.let { file(it) }
if (hasCompleteSharedDebugSigningValues && sharedDebugKeystoreFile?.isFile != true) {
    throw GradleException("The configured LOTOSI debug keystore file is missing.")
}

android {
    namespace = "com.lotosi.app"
    compileSdk = 35

    signingConfigs {
        if (hasCompleteSharedDebugSigningValues) {
            create("sharedDebug") {
                storeFile = sharedDebugKeystoreFile!!
                storeType = "JKS"
                storePassword = sharedDebugStorePassword!!
                keyAlias = sharedDebugKeyAlias!!
                keyPassword = sharedDebugKeyPassword!!
            }
        }
        if (hasCompleteReleaseSigningValues) {
            create("productionRelease") {
                storeFile = releaseKeystoreFile!!
                storeType = "JKS"
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasCompleteSharedDebugSigningValues) {
                signingConfig = signingConfigs.getByName("sharedDebug")
            }
        }
        getByName("release") {
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasCompleteReleaseSigningValues) {
                signingConfig = signingConfigs.getByName("productionRelease")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.lotosi.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"
        buildConfigField("String", "SOURCE_COMMIT_SHA", "\"$lotosiSourceCommit\"")
        buildConfigField("String", "GITHUB_APP_CLIENT_ID", "\"$lotosiGitHubAppClientId\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

tasks.register("verifyReleaseHardening") {
    group = "verification"
    description = "Verifies the production variant is non-debuggable and R8/resource shrinking are enabled."
    doLast {
        val release = android.buildTypes.getByName("release")
        check(!release.isDebuggable) { "LOTOSI release must not be debuggable." }
        check(!release.isJniDebuggable) { "LOTOSI release must not permit JNI debugging." }
        check(release.isMinifyEnabled && release.isShrinkResources) {
            "LOTOSI release must enable code minification and resource shrinking."
        }
        check(hasCompleteReleaseSigningValues && releaseKeystoreFile?.isFile == true) {
            "LOTOSI Release must be configured with the private production signing keystore and all credentials."
        }
        check(release.signingConfig?.name == "productionRelease") {
            "LOTOSI Release must use the separate productionRelease signing configuration."
        }
    }
}

// Fail closed: assembleRelease must never produce an unsigned APK.
tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn("verifyReleaseHardening")
}

tasks.register("verifyMinimumAndroidPlatform") {
    group = "verification"
    description = "Verifies LOTOSI minimum Android API is 30 or newer."
    doLast {
        check(android.defaultConfig.minSdk!! >= 30) {
            "LOTOSI must support Android API 30 or newer only."
        }
    }
}
