import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Ключ подписи release-сборки лежит в корне проекта в keystore.properties
// (файл не коммитится). Если его нет или в нём не хватает полей, сборка не
// падает: release просто остаётся неподписанным (app-release-unsigned.apk).
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val keystoreReady = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !keystoreProperties.getProperty(it).isNullOrBlank() }

android {
    namespace = "com.example.emptykeyboard"
    compileSdk = 34
    buildToolsVersion = "35.0.1"

    defaultConfig {
        applicationId = "com.example.emptykeyboard"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.4"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Только ARM: библиотеки перевода и TFLite весят десятки мегабайт,
        // а x86-варианты нужны лишь эмуляторам. В AAB они всё равно
        // разъезжаются по устройствам, но в APK остаются только эти два.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        // Подпись release: RSA-ключ из release.jks, пароли — из
        // keystore.properties. Без этого файла config остаётся пустым и
        // никогда не применяется, чтобы сборка не падала.
        if (keystoreReady) {
            create("release") {
                val storePath = keystoreProperties.getProperty("storeFile")
                storeFile = File(storePath).let {
                    if (it.isAbsolute) it else rootProject.file(storePath)
                }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Подпись есть только если найден keystore.properties, иначе
            // сборка идёт без подписи.
            if (keystoreReady) {
                signingConfig = signingConfigs.getByName("release")
            }
            // R8: код ужимается и переписывается, неиспользуемые ресурсы
            // выбрасываются. Отладочные Log.d и Log.v вырезаются правилом
            // в proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            // Отладку гоняем и на эмуляторе: он x86_64, а release-фильтр
            // оставляет только ARM. На пакет release это не влияет.
            ndk {
                abiFilters += "x86_64"
            }
        }
        // P7: вариант только для Macrobenchmark. Повторяет release (R8,
        // без отладки), но собирается под x86_64 эмулятора и подписывается
        // отладочным ключом. В APK/AAB приложения не попадает.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
            ndk {
                abiFilters.clear()
                abiFilters += "x86_64"
            }
        }
    }

    sourceSets {
        // Активность полей ввода для замеров лежит в debug-исходниках;
        // benchmark-вариант использует её, не дублируя код.
        getByName("benchmark") {
            java.srcDir("src/debug/java")
        }
    }

    // Android App Bundle: каждое устройство получает только свою архитектуру,
    // свой язык и свои плотности экрана.
    bundle {
        abi {
            enableSplit = true
        }
        language {
            enableSplit = true
        }
        density {
            enableSplit = true
        }
    }

    packaging {
        resources {
            // Служебные файлы библиотек: в приложении они не нужны.
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE",
                "/META-INF/LICENSE.txt",
                "/META-INF/NOTICE",
                "/META-INF/NOTICE.txt",
                "/META-INF/*.kotlin_module",
                "/META-INF/*.version",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json"
            )
        }
        jniLibs {
            // Нативные библиотеки сжимаются: пакет заметно меньше, а на
            // устройстве они распаковываются при установке.
            useLegacyPackaging = true
        }
    }

    androidResources {
        // Словари и модели уже сжаты brotli (tools/compress_assets.py),
        // второй раз их жать бессмысленно.
        noCompress += "br"
    }

    buildFeatures {
        // BuildConfig в коде не используется — генерировать его незачем.
        buildConfig = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Юнит-тесты на JVM: android-классы (Log, Context) в них недоступны,
    // поэтому вызовы возвращают пустые значения, а не падают.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Профили установки: без этой библиотеки Macrobenchmark не может
    // установить Baseline Profile в benchmark-вариант, а на устройстве
    // профиль не применяется после обновления приложения.
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    // Перевод на устройстве: модели языков качаются приложением, клавиатура
    // работает только с уже скачанными.
    implementation("com.google.mlkit:translate:17.0.3")
    // Палитра из картинки обоев: по ней собирается тема «под цвет обоев».
    implementation("androidx.palette:palette-ktx:1.0.0")
    // Нейросетевые подсказки: TensorFlow Lite для переранжирования кандидатов
    // n-граммной модели. 2.16.1 — последний настоящий AAR org.tensorflow на
    // Maven Central (позже идут заглушки с переадресацией на LiteRT); файл
    // модели в assets не обязателен — без него клавиатура работает на n-граммах.
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    // Распаковка сжатых словарей и моделей: чистый Java-декодер brotli.
    implementation("org.brotli:dec:0.1.2")
    // Юнит-тесты: контраст текста и фона в темах считается на JVM.
    testImplementation("junit:junit:4.13.2")

    // Инструментальные тесты IME (P5): AndroidJUnitRunner + UiAutomator.
    // UiAutomator нужен для окна IME (оно вне процесса приложения, Espresso не видит).
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
