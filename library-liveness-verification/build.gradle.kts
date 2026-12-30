@file:Suppress("UnstableApiUsage")

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import groovy.util.Node
import groovy.util.NodeList
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

plugins {
    id("com.android.library")
    kotlin("android")
    id("org.jetbrains.dokka")
}

extra["VERSION_NAME"] = project(":library").property("VERSION_NAME")
extra["GROUP_ID"] = "com.wultra.android.digitalonboarding"
extra["ARTIFACT_ID"] = "wultra-digital-onboarding-liveness-verification"

apply<com.wultra.plugin.WultraAndroidReleasePlugin>()

afterEvaluate {
    extensions.configure<PublishingExtension> {
        publications.withType<MavenPublication>().configureEach {
            pom.withXml {
                val dependencyList = (asNode().get("dependencies") as NodeList).single() as Node
                val dependencies = dependencyList.children().filterIsInstance<Node>()
                val core = dependencies.filter {
                    (it.get("groupId") as groovy.util.NodeList).text() == "com.wultra.android.digitalonboarding" &&
                        (it.get("artifactId") as groovy.util.NodeList).text() == "library"
                }
                check(core.size == 1) { "Expected exactly one core library dependency in the POM" }
                ((core.single().get("artifactId") as groovy.util.NodeList).single() as Node)
                    .setValue("wultra-digital-onboarding")
                fun Node.field(name: String) = (get(name) as NodeList).text()
                val runtimeDependencies = dependencies.filter {
                    (it.field("groupId") == "com.iproov.sdk" && it.field("artifactId") == "iproov") ||
                        (it.field("groupId") == "org.jetbrains.kotlinx" && it.field("artifactId") == "kotlinx-coroutines-android")
                }
                check(runtimeDependencies.size == 2) { "Expected presence SDK and coroutines dependencies in the POM" }
                runtimeDependencies.forEach { it.appendNode("scope", "runtime") }
            }
        }
    }
}

android {
    namespace = "com.wultra.android.digitalonboarding.liveness"
    compileSdk = Constants.Android.compileSdkVersion
    buildToolsVersion = Constants.Android.buildToolsVersion

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-proguard-rules.pro")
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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.iproov.sdk:iproov:12.1.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.wultra.android.powerauth:powerauth-networking:3.0.0")
    testImplementation("com.wultra.android.powerauth:powerauth-sdk:2.1.0")
}
