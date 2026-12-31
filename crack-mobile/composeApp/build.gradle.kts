import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.application")
}

// Private staging is opt-in. Ordinary debug, iOS and release builds need no staging identity.
val privateStage = providers.gradleProperty("crackPrivateStage").orNull == "true"
val stageState = rootProject.file("../crack-staging/.state")

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    jvm("desktop") { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    if (System.getProperty("os.name").startsWith("Mac")) {
        listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach {
            it.binaries.framework {
                baseName = "CrackKit"
                isStatic = true
                binaryOption("bundleId", "app.crack.kit")
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation(project(":domain"))
            implementation(project(":data"))
            implementation(project(":presentation"))
            implementation(libs.koin)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.ktor.mock)
            implementation(libs.serialization.json)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
        }
        val androidUnitTest by getting {
            dependencies {
                implementation(libs.robolectric)
                implementation(libs.compose.ui.test)
            }
        }
        if (privateStage) {
            androidUnitTest.kotlin.srcDir("src/privateHostTest/kotlin")
            val androidInstrumentedTest by getting {
                kotlin.srcDir("src/privateDeviceTest/kotlin")
                dependencies {
                    implementation(libs.android.test.runner)
                    implementation(libs.android.test.junit)
                    implementation(libs.compose.ui.test)
                }
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.coroutines.swing)
            }
        }
    }
}

android {
    namespace = "app.crack"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.crack.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.5.0"
    }
    buildFeatures { buildConfig = true }
    testOptions.unitTests.isIncludeAndroidResources = true
    if (privateStage) {
        val stageResources = stageState.resolve("res")
        val certificate = stageResources.resolve("raw/crack_stage_ca.pem")
        require(certificate.isFile && stageResources.walk().filter { it.isFile }.toList() == listOf(certificate)
            && certificate.readText().trim().matches(Regex("-----BEGIN CERTIFICATE-----[A-Za-z0-9+/=\\s]+-----END CERTIFICATE-----"))) {
            "Initialize the sibling crack-staging project before building private staging."
        }
        signingConfigs.create("staging") {
            storeFile = stageState.resolve("staging.p12")
            storePassword = stageState.resolve("signing.pass").readText().trim()
            keyAlias = "crack-stage"
            keyPassword = storePassword
        }
        testBuildType = "staging"
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        getByName("debug") {
            val url = providers.gradleProperty("crackDebugOrigin").orElse("http://127.0.0.1:8000").get()
            buildConfigField("String", "ORIGIN", "\"$url\"")
        }
        getByName("release") {
            val url = providers.gradleProperty("crackOrigin").orElse("https://api.crack.invalid").get()
            require(url.startsWith("https://")) { "Release builds require an HTTPS origin" }
            buildConfigField("String", "ORIGIN", "\"$url\"")
        }
        if (privateStage) {
            create("staging") {
                initWith(getByName("release"))
                applicationIdSuffix = ".staging"
                versionNameSuffix = "-stage.7"
                isDebuggable = false
                signingConfig = signingConfigs.getByName("staging")
                matchingFallbacks += "release"
                buildConfigField("String", "ORIGIN", "\"https://127.0.0.1:18443\"")
            }
        }
    }
    if (privateStage) sourceSets.getByName("staging").res.srcDir(stageState.resolve("res"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging.resources.excludes += setOf("META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/INDEX.LIST")
}

if (privateStage) {
    tasks.withType<Test>().configureEach {
        if (name == "desktopTest" || name == "testStagingUnitTest") {
            inputs.file(stageState.resolve("trust.p12"))
            systemProperty("javax.net.ssl.trustStore", stageState.resolve("trust.p12").absolutePath)
            systemProperty("javax.net.ssl.trustStorePassword", "changeit")
        }
    }
}

compose.resources { packageOfResClass = "app.crack.art" }
compose.desktop { application { mainClass = "app.crack.DesktopKt" } }
