import java.util.Properties
import java.util.zip.GZIPOutputStream
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition

plugins { id("com.android.application") }

val releaseKeys =
    Properties().apply {
        providers.environmentVariable("ONEUI_SIGNING_PROPERTIES").orNull?.let { path ->
            file(path).reader(Charsets.UTF_8).use { load(it) }
        }
    }

android {
    namespace = "dev.ryuya.raincompat"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    ndkVersion = "29.0.13113456"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    defaultConfig {
        applicationId = "dev.ryuya.raincompat"
        minSdk = 36
        targetSdk = 37
        versionCode = 24
        versionName = "0.1.23"
        ndk {
            // 64bit arm64-v8a 専用のため libdexkit.so 等の不要 ABI を除外して APK を軽量化
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                abiFilters("arm64-v8a")
            }
        }
    }
    androidResources {
        // 対応ロケール（10言語）のみ保持し依存ライブラリの不要翻訳を除外
        localeFilters += listOf("en", "ja", "ko", "zh-rCN", "zh-rTW", "ru", "pt-rBR", "in", "tr", "es")
        // AAPT2 による .gz の自動展開を避け、GZIP 済みのペイロードを再圧縮せず格納する。
        noCompress += "gzbin"
    }
    dependenciesInfo {
        // Play ストア向け依存メタデータを APK / Bundle に含めない
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (!releaseKeys.isEmpty)
            create("distribution") {
                storeFile = file(releaseKeys.getProperty("storeFile"))
                storePassword = releaseKeys.getProperty("storePassword")
                keyAlias = releaseKeys.getProperty("keyAlias")
                keyPassword = releaseKeys.getProperty("keyPassword")
            }
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            vcsInfo { include = false }
            signingConfig = signingConfigs.findByName("distribution")
        }
    }
    packaging {
        jniLibs {
            // APK 内非圧縮 STORED 配置により Rain プロセスから直接ロード可能にする
            useLegacyPackaging = false
        }
        resources {
            // 実行時に不要なビルド・ライブラリメタデータのみ除外（assets/** は維持）
            excludes +=
                listOf(
                    "DebugProbesKt.bin",
                    "kotlin/**",
                    "META-INF/*.version",
                    "META-INF/androidx/**",
                    "META-INF/services/kotlinx.*",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/*.kotlin_module",
                )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true }
}

dependencies {
    // Rain 内蔵の旧 LSPatch ブリッジを使うため、Xposed API はコンパイル時のみ参照する。
    compileOnly("de.robv.android.xposed:api:82")
    implementation("dev.ryuya.xposedkit:xposed-runtime-kit:0.2.2")
    implementation("org.luckypray:dexkit:2.3.1")
    implementation("com.google.android.material:material:1.14.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

val exportRuntimeComponents =
    tasks.register("exportRuntimeComponents") {
        doLast {
            val components =
                configurations
                    .getByName("debugRuntimeClasspath")
                    .resolvedConfiguration
                    .resolvedArtifacts
                    .map { it.moduleVersion.id.toString() }
                    .toSortedSet()
            val file = layout.buildDirectory.file("runtime-components.txt").get().asFile
            file.parentFile.mkdirs()
            file.writeText(components.joinToString("\n") + "\n")
        }
    }
val generatedLicenses = layout.buildDirectory.dir("generated/licenseAssets")

android.sourceSets
    .getByName("main")
    .assets
    .directories
    .add(generatedLicenses.get().asFile.absolutePath)

val dependencyLicenses =
    tasks.register("generateDependencyLicenses") {
        dependsOn(exportRuntimeComponents)
        inputs.file(rootProject.file("third_party/components.tsv"))
        inputs.dir(rootProject.file("third_party"))
        inputs.file(rootProject.file("LICENSE"))
        inputs.file(layout.buildDirectory.file("runtime-components.txt"))
        outputs.dir(generatedLicenses)
        doLast {
            val rows =
                rootProject
                    .file("third_party/components.tsv")
                    .readLines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.split('\t') }
            val licensed = rows.map { it[0] }.toSet()
            val actual =
                layout.buildDirectory
                    .file("runtime-components.txt")
                    .get()
                    .asFile
                    .readLines()
                    .filter { it.isNotBlank() }
                    .toSet() + "de.robv.android.xposed:api:82"
            check(actual == licensed) {
                "Review dependency licenses: missing=${actual-licensed}; obsolete=${licensed-actual}"
            }
            val out = generatedLicenses.get().asFile
            // 専用生成先に旧版の個別ライセンスを残さない。
            check(out.deleteRecursively() && out.mkdirs())
            rootProject.file("LICENSE").copyTo(out.resolve("APP_LICENSE.txt"))
            val notices = buildString {
                append(
                    "Bundled runtime dependencies (including transitive dependencies), plus compile-only Xposed API.\n\n",
                )
                append(
                    "AndroidX / Material: The Android Open Source Project and respective contributors.\nKotlin / coroutines / annotations: JetBrains and respective contributors.\nGuava / Error Prone / J2ObjC / JSpecify: Google and respective contributors.\nLegacy Xposed API: rovo89 and respective contributors.\n\n",
                )
                for (row in rows) {
                    append(row[0] + "\n" + row[1] + "\n" + row.getOrElse(3) { "" } + "\n\n")
                }
                for (name in rows.map { it[2] }.distinct()) {
                    append("\n===== $name =====\n\n")
                    append(rootProject.file("third_party/$name").readText())
                }
            }
            out.resolve("THIRD_PARTY_NOTICES.txt").writeText(notices)
        }
    }

tasks.named("preBuild").configure { dependsOn(dependencyLicenses) }

// Xposed ブリッジと Kotlin ランタイムは Rain 側のものを使う。
val payloadJar =
    tasks.register<Jar>("payloadJar") {
        dependsOn("compileReleaseKotlin")
        from(
            layout.buildDirectory.dir(
                "intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes",
            ),
        ) {
            include("dev/ryuya/raincompat/payload/**")
        }
        // 配布形式が AAR のため、AGP が変換したクラス JAR を取得する。
        val kitClasses =
            configurations.getByName("releaseCompileClasspath").incoming.artifactView {
                attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "android-classes-jar")
                componentFilter {
                    it is ModuleComponentIdentifier &&
                        it.group == "dev.ryuya.xposedkit" && it.module == "xposed-runtime-kit"
                }
            }.files
        from(zipTree(kitClasses.elements.map { it.single().asFile })) {
            // 0.2.2 の実参照に限定する。キャンセル用の匿名実装と記述子の補助クラスも含める。
            for (name in listOf(
                "CancelHandle", "VerifiableCancelHandle", "ProcessGuards",
                "CrashGuardPolicy", "CrashGuardState", "InlineDeoptimizer",
                "MethodDescriptor", "MethodDescriptorsKt",
            )) {
                include("dev/ryuya/xposedkit/$name.class", "dev/ryuya/xposedkit/$name\$*.class")
            }
        }
        archiveFileName.set("rain-resource-payload.jar")
        destinationDirectory.set(layout.buildDirectory.dir("payload"))
    }

abstract class DexPayloadTask : JavaExec() {
    @get:org.gradle.api.tasks.OutputDirectory abstract val rawDirectory: DirectoryProperty
    @get:org.gradle.api.tasks.OutputDirectory abstract val outputDirectory: DirectoryProperty
}

val dexPayload =
    tasks.register<DexPayloadTask>("dexPayload") {
        dependsOn(payloadJar)
        inputs.file(payloadJar.flatMap { it.archiveFile })
        rawDirectory.set(layout.buildDirectory.dir("payload/dex"))
        outputDirectory.set(layout.buildDirectory.dir("generated/payloadAssets"))
        mainClass.set("com.android.tools.r8.D8")
        doFirst {
            val sdk = androidComponents.sdkComponents.sdkDirectory.get().asFile
            classpath = files(sdk.resolve("build-tools/37.0.0/lib/d8.jar"))
            val output = rawDirectory.get().asFile
            check(output.deleteRecursively() && output.mkdirs())
            args(
                "--release",
                "--min-api",
                "36",
                "--lib",
                sdk.resolve("platforms/android-37.2/android.jar"),
                "--output",
                output,
                payloadJar.get().archiveFile.get().asFile,
            )
        }
        doLast {
            val dex = rawDirectory.get().asFile.listFiles()?.single()
            check(dex != null && dex.name == "classes.dex" && dex.length() > 0)
            val assets = outputDirectory.get().asFile
            check(assets.deleteRecursively() && assets.mkdirs())
            GZIPOutputStream(assets.resolve("classes.dex.gzbin").outputStream()).use { gzip ->
                dex.inputStream().use { it.copyTo(gzip) }
            }
        }
    }

// 両ビルドで同じ未縮小のペイロードを共有し、アプリ本体の縮小処理とは独立させる。
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(dexPayload, DexPayloadTask::outputDirectory)
}
