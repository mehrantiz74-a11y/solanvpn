import java.io.File
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val keystoreProperties = Properties().apply {
    val override = System.getenv("SOLAN_KEYSTORE_PROPERTIES")?.trim().orEmpty()
    val local = rootProject.file("keystore.properties")
    val external = File("/workspace/solanvpn-secrets/keystore.properties")
    val file = when {
        override.isNotEmpty() -> rootProject.file(override).also {
            if (!it.isFile) throw GradleException("SOLAN_KEYSTORE_PROPERTIES does not point to a readable file")
        }
        local.isFile -> local
        else -> external
    }
    if (file.isFile) file.inputStream().use { load(it) }
    mapOf(
        "storeFile" to "SOLAN_KEYSTORE_FILE",
        "storePassword" to "SOLAN_KEYSTORE_PASSWORD",
        "keyAlias" to "SOLAN_KEY_ALIAS",
        "keyPassword" to "SOLAN_KEY_PASSWORD",
    ).forEach { (property, variable) ->
        System.getenv(variable)?.takeIf { it.isNotEmpty() }?.let { setProperty(property, it) }
    }
}

val libv2rayUrl = "https://github.com/2dust/AndroidLibXrayLite/releases/download/v26.12.11/libv2ray.aar"
val libv2raySha = "228e169a49c44a7f49474c8eff900201c035f2e1abe16088dfeeaee491544d20"
val libv2rayFile = layout.projectDirectory.file("libs/libv2ray.aar").asFile

tasks.register("fetchLibv2ray") {
    outputs.file(libv2rayFile)
    doLast {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        if (libv2rayFile.exists() && sha256(libv2rayFile) == libv2raySha) return@doLast
        libv2rayFile.parentFile.mkdirs()
        val tmp = File(libv2rayFile.parentFile, "libv2ray.aar.download")
        ant.withGroovyBuilder {
            "get"("src" to libv2rayUrl, "dest" to tmp, "retries" to 3)
        }
        val actual = sha256(tmp)
        if (actual != libv2raySha) {
            tmp.delete()
            throw GradleException("libv2ray.aar checksum mismatch: $actual")
        }
        if (libv2rayFile.exists()) libv2rayFile.delete()
        if (!tmp.renameTo(libv2rayFile)) throw GradleException("Could not move libv2ray.aar into place")
    }
}

val googleServicesAssets = layout.buildDirectory.dir("generated/googleServicesAssets")

tasks.register("prepareGoogleServices") {
    // Track the source file, otherwise Gradle treats an earlier run (before
    // google-services.json existed) as up-to-date and the APK ships without it.
    inputs.files(file("google-services.json")).optional().withPropertyName("googleServicesJson")
    outputs.dir(googleServicesAssets)
    doLast {
        val out = googleServicesAssets.get().asFile
        out.mkdirs()
        val source = file("google-services.json")
        val dest = File(out, "google-services.json")
        if (source.exists()) source.copyTo(dest, overwrite = true) else if (dest.exists()) dest.delete()
    }
}

tasks.named("preBuild").configure {
    dependsOn("fetchLibv2ray")
    dependsOn("prepareGoogleServices")
}

android {
    namespace = "com.solanvpn.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.solanvpn.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 15
        versionName = "2.0.13"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    flavorDimensions += "abi"
    productFlavors {
        create("universal") {
            dimension = "abi"
        }
        create("arm64") {
            dimension = "abi"
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    val releaseStorePath = keystoreProperties.getProperty("storeFile")?.trim().orEmpty()
    signingConfigs {
        if (releaseStorePath.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(releaseStorePath)
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1")
        jniLibs.useLegacyPackaging = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    sourceSets.getByName("main").assets.srcDir(googleServicesAssets)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation(files("libs/libv2ray.aar"))
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
