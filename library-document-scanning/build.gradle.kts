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
                val runtimeDependencies = dependencies.filter {
                    (it.field("groupId") == "com.microblink" && it.field("artifactId") == "blinkid-ux") ||
                        (it.field("groupId") == "androidx.camera" && it.field("artifactId") == "camera-view") ||
                        (it.field("groupId") == "org.jetbrains.kotlinx" && it.field("artifactId") == "kotlinx-coroutines-android") ||
                        (it.field("groupId") == "androidx.activity" && it.field("artifactId") == "activity-compose")
                }
                check(runtimeDependencies.size == 4) {
                    "Expected BlinkID, CameraX, coroutines and activity-compose dependencies in the POM"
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

dependencies {
    api(project(":library"))
    api("androidx.activity:activity:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("com.microblink:blinkid-ux:8002.0.0")
    implementation("androidx.camera:camera-view:1.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.wultra.android.powerauth:powerauth-networking:3.0.0")
    testImplementation("com.wultra.android.powerauth:powerauth-sdk:2.1.0")
}
