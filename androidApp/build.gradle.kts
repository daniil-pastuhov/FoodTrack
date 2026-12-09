import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.roborazzi)
}

// Release signing credentials live in a git-ignored keystore.properties next to this
// file (storeFile is resolved relative to this module dir), never in source control.
// It holds storeFile, storePassword, keyAlias and keyPassword; CI writes it from repository
// secrets (see .github/workflows/ci.yml). Without it, release builds come out unsigned.
val keystorePropertiesFile = file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.reader(Charsets.UTF_8).use { load(it) }
    }
}
val hasReleaseSigning = keystorePropertiesFile.exists()

// One version for both apps: Version.xcconfig is also the iOS project's base configuration.
val appVersion: String = providers.fileContents(rootProject.layout.projectDirectory.file("Version.xcconfig"))
    .asText.get()
    .let { Regex("""(?m)^MARKETING_VERSION\s*=\s*(\S+)""").find(it)?.groupValues?.get(1) }
    ?: error("No MARKETING_VERSION in Version.xcconfig")

// Google Cast's receiver app id, the one home both apps read (GoogleCast.xcconfig; iOS through
// Version.xcconfig's #include). Empty turns Google Cast off; anything else must be the console's
// eight upper-case hexadecimal digits.
val castReceiverAppId: String = providers.fileContents(rootProject.layout.projectDirectory.file("GoogleCast.xcconfig"))
    .asText.get()
    .let { Regex("""(?m)^CAST_RECEIVER_APP_ID[ \t]*=[ \t]*(\S*)[ \t]*$""").find(it)?.groupValues?.get(1) }
    ?.also { require(it.isEmpty() || Regex("[0-9A-F]{8}").matches(it)) { "CAST_RECEIVER_APP_ID in GoogleCast.xcconfig is not eight upper-case hexadecimal digits: ${it}" } }
    ?: error("No CAST_RECEIVER_APP_ID in GoogleCast.xcconfig")

android {
    namespace = "com.foodtracker.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.foodtracker.android"
        minSdk = 24
        targetSdk = 37
        // CI passes -PversionCode (see .github/workflows/ci.yml) so every upload to Google Play
        // gets a new, higher code; a local build falls back to this one.
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt() ?: 7
        versionName = appVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Read by the firebase_crashlytics_collection_enabled meta-data in AndroidManifest.xml.
        manifestPlaceholders["crashlyticsCollectionEnabled"] = true

        // Debug builds offer the paid Recipe route against the real project, with a debug App
        // Check token registered in the console (it hides itself when App Check refuses the
        // build or Play sells it no pack). -PrecipeEmulatorHost=10.0.2.2 points them at the
        // Firebase emulator suite instead (functions/README.md), with a fake store. Never set
        // for a release build.
        buildConfigField("String", "RECIPE_EMULATOR_HOST", "\"\"")

        // Google Cast ("Show on the big screen" on a Cast device): empty means off, with no
        // discovery and no Cast button (GoogleCast.xcconfig, cast-receiver/PROTOCOL.md).
        buildConfigField("String", "CAST_RECEIVER_APP_ID", "\"${castReceiverAppId}\"")
    }

    signingConfigs {
        getByName("debug") {
            keyAlias = "debug"
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // Crashes hit while developing would only bury the ones real users run into.
        debug {
            manifestPlaceholders["crashlyticsCollectionEnabled"] = false
            val emulatorHost = providers.gradleProperty("recipeEmulatorHost").getOrElse("")
            buildConfigField("String", "RECIPE_EMULATOR_HOST", "\"$emulatorHost\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        // Target build type for the :macrobenchmark module. Non-debuggable (a debuggable build
        // measures nothing useful — the interpreter dominates) but `profileable`, so the
        // benchmark can capture traces. Minification is deliberately OFF: the point of these
        // benchmarks is to compare two revisions of *our* source, and R8's output shifts
        // between builds enough to swamp that signal. Signed with the debug key so it installs
        // without needing the git-ignored release keystore.
        create("benchmark") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            isProfileable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The system's per-app language setting (Android 13+) offers the languages listed in the
    // generated locale config: the app's own values-<lang> folders plus the unqualified one,
    // which src/main/res/resources.properties declares as en-GB. A new language therefore
    // needs only its values-<lang>/strings.xml.
    androidResources {
        generateLocaleConfig = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        // So Robolectric resolves real strings and plurals per locale (see NotificationCopyTest).
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // The tablet previews render at 2255 x 3245 px, and the UI screenshot diff's compare
            // mode holds the base image, the new render and the diff at once: the default heap
            // ran out on CI (OutOfMemoryError in RecipeTabTabletPreview_NIGHT).
            it.maxHeapSize = "2g"
            // Names the directory the JVM performance tests write their numbers into, so a
            // "before" and an "after" run don't overwrite each other:
            //   ./gradlew :androidApp:testDebugUnitTest -Pperf.label=baseline
            it.systemProperty(
                "perf.label",
                providers.gradleProperty("perf.label").getOrElse("adhoc")
            )
        }
    }
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

// The UI screenshot check (scripts/ui_check.sh, README "UI screenshot check"): a Robolectric test
// for every @Preview under ui/, run through FoodTrackerPreviewTester (src/test/.../screenshots/),
// with the baselines in src/test/snapshots/images/. Plain testDebugUnitTest renders them but
// compares nothing; -Proborazzi.test.verify=true / .record=true (what the script passes) do.
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
roborazzi {
    outputDir.set(layout.projectDirectory.dir("src/test/snapshots/images"))
    generateComposePreviewRobolectricTests {
        enable = true
        packages = listOf("com.foodtracker.android.ui")
        includePrivatePreviews = true
        testerQualifiedClassName = "com.foodtracker.android.screenshots.FoodTrackerPreviewTester"
        useScanOptionParametersInTester = true
        robolectricConfig = mapOf(
            "sdk" to "[34]",
            // Pixel 5 in en-GB (the constant, in src/test/.../screenshots/ScreenshotSupport.kt).
            "qualifiers" to "com.foodtracker.android.screenshots.PIXEL_5_EN_GB",
        )
    }
}

// Emits per-composable skippability and per-class stability reports. These are the static half
// of the performance baseline (see perf/README.md): the "restartable but not skippable"
// composable count and the "unstable class" count are exact and deterministic, unlike frame
// timings, so they're what proves a stability fix actually landed.
composeCompiler {
    reportsDestination = layout.buildDirectory.dir("compose-reports")
    metricsDestination = layout.buildDirectory.dir("compose-metrics")

    // Declares the :shared and kotlinx-datetime types the compiler can't see as stable. See the
    // file itself for why this is needed and why it is accurate rather than a shortcut.
    stabilityConfigurationFiles.add(
        layout.projectDirectory.file("compose_compiler_config.conf")
    )
}

dependencies {
    implementation(project(":shared"))

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    implementation(enforcedPlatform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.reorderable)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.coil.compose)

    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.concurrent.futures)
    implementation(libs.guava)

    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.image.labeling)
    implementation(libs.play.services.base)
    // Gemini Nano through AICore, for writing recipes on the phone. Its minSdk is 26; the app's
    // is 24, so the manifest overrides it and GeminiNanoRecipeModel checks the API level first.
    implementation(libs.mlkit.genai.prompt)

    implementation(libs.zxing.core)


    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.crashlytics)
    // The paid Recipe route. Nothing from these runs until a purchase starts (see
    // FirebaseRecipeServices); the debug App Check provider is in debug builds only.
    implementation(libs.firebase.auth)
    implementation(libs.firebase.functions)
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)
    implementation(libs.play.billing.ktx)
    // The OS rating prompt (In-App Review). Release builds installed from Play only; see ReviewPrompter.
    implementation(libs.play.review)
    // Google Cast sender: off unless recipe/cast/GoogleCastGate.kt allows it (an app id, Play
    // services, Android 16 or older).
    implementation(libs.play.services.cast.framework)
    implementation(libs.androidx.mediarouter)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Assistant actions (AppFunctions, Android 16 / API 36 and up): appfunctions/. The compiler
    // generates the service and assets/foodtracker_app_functions.xml. Deliberately not
    // appfunctions-testing, which would pull a Robolectric beta over the one pinned above.
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)

    implementation(libs.androidx.glance.appwidget)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)

    // Required by :macrobenchmark — the macrobenchmark library drives profile compilation
    // through ProfileInstaller in the *target* app process.
    implementation(libs.androidx.profileinstaller)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.compose.preview.scanner.support)
    testImplementation(libs.composable.preview.scanner)
    testImplementation(libs.classgraph)
}
