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

val releaseOrigin = providers.gradleProperty("crackOrigin").orElse("")
val validateReleaseOrigin = tasks.register("validateReleaseOrigin") {
    inputs.property("crackOrigin", releaseOrigin)
    doLast {
        val url = releaseOrigin.get()
        require(url.length <= 261 &&
            Regex("""https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""").matches(url) &&
            url.substringAfterLast('.') !in setOf("invalid", "localhost", "local", "test", "example", "internal")) {
            "Release requires -PcrackOrigin with a bare public HTTPS origin."
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(validateReleaseOrigin) }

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
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            val url = providers.gradleProperty("crackDebugOrigin").orElse("http://127.0.0.1:8000").get()
            require(Regex("""http://(127\.0\.0\.1|localhost|10\.0\.2\.2):[1-9][0-9]{0,4}""").matches(url)
                && url.substringAfterLast(':').toInt() <= 65535) {
                "Debug must use a local HTTP origin. Use adb reverse for a remote development laptop."
            }
            buildConfigField("String", "ORIGIN", "\"$url\"")
        }
        getByName("release") {
            val url = releaseOrigin.get()
            require(url.none { it == '"' || it == '\\' || it.isISOControl() })
            buildConfigField("String", "ORIGIN", "\"$url\"")
        }
        val cloudDevOrigin = providers.gradleProperty("crackCloudDevOrigin").orNull
        val rehearsalOrigin = providers.gradleProperty("crackRehearsalOrigin").orNull
        require(cloudDevOrigin == null || rehearsalOrigin == null || cloudDevOrigin != rehearsalOrigin) {
            "Cloud DEV and rehearsal must use different origins."
        }
        listOf(Triple("cloudDev", cloudDevOrigin, ".clouddev"), Triple("rehearsal", rehearsalOrigin, ".rehearsal"))
            .forEach { (type, origin, suffix) ->
                origin?.let { url ->
                    require(url.length <= 261 &&
                        Regex("https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?[.])+[a-z]{2,63}").matches(url) &&
                        url.substringAfterLast(".") !in setOf("invalid", "localhost", "local", "test", "example", "internal") &&
                        url != releaseOrigin.get()) { "$type requires a distinct bare public HTTPS origin." }
                    create(type) {
                        initWith(getByName("release"))
                        applicationIdSuffix = suffix
                        versionNameSuffix = "-$type"
                        matchingFallbacks += "release"
                        buildConfigField("String", "ORIGIN", "\"$url\"")
                    }
                }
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
