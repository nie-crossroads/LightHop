plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.lighthop.testapp"
    compileSdk = 34
    buildToolsVersion = "34.0.0"

    defaultConfig {
        val isolated = providers.gradleProperty("isolatedP5").orNull == "true"
        val receiver = if (isolated) "com.lighthop.app.p5check" else "com.lighthop.app"
        buildConfigField("String", "RESULT_PACKAGE", "\"$receiver\"")
        applicationId = "com.lighthop.testapp"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
