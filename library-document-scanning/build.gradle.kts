@file:Suppress("UnstableApiUsage")

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import groovy.util.Node
import groovy.util.NodeList
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

plugins {
    id("com.android.library")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.dokka")
}

extra["VERSION_NAME"] = project(":library").property("VERSION_NAME")
extra["GROUP_ID"] = "com.wultra.android.digitalonboarding"
extra["ARTIFACT_ID"] = "wultra-digital-onboarding-document-scanning"

apply<com.wultra.plugin.WultraAndroidReleasePlugin>()

afterEvaluate {
    extensions.configure<PublishingExtension> {
        publications.withType<MavenPublication>().configureEach {
            pom.withXml {
                val dependencyList = (asNode().get("dependencies") as NodeList).single() as Node
                val dependencies = dependencyList.children().filterIsInstance<Node>()
                fun Node.field(name: String) = (get(name) as NodeList).text()
                val core = dependencies.filter {
                    it.field("groupId") == "com.wultra.android.digitalonboarding" &&
                        it.field("artifactId") == "library"
                }
                check(core.size == 1) { "Expected exactly one core library dependency in the POM" }
                ((core.single().get("artifactId") as NodeList).single() as Node)
                    .setValue("wultra-digital-onboarding")
                val expectedRuntimeCoordinates = setOf(
                    "com.microblink:blinkid-verify-ux",
                    "org.jetbrains.kotlinx:kotlinx-coroutines-android",
                    "androidx.activity:activity-compose",
                    "androidx.compose.ui:ui",
                    "androidx.compose.ui:ui-graphics",
                    "androidx.compose.ui:ui-text",
                    "androidx.compose.foundation:foundation",
                    "androidx.compose.animation:animation"
                )
                val runtimeDependencies = dependencies.filter {
                    "${it.field("groupId")}:${it.field("artifactId")}" in expectedRuntimeCoordinates
                }
                check(runtimeDependencies.size == expectedRuntimeCoordinates.size) {
                    "Expected BlinkID Verify, coroutines, activity-compose, and Compose UI dependencies in the POM"
                }
                runtimeDependencies.forEach { it.appendNode("scope", "runtime") }
            }
        }
    }
}

android {
    namespace = "com.wultra.android.digitalonboarding.documentscanning"
    compileSdk = Constants.Android.compileSdkVersion
    buildToolsVersion = Constants.Android.buildToolsVersion

    defaultConfig {
        minSdk = Constants.Android.minSdkVersion
        consumerProguardFiles("consumer-proguard-rules.pro")
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = Constants.Java.sourceCompatibility
        targetCompatibility = Constants.Java.targetCompatibility
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(Constants.Java.kotlinJvmTarget))
        }
    }
}

val composeUiVersion = "1.11.2"

dependencies {
    api(project(":library"))
    api("androidx.activity:activity:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    // blinkid-verify-ux 4000.x is compiled against Compose UI 1.11+ (Painter.$stable)
    implementation("androidx.compose.ui:ui:$composeUiVersion")
    implementation("androidx.compose.ui:ui-graphics:$composeUiVersion")
    implementation("androidx.compose.ui:ui-text:$composeUiVersion")
    implementation("androidx.compose.foundation:foundation:$composeUiVersion")
    implementation("androidx.compose.animation:animation:$composeUiVersion")
    implementation("com.microblink:blinkid-verify-ux:4000.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.wultra.android.powerauth:powerauth-networking:3.0.0")
    testImplementation("com.wultra.android.powerauth:powerauth-sdk:2.1.0")
}
