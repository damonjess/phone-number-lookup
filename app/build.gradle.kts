import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("com.chaquo.python")
}

android {
    namespace = "com.example.phone_number_lookup"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Real application id: the old com.example.* id cannot be published on Google Play.
        applicationId = "com.damonjess.phonenumberlookup"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Secrets are injected in the debug build type only (see buildTypes below).
        // Release builds get empty values so a shipped APK can never contain the
        // OAuth client secret, refresh token or People API token.
        buildConfigField("String", "GEMINI_API_KEY", "\"\"")
        buildConfigField("String", "GOOGLE_PEOPLE_TOKEN", "\"\"")
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"\"")
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"\"")
        buildConfigField("String", "GOOGLE_REFRESH_TOKEN", "\"\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        val keystorePropertiesFile = rootProject.file("keystore.properties")
        if (keystorePropertiesFile.exists()) {
            val keystoreProperties = Properties()
            keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            // Local-only credentials: read from the untracked secrets.properties and baked
            // into debug builds only, never into a release APK.
            val secretsFile = rootProject.file("secrets.properties")
            val secrets = Properties()
            if (secretsFile.exists()) {
                secretsFile.inputStream().use { stream ->
                    secrets.load(stream)
                }
            }
            if (secrets.isNotEmpty()) {
                logger.warn("WARNING: debug builds embed credentials from secrets.properties. Do not share debug APKs.")
            }
            buildConfigField("String", "GEMINI_API_KEY", "\"${secrets.getProperty("GEMINI_API_KEY") ?: ""}\"")
            buildConfigField("String", "GOOGLE_PEOPLE_TOKEN", "\"${secrets.getProperty("GOOGLE_PEOPLE_TOKEN") ?: ""}\"")
            buildConfigField("String", "GOOGLE_CLIENT_ID", "\"${secrets.getProperty("GOOGLE_CLIENT_ID") ?: ""}\"")
            buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"${secrets.getProperty("GOOGLE_CLIENT_SECRET") ?: ""}\"")
            buildConfigField("String", "GOOGLE_REFRESH_TOKEN", "\"${secrets.getProperty("GOOGLE_REFRESH_TOKEN") ?: ""}\"")
        }
        release {
            // Release signing comes from an untracked keystore.properties in the project root:
            //   storeFile=release.jks  storePassword=...  keyAlias=...  keyPassword=...
            // Without that file the release APK is left unsigned.
            signingConfig = signingConfigs.findByName("release")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        val pythonProp = project.findProperty("buildPython") as? String
        if (!pythonProp.isNullOrBlank()) {
            buildPython(pythonProp)
        } else if (System.getProperty("os.name").lowercase().contains("win")) {
            buildPython("py", "-3.12")
        } else {
            buildPython("python3.12")
        }
        pip {
            install("requests")
            install("certifi")
            install("colorama")
            install("PySocks")
            install("aiohttp")
            install("requests-futures")
            install("rich")
            install("chardet")
            install("tomli")
            install("httpx")
            install("trio")
            install("beautifulsoup4")
            install("termcolor")
            install("tqdm")
        }
    }
}

dependencies {
    implementation(libs.libphonenumber)
    implementation(libs.okhttp)
    implementation(libs.okhttp.brotli)

    // Chromium network stack: bundled native TLS, HTTP/2, HTTP/3/QUIC and Brotli.
    // Pinned to 500.0.2; 500.1.0 is avoided because of its R8 release-build regression.
    implementation("org.chromium.net:cronet-bundled:500.0.2")

    // Bridges OkHttp requests through Cronet. Exclude its transitive Cronet 500.1.0
    // so the bundled 500.0.2 pin above is the only implementation on the classpath.
    implementation("com.google.net.cronet:cronet-okhttp:0.1.2") {
        exclude(group = "org.chromium.net", module = "cronet")
    }

    // Chrome Custom Tabs for opening sites that still refuse automated probes.
    implementation("androidx.browser:browser:1.10.0")

    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
