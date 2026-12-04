plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    lint { disable.add("ExpiredTargetSdkVersion") }
    namespace = "ru.ecuev.cityrayfloatingclock"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.ecuev.cityrayfloatingclock"
        minSdk = 23
        targetSdk = 28
        versionCode = 45
        versionName = "1.2.7"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies { testImplementation("junit:junit:4.13.2") }
