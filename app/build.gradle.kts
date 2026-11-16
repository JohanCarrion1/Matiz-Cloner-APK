import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val versionFile = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val appVersion = providers.gradleProperty("appVersion").getOrElse(versionFile.getProperty("versionName"))
require(appVersion.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) { "Use a version like 1.1.1" }
val parts = appVersion.split('.').map { it.toInt() }
require(parts[0] in 1..2100 && parts[1] in 0..999 && parts[2] in 0..999)
val appVersionCode = parts[0] * 1_000_000 + parts[1] * 1_000 + parts[2]

android {
    namespace = "com.apkcloner.app"
    compileSdk = 34
    testBuildType = if (providers.gradleProperty("testRelease").isPresent) "release" else "debug"

    defaultConfig {
        applicationId = "com.apkcloner.app"
        minSdk = 26
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        create("release") {
            // Fixed personal-use certificate already bundled by this private project.
            storeFile = file("src/main/assets/cloner.keystore")
            storePassword = "cloner123"
            keyAlias = "cloner"
            keyPassword = "cloner123"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("io.github.reandroid:ARSCLib:1.4.0")
    implementation("com.android.tools.build:apksig:8.5.2")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

val generateTestFixtures by tasks.registering(Exec::class) {
    inputs.dir("src/test/fixtures")
    inputs.file(rootProject.file("scripts/generate_fixtures.py"))
    outputs.dir(layout.buildDirectory.dir("generated/fixtures"))
    commandLine("python3", rootProject.file("scripts/generate_fixtures.py"),
        android.sdkDirectory, file("src/test/fixtures"), layout.buildDirectory.dir("generated/fixtures").get().asFile)
}
tasks.withType<Test>().configureEach { dependsOn(generateTestFixtures) }
