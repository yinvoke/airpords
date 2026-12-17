plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseStorePath = providers.environmentVariable("AIRPORDS_KEYSTORE").orNull
val releaseStorePassword = providers.environmentVariable("AIRPORDS_KEYSTORE_PASSWORD").orNull
val releaseSigningReady = !releaseStorePath.isNullOrBlank() && !releaseStorePassword.isNullOrBlank()

val feedbackUrl = providers.gradleProperty("airpordsFeedbackUrl").orNull.orEmpty()
// FormSubmit 的公开提交标识由收件人验证后获得。源码和 APK 不需要邮箱凭据。
val formId = providers.gradleProperty("airpordsFormId").orElse(providers.fileContents(
    layout.projectDirectory.file(System.getProperty("user.home") + "/.config/airpords/feedback-formsubmit")
).asText).orNull?.trim().orEmpty()
require(formId.isEmpty() || formId.matches(Regex("[a-zA-Z0-9_-]{32}"))) { "Invalid FormSubmit ID" }
require(feedbackUrl.isEmpty() || feedbackUrl.matches(Regex("https://[a-zA-Z0-9.-]+(:[0-9]+)?/v1/feedback"))) {
    "airpordsFeedbackUrl must be an HTTPS endpoint ending in /v1/feedback"
}

android {
    namespace = "com.yin.podsdroid"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yin.podsdroid"
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 10
        versionName = "0.7.1"
        buildConfigField("String", "FEEDBACK_URL", "\"$feedbackUrl\"")
        buildConfigField("String", "FORM_ID", "\"$formId\"")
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

    sourceSets.getByName("androidTest").assets.srcDir("../design/readme/screenshots")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation("org.commonmark:commonmark:0.33.0")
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
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    // Compose 间接引入的 Espresso 3.5.0 在 Android 17 上无法初始化输入事件。
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    testImplementation("junit:junit:4.13.2")
}
