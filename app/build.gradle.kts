import com.android.build.api.variant.FilterConfiguration.FilterType.ABI
import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Opt-in debug mode for the com.rezavpn package, which has no Firebase client config.
val firebaseFreeDebug = providers.gradleProperty("firebaseFreeDebug")
    .map(String::toBoolean)
    .getOrElse(false)
if (!firebaseFreeDebug) apply(plugin = "com.google.gms.google-services")

// Aether JNI packaging is opt-in until its engine lifecycle is integrated and verified.
// -PwithAetherNative=true builds and packages the pinned native library only; it does not
// enable the VPN engine. The application-side availability gate remains false.
val withAetherNative = providers.gradleProperty("withAetherNative")
    .map(String::toBoolean)
    .getOrElse(false)
val aetherNativeAbis = providers.gradleProperty("aetherAbis")
    .orElse("armeabi-v7a,arm64-v8a,x86_64")
    .get()
val aetherNativeOutputDir = layout.buildDirectory.dir("generated/aether/jniLibs")

val releaseSigningPropertiesFile = rootProject.file("keystore.properties")
val releaseSigningProperties = Properties().apply {
    if (releaseSigningPropertiesFile.isFile) {
        releaseSigningPropertiesFile.inputStream().use { load(it) }
    }
}

fun releaseSigningValue(propertyName: String, environmentName: String): String? {
    return System.getenv(environmentName)?.takeIf { it.isNotBlank() }
        ?: releaseSigningProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }
        ?: releaseSigningProperties.getProperty("release.$propertyName")?.takeIf { it.isNotBlank() }
}

fun releaseStoreFile(path: String) = File(path).let { candidate ->
    if (candidate.isAbsolute) candidate else rootProject.file(path)
}

// Private subscription endpoint configuration; no payload decryption keys are packaged.
val buildPropertiesFile = rootProject.file("secrets.properties")
val buildProperties = Properties().apply {
    if (buildPropertiesFile.isFile) {
        buildPropertiesFile.inputStream().use { load(it) }
    }
}

fun httpsBuildUrl(environmentName: String, defaultValue: String): String {
    return (System.getenv(environmentName)?.takeIf { it.isNotBlank() } ?: defaultValue).also {
        require(it.startsWith("https://")) { "$environmentName must use HTTPS" }
    }
}

val mihomoSubscriptionUrl = httpsBuildUrl(
    "WHITEDNS_MIHOMO_SUBSCRIPTION_URL",
    "https://raw.githubusercontent.com/4n0nymou3/multi-proxy-config-fetcher/refs/heads/main/configs/proxy_configs.txt#Anonymous",
)
val privateMihomoSubscriptionUrl = (
    System.getenv("WHITEDNS_PRIVATE_MIHOMO_SUBSCRIPTION_URL")?.takeIf { it.isNotBlank() }
        ?: buildProperties.getProperty("privateMihomoSubscriptionUrl")?.takeIf { it.isNotBlank() }
        ?: ""
    ).also {
    require(it.isEmpty() || it.startsWith("https://")) {
        "WHITEDNS_PRIVATE_MIHOMO_SUBSCRIPTION_URL must use HTTPS"
    }
}
fun buildConfigStringLiteral(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\u0024") + "\""

val releaseStoreFilePath = releaseSigningValue("storeFile", "WHITEDNS_RELEASE_STORE_FILE")
val releaseStorePassword = releaseSigningValue("storePassword", "WHITEDNS_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseSigningValue("keyAlias", "WHITEDNS_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSigningValue("keyPassword", "WHITEDNS_RELEASE_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFilePath,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }

android {
    namespace = "com.whitedns.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = if (firebaseFreeDebug) "com.rezavpn" else "com.whitedns.vpn"
        minSdk = 26
        targetSdk = 35
        // Reserve the last digit for APK architecture. Increase by ten per release.
        versionCode = 950
        versionName = "1.8.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += listOf("en", "fa")

        buildConfigField("String", "MIHOMO_SUBSCRIPTION_URL", buildConfigStringLiteral(mihomoSubscriptionUrl))
        buildConfigField(
            "String",
            "PRIVATE_MIHOMO_SUBSCRIPTION_URL",
            buildConfigStringLiteral(privateMihomoSubscriptionUrl),
        )
        buildConfigField("boolean", "FIREBASE_ENABLED", (!firebaseFreeDebug).toString())

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "FIREBASE_ENABLED", (!firebaseFreeDebug).toString())
        }
        release {
            buildConfigField("boolean", "FIREBASE_ENABLED", "true")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            // CMake and Go already strip release binaries; generated .sym files only duplicate them.
            ndk.debugSymbolLevel = "NONE"
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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

    packaging {
        resources.excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        jniLibs {
            useLegacyPackaging = true
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir("src/main/jniLibs")
            if (withAetherNative) jniLibs.srcDir(aetherNativeOutputDir)
            // Keep Firebase-dependent Kotlin in a disjoint source root: SourceDirectorySet
            // excludes are not a safe way to control Kotlin Android compilation inputs.
            if (!firebaseFreeDebug) java.srcDir("src/firebaseEnabled/java")
        }
        if (firebaseFreeDebug) getByName("debug").java.srcDir("src/firebaseFreeDebug/java")
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        buildConfig = true
    }
}

gradle.taskGraph.whenReady {
    if (firebaseFreeDebug && allTasks.any { it.name.contains("Release", ignoreCase = true) }) {
        throw GradleException("-PfirebaseFreeDebug is supported only for debug tasks; release builds require their normal Firebase configuration.")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val abiCodes = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86" to 3, "x86_64" to 4)
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == ABI }?.identifier ?: return@forEach
            val universalCode = output.versionCode.get()
            require(universalCode % 10 == 0) { "Release versionCode must be a multiple of ten" }
            output.versionCode.set(universalCode + abiCodes.getValue(abi))
        }
    }
}

dependencies {
    compileOnly("com.google.code.findbugs:jsr305:3.0.2")
    implementation("androidx.core:core-ktx:1.15.0")
    if (!firebaseFreeDebug) {
        implementation(platform("com.google.firebase:firebase-bom:34.15.0"))
        implementation("com.google.firebase:firebase-analytics")
    }
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.json:json:20240303")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(libs.material)
    implementation("com.github.mwiede:jsch:2.27.7")
    implementation("org.bouncycastle:bcprov-jdk18on:1.85.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation(fileTree("libs") { include("enginecore.aar") })
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    testImplementation("org.apache.sshd:sshd-core:2.15.0")
    testImplementation("junit:junit:4.13.2")
}

val buildFlClashCore = tasks.register<Exec>("buildFlClashCore") {
    workingDir = rootProject.projectDir
    val script = rootProject.file("scripts/build-flclash-core.sh").absolutePath
    if (System.getProperty("os.name").startsWith("Windows")) {
        val bash = System.getenv("WHITEDNS_BASH") ?: "C:/Program Files/Git/bin/bash.exe"
        commandLine(bash, script)
    } else commandLine(script)
}

tasks.matching { task ->
    task.name.startsWith("configureCMake") ||
        task.name.startsWith("buildCMake") ||
        task.name.startsWith("externalNativeBuild") ||
        task.name.startsWith("merge") && task.name.endsWith("JniLibFolders")
}.configureEach {
    dependsOn(buildFlClashCore)
}

tasks.register("checkFlClashCore") {
    dependsOn(buildFlClashCore)
    doLast {
        val missing = listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64").filter { abi ->
            !file("src/main/jniLibs/$abi/libclash.so").isFile ||
                !file("src/main/cpp/includes/$abi/libclash.h").isFile ||
                !file("src/main/cpp/includes/$abi/bride.h").isFile
        }
        if (missing.isNotEmpty()) {
            throw GradleException("Missing FlClash core output for ABI(s): ${missing.joinToString()}")
        }
    }
}

val validateReleaseInputs = tasks.register("validateReleaseInputs") {
    dependsOn("checkFlClashCore")
    doLast {
        if (privateMihomoSubscriptionUrl.isBlank()) {
            throw GradleException(
                "Release builds require WHITEDNS_PRIVATE_MIHOMO_SUBSCRIPTION_URL " +
                    "or privateMihomoSubscriptionUrl in secrets.properties.",
            )
        }
        if (!hasReleaseSigning) {
            throw GradleException(
                "Release signing is not configured. Set WHITEDNS_RELEASE_STORE_FILE, " +
                    "WHITEDNS_RELEASE_STORE_PASSWORD, WHITEDNS_RELEASE_KEY_ALIAS, and " +
                    "WHITEDNS_RELEASE_KEY_PASSWORD, or create keystore.properties from " +
                    "keystore.properties.example.",
            )
        }
        val store = releaseStoreFile(releaseStoreFilePath!!)
        if (!store.isFile) {
            throw GradleException("Release keystore not found: ${store.absolutePath}")
        }
    }
}

tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }.configureEach {
    dependsOn(validateReleaseInputs)
}


// Exact upstream WhiteAestherMobile commit; changing it requires a fresh source/license review.
val aetherSourceRevision = "092d568cd866f4225b6970e315bfbbe58b193bec"
val buildAetherNative = tasks.register<Exec>("buildAetherNative") {
    group = "build"
    description = "Builds pinned WhiteAestherMobile JNI libraries; does not activate Aether VPN."
    val script = rootProject.file("scripts/build-aether-native.sh")
    val output = aetherNativeOutputDir.get().asFile
    commandLine("bash", script.absolutePath)
    environment("AETHER_ABIS", aetherNativeAbis)
    inputs.file(script)
    inputs.property("aetherSourceRevision", aetherSourceRevision)
    inputs.property("aetherNativeAbis", aetherNativeAbis)
    outputs.dir(output)
}

if (withAetherNative) {
    // Only opt-in APK builds depend on Aether native compilation/packaging.
    tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }
        .configureEach { dependsOn(buildAetherNative) }
}
