plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nas.remotefilestv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.nas.remotefilestv"
        // v1.2.0：一路兼容到 Android 4.4.2（API 19）。
        // 降到 19 需要同时做三件事，缺一不可：
        //   1) multidex（API 19 没有原生多 dex，6 个 dex 必须 MultiDex.install）
        //   2) OkHttp 4.x 官方最低要求 API 21 → 降回 3.12.13（最后一个支持 4.x 的分支）
        //   3) Theme.Material 是 API 21 才有 → 19 上用 Theme.Holo，v21 再覆盖回 Material
        minSdk = 19
        // 目标版本压到 30：老盒子上少踩分区存储、包可见性这些坑
        targetSdk = 30
        versionCode = 14
        versionName = "1.2.1"
        multiDexEnabled = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
            excludes += "META-INF/INDEX.LIST"
            excludes += "META-INF/LICENSE*"
            excludes += "META-INF/NOTICE*"
            excludes += "META-INF/*.SF"
            excludes += "META-INF/*.DSA"
            excludes += "META-INF/*.RSA"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.recyclerview:recyclerview:1.2.1")

    // SMB 2/3 客户端
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    implementation("org.slf4j:slf4j-api:1.7.36")
    implementation("org.slf4j:slf4j-nop:1.7.36")

    // WebDAV 走 HTTP。
    // v1.2.0：OkHttp 4.x 官方最低要求 API 21，且依赖的 okio 3.x 里用了 java.nio.file（API 26+）。
    // 为了让 Android 4.4.2（API 19）能跑，降回 3.12.13 —— 官方最后一个支持 Android 4.x 的分支。
    // 代码里 4.x 专有的 toRequestBody / toMediaTypeOrNull / asRequestBody 扩展已改写为 3.x 的静态方法。
    implementation("com.squareup.okhttp3:okhttp:3.12.13")

    // v1.2.0：minSdk 19 时 AGP 会自动加 multidex，这里显式声明以便 MultiDex.install()
    implementation("androidx.multidex:multidex:2.0.0")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
}
