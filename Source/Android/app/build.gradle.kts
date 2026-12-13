import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

val appDisplayName = "Dolphin-Synthing"
// Upstream Dolphin commit d15875a37476671217867c7f794ce903d1993493.
val upstreamDolphinVersion = "2609-358"
val forkRevision = 1

@Suppress("UnstableApiUsage")
android {
    compileSdk = 37
    ndkVersion = "30.0.15729638"

    buildFeatures {
        compose = true
        viewBinding = true
        buildConfig = true
        resValues = true
    }

    compileOptions {
        // Flag to enable support for the new language APIs
        isCoreLibraryDesugaringEnabled = true

        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // This is important as it will run lint but not abort on error
        // Lint has some overly obnoxious "errors" that should really be warnings
        abortOnError = false

        //Uncomment disable lines for test builds...
        //disable "MissingTranslation"
        //disable "ExtraTranslation"
    }

    defaultConfig {
        applicationId = "uno.blake.dolphinsyncthing"
        minSdk = 24
        targetSdk = 37
        resValue("string", "app_name", appDisplayName)

        versionCode = 43_382
        versionName = "$upstreamDolphinVersion-syncthing.$forkRevision"

        buildConfigField("String", "GIT_HASH", "\"${getGitHash()}\"")
        buildConfigField("String", "BRANCH", "\"${getBranch()}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (project.hasProperty("keystore")) {
                storeFile = file(project.property("keystore")!!)
                storePassword = project.property("storepass").toString()
                keyAlias = project.property("keyalias").toString()
                keyPassword = project.property("keypass").toString()
            }
        }
    }

    // Define build types, which are orthogonal to product flavors.
    buildTypes {
        // Signed by release key, allowing for upload to Play Store.
        release {
            if (project.hasProperty("keystore")) {
                signingConfig = signingConfigs.getByName("release")
            }

            resValue("string", "app_name_suffixed", appDisplayName)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

        // Signed by debug key disallowing distribution on Play Store.
        // Attaches "debug" suffix to version and package name, allowing installation alongside the release build.
        debug {
            resValue("string", "app_name_suffixed", "$appDisplayName Debug")
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isJniDebuggable = true
        }
    }

    externalNativeBuild {
        cmake {
            path = file("../../../CMakeLists.txt")
            version = "3.25.0+"
        }
    }
    namespace = "org.dolphinemu.dolphinemu"

    defaultConfig {
        ndk {
            // We only officially support arm64-v8a and x86_64.
            // If you want to try building other ABIs anyway, you need -DENABLE_GENERIC=ON.
            abiFilters += listOf("arm64-v8a", "x86_64") //, "armeabi-v7a", "x86"
        }

        externalNativeBuild {
            cmake {
                arguments(
                    "-DANDROID_STL=c++_static",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DCMAKE_BUILD_TYPE=RelWithDebInfo"
                    // , "-DENABLE_GENERIC=ON"
                )

                // Uncomment the line below if you don't want to build the C++ unit tests
                //targets("main", "hook_impl", "main_hook", "gsl_alloc_hook", "file_redirect_hook")
            }
        }
    }

    packaging {
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    baselineProfile(project(":benchmark"))
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.cardview)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.slidingpanelayout)
    implementation(libs.material)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.androidx.profileinstaller)

    // Kotlin extensions for lifecycle components
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)

    // Android TV UI libraries.
    implementation(libs.androidx.leanback)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.swiperefreshlayout)

    // For loading game covers from disk and GameTDB
    implementation(libs.coil)
    implementation(libs.coil.compose)

    // For loading custom GPU drivers
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.filepicker)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.adaptive)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)

    implementation(libs.accompanist)
}

fun getGitHash(): String {
    try {
        return ProcessBuilder("git", "rev-parse", "HEAD")
            .directory(project.rootDir)
            .redirectOutput(ProcessBuilder.Redirect.PIPE)
            .redirectError(ProcessBuilder.Redirect.PIPE)
            .start().inputStream.bufferedReader().use { it.readText() }
            .trim()
    } catch (e: Exception) {
        logger.error("Cannot find git, defaulting to dummy git hash")
    }

    return "0"
}

fun getBranch(): String {
    try {
        return ProcessBuilder("git", "rev-parse", "--abbrev-ref", "HEAD")
            .directory(project.rootDir)
            .redirectOutput(ProcessBuilder.Redirect.PIPE)
            .redirectError(ProcessBuilder.Redirect.PIPE)
            .start().inputStream.bufferedReader().use { it.readText() }
            .trim()
    } catch (e: Exception) {
        logger.error("Cannot find git, defaulting to dummy git hash")
    }

    return "master"
}

val syncthingVersion = "v2.1.7"
val revision = "d6d0181f7d466381c4b39ec8fd944c364f939b32"
val sourceUrl = "https://codeload.github.com/syncthing/syncthing/tar.gz/$revision"
val sourceHash = "382770820f21b29683f05a3e6ee4c37d838303d82be831afd281f07d915a5d4e"

val downloadSyncthing = tasks.register<DownloadSyncthing>("downloadSyncthing") {
    url.set(sourceUrl)
    sha256.set(sourceHash)
    archive.set(layout.buildDirectory.file("syncthing/source-$revision.tar.gz"))
}

val unpackSyncthing = tasks.register<Sync>("unpackSyncthing") {
    from(downloadSyncthing.flatMap { it.archive }.map { tarTree(resources.gzip(it)) })
    into(layout.buildDirectory.dir("syncthing/source"))
}

val buildSyncthing = tasks.register<BuildSyncthing>("buildSyncthing") {
    source.set(layout.dir(unpackSyncthing.map { it.destinationDir.resolve("syncthing-$revision") }))
    go.set(providers.environmentVariable("DOLPHIN_SYNCTHING_GO").orElse("go"))
    jniLibs.set(layout.buildDirectory.dir("generated/syncthing/jniLibs"))
    assets.set(layout.buildDirectory.dir("generated/syncthing/assets"))
    upstreamSource.set(sourceUrl)
    peerSequencesPatch.set(layout.projectDirectory.file("syncthing-peer-sequences.patch"))
    version.set(syncthingVersion)
}

androidComponents {
    buildSyncthing.configure { ndk.set(sdkComponents.ndkDirectory) }
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(buildSyncthing, BuildSyncthing::jniLibs)
        variant.sources.assets?.addGeneratedSourceDirectory(buildSyncthing, BuildSyncthing::assets)
    }
}

abstract class DownloadSyncthing : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val archive: RegularFileProperty

    @TaskAction
    fun download() {
        val output = archive.get().asFile
        output.parentFile.mkdirs()
        val ready = output.resolveSibling("${output.name}.part")
        try {
            val connection = URI.create(url.get()).toURL().openConnection()
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(connection.getInputStream(), digest).use { input ->
                ready.outputStream().use { input.copyTo(it) }
            }
            check(HexFormat.of().formatHex(digest.digest()) == sha256.get()) {
                "Syncthing source archive checksum did not match"
            }
            Files.move(ready.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            ready.delete()
        }
    }
}

abstract class BuildSyncthing @javax.inject.Inject constructor(
    private val exec: org.gradle.process.ExecOperations,
    private val files: FileSystemOperations
) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty
    @get:Internal abstract val ndk: DirectoryProperty
    @get:Input abstract val go: Property<String>
    @get:Input abstract val upstreamSource: Property<String>
    @get:Input abstract val version: Property<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val peerSequencesPatch: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    val ndkVersionFile: Provider<RegularFile> get() = ndk.file("source.properties")
    @get:OutputDirectory abstract val jniLibs: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction
    fun build() {
        val work = temporaryDir.resolve("source")
        files.sync {
            from(source)
            into(work)
        }
        exec.exec {
            workingDir(work)
            environment("GIT_CEILING_DIRECTORIES", work.parentFile.absolutePath)
            commandLine("git", "apply", "--no-index", "--verbose",
                peerSequencesPatch.get().asFile.absolutePath)
        }
        exec.exec {
            workingDir(work)
            environment("GOWORK", "off")
            environment("SOURCE_DATE_EPOCH", "1")
            commandLine(go.get(), "generate", "./lib/api/auto")
        }
        val os = System.getProperty("os.name").lowercase()
        val windows = os.startsWith("windows")
        val host = when {
            windows -> "windows-x86_64"
            os.startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
        val toolchain = ndk.dir("toolchains/llvm/prebuilt/$host/bin").get().asFile
        val targets = listOf(
            Triple("arm64-v8a", "arm64", "aarch64-linux-android"),
            Triple("x86_64", "amd64", "x86_64-linux-android")
        )
        for ((abi, goArch, triple) in targets) {
            val compiler = toolchain.resolve(if (windows) "clang.exe" else "clang")
            check(compiler.isFile) { "Android NDK compiler not found at $compiler" }
            val output = jniLibs.file("$abi/libdolphin_syncthing.so").get().asFile
            output.parentFile.mkdirs()
            exec.exec {
                workingDir(work)
                environment("GOWORK", "off")
                environment("GOOS", "android")
                environment("GOARCH", goArch)
                environment("CGO_ENABLED", "1")
                environment("CC", "\"${compiler.absolutePath}\" --target=${triple}24")
                commandLine(go.get(), "build", "-trimpath", "-buildvcs=false", "-tags", "noupgrade",
                    "-ldflags", "-s -w -checklinkname=0 " +
                        "-X github.com/syncthing/syncthing/lib/build.Version=${version.get()} " +
                        "-extldflags=-Wl,-z,max-page-size=16384",
                    "-o", output.absolutePath, "./cmd/syncthing")
            }
        }
        val notice = assets.file("syncthing-license.txt").get().asFile
        notice.parentFile.mkdirs()
        notice.writeText("Syncthing engine source code\n${upstreamSource.get()}\n" +
                "Dolphin's changes are included in syncthing-peer-sequences.patch.\n\n" +
                source.file("LICENSE").get().asFile.readText())
        peerSequencesPatch.get().asFile.copyTo(notice.resolveSibling("syncthing-peer-sequences.patch"),
            overwrite = true)
    }
}
