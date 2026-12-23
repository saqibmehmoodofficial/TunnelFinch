plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.tunnelfinch.android"
    compileSdk = 35
    ndkVersion = "27.3.13750724"
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    sourceSets.getByName("main").jniLibs.srcDir(rootProject.layout.buildDirectory.dir("native/libs"))
    defaultConfig {
        applicationId = "org.tunnelfinch.android"
        minSdk = 28
        targetSdk = 35
        versionCode = 9
        versionName = "1.5.0"
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1400m"
    // Robolectric installs Conscrypt, whose JDK adapter reads InetAddress during TLS handshakes.
    jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED", "-XX:TieredStopAtLevel=1")
    systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
}

// Compile the vendored Hev source offline. Keep all objects outside the source tree.
val work = rootProject.layout.buildDirectory.dir("native")
val stageTunnel by tasks.registering(Sync::class) {
    from(rootProject.file("native"))
    into(work.map { it.dir("jni") })
}
val ndkHome = providers.environmentVariable("ANDROID_NDK_HOME")
    .orElse(providers.environmentVariable("ANDROID_NDK_ROOT"))
    .getOrElse("${android.sdkDirectory}/ndk/${android.ndkVersion}")
val compileTunnel by tasks.registering(Exec::class) {
    dependsOn(stageTunnel)
    inputs.dir(work.map { it.dir("jni") })
    inputs.file(file("$ndkHome/source.properties"))
    outputs.dir(work.map { it.dir("libs") })
    workingDir(work.get().asFile)
    val tool = if (System.getProperty("os.name").startsWith("Windows")) "ndk-build.cmd" else "ndk-build"
    commandLine("$ndkHome/$tool", "-j3", "APP_PLATFORM=android-28",
        "APP_MODULES=hev-socks5-tunnel", "REV_ID=74a76b9")
}
tasks.named("preBuild") { dependsOn(compileTunnel) }
