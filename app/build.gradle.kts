plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseStorePath = providers.environmentVariable("AIRPORDS_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("AIRPORDS_KEYSTORE_PASSWORD").orNull
val releaseSigningReady = !releaseStorePath.isNullOrBlank() && !releaseStorePassword.isNullOrBlank()

android {
    namespace = "com.yin.podsdroid"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yin.podsdroid"
        minSdk = 31
        targetSdk = 36
        versionCode = 7
        versionName = "0.5.2"
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = rootProject.file(checkNotNull(releaseStorePath))
                storeType = "PKCS12"
                storePassword = releaseStorePassword
                keyAlias = "airpords"
                keyPassword = releaseStorePassword
            }
        }
    }

    buildTypes {
        debug {
            // 调试包和正式包的签名不同，装不到正式版上面；换个包名就能和正式版并存，用来在发版前真机试一遍
            applicationIdSuffix = ".alpha"
            versionNameSuffix = "-alpha"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

val requireReleaseSigning by tasks.registering {
    doLast {
        check(releaseSigningReady) {
            "Release signing requires AIRPORDS_KEYSTORE and AIRPORDS_KEYSTORE_PASSWORD. See README."
        }
    }
}

tasks.configureEach {
    if (name in setOf("assembleRelease", "bundleRelease", "packageRelease", "packageReleaseBundle", "signReleaseBundle")) {
        dependsOn(requireReleaseSigning)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.03.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 绕过非 SDK 接口限制，用于创建经典蓝牙 L2CAP socket（无需 root）
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
