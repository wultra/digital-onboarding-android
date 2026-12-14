# SDK Integration

## Requirements

- __Android 9__ (API level 28)+
- [PowerAuth Mobile SDK](https://github.com/wultra/powerauth-mobile-sdk) needs to be available in your project
- [Enrollment Onboarding Server](https://developers.wultra.com/components/enrollment-server/develop/documentation/onboarding/index)

## Maven Central

The library is available in maven-central.

Add `mavenCentral` as a library source if not already added.

```kotlin
repositories {
    mavenCentral()
}
```

Then add a dependency

```kotlin
// Replace VERSION_DEFINITION with the actual library version.
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding:VERSION_DEFINITION")
```

## Optional liveness verification

The liveness verification module requires Android 10 (API level 29) or newer.
Applications that use only the core SDK retain the API level 28 requirement and do not download the provider SDK.
If you enable the module, add the vendor Maven repository to `settings.gradle.kts` alongside your existing repositories:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://raw.githubusercontent.com/iProov/android/master/maven/")
            content { includeModule("com.iproov.sdk", "iproov") }
        }
    }
}
```

Add the module using the same version as the core SDK:

```kotlin
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding-liveness-verification:VERSION_DEFINITION")
```

The module pulls in iProov as a runtime dependency, so you do not need to declare it separately.
The backend must be configured for iProov. Applications using another provider can continue to
integrate it themselves using the opt-in low-level presence-check APIs.
Include only one presence-check provider module per application. Each provider module exposes the
extension in `com.wultra.android.digitalonboarding`, but its configuration parameters may differ.

## Read next

- [Process Configuration](Process-Configuration.md)