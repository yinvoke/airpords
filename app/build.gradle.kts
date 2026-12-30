import java.util.Locale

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
// 打开腾讯地图时要报上的开发者 key，只放在本机，不进仓库。没有它照样能打包，腾讯地图可能不认
val tencentMapKey = providers.gradleProperty("airpordsTencentMapKey").orElse(providers.fileContents(
    layout.projectDirectory.file(System.getProperty("user.home") + "/.config/airpords/tencent-map-key")
).asText).orNull?.trim().orEmpty()
require(tencentMapKey.isEmpty() || tencentMapKey.matches(Regex("[A-Z0-9]{5}(-[A-Z0-9]{5}){5}"))) { "Invalid Tencent Maps key" }
require(formId.isEmpty() || formId.matches(Regex("[a-zA-Z0-9_-]{32}"))) { "Invalid FormSubmit ID" }
require(feedbackUrl.isEmpty() || feedbackUrl.matches(Regex("https://[a-zA-Z0-9.-]+(:[0-9]+)?/v1/feedback"))) {
    "airpordsFeedbackUrl must be an HTTPS endpoint ending in /v1/feedback"
}

// 用当前工作区的 HEAD 标记调试包。源码压缩包没有 Git 元数据，避免误读父目录的仓库。
val debugCommit = if (rootProject.file(".git").exists()) {
    providers.exec {
        workingDir(rootProject.projectDir)
        commandLine("git", "rev-parse", "--short=7", "HEAD")
    }.standardOutput.asText.get().trim()
} else "unknown"

android {
    namespace = "com.yin.podsdroid"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.yin.podsdroid"
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 14
        versionName = "0.10.0"
        buildConfigField("String", "FEEDBACK_URL", "\"$feedbackUrl\"")
        buildConfigField("String", "FORM_ID", "\"$formId\"")
        buildConfigField("String", "TENCENT_MAP_KEY", "\"$tencentMapKey\"")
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
            versionNameSuffix = "-$debugCommit"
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

/**
 * 小组件的电量弧：1%–100% 每个电量一张画好的矢量图，外加按电量排好的数组 widget_arcs。
 * 小组件刷新时只换图（setImageResource）：HyperOS 4 的桌面自己重画小组件，
 * 每次发过去的位图会停在旧电量上，setImageLevel 不在它的白名单里、直接被丢掉。
 * 弧从 12 点顺时针，圆头，粗细和底环 widget_ring_track 一致（边长的 1/11）
 */
abstract class WidgetArcsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val res = outputDir.get().asFile.apply { deleteRecursively() }
        val drawable = File(res, "drawable").apply { mkdirs() }
        val values = File(res, "values").apply { mkdirs() }
        val r = 21.82
        fun n(v: Double) = String.format(Locale.ROOT, "%.2f", v)
        for (level in 1..100) {
            val path = if (level == 100) {
                "M24,2.18 A$r,$r 0 1,1 24,45.82 A$r,$r 0 1,1 24,2.18 Z"
            } else {
                val a = Math.toRadians(3.6 * level)
                val large = if (3.6 * level > 180) 1 else 0
                "M24,2.18 A$r,$r 0 $large,1 ${n(24 + r * Math.sin(a))},${n(24 - r * Math.cos(a))}"
            }
            File(drawable, "widget_arc_$level.xml").writeText(
                """
                <vector xmlns:android="http://schemas.android.com/apk/res/android"
                    android:width="48dp" android:height="48dp"
                    android:viewportWidth="48" android:viewportHeight="48">
                    <path android:strokeColor="@color/widget_on" android:strokeWidth="4.36" android:strokeLineCap="round"
                        android:fillColor="#00000000" android:pathData="$path" />
                </vector>
                """.trimIndent() + "\n",
            )
        }
        File(values, "widget_arcs.xml").writeText(
            (1..100).joinToString("\n", "<resources>\n    <array name=\"widget_arcs\">\n", "\n    </array>\n</resources>\n") {
                "        <item>@drawable/widget_arc_$it</item>"
            },
        )
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<WidgetArcsTask>("generate${variant.name.replaceFirstChar { it.uppercase() }}WidgetArcs")
        variant.sources.res?.addGeneratedSourceDirectory(task, WidgetArcsTask::outputDir)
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
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
