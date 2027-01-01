import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.equiliser.dsp"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.equiliser.dsp"
        minSdk = 28
        targetSdk = 36
        versionCode = 22
        versionName = "1.1.9"

        vectorDrawables {
            useSupportLibrary = true
        }

        buildConfigField("boolean", "CORE_DSP_V2_DEFAULT_ENABLED", "false")
    }

    val androidSdkRoot = System.getenv("ANDROID_SDK_ROOT") ?: System.getenv("ANDROID_HOME")
    val hasNdkToolchain = androidSdkRoot != null &&
        File(androidSdkRoot, "ndk").listFiles()?.any { it.isDirectory } == true &&
        File(androidSdkRoot, "cmake").listFiles()?.any { it.isDirectory } == true
    val enableCoreDspNdk = (project.findProperty("ENABLE_CORE_DSP_NDK") as? String)
        ?.equals("true", ignoreCase = true) == true ||
        System.getenv("ENABLE_CORE_DSP_NDK")?.equals("true", ignoreCase = true) == true
    if (enableCoreDspNdk && hasNdkToolchain) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
        }
    }

    val keystorePropsFile = rootProject.file("keystore.properties")
    val keystoreProps = Properties().apply {
        if (keystorePropsFile.isFile) {
            keystorePropsFile.inputStream().use { load(it) }
        }
    }
    val resolveSigningSecret: (Array<String>, Array<String>) -> String? = { envKeys, propKeys ->
        envKeys.firstNotNullOfOrNull { key ->
            System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
                ?: (project.findProperty(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } ?: propKeys.firstNotNullOfOrNull { key ->
            keystoreProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
    val keystorePath = resolveSigningSecret(
        arrayOf("SIGNING_KEYSTORE_PATH", "KEYSTORE_PATH"),
        arrayOf("storeFile", "keystorePath")
    )
    val keystorePassword = resolveSigningSecret(
        arrayOf("SIGNING_KEYSTORE_PASSWORD", "KEYSTORE_PASSWORD"),
        arrayOf("storePassword", "keystorePassword")
    )
    val keyAliasValue = resolveSigningSecret(
        arrayOf("SIGNING_KEY_ALIAS", "KEY_ALIAS"),
        arrayOf("keyAlias")
    )
    val keyPasswordValue = resolveSigningSecret(
        arrayOf("SIGNING_KEY_PASSWORD", "KEY_PASSWORD"),
        arrayOf("keyPassword")
    )
    val keystoreFile = keystorePath?.let { path ->
        val candidate = File(path)
        if (candidate.isAbsolute) candidate else rootProject.file(path)
    }
    val hasCompleteReleaseSigning = keystoreFile != null &&
        keystoreFile.isFile &&
        keystorePassword != null &&
        keyAliasValue != null &&
        keyPasswordValue != null

    val requireReleaseSigning = resolveSigningSecret(
        arrayOf("REQUIRE_RELEASE_SIGNING"),
        emptyArray()
    )?.equals("true", ignoreCase = true) == true
    if (requireReleaseSigning && !hasCompleteReleaseSigning) {
        val missing = mutableListOf<String>()
        if (keystoreFile == null || !keystoreFile.isFile) missing.add("SIGNING_KEYSTORE_PATH / KEYSTORE_PATH (existing file)")
        if (keystorePassword == null) missing.add("SIGNING_KEYSTORE_PASSWORD / KEYSTORE_PASSWORD")
        if (keyAliasValue == null) missing.add("SIGNING_KEY_ALIAS / KEY_ALIAS")
        if (keyPasswordValue == null) missing.add("SIGNING_KEY_PASSWORD / KEY_PASSWORD")
        throw org.gradle.api.GradleException(
            "Release signing credentials are incomplete (${missing.joinToString(", ")}). Set SIGNING_* GitHub Secrets or local gitignored keystore.properties."
        )
    }

    val debugKeystoreFile = rootProject.file("debug.keystore")
    val hasDebugKeystore = debugKeystoreFile.isFile

    signingConfigs {
        if (hasDebugKeystore) {
            create("debugConfig") {
                storeFile = debugKeystoreFile
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        create("release") {
            if (hasCompleteReleaseSigning) {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            signingConfig = if (hasCompleteReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = true
            if (hasDebugKeystore) {
                signingConfig = signingConfigs.getByName("debugConfig")
            }
        }
    }

    applicationVariants.all {
        val ver = versionName ?: "1.1.9"
        val bt = buildType.name
        if (bt != "debug") {
            outputs.all {
                (this as? BaseVariantOutputImpl)?.outputFileName = "Equiliser-Pro-v${ver}-${bt}.apk"
            }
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
        prefab = true
    }

    androidResources {
        noCompress += "tflite"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    doLast {
        val ver = android.defaultConfig.versionName ?: "1.1.9"
        val relApk = layout.buildDirectory.file("outputs/apk/release/Equiliser-Pro-v${ver}-release.apk").get().asFile
        val isSigned = android.signingConfigs.findByName("release")?.storeFile != null
        if (relApk.exists() && isSigned) {
            val signedCopy = File(relApk.parentFile, "Equiliser-Pro-v${ver}-signed.apk")
            relApk.copyTo(signedCopy, overwrite = true)
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.google.gson)
    implementation(libs.google.ai.edge.litert)
    implementation("com.google.android.play:review-ktx:2.0.2")
    implementation("com.google.android.gms:play-services-wearable:18.2.0")
    implementation("androidx.media:media:1.7.0")
    implementation("com.google.oboe:oboe:1.9.3")

    debugImplementation(libs.androidx.ui.tooling)
    testImplementation("junit:junit:4.13.2")
}
