import java.net.URI
import java.util.zip.ZipInputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.checkout"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.checkout.mirror"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // phones only; keeps the APK smaller
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // sideload-friendly; use your own key for a store release
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    buildFeatures { compose = true }
    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/INDEX.LIST", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))

    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")

    // Offline wake-word ("click") recognition
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}

// The small English Vosk model (~40 MB) is downloaded at build time into assets, so the app works offline.
val voskModelDir = layout.projectDirectory.dir("src/main/assets/model-en-us").asFile
val downloadVoskModel by tasks.registering {
    outputs.dir(voskModelDir)
    onlyIf { !File(voskModelDir, "uuid").exists() }
    doLast {
        val url = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        voskModelDir.deleteRecursively(); voskModelDir.mkdirs()
        ZipInputStream(URI(url).toURL().openStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val rel = e.name.substringAfter('/') // drop the top-level folder
                if (rel.isEmpty()) continue
                val f = File(voskModelDir, rel)
                if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
            }
        }
        File(voskModelDir, "uuid").writeText("vosk-model-small-en-us-0.15\n") // Vosk's StorageService uses this to know when to re-unpack
    }
}
tasks.named("preBuild") { dependsOn(downloadVoskModel) }
