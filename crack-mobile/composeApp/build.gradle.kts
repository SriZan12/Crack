import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform") version "2.1.21"
    kotlin("plugin.serialization") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("org.jetbrains.compose") version "1.8.2"
    id("com.android.application") version "8.7.3"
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
        val ktor = "3.1.3"
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
            implementation("io.ktor:ktor-client-core:$ktor")
            implementation("io.ktor:ktor-client-websockets:$ktor")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
            implementation("io.ktor:ktor-client-mock:$ktor")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.10.1")
            implementation("io.ktor:ktor-client-okhttp:$ktor")
        }
        val androidUnitTest by getting {
            dependencies {
                implementation("org.robolectric:robolectric:4.14.1")
                implementation("androidx.compose.ui:ui-test-junit4:1.8.2")
            }
        }
        if (privateStage) {
            androidUnitTest.kotlin.srcDir("src/privateHostTest/kotlin")
            val androidInstrumentedTest by getting {
                kotlin.srcDir("src/privateDeviceTest/kotlin")
                dependencies {
                    implementation("androidx.test:runner:1.5.0")
                    implementation("androidx.test.ext:junit:1.1.5")
                    implementation("androidx.compose.ui:ui-test-junit4:1.8.2")
                }
            }
        }
        val desktopMain by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
                implementation("io.ktor:ktor-client-okhttp:$ktor")
            }
        }
        if (System.getProperty("os.name").startsWith("Mac")) iosMain.dependencies {
            implementation("io.ktor:ktor-client-darwin:$ktor")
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
