# Document Scanning (BlinkID Verify)

The BlinkID Verify document scanning module initializes Microblink BlinkID Verify with the backend, opens the camera, and uploads the captured sides of the next pending document. Your app presents document selection, decides when to start capture, and continues the server-driven verification flow. It does not initialize the scanner or upload the images itself.

For on-device OCR extraction and client-side document/country classification, use the [BlinkID document scanning module](Document-Scanning.md) instead. See [Choosing between BlinkID and BlinkID Verify](SDK-Integration.md#choosing-between-blinkid-and-blinkid-verify) for a side-by-side comparison.

## Set up the module

- Follow [SDK Integration](SDK-Integration.md#document-scanning) to add the `wultra-digital-onboarding-document-scanning-verify` module. It requires Android 9 (API level 28) or newer.
- The module declares Jetpack Compose UI `1.11.2` and `androidx.activity:activity-compose:1.13.0` as runtime dependencies (required by BlinkID Verify `4000.0.1`). If your host app uses an older Compose BOM or `compileSdk < 36`, align your Compose and `compileSdk` versions accordingly to avoid transitive dependency conflicts.
- Configure your onboarding backend for Microblink BlinkID Verify so it returns a BlinkID Verify license for the active verification process. The module retrieves the license, initializes BlinkID Verify, and hosts the camera screen. Do not put a license key in your app or initialize BlinkID Verify separately.
- Pass the app's current `ComponentActivity` to `scanDocumentVerify()`. The module opens its own scanner screen; your app does not need to register a scanning activity or declare a separate BlinkID Verify dependency.
- The scanner requests camera permission when needed. Its dependency contributes the `CAMERA` permission to the merged manifest; the host does not need to request it before calling `scanDocumentVerify()`.
- The scanner copies `FLAG_SECURE` from the host window when launched. If your app blocks screenshots and screen recording, set the flag on the host activity before starting capture.

## Configure document scanning

Load the [process configuration](Process-Configuration.md) for the current process type. Use it to [present document selection](Verifying-User.md#set-document-types-to-scan), and pass `ConfigurationResponseData.documents` to `WDODocumentVerifyConfiguration`.

When `documents` is provided, the module checks that all required sides for the selected document type were captured before uploading (for example, both front and back sides for a two-sided document). Document classification, OCR extraction, and issuing-country validation are performed server-side after upload.

The default settings are enough to run a scan. Customize scanning behavior through models nested under `WDODocumentVerifyConfiguration`.

| Model | What it controls |
|---|---|
| `SdkSettings` and `RequestTimeout` | Resource downloads and timeouts, local resource paths, licensee, and proxy settings. The license key is still retrieved from the backend. |
| `SessionSettings`, `ScanningSettings`, and `ImageQualitySettings` | Image source, unsupported back capture, passport data page capture, and image quality match levels / interpretation (`MatchLevel`, `ImageQualityInterpretation`). |
| `UxSettings` | Scan timeouts, haptics, sound, and help tooltip timing. |
| `UiSettings` | Help and onboarding UI, colors (`UiColors`), and localized instructions and labels (`ScanningStrings` and `AccessibilityStrings`). |
| `CameraSettings` | Camera lens, desired resolution, and aspect ratio. |

By default, the module uses live video and the back camera, and applies the scanner's built-in capture defaults.

For example, to show the scanner's onboarding dialog and request 1080p capture, pass this configuration to `scanDocumentVerify()` instead of the basic configuration shown below:

```kotlin
val configuration = WDODocumentVerifyConfiguration(
    documents = processConfiguration.documents,
    uiSettings = WDODocumentVerifyConfiguration.UiSettings(showOnboardingDialog = true),
    cameraSettings = WDODocumentVerifyConfiguration.CameraSettings(
        desiredResolution = WDODocumentVerifyConfiguration.CameraResolution.RESOLUTION_1080P
    )
)
```

## Run document scanning

Call `VerificationService.status()` on entry to verification. When the current state is `SCAN_DOCUMENT`, prompt the user to start capture. Call `scanDocumentVerify()` on the same service from a main-thread coroutine. Each call handles one pending document.

```kotlin
suspend fun runDocumentScanVerify(
    verificationService: VerificationService,
    activity: ComponentActivity,
    processConfiguration: ConfigurationResponseData,
    showState: (VerificationStateData) -> Unit,
    showCancelled: () -> Unit,
    showError: (WDODocumentVerifyException) -> Unit,
    showProgress: ((WDODocumentVerifyStatus) -> Unit)? = null
) {
    val result = try {
        verificationService.scanDocumentVerify(
            activity = activity,
            configuration = WDODocumentVerifyConfiguration(documents = processConfiguration.documents),
            progressCallback = showProgress
        )
    } catch (error: WDODocumentVerifyException) {
        when (error.reason) {
            WDODocumentVerifyException.Reason.USER_CANCELLED -> showCancelled()
            else -> showError(error)
        }
        return
    }

    showState(result.state)
}
```

## Observe progress

Pass `progressCallback` if your UI needs updates. It receives `WDODocumentVerifyStatus` values: `RetrievingLicense`, `InitializingSDK`, `Scanning`, `UploadingDocuments(progress)`, and `Finished`. It can also report `UserCancel` or `Error(error)`. `UploadingDocuments` signals that upload is starting; do not rely on it for percentage updates. `Finished` means submission completed, not that the backend accepted the document. Use progress for UI feedback, not to advance verification.

## Handle cancellation and errors

- `USER_CANCELLED`: The user closed capture. No images are submitted.
- `INVALID_STATE` or `MISSING_DOCUMENT_TO_SCAN`: Refresh `status()` and follow the returned state. Start a new capture only when a document is pending and the host activity is still valid. A host that's finishing or destroyed cannot launch capture.
- `ALREADY_IN_PROGRESS`: Wait for the active managed operation to finish before starting another.
- `LICENSE_RETRIEVAL_FAILED` or `SDK_INITIALIZATION_FAILED`: Check the backend's BlinkID Verify license setup and any scanner resource settings you overrode.
- `VENDOR_ERROR` or `MISSING_CAPTURED_IMAGES`: Show a capture error before offering another attempt.
- `DOCUMENT_UPLOAD_FAILED`: Refresh `status()` before retrying. An error does not guarantee that the backend did not receive the upload. The module does not retain images for a replay; if the same document is still pending, offer a new capture.

`WDODocumentVerifyException.reason` is the value to handle in your UI. `originalError` may provide diagnostic context; provider initialization (`SDK_INITIALIZATION_FAILED`) and capture (`VENDOR_ERROR`) errors do not expose raw BlinkID Verify exceptions.

Cancelling the caller's coroutine propagates cancellation rather than returning `USER_CANCELLED`. If submission was already dispatched, refresh `status()` on resume rather than assuming it was cancelled.

## Continue verification

Do not upload the images separately. Use `result.state` as the next state in the [server-driven flow](Verifying-User.md#server-driven-flow). If it is `PROCESSING`, show the processing UI and poll `status()` as described in [Processing](Verifying-User.md#processing). Scan another document only when the server returns `SCAN_DOCUMENT` and there is a pending document.

## Read next

- [Presence Check](Presence-Check.md)
