plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.autoframer.camera"
    compileSdk = 34

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    api(project(":vision"))

    api(libs.camera.core)
    api(libs.camera.camera2) // Camera2CameraInfo for real zoom-range probing
    api(libs.camera.lifecycle)
    api(libs.camera.view) // PreviewView
    api(libs.camera.extensions) // vendor HDR/Night modes (graceful fallback)

    implementation(libs.androidx.annotation)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.process)
    // ProcessCameraProvider.getInstance returns Guava's ListenableFuture. The
    // androidx graph resolves guava:listenablefuture to an intentionally EMPTY
    // placeholder ("9999.0-empty-to-avoid-conflict-with-guava"), so the real
    // class must be provided by full Guava.
    implementation(libs.guava)

    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
