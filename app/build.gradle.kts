plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hellovoid.padthemeunlock"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.hellovoid.padthemeunlock"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "1.2.1"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    val keystorePath = System.getenv("KEYSTORE_PATH")
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
    val keyAliasEnv = System.getenv("KEY_ALIAS")
    val keyPasswordEnv = System.getenv("KEY_PASSWORD")
    val hasReleaseSigning = !keystorePath.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() &&
        !keyAliasEnv.isNullOrBlank() &&
        !keyPasswordEnv.isNullOrBlank() &&
        file(keystorePath).exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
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
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val bigIconCppDir = layout.projectDirectory.dir("src/main/cpp")
val bigIconNativeOutDir = layout.buildDirectory.dir("generated/bigiconJniLibs")

val buildBigIconNativeLib = tasks.register<Exec>("buildBigIconNativeLib") {
    val outFile = bigIconNativeOutDir.get().file("arm64-v8a/libpadthemeunlock_bigicon.so").asFile
    val exportsMap = bigIconCppDir.file("exports.map").asFile
    val srcEntry = bigIconCppDir.file("native_entry.c").asFile
    val srcGate = bigIconCppDir.file("process_gate.c").asFile

    inputs.dir(bigIconCppDir)
    outputs.file(outFile)

    doFirst {
        val hostTag = if (System.getProperty("os.name").lowercase().contains("mac")) {
            "darwin-x86_64"
        } else {
            "linux-x86_64"
        }
        val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
        val ndkDir = listOfNotNull(
            System.getenv("ANDROID_NDK_HOME"),
            System.getenv("ANDROID_NDK_ROOT"),
        ).map { file(it) }.firstOrNull { it.isDirectory }
            ?: sdkDir.resolve("ndk")
                .listFiles()
                ?.filter { it.isDirectory }
                ?.maxByOrNull { it.name }
            ?: throw GradleException("Android NDK not found. Set ANDROID_NDK_HOME or install NDK under $sdkDir/ndk.")

        val clang = ndkDir.resolve("toolchains/llvm/prebuilt/$hostTag/bin/clang")
        if (!clang.isFile) {
            throw GradleException("NDK clang not found at: $clang")
        }

        outFile.parentFile.mkdirs()
        commandLine(
            clang.absolutePath,
            "--target=aarch64-linux-android29",
            "-std=gnu11",
            "-O2",
            "-fPIC",
            "-D_GNU_SOURCE",
            "-fvisibility=hidden",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-Wno-unused-function",
            "-shared",
            "-Wl,-z,now",
            "-Wl,--no-undefined",
            "-Wl,-z,max-page-size=16384",
            "-Wl,--version-script=${exportsMap.absolutePath}",
            "-I${bigIconCppDir.asFile.absolutePath}",
            srcEntry.absolutePath,
            srcGate.absolutePath,
            "-llog",
            "-ldl",
            "-lm",
            "-o",
            outFile.absolutePath,
        )
    }
}

android.sourceSets["main"].jniLibs.directories.add(bigIconNativeOutDir.get().asFile.absolutePath)

tasks.named("preBuild") {
    dependsOn(buildBigIconNativeLib)
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")
    implementation("org.luckypray:dexkit:2.3.0")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.5-rc01")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.5-rc01")

    testImplementation("junit:junit:4.13.2")
}
