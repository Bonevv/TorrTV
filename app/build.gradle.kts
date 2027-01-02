plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Версията идва от GitHub Actions (-PappVersionName / -PappVersionCode).
val appVersionName: String = providers.gradleProperty("appVersionName").orElse("1.0.0").get()
val appVersionCode: Int = providers.gradleProperty("appVersionCode").orElse("1").get().toInt()

android {
    namespace = "app.torrtv"
    compileSdk = 35

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            // Robolectric downloads Android itself while the tests run, by default from Maven Central. Maven Central
            // turns busy shared machines such as GitHub's away with "429 Too Many Requests", which failed the whole
            // build, so it downloads from Google's copy of Maven Central instead.
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }

    defaultConfig {
        applicationId = "app.torrtv"
        minSdk = 24
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName

        // Само ARM - това са практически всички ТВ боксове и стикове.
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }

        // Само български и английски текстове от библиотеките (останалите езици само правят файла по-голям).
        resourceConfigurations += listOf("bg", "en")

        // Откъде приложението проверява за нови версии (GitHub Releases).
        buildConfigField("String", "UPDATE_REPO", "\"Bonevv/TorrTV\"")
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("KEYSTORE_PATH")
            if (!ks.isNullOrBlank()) {
                require(File(ks).isFile) { "KEYSTORE_PATH не сочи към файл за подписване" }
                for (name in listOf("KEYSTORE_PASSWORD", "KEY_ALIAS", "KEY_PASSWORD")) {
                    require(!System.getenv(name).isNullOrBlank()) { "Липсва $name за release подписване" }
                }
                storeFile = File(ks)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 маха неизползвания код и оптимизира останалия: по-плавни екрани и по-малък APK.
            // proguard-rules.pro пази торент двигателя (вика Java частите по име от C++).
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val rel = signingConfigs.getByName("release")
            // Локално може unsigned release; публикуваните издания винаги изискват постоянния release ключ.
            signingConfig = if (rel.storeFile != null) rel else null
        }
        debug {
            // Тестовият APK е отделно приложение („TorrTV тест“): инсталира се до истинското, без да се бие с подписа
            // му и без да трие неговите „Любими“ и „Продължи гледане“.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/META-INF/INDEX.LIST")
        // Торент двигателят (за двата вида процесори) се пази компресиран: APK-то е наполовина (по-бързо сваляне
        // и обновяване), а при инсталиране Android разархивира само този за устройството. Работата не се променя.
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    // Focus/key tests use Robolectric's legacy renderer; no native graphics distribution is needed.
    testImplementation("org.robolectric:robolectric:4.14.1") {
        exclude(group = "org.robolectric", module = "nativeruntime-dist-compat")
    }
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Картинки (с ограничен кеш в паметта)
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Мрежа и парсване
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.18.1")
    implementation("com.github.junrar:junrar:7.5.5")

    // Плеър
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // Торент двигател (2.1.0-39 изисква Android 9+, 38 върви от Android 7)
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-38")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-38")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-38")
}
