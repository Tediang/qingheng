import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releasePropertiesFile = rootProject.file("keystore.properties")
val releaseProperties = Properties().apply {
    if (releasePropertiesFile.isFile) {
        releasePropertiesFile.inputStream().use(::load)
    }
}
val ciKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_PATH").orNull
val releaseKeystorePath = ciKeystorePath ?: releaseProperties.getProperty("storeFile")

fun releaseSigningValue(property: String, environment: String): String {
    val value = if (ciKeystorePath == null) {
        releaseProperties.getProperty(property)
    } else {
        providers.environmentVariable(environment).orNull
    }
    require(!value.isNullOrBlank()) {
        if (ciKeystorePath == null) "Missing $property in keystore.properties" else "Missing $environment"
    }
    return value
}

android {
    namespace = "cn.qingheng.local"
    compileSdk = 35
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "cn.qingheng.local"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.1.8"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }

    if (releaseKeystorePath != null || releasePropertiesFile.isFile) {
        val releaseSigning = signingConfigs.create("release") {
            storeFile = rootProject.file(releaseSigningValue("storeFile", "ANDROID_KEYSTORE_PATH"))
            storePassword = releaseSigningValue("storePassword", "ANDROID_KEYSTORE_PASSWORD")
            keyAlias = releaseSigningValue("keyAlias", "ANDROID_KEY_ALIAS")
            keyPassword = releaseSigningValue("keyPassword", "ANDROID_KEY_PASSWORD")
        }
        buildTypes.named("release") { signingConfig = releaseSigning }
    }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.collection:collection:1.4.4")
}
