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

Add the managed modules for the steps your backend uses. The choice is independent for document scanning and presence check. The backend determines which steps occur and in what order.

## Document scanning

SDK-managed document scanning requires **Android 9** (API level 28) or newer. Two optional modules are available from Maven Central at the same version as the core SDK, depending on your backend configuration:

- **Microblink BlinkID** (on-device OCR and document/country classification):

```kotlin
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding-document-scanning:VERSION_DEFINITION")
```

- **Microblink BlinkID Verify** (image capture for server-side verification):

```kotlin
implementation("com.wultra.android.digitalonboarding:wultra-digital-onboarding-document-scanning-verify:VERSION_DEFINITION")
```

You don't need a separate BlinkID or BlinkID Verify dependency. See [Document Scanning (BlinkID)](Document-Scanning.md) or [Document Scanning (BlinkID Verify)](Document-Scanning-Verify.md) for backend prerequisites and usage. If you use [app-managed document scanning](App-Managed-Document-Scanning.md), you don't need either module. Check your provider's Android requirements.

### Choosing between BlinkID and BlinkID Verify

- **Backend and license configuration (primary driver):** Your Enrollment Onboarding Server configuration and Microblink license determine which module to use. A BlinkID license cannot initialize BlinkID Verify and vice versa — choosing the wrong module fails at SDK initialization.
- **Mutual exclusivity:** Do not add both document scanning modules to the same build variant.
- **Compose & SDK requirements:** `wultra-digital-onboarding-document-scanning-verify` pulls Jetpack Compose UI `1.11.2` and `androidx.activity:activity-compose:1.13.0` as runtime dependencies (required by BlinkID Verify `4000.0.1`). If your app uses an older Compose BOM or `compileSdk < 36`, align your Compose and `compileSdk` versions to avoid transitive dependency conflicts.

| Capability | BlinkID (`wultra-digital-onboarding-document-scanning`) | BlinkID Verify (`wultra-digital-onboarding-document-scanning-verify`) |
|---|---|---|
| Entry point | `scanDocument()` | `scanDocumentVerify()` |
| On-device OCR & `onDocumentScanned` review | Yes | No |
| Client-side document type & issuing country checks | Yes | No (performed server-side) |
| Required side-count validation (`sideCount`) | Yes | Yes |
| Server-side document verification / fraud checks | Depending on backend | Yes (primary flow) |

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

You don't need a separate iProov dependency. See [Presence Check](Presence-Check.md) for backend prerequisites and usage. If you use [app-managed presence checks](App-Managed-Presence-Check.md), you don't need the liveness module. Check your provider's Android requirements.

## Read next

- [Process Configuration](Process-Configuration.md)