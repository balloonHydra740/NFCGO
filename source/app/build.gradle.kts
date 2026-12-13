import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 签名信息不写进源码：本地 keystore.properties 存在才启用 release 签名，
// 公开仓库里没有该文件时会自动退回 debug 签名，保证任何人都能构建。
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}
val releaseStoreFile = keystoreProps.getProperty("storeFile")?.let { rootProject.file(it) }
val hasReleaseKey = releaseStoreFile != null && releaseStoreFile.exists()

android {
    namespace = "com.nfcgo.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "balloonHydra740.nfcgo.android.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 11
        versionName = "1.2"
        // 只保留中/英资源：AndroidX / Compose 默认带 80+ 种语言的字符串，
        // 全部打进 resources.arsc。应用本身只有中英双语，限制后 arsc 明显变小。
        resourceConfigurations += listOf("zh", "zh-rCN", "en", "en-rUS")
    }

    signingConfigs {
        create("release") {
            if (hasReleaseKey && releaseStoreFile != null) {
                storeFile = releaseStoreFile
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 开启 R8 + 资源裁剪：material-icons-extended 体积很大，
            // 不混淆的话没引用的图标会整包打进来（实测 13MB）。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (hasReleaseKey) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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

dependencies {
    implementation(files("libs/zxing-core-3.5.3.jar"))
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.compose.ui:ui:1.11.4")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
}
