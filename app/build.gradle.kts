plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// 只给正式包注入公开的客户端 AppKey。未配置时完全不打包第三方 SDK。
val pushKey = providers.environmentVariable("JPUSH_APP_KEY").orNull?.trim().orEmpty()
require(pushKey.isEmpty() || pushKey.matches(Regex("[0-9a-fA-F]{24}"))) {
    "JPUSH_APP_KEY 格式不正确，请检查极光应用配置"
}

android {
    namespace = "io.github.wordbar"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.wordbar"
        minSdk = 26
        targetSdk = 35
        // Android 使用递增的版本码判断升级，界面和发布标签共用版本名。
        versionCode = 11
        versionName = "v1.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 本机和发布工作流都通过环境变量提供签名配置。未配置时只生成未签名的 Release 包。
    val releaseStore = providers.environmentVariable("WORDBAR_KEYSTORE").orNull
    if (!releaseStore.isNullOrBlank()) {
        signingConfigs.create("production") {
            storeFile = rootProject.file(releaseStore)
            storePassword = providers.environmentVariable("WORDBAR_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("WORDBAR_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("WORDBAR_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            if (pushKey.isNotEmpty()) {
                manifestPlaceholders["JPUSH_APPKEY"] = pushKey
                manifestPlaceholders["JPUSH_CHANNEL"] = "github"
                manifestPlaceholders["JPUSH_PKGNAME"] = "io.github.wordbar"
            }
            if (!releaseStore.isNullOrBlank()) signingConfig = signingConfigs.getByName("production")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    sourceSets {
        getByName("debug").java.srcDir("src/noPush/java")
        getByName("release") {
            if (pushKey.isEmpty()) {
                java.srcDir("src/noPush/java")
            } else {
                java.srcDir("src/jpush/java")
                manifest.srcFile("src/jpush/AndroidManifest.xml")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        encoding = "UTF-8"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    // 保留每个数据库版本的结构快照，用于核对迁移和预装资产版本。
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    if (pushKey.isNotEmpty()) {
        // SDK 的 POM 使用动态版本范围，固定已验证的 JCore 版本。
        releaseImplementation(libs.jiguang.push) {
            exclude(group = "cn.jiguang.sdk", module = "jcore")
        }
        releaseImplementation(libs.jiguang.core)
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    androidTestImplementation(libs.android.test.runner)
    androidTestImplementation(libs.android.test.junit)
    androidTestImplementation(libs.android.test.espresso)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
