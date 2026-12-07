import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val lotosiSourceCommit = providers.gradleProperty("lotosiSourceCommit").orNull
    ?: System.getenv("LOTOSI_SOURCE_COMMIT")
    ?: System.getenv("GITHUB_SHA")
    ?: "UNAVAILABLE"

val sharedDebugKeystoreBase64 = rootProject.file(".ci/signing/lotosi-debug.keystore.b64")
val sharedDebugKeystoreFile = layout.buildDirectory.file("signing/lotosi-debug.keystore").get().asFile
val prepareSharedDebugKeystore = tasks.register("prepareSharedDebugKeystore") {
    inputs.file(sharedDebugKeystoreBase64)
    outputs.file(sharedDebugKeystoreFile)
    doLast {
        check(sharedDebugKeystoreBase64.isFile) {
            "Missing repository-managed LOTOSI debug signing material."
        }
        val encoded = sharedDebugKeystoreBase64.readText().filterNot(Char::isWhitespace)
        sharedDebugKeystoreFile.parentFile.mkdirs()
        sharedDebugKeystoreFile.writeBytes(Base64.getDecoder().decode(encoded))
    }
}

android {
    namespace = "com.lotosi.app"
    compileSdk = 35

    signingConfigs {
        create("sharedDebug") {
            storeFile = sharedDebugKeystoreFile
            storeType = "JKS"
            storePassword = "LOTOSI-DEBUG-ONLY-2026"
            keyAlias = "lotosi-debug"
            keyPassword = "LOTOSI-DEBUG-ONLY-2026"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("sharedDebug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.lotosi.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
        buildConfigField("String", "SOURCE_COMMIT_SHA", "\"$lotosiSourceCommit\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

tasks.named("preBuild") {
    dependsOn(prepareSharedDebugKeystore)
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jsoup:jsoup:1.18.3")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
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
