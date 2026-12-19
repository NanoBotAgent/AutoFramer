// AutoFramer :core — pure, dependency-free Kotlin.
// Every auto-framing decision (crop math, coordinate transforms, LUT sampling,
// scoring, pooling, throttling, state machine, zoom math) lives here so the
// mandated unit tests can run on the plain JVM with zero Android dependencies.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

dependencies {
    // kotlinx-coroutines-core is a pure JVM library (no Android deps): ZoomSettle
    // is a suspend-polling helper consumed by the camera layer.
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
