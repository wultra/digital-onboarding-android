# SDK Integration

## Core SDK

- **Android 9** (API level 28) or newer.
- [PowerAuth Mobile SDK](https://github.com/wultra/powerauth-mobile-sdk) needs to be available in your project
- [Enrollment Onboarding Server](https://developers.wultra.com/components/enrollment-server/develop/documentation/onboarding/index)

The core SDK is available from Maven Central. Add `mavenCentral()` to your repositories if it isn't already there.

```kotlin
repositories {
    mavenCentral()
}
```

Add the core SDK to your app module:

```kotlin
// Replace VERSION_DEFINITION with the actual library version.
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding:VERSION_DEFINITION")
```

## Presence check

SDK-managed presence checks require **Android 10** (API level 29) or newer. The liveness module is available from Maven Central, but its runtime dependency requires the iProov Maven repository. Add this entry to `dependencyResolutionManagement.repositories` in `settings.gradle.kts`:

```kotlin
maven {
    url = uri("https://raw.githubusercontent.com/iProov/android/master/maven/")
    content { includeModule("com.iproov.sdk", "iproov") }
}
```

Add the liveness module to your app at the same version as the core SDK:

```kotlin
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding-liveness-verification:VERSION_DEFINITION")
```

You don't need a separate iProov dependency. See [Presence Check](Presence-Check.md) for backend prerequisites and usage. If you already use the [legacy app-managed flow](App-Managed-Presence-Check.md), you don't need the liveness module. Check your provider's Android requirements.

## Optional document scanning

The document scanning module supports Android 9 (API level 28) or newer and pulls in Microblink BlinkID from Maven Central as a runtime dependency.
Applications that use only the core SDK do not download BlinkID or Jetpack Compose.

Add the module using the same version as the core SDK:

```kotlin
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding-document-scanning:VERSION_DEFINITION")
```

The backend must be configured for BlinkID. Applications using another provider (for example ZenID) can continue to
integrate it themselves using the opt-in low-level document-scanning APIs (`documentsInitSDK` and `documentsSubmit`).
Include only one document-scanning provider module per application. Each provider module exposes the
extension in `com.wultra.android.digitalonboarding`, but its configuration parameters may differ.

## Read next

- [Process Configuration](Process-Configuration.md)