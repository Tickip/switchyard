plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release script builds the original, unflavoured GitHub APK. Opt into the
// separate F-Droid source set without changing that default task or output path.
val fdroidBuild = providers.gradleProperty("fdroid").orNull == "true"

android {
    namespace = "com.tickip.switchyard"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tickip.switchyard"
        // Android 10: the first with the Downloads collection the app saves files to.
        minSdk = 29
        // 34: keeps the classic (non edge-to-edge) window.
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The one place the version lives; the app reads it from BuildConfig.
        versionCode = 7
        versionName = "0.4.2"
        buildConfigField("boolean", "STORE_BUILD", fdroidBuild.toString())
    }

    buildFeatures {
        buildConfig = true
    }

    if (fdroidBuild) {
        flavorDimensions += "distribution"
        productFlavors {
            create("fdroid") {
                dimension = "distribution"
            }
        }
    } else {
        sourceSets {
            getByName("main").java.srcDir("src/github/java")
            getByName("main").res.srcDir("src/github/res")
            getByName("debug").manifest.srcFile("src/github/AndroidManifest.xml")
            getByName("release").manifest.srcFile("src/github/AndroidManifest.xml")
            getByName("test").java.srcDir("src/githubTest/java")
        }
    }

    // Release signing comes from the environment (tools/release.sh, or GitHub secrets) and is
    // never stored in the repository. Without it, builds use the Android debug key.
    val keystorePath = if (fdroidBuild) null else System.getenv("SWITCHYARD_KEYSTORE")
    val keystorePassword = if (fdroidBuild) null else System.getenv("SWITCHYARD_KEYSTORE_PASSWORD")
    val hasReleaseKey = !keystorePath.isNullOrEmpty() && !keystorePassword.isNullOrEmpty()

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                storeType = "PKCS12"
                keyAlias = "switchyard"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        // Debug only: exercise expansion and RTL without shipping fake locales.
        getByName("debug") { isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = false
            // F-Droid builds its own unsigned release; its packager supplies signing.
            signingConfig = if (fdroidBuild) null else if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // FileProvider, for handing a downloaded update to Android's installer.
    if (!fdroidBuild) implementation("androidx.core:core:1.1.0")
    // Separate storage per site (WebView profiles).
    implementation("androidx.webkit:webkit:1.14.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    testImplementation("junit:junit:4.13.2")
    // Android's own JSON classes are empty stubs in JVM tests; this is the same API.
    testImplementation("org.json:json:20240303")
}
