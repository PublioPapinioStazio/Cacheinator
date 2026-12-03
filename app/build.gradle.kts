plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.ppstazio.cacheinator"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "org.ppstazio.cacheinator"
        minSdk = 36
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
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
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    // Dichiarata esplicitamente: arriverebbe anche da material, ma in una versione non scelta
    // da noi e priva delle API di posizione usate dall'adapter della lista.
    implementation(libs.recyclerview)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}