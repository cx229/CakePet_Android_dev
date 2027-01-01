plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.cx.cakepet"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.cx.cakepet"
        minSdk = 29
        targetSdk = 37
        versionCode = System.getenv("CAKEPET_CI_VERSION_CODE")?.toIntOrNull() ?: 126934 // CI time-based, monotonic per minute
        versionName = System.getenv("CAKEPET_CI_VERSION_NAME") ?: "v1.26.11.08.13.49" // CI assigns actual build time (UTC+8)

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Development-only key. Intentionally shareable because debug builds use a
    // distinct package ID; never use this key for the official release application.
    signingConfigs {
        getByName("debug") {
            storeFile = file("signing/cakepet-shared-debug.jks")
            storePassword = "android"
            keyAlias = "cakepet-debug"
            keyPassword = "android"
        }
    }

    // Keep the connected debug test APK universal, ship one native engine per dev APK.
    if (gradle.startParameter.taskNames.any { it.contains("assembleDev", ignoreCase = true) }) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "x86_64")
                isUniversalApk = false
            }
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-gt"
            signingConfig = signingConfigs.getByName("debug")
        }
        create("dev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
            isDebuggable = false
            optimization { enable = true }
        }
        release {
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlin {
        jvmToolchain(11)
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.material)
    implementation(libs.kotlin.stdlib)
    implementation(libs.datastore.preferences)
    implementation(libs.recyclerview)
    implementation(libs.zip4j)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}

// Keep the classic pack in source for standalone distribution and frame-player tests.
val runtimeAssets = layout.buildDirectory.dir("cakepetAssets/runtime")
val frameTestAssets = layout.buildDirectory.dir("cakepetAssets/frameTests")
val prepareCakePetAssets by tasks.registering(Sync::class) {
    from("src/main/assets") { exclude("白酥/**") }
    // Wind is shared by all skeletal roles. Do not copy the classic pack or its manifest.
    from("src/main/assets/白酥/风滚草") {
        include((1..6).map { "roll-$it.png" })
        into("rig-effects/wind")
    }
    into(runtimeAssets)
}
val prepareFrameTestAssets by tasks.registering(Sync::class) {
    from("src/main/assets") { include("白酥/**") }
    into(frameTestAssets)
}
android.sourceSets.getByName("main").assets.setSrcDirs(listOf(runtimeAssets.get().asFile))
android.sourceSets.getByName("androidTest").assets.srcDir(frameTestAssets.get().asFile)
tasks.named("preBuild") { dependsOn(prepareCakePetAssets) }
tasks.matching { it.name.endsWith("AndroidTestAssets") }.configureEach { dependsOn(prepareFrameTestAssets) }

// Produce the JNI libraries before AGP snapshots its jniLibs inputs.
val compileCakeRig by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    inputs.files(rootProject.fileTree("rig") {
        include("*.cs", "*.csproj", "build.sh")
    })
    inputs.file("src/main/assets/CatTemplates.json")
    outputs.dir(layout.buildDirectory.dir("rig"))
    commandLine("bash", "rig/build.sh")
}
android.sourceSets.getByName("main").jniLibs.srcDir(layout.buildDirectory.dir("rig").get().asFile)
tasks.named("preBuild") { dependsOn(compileCakeRig) }
