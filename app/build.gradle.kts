import java.util.Properties
import com.github.jk1.license.render.JsonReportRenderer
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoCoverageVerification
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.github.jk1.dependency-license-report")
    jacoco
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(property: String, env: String): String? =
    keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }
        ?: System.getenv(env)?.takeIf { it.isNotBlank() }

android {
    namespace = "org.fscreen"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "org.fscreen"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        create("release") {
            val storePath = signingValue("storeFile", "FSCREEN_KEYSTORE")
            val storePassword = signingValue("storePassword", "FSCREEN_KEYSTORE_PASSWORD")
            if (storePath != null && storePassword != null) {
                storeFile = file(storePath)
                this.storePassword = storePassword
                keyAlias = signingValue("keyAlias", "FSCREEN_KEY_ALIAS") ?: "fscreen"
                // With PKCS12 the key password is normally the keystore password.
                keyPassword = signingValue("keyPassword", "FSCREEN_KEY_PASSWORD") ?: storePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile != null) {
                signingConfig = releaseSigning
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("fscreen.apk")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.flatbuffers:flatbuffers-java:25.2.10")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

jacoco {
    toolVersion = "0.8.16"
}

tasks.withType<Test>().configureEach {
    configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}

// Coverage gate. Classes that need a device (UI, tiles, service, capture
// pipeline, mDNS/network) are covered by manual/emulator testing, not JVM unit
// tests, so they are outside this gate. The pure protocol/muxer/data classes
// below must stay at or above 90% line coverage.
val coverageClassIncludes = listOf(
    "org/fscreen/fcast/FcastClient*",
    "org/fscreen/fcast/FcastListener*",
    "org/fscreen/fcast/FcastV3Client*",
    "org/fscreen/fcast/FcastV4Client*",
    "org/fscreen/data/Receiver*",
    "org/fscreen/cast/TsMuxer*",
    "org/fscreen/cast/Adts*",
    "org/fscreen/cast/LiveStream*",
    "org/fscreen/cast/LiveHttpServer*",
)

val coverageClassExcludes = listOf(
    "org/fscreen/fcast/v4/flat/**",
    "**/R.class",
    "**/R\$*.class",
    "**/BuildConfig.*",
    "**/*\$WhenMappings*",
)

val jacocoClasses = files(
    layout.buildDirectory.dir("intermediates/javac/debug/compileDebugJavaWithJavac/classes"),
    layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"),
).map { dir ->
    fileTree(dir) {
        include(coverageClassIncludes)
        exclude(coverageClassExcludes)
    }
}

val jacocoExecutionData = layout.buildDirectory.file("jacoco/testDebugUnitTest.exec")

tasks.register<JacocoReport>("jacocoDebugReport") {
    dependsOn("testDebugUnitTest")
    group = "verification"
    description = "Unit-test coverage report for the protocol, muxer and data classes."
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
    classDirectories.setFrom(jacocoClasses)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(jacocoExecutionData)
}

tasks.register<JacocoCoverageVerification>("jacocoDebugCoverageVerification") {
    dependsOn("testDebugUnitTest")
    group = "verification"
    description = "Fails if line coverage of the gated classes drops below 90%."
    classDirectories.setFrom(jacocoClasses)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(jacocoExecutionData)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = "0.90".toBigDecimal()
            }
        }
    }
}

licenseReport {
    configurations = arrayOf("releaseRuntimeClasspath")
    renderers = arrayOf(JsonReportRenderer())
    excludeBoms = true
}

// Fails the build if anything that ships in the release APK carries a license
// outside this permissive allowlist.
tasks.register("verifyLicenses") {
    dependsOn("generateLicenseReport")
    group = "verification"
    description = "Checks that all release runtime dependencies use allowed licenses."
    val reportFile = layout.buildDirectory.file("reports/dependency-license/index.json")
    inputs.file(reportFile)
    doLast {
        val root = groovy.json.JsonSlurper().parse(reportFile.get().asFile) as Map<*, *>
        val dependencies = (root["dependencies"] as? List<*>)
            ?.filterIsInstance<Map<*, *>>()
            ?: emptyList<Map<*, *>>()
        val allowed = listOf("Apache", "MIT", "BSD-3-Clause")
        val rejected = dependencies.mapNotNull { dependency ->
            val license = dependency["moduleLicense"] as? String ?: "UNKNOWN"
            if (allowed.any { license.contains(it, ignoreCase = true) }) {
                null
            } else {
                "${dependency["moduleName"]}:${dependency["moduleVersion"]} -> $license"
            }
        }
        check(rejected.isEmpty()) {
            "Dependencies with disallowed licenses:\n" + rejected.joinToString("\n")
        }
        println("All ${dependencies.size} release dependencies have allowed licenses")
    }
}
