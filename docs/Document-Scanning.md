# Document Scanning

The document scanning module initializes the scanner with the backend, opens the camera, and uploads the captured sides of the next pending document. Your app presents document selection, decides when to start capture, and continues the server-driven verification flow. It does not initialize the scanner or upload the images itself.

## Set up the module

- Follow [SDK Integration](SDK-Integration.md#document-scanning) to add the document scanning module. It requires Android 9 (API level 28) or newer.
- Configure your onboarding backend for Microblink BlinkID so it returns a BlinkID license for the active verification process. The module retrieves the license, initializes BlinkID, and hosts the camera screen. Do not put a license key in your app or initialize BlinkID separately.
- Pass the app's current `ComponentActivity` to `scanDocument()`. The module opens its own scanner screen; your app does not need to register a scanning activity or declare a separate BlinkID dependency.
- The scanner requests camera permission when needed. Its dependency contributes the `CAMERA` permission to the merged manifest; the host does not need to request it before calling `scanDocument()`.
- The scanner copies `FLAG_SECURE` from the host window when launched. If your app blocks screenshots and screen recording, set the flag on the host activity before starting capture.

## Configure document scanning

Load the [process configuration](Process-Configuration.md) for the current process type. Use it to [present document selection](Verifying-User.md#set-document-types-to-scan), and pass `ConfigurationResponseData.documents` to `WDODocumentScanningConfiguration`.

The module checks the recognized document type against the selected type. For issuing country, it accepts any matching entry for the selected type across the configured groups. It compares ISO 3166-1 alpha-3 codes without regard to case. If the scanner cannot determine the country, no entry matches the type, or a matching entry has no country restriction, it skips the country check. These checks happen before the OCR callback and upload.

The default settings are enough to run a scan. Customize the module through Wultra models nested under `WDODocumentScanningConfiguration`; no BlinkID types are needed.

| Model | What it controls |
|---|---|
| `SdkSettings` and `RequestTimeout` | Resource downloads and timeouts, local resource paths, OTA updates, and proxy settings. The license key is still retrieved from the backend. |
| `SessionSettings` and `ScanningSettings` | Image source, single- or multi-side scanning, and capture and extraction settings (`DocumentCaptureSettings`, `BarcodeSettings`, `MrzSettings`, and `VizSettings`). |
| `UxSettings` | Scan timeouts, haptics, sound, passport-only capture, and help tooltip timing. |
| `UiSettings` | Help and onboarding UI, colors (`UiColors`), and localized instructions and labels (`ScanningStrings` and `AccessibilityStrings`). |
| `CameraSettings` | Camera lens, desired resolution, and aspect ratio. |

By default, the module uses live video, automatic side capture, and the back camera. Captured input images are always enabled internally for upload. If you override `ScanningSettings.maxAllowedMismatchesPerField`, use a non-negative value.

When replacing an App-managed BlinkID 7 integration, configure blur and glare sensitivity in `DocumentCaptureSettings`. BlinkID UX `8002.0.0` does not expose the old `recognitionModeFilter` in its scanning settings; barcode extraction settings are not a replacement for that filter. The module still validates the recognized document type and configured issuing country before review or upload.

For example, to show the scanner's onboarding dialog and request 1080p capture, pass this configuration to `scanDocument()` instead of the basic configuration shown below:

```kotlin
val configuration = WDODocumentScanningConfiguration(
    documents = processConfiguration.documents,
    uiSettings = WDODocumentScanningConfiguration.UiSettings(showOnboardingDialog = true),
    cameraSettings = WDODocumentScanningConfiguration.CameraSettings(
        desiredResolution = WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_1080P
    )
)
```

## Run document scanning

Call `VerificationService.status()` on entry to verification. When the current state is `SCAN_DOCUMENT`, prompt the user to start capture. Call `scanDocument()` on the same service from a main-thread coroutine. Each call handles one pending document.

```kotlin
suspend fun runDocumentScan(
    verificationService: VerificationService,
    activity: ComponentActivity,
    processConfiguration: ConfigurationResponseData,
    showState: (VerificationStateData) -> Unit,
    showCancelled: () -> Unit,
    showError: (WDODocumentScanningException) -> Unit,
    reviewScan: (suspend (WDODocumentScanResult) -> WDODocumentScanDecision)? = null,
    showProgress: ((WDODocumentScanningStatus) -> Unit)? = null
) {
    val result = try {
        verificationService.scanDocument(
            activity = activity,
            configuration = WDODocumentScanningConfiguration(documents = processConfiguration.documents),
            onDocumentScanned = reviewScan,
            progressCallback = showProgress
        )
    } catch (error: WDODocumentScanningException) {
        when (error.reason) {
            WDODocumentScanningException.Reason.USER_CANCELLED -> showCancelled()
            else -> showError(error)
        }
        return
    }

    showState(result.state)
}
```

### Review the scan before upload

Omit `onDocumentScanned` to submit automatically. To show an OCR preview, pass a callback that suspends until the user decides. Return `WDODocumentScanDecision.SUBMIT` to upload or `WDODocumentScanDecision.CANCEL` to discard the capture.

The scanner closes its activity in response to capture completion, and the callback only runs after capture validation succeeds. Present review UI from the host; if navigation requires the host to be resumed, wait for that lifecycle state.

The callback receives a `WDODocumentScanResult`: `requestedDocumentType` identifies what the app asked the user to scan, and `documentClassInfo` (`WDODocumentClassInfo`) describes what the scanner recognized. If classification is unavailable, its fields are empty. Extracted fields use models such as `WDODocumentText` (`value` is the best available text) and `WDODocumentDate`. For per-side details, use `subResults` (`WDODocumentSideScanResult`), which can contain visual inspection zone (`WDODocumentVizResult`), machine-readable zone (`WDODocumentMrzResult`), and barcode (`WDODocumentBarcodeResult`) data. Not every field is available on every document; handle missing values and do not log OCR data.

The OCR result contains no images, including document, face, signature, and barcode crops. The module uses captured input images internally for upload.

## Observe progress

Pass `progressCallback` if your UI needs updates. It receives `WDODocumentScanningStatus` values: `RetrievingLicense`, `InitializingSDK`, `Scanning`, `UploadingDocuments(progress)`, and `Finished`. It can also report `UserCancel` or `Error(error)`. `UploadingDocuments` signals that upload is starting; do not rely on it for percentage updates. `Finished` means submission completed, not that the backend accepted the document. Use progress for UI feedback, not to advance verification.

## Handle cancellation and errors

- `USER_CANCELLED`: The user closed capture or your OCR callback returned `CANCEL`. No images are submitted.
- `DOCUMENT_MISMATCH` or `COUNTRY_MISMATCH`: Ask the user to scan the expected document. No images are submitted.
- `INVALID_STATE` or `MISSING_DOCUMENT_TO_SCAN`: Refresh `status()` and follow the returned state. Start a new capture only when a document is pending and the host activity is still valid. A host that's finishing or destroyed cannot launch capture.
- `ALREADY_IN_PROGRESS`: Wait for the active managed operation to finish before starting another.
- `LICENSE_RETRIEVAL_FAILED` or `SDK_INITIALIZATION_FAILED`: Check the backend's BlinkID license setup and any scanner resource settings you overrode.
- `VENDOR_ERROR` or `MISSING_CAPTURED_IMAGES`: Show a capture error before offering another attempt.
- `DOCUMENT_UPLOAD_FAILED`: Refresh `status()` before retrying. An error does not guarantee that the backend did not receive the upload. The module does not retain images for a replay; if the same document is still pending, offer a new capture.

`WDODocumentScanningException.reason` is the value to handle in your UI. `originalError` may provide diagnostic context; provider initialization and capture errors do not expose raw BlinkID exceptions.

Cancelling the caller's coroutine propagates cancellation rather than returning `USER_CANCELLED`. If submission was already dispatched, refresh `status()` on resume rather than assuming it was cancelled.

## Continue verification

Do not upload the images separately. Use `result.state` as the next state in the [server-driven flow](Verifying-User.md#server-driven-flow). If it is `PROCESSING`, show the processing UI and poll `status()` as described in [Processing](Verifying-User.md#processing). Scan another document only when the server returns `SCAN_DOCUMENT` and there is a pending document.

## Read next

- [Presence Check](Presence-Check.md)
