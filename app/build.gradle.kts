plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
}

val releaseSigning = listOf(
    "RELEASE_KEYSTORE",
    "RELEASE_KEYSTORE_PASSWORD",
    "RELEASE_KEY_ALIAS",
    "RELEASE_KEY_PASSWORD",
).associateWith { providers.environmentVariable(it).orNull?.takeIf(String::isNotBlank) }
val signingConfigured = releaseSigning.values.all { it != null }
if (!signingConfigured && releaseSigning.values.any { it != null }) {
    throw GradleException("发版签名环境变量不完整，需要同时设置：" + releaseSigning.keys.joinToString("、"))
}

android {
    namespace = "com.cnife.listenreader"
    compileSdk = 35

    signingConfigs {
        if (signingConfigured) {
            create("release") {
                storeFile = file(releaseSigning.getValue("RELEASE_KEYSTORE")!!)
                storePassword = releaseSigning.getValue("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = releaseSigning.getValue("RELEASE_KEY_ALIAS")
                keyPassword = releaseSigning.getValue("RELEASE_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.cnife.listenreader"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.gradleProperty("versionCode").map { it.toInt() }.getOrElse(1000)
        versionName = providers.gradleProperty("versionName").getOrElse("0.1.0")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val appIdSuffix = providers.gradleProperty("appIdSuffix").orNull?.trim().orEmpty()
        if (appIdSuffix.isNotEmpty()) {
            applicationIdSuffix = if (appIdSuffix.startsWith(".")) appIdSuffix else ".$appIdSuffix"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.webkit)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.okhttp)

    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.yaml.front.matter)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.juniversalchardet)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)

    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.compose.ui.test.junit4)
}

val installJsTestDeps = tasks.register<Exec>("installJsTestDeps") {
    description = "安装 jsdom 等 JS 测试依赖（js-extract-harness 用）"
    workingDir = rootProject.projectDir
    commandLine("npm", "ci", "--silent")
    inputs.files(rootProject.file("package.json"), rootProject.file("package-lock.json"))
    outputs.file(rootProject.file("node_modules/.package-lock.json"))
}

tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("AGENTS.md"))
    inputs.file(rootProject.file("GLOSSARY.md"))
    inputs.file(rootProject.file("DESIGN.md"))
    inputs.dir(rootProject.file("docs/agents"))
    inputs.dir(rootProject.file("docs/adr"))
    inputs.dir(rootProject.file("docs/research"))
    inputs.dir(rootProject.file("docs/design"))
    inputs.dir(rootProject.file(".agents/skills/verify-listen-reader"))
    inputs.file(rootProject.file(".no-mistakes.yaml"))
    inputs.dir(rootProject.file(".github/workflows"))
    inputs.file(rootProject.file(".githooks/pre-commit"))
    inputs.dir(rootProject.file("app/src/debug"))
    dependsOn(installJsTestDeps)
}
