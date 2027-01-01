plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

composeCompiler {
    if (providers.gradleProperty("composeCompilerReports").orNull == "true") {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

// 正式包名（影响 APK 输出文件名）
base {
    // APK 输出文件名。注意：这与 AppUpdateService.APK_NAME（远端 Release 上实际存在的
    // 资产名）是两回事——后者指向已发布的下载地址，改名会让自动更新取不到包，故保持不变。
    archivesName.set("Mineoxa")
}

android {
    namespace = "com.mineserve.mobile"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.mineserve.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 72
        versionName = "1.6.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    androidResources {
        // 仅保留应用支持的 5 种语言（zh / zh-TW / en / de / fa），裁掉 AndroidX/Material 自带的 80+ 冗余语言表，
        // 直接缩减未压缩 STORED 的 resources.arsc 体积。
        localeFilters += listOf("zh", "zh-rCN", "zh-rTW", "en", "de", "fa")
        // .xz 已采用 LZMA2 + BCJ 极限压缩，APK 打包直接 STORED 避免无意义的二次 DEFLATE。
        noCompress += listOf("xz")
    }

    // ABI 分包：仅打包 arm64-v8a（绝大多数手机），x86_64 模拟器不再产出
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }

    // libfrpcloader.so —— frpc 启动器。
    // 它其实是可执行 ELF，靠 CMake 里的 PREFIX/SUFFIX 伪装成 .so 以便打进
    // lib/<abi>/（nativeLibraryDir 是 Android 允许 execve 的特例）。详见
    // app/src/main/cpp/frpcloader.c 顶部说明。
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // 发布包固定用同一把密钥签名，保证新旧版本可以互相覆盖安装。
    // 优先读仓库内的 signing/debug.keystore（CI 由 GitHub Secret KEYSTORE_BASE64 解码写回，
    // 见 .github/workflows/build.yml 的 Restore release keystore 步骤），
    // 本地不存在时回退到 ~/.android/debug.keystore。
    // 注意：它是本机生成的唯一密钥（PKCS12，SHA-256 F2:29:D2:…:36），
    // 并非 AOSP 通用调试密钥，私钥不入库。
    signingConfigs {
        getByName("debug") {
            val repoKeystore = rootProject.file("signing/debug.keystore")
            storeFile = if (repoKeystore.exists()) {
                repoKeystore
            } else {
                file("${System.getProperty("user.home")}/.android/debug.keystore")
            }
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // 正式包始终启用 R8 混淆与资源压缩。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true // BuildConfig.VERSION_NAME / VERSION_CODE（软件更新用）
    }
    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1,DEPENDENCIES}",
                "/META-INF/*.version",
                "/META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                "kotlin/**/*.kotlin_builtins",
                // commons-compress 传递引入 commons-codec，仅用基础哈希/编码，不含 Beider-Morse 语音规则词典（~90KB）
                "org/apache/commons/codec/language/**",
                // Apache FTPServer 可选 Spring XML Schema 及未使用的多语言状态模板
                "org/apache/ftpserver/config/spring/**",
                "org/apache/ftpserver/message/FtpStatus_*.properties"
            )
        }
        // jniLibs 解压存放（useLegacyPackaging = true）：使 libmksh.so / libproot.so /
        // libphploader.so / liblaunch.so / libfrpcloader.so 以独立可执行文件形式落在
        // nativeLibraryDir，受 SELinux apk_data_file 执行域白名单保护，满足 targetSdk >= 29 W^X。
        jniLibs {
            useLegacyPackaging = true
            // 仅保留 PRoot 静态 loader 符号；其余自编原生产物在 Release 正常 strip 调试符号（节省 ~850KB）
            keepDebugSymbols += "**/libproot-loader.so"
        }
    }
    lint {
        abortOnError = false
    }
    testOptions {
        unitTests {
            // Robolectric 需要真实的资源与 manifest（它要构造一个可用的 Context）。
            isIncludeAndroidResources = true
        }
    }
}

/**
 * BDS 版本兼容性矩阵（`BdsVersionMatrixTest`）的开关。
 *
 * 这是个**按需执行**的测试：默认（不传 -DbdsMatrix）整组会被 assume 跳过，
 * 既不会拖慢日常 `testDebugUnitTest`，也不需要联网。用法：
 * ```
 * ./gradlew :app:testDebugUnitTest --tests "*BdsVersionMatrixTest*" -DbdsMatrix=catalog
 * ./gradlew :app:testDebugUnitTest --tests "*BdsVersionMatrixTest*" -DbdsMatrix=download -DbdsMatrixLimit=5
 * ```
 * Gradle 的 `-D` 只作用于 Gradle 自身 JVM，测试 JVM 是另一个进程，必须显式转发。
 */
tasks.withType(org.gradle.api.tasks.testing.Test::class.java).configureEach {
    systemProperty("bdsMatrix", System.getProperty("bdsMatrix") ?: "")
    systemProperty("bdsMatrixLimit", System.getProperty("bdsMatrixLimit") ?: "")
    systemProperty("bdsMatrixVersions", System.getProperty("bdsMatrixVersions") ?: "")
    systemProperty("bdsMatrixSeedOnly", System.getProperty("bdsMatrixSeedOnly") ?: "")
    // BdsCompatLibsTest 的联网端到端用例：-DbdsCompat=live 才跑（约 6MB 下载）
    systemProperty("bdsCompat", System.getProperty("bdsCompat") ?: "")
}

dependencies {
    implementation(project(":ai-agent-api"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.xz)
    implementation(libs.commons.compress)
    implementation("com.github.luben:zstd-jni:${libs.versions.zstdJni.get()}@aar")
    testImplementation("com.github.luben:zstd-jni:${libs.versions.zstdJni.get()}")
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.apache.ftpserver)
    // 二维码：玩家引导页把「网络名 + 密钥 + 直连地址」编成一张码，玩家扫码即可照抄
    implementation(libs.zxing.core)
    // Android 8/9（API 26–28）平台 Conscrypt 最高只支持 TLS 1.2，无法连接仅启用 TLS 1.3 的源（如 edgecubemc.com）；
    // 运行时仅在 SDK_INT < 29 按需加载，Android 10+ 零开销。
    implementation(libs.conscrypt.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    // Robolectric：让纯 JVM 单测能拿到真实的 android.content.Context，
    // 从而直接实例化 FrpcBackend / FrpcRuntime 这类依赖 Android 的类型。
    // 用于验证「隧道启动是否把网络请求切出主线程」—— 见 FrpcBackendStartThreadTest。
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    // 单测环境允许直接验证宿主与动态运行时契约的端到端交互；不会打包进 APK
    testImplementation(project(":ai-agent-runtime"))

    debugImplementation(libs.androidx.ui.tooling)
}

// conscrypt-android 仅含 Android .so，在 JVM/Robolectric 单元测试运行时会遮蔽 Robolectric 自带的
// conscrypt-openjdk-uber 导致 UnsatisfiedLinkError；仅在本地单测运行时排除之，APK 产物不受影响。
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "org.conscrypt", module = "conscrypt-android")
}
