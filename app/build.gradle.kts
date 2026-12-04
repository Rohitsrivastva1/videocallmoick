import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun prop(key: String, default: String): String =
    localProperties.getProperty(key)?.takeIf { it.isNotBlank() } ?: default

val apiUrl = prop("API_URL", "https://example.com/")

android {
    namespace = "com.nexusapps.videocallmoick"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.nexusapps.videocallmoick"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "2.0.32"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val appVersionId = prop("APP_VERSION_ID", "2.0.32")
        val passwordSalt = prop("PASSWORD_SALT", "CHANGE_ME")
        val trustAll = prop("TRUST_ALL_CERTS", "true")

        buildConfigField("String", "API_URL", "\"$apiUrl\"")
        buildConfigField("String", "APP_ID", "\"1001\"")
        buildConfigField("String", "APP_VERSION_ID", "\"$appVersionId\"")
        buildConfigField("String", "PASSWORD_SALT", "\"$passwordSalt\"")
        buildConfigField("boolean", "TRUST_ALL_CERTS", trustAll)
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.gson)

    implementation(libs.socket.io.client) {
        exclude(group = "org.json", module = "json")
    }

    implementation(libs.mediasoup.client)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.recyclerview)
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
