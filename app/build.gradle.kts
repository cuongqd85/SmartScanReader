import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun readSigningProperty(name: String): String? {
    return System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(name)?.takeIf { it.isNotBlank() }
}

val releaseStoreFilePath = readSigningProperty("SMARTSCAN_RELEASE_STORE_FILE")
val releaseStorePassword = readSigningProperty("SMARTSCAN_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = readSigningProperty("SMARTSCAN_RELEASE_KEY_ALIAS")
val releaseKeyPassword = readSigningProperty("SMARTSCAN_RELEASE_KEY_PASSWORD")

val releaseStoreFile = releaseStoreFilePath?.let { rawPath ->
    val direct = File(rawPath)
    if (direct.isAbsolute) direct else rootProject.file(rawPath)
}?.takeIf { it.exists() && it.isFile }

val hasReleaseSigning = releaseStoreFile != null &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

val gdriveOAuthClientId = readSigningProperty("SMARTSCAN_GDRIVE_CLIENT_ID").orEmpty()
val onedriveOAuthClientId = readSigningProperty("SMARTSCAN_ONEDRIVE_CLIENT_ID").orEmpty()
val dropboxOAuthClientId = readSigningProperty("SMARTSCAN_DROPBOX_CLIENT_ID").orEmpty()

val buildTimeLabel: String = ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh"))
    .format(DateTimeFormatter.ofPattern("HH'h'mm, dd/MM/yy", Locale.ENGLISH))

android {
    namespace = "com.smartscan.reader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.smartscan.reader"
        minSdk = 26
        targetSdk = 36
        versionCode = 23
        versionName = "2.8.0"

        buildConfigField("String", "BUILD_TIME_LABEL", "\"$buildTimeLabel\"")
        buildConfigField("String", "GDRIVE_OAUTH_CLIENT_ID", "\"${gdriveOAuthClientId.replace("\"", "\\\"")}\"")
        buildConfigField("String", "ONEDRIVE_OAUTH_CLIENT_ID", "\"${onedriveOAuthClientId.replace("\"", "\\\"")}\"")
        buildConfigField("String", "DROPBOX_OAUTH_CLIENT_ID", "\"${dropboxOAuthClientId.replace("\"", "\\\"")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("Boolean", "HAS_OFFLINE_TRANSLATE", "false")
            buildConfigField("String", "APP_EDITION", "\"standard\"")
        }
        create("full") {
            dimension = "edition"
            buildConfigField("Boolean", "HAS_OFFLINE_TRANSLATE", "true")
            buildConfigField("String", "APP_EDITION", "\"full\"")
        }
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        compose = true
        buildConfig = true
    }

    @Suppress("UnstableApiUsage")
    androidResources {
        localeFilters += listOf("vi", "en")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.generateKotlin", "true")
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.biometric)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.mlkit.document.scanner)
    implementation(libs.mlkit.text.recognition)
    add("fullImplementation", libs.mlkit.translate)

    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
}
