// Resonance Studio – Android app module. Developer: Yogesh (github.com/dragon-729)
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Values injected by CI (GitHub Actions) – safe defaults for local builds.
val appVersionCode = (System.getenv("VERSION_CODE") ?: "1").toIntOrNull() ?: 1
val appVersionName = System.getenv("VERSION_NAME") ?: "1.0.0"
val apiBaseUrl = System.getenv("API_BASE_URL")?.takeIf { it.isNotBlank() }
    ?: (project.findProperty("API_BASE_URL") as String?)
    ?: "https://resonance-api-prod.onrender.com"

// Release signing: only when the keystore (decoded from ANDROID_KEYSTORE_BASE64 by the workflow) is present.
val keystorePath: String? = System.getenv("ANDROID_KEYSTORE_PATH")
val hasSigning = !keystorePath.isNullOrBlank() && file(keystorePath).exists() &&
    !System.getenv("ANDROID_KEYSTORE_PASSWORD").isNullOrBlank() &&
    !System.getenv("ANDROID_KEY_ALIAS").isNullOrBlank() &&
    !System.getenv("ANDROID_KEY_PASSWORD").isNullOrBlank()

android {
    namespace = "com.dragon729.resonance"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dragon729.resonance"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        buildConfigField("String", "APP_VERSION", "\"$appVersionName\"")
        buildConfigField("int", "APP_VERSION_CODE", "$appVersionCode")
        buildConfigField("String", "DEVELOPER", "\"Yogesh\"")
        buildConfigField("String", "GITHUB_USER", "\"dragon-729\"")
    }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // R8 is left off on purpose: the app has no reflection-heavy code and the payment SDK
            // ships its own rules, but an un-testable shrinker pass is not worth the risk.
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Razorpay Standard Checkout (native SDK). The secret key never ships in the app.
    implementation("com.razorpay:checkout:1.6.40")
    testImplementation("junit:junit:4.13.2")
}
