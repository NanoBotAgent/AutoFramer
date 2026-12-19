plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.autoframer.vision"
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

    implementation(libs.androidx.annotation)
    implementation(libs.kotlinx.coroutines.android)
    // ImageProxy contract for the close-guarantee pipeline.
    implementation(libs.camera.core)
    // Free on-device inference (no network, no keys).
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.mlkit.subject.segmentation)
    // Direct TFLite Interpreter for the bundled NIMA aesthetic/technical models.
    implementation(libs.tensorflow.lite)

    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
