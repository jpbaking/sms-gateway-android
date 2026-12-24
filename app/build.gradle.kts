import com.android.build.api.variant.HostTestBuilder
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Release signing comes from environment variables (set by the release workflow from repo secrets).
// Without them, release builds fall back to the debug key so local `assembleRelease` still works.
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE_PATH")

// In-app Help opens the docs on GitHub. A release build (VERSION_NAME comes from its tag) opens
// them at that tag, so they describe the installed version. Other builds open main.
val docsRef: String = System.getenv("VERSION_NAME")?.let { "v" + it.removePrefix("v") } ?: "main"

android {
    namespace = "io.github.jpbaking.smsgateway"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "io.github.jpbaking.smsgateway"
        minSdk = 28
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.1.0-dev"

        // Quick tunnels (a public trycloudflare.com URL with no Cloudflare account) make it too
        // easy to put the gateway on the internet without meaning to. While this is false the
        // option is hidden and the tunnel refuses to start in that mode.
        buildConfigField("boolean", "QUICK_TUNNEL_ENABLED", "false")
        buildConfigField("String", "DOCS_REF", "\"$docsRef\"")
    }

    signingConfigs {
        if (signingKeystore != null) {
            create("release") {
                storeFile = file(signingKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "DOCS_REF", "\"main\"")
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (signingKeystore != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        // Robolectric (the database migration test) needs the merged manifest and resources.
        unitTests.isIncludeAndroidResources = true
        // One JVM per test class. Robolectric installs its own security providers (Conscrypt
        // first) for the whole JVM, which changes the TLS implementation that later, plain JVM
        // tests such as TlsTest get. A fresh JVM per class keeps each test's environment its own.
        unitTests.all { it.forkEvery = 1 }
    }

    packaging {
        // cloudflared ships as lib/<abi>/libcloudflared.so (see scripts/build-cloudflared.sh).
        // It must be extracted to nativeLibraryDir on install, because Android only lets apps
        // execute files from there, not from their own writable storage.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/io.netty.versions.properties",
                "/META-INF/*.kotlin_module",
            )
        }
    }
}

// Android Gradle plugin 9 creates unit tests for debug only. The release workflow also runs them on
// the release variant.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        variant.hostTests[HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
    }
}

kotlin {
    // Builds run on JDK 25. The bytecode in the APK stays Java 17, like compileOptions above.
    jvmToolchain(25)
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":backup"))
    implementation(project(":updater"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.serialization.kotlinx.json)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    // Runs the database migration test on the JVM, with a real SQLite.
    testImplementation(libs.robolectric)
}
