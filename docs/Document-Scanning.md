# Document Scanning (BlinkID)

The document scanning module initializes the scanner with the backend, opens the camera, and uploads the captured sides of the next pending document. Your app presents document selection, decides when to start capture, and continues the server-driven verification flow. Choose the [built-in screen](#use-the-built-in-capture-screen), [supply a capture screen](#supply-a-capture-screen), or use [native scanner settings](#use-native-scanner-settings). All three are SDK-managed: WDO owns licensing, capture, validation, the optional OCR review step, and upload. If your app owns capture and submission instead, see [App-managed document scanning](App-Managed-Document-Scanning.md).

For capture-only scanning with server-side document verification via Microblink BlinkID Verify, use the [BlinkID Verify document scanning module](Document-Scanning-Verify.md) instead. See [Choosing between BlinkID and BlinkID Verify](SDK-Integration.md#choosing-between-blinkid-and-blinkid-verify) for a side-by-side comparison.

## Set up the module

- Follow [SDK Integration](SDK-Integration.md#document-scanning) to add the document scanning module. It requires Android 9 (API level 28) or newer.
- Configure your onboarding backend to return a Microblink BlinkID license for the active verification process. The module retrieves the license, initializes the scanner, and hosts the camera screen. Do not put a license key in your app or initialize the scanner separately.
- Pass the app's current `ComponentActivity` to `scanDocument()`. The module hosts capture in its own activity. Your app does not need to register a scanning activity or declare a separate scanner dependency unless it uses native settings.
- The scanner requests camera permission when needed. Its dependency contributes the `CAMERA` permission to the merged manifest, so the host does not need to request it before calling `scanDocument()`.
- The scanner copies `FLAG_SECURE` from the host window when launched. If your app blocks screenshots and screen recording, set the flag on the host activity before starting capture.

## Configure document scanning

Load the [process configuration](Process-Configuration.md) for the current process type. Use it to [present document selection](Verifying-User.md#set-document-types-to-scan), and pass `ConfigurationResponseData.documents` to `WDODocumentScanningConfiguration`.

The module checks the recognized document type against the selected type. For issuing country, it accepts any matching entry for the selected type across the configured groups. It compares ISO 3166-1 alpha-3 codes without regard to case. If the scanner cannot determine the country, no entry matches the type, or a matching entry has no country restriction, it skips the country check. These checks happen before the OCR callback and upload.

The default settings are enough to run a scan. Customize the module through Wultra models nested under `WDODocumentScanningConfiguration` without using provider types.

| Model | What it controls |
|---|---|
| `SdkSettings` and `RequestTimeout` | Resource downloads and timeouts, local resource paths, OTA updates, and proxy settings. The license key is still retrieved from the backend. |
| `SessionSettings` and `ScanningSettings` | Image source, single- or multi-side scanning, and capture and extraction settings (`DocumentCaptureSettings`, `BarcodeSettings`, `MrzSettings`, and `VizSettings`). |
| `UxSettings` | Scan timeouts, haptics, sound, passport-only capture, and help tooltip timing. |
| `UiSettings` | Help and onboarding UI, colors (`UiColors`), localized instructions and labels (`ScanningStrings` and `AccessibilityStrings`), camera preview masking, and Android system bars. |
| `CameraSettings` | Camera lens, desired resolution, and aspect ratio. |

By default, the module uses live video, automatic side capture, and the back camera. Captured input images are always enabled internally for upload. If you override `ScanningSettings.maxAllowedMismatchesPerField`, use a non-negative value.

When replacing an app-managed BlinkID 7 integration, configure blur and glare sensitivity in `DocumentCaptureSettings`. `blurSensitivityLevel` controls capture-quality detection, and `rejectBlurredImages` controls rejection. Neither changes what the live preview displays. BlinkID UX `8002.0.0` does not expose the old `recognitionModeFilter` in its scanning settings. Barcode extraction settings are not a replacement for that filter. Before review or upload, the module checks the recognized document type and issuing country against the configuration and verifies that the capture contains the sides required for that country.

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

### Style the system bars and mask the camera preview

The scanner has its own Android window. Configure `statusBar` and `navigationBar` independently. Set `lightIcons = true` to request light icons on a dark background. Omit a bar setting to leave its appearance to the scanner theme and Android.

For demos or QA, pass an opaque `cameraPreviewMaskColor` to cover the live preview without hiding scanner controls or changing what the scanner captures and uploads. This masks the preview rather than blurring it. It is not a screenshot or recording restriction and does not redact OCR data. Use the existing `FLAG_SECURE` behavior if your app must also block screenshots and recording.

```kotlin
val darkBar = WDODocumentScanningConfiguration.SystemBarStyle(
    backgroundColor = android.graphics.Color.BLACK,
    lightIcons = true
)
val configuration = WDODocumentScanningConfiguration(
    documents = processConfiguration.documents,
    uiSettings = WDODocumentScanningConfiguration.UiSettings(
        statusBar = darkBar,
        navigationBar = darkBar,
        cameraPreviewMaskColor = if (maskPreviewForDemo) android.graphics.Color.BLACK else null
    )
)
```

## Use native scanner settings

Use the Wultra models for ordinary integrations. For advanced settings on the built-in screen, pass `nativeSettings = WDONativeDocumentScanningSettings(...)` to `scanDocument()`. Only this overload uses provider-specific settings. Add `implementation("com.microblink:blinkid-ux:8002.0.0")` to your app, using the same version as the document-scanning module.

The `session`, `ux`, `ui`, and `camera` transforms receive the native settings after Wultra configuration has been applied. Use `copy()` to change only the settings you need. This includes extraction modules, document class filters, redaction, Material colors, typography, and scanner instruction and help strings. Wultra's Android system-bar and preview-mask settings still apply.

```kotlin
verificationService.scanDocument(
    activity = activity,
    configuration = configuration,
    nativeSettings = WDONativeDocumentScanningSettings(
        ux = { it.copy(classFilter = supportedDocumentFilter) },
        ui = { it.copy(colorScheme = scannerColorScheme) }
    )
)
```

Wultra still retrieves and manages the license, owns the scan callbacks, and requires document capture and input image return for upload. A session override that disables either fails the scan. Native redaction can affect the OCR fields or images used by verification. Check that your settings meet your backend's requirements.

## Use the built-in capture screen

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

## Supply a capture screen

Pass `captureUi` to `scanDocument()` to supply an Android view layout around the SDK scanner, for example to add your own header or exit button. This hook uses only Android and Wultra types and does not require Jetpack Compose or a separate scanner dependency in your app. The supplied scanner view still shows the camera preview, capture guidance, and built-in scanner controls. Keep it visible inside your layout. The module still handles capture and upload. System-bar and preview-mask settings also apply to this screen.

The factory receives the capture activity's context and is called again when that activity is recreated. Return a new, unattached root containing the supplied scanner view. Call `cancel()` to exit without upload. Use your own localized text resources, as in this example:

```kotlin
verificationService.scanDocument(
    activity = activity,
    configuration = configuration,
    captureUi = WDODocumentCaptureUi { context, scannerView, cancel ->
        android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(android.widget.Button(context).apply {
                setText(R.string.cancel_document_scan)
                setOnClickListener { cancel() }
            })
            addView(scannerView, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ))
        }
    }
)
```

## Review the scan before upload

Omit `onDocumentScanned` to submit automatically. To show an OCR preview, pass a callback that suspends until the user decides. Return `WDODocumentScanDecision.SUBMIT` to upload or `WDODocumentScanDecision.CANCEL` to discard the capture.

The scanner closes its activity in response to capture completion, and the callback only runs after capture validation succeeds. Present review UI from the host. If navigation requires the host to be resumed, wait for that lifecycle state.

The callback receives a `WDODocumentScanResult`: `requestedDocumentType` identifies what the app asked the user to scan, and `documentClassInfo` (`WDODocumentClassInfo`) describes what the scanner recognized. If classification is unavailable, its fields are empty. Extracted fields use models such as `WDODocumentText` (`value` is the best available text) and `WDODocumentDate`. For per-side details, use `subResults` (`WDODocumentSideScanResult`), which can contain visual inspection zone (`WDODocumentVizResult`), machine-readable zone (`WDODocumentMrzResult`), and barcode (`WDODocumentBarcodeResult`) data. Not every field is available on every document. Handle missing values and do not log OCR data.

The OCR result contains no images, including document, face, signature, and barcode crops. The module uses captured input images internally for upload.

## Observe progress

Pass `progressCallback` if your UI needs updates. It receives `WDODocumentScanningStatus` values: `RetrievingLicense`, `InitializingSDK`, `Scanning`, `UploadingDocuments(progress)`, and `Finished`. It can also report `UserCancel` or `Error(error)`. `UploadingDocuments` signals that upload is starting but does not provide reliable percentage updates. `Finished` means submission completed, not that the backend accepted the document. Use progress for UI feedback, not to advance verification.

## Handle cancellation and errors

- `USER_CANCELLED`: The user closed capture or your OCR callback returned `CANCEL`. No images are submitted.
- `DOCUMENT_MISMATCH` or `COUNTRY_MISMATCH`: Ask the user to scan the expected document. No images are submitted.
- `INVALID_STATE` or `MISSING_DOCUMENT_TO_SCAN`: Refresh `status()` and follow the returned state. A scan whose selection becomes stale during license retrieval or submission is reported as `INVALID_STATE`. Start a new capture only when a document is pending and the host activity is still valid. A host that's finishing or destroyed cannot launch capture.
- `ALREADY_IN_PROGRESS`: Wait for the active managed operation to finish before starting another.
- `LICENSE_RETRIEVAL_FAILED` or `SDK_INITIALIZATION_FAILED`: Check the backend's scanner license setup and any scanner resource settings you overrode.
- `VENDOR_ERROR` or `MISSING_CAPTURED_IMAGES`: Show a capture error before offering another attempt.
- `CAPTURE_UI_ERROR`: The app-supplied screen could not be created or did not contain the SDK scanner view. No images are submitted. Check the `captureUi` factory.
- `DOCUMENT_UPLOAD_FAILED`: Refresh `status()` before retrying. An error does not guarantee that the backend did not receive the upload. The module does not retain images for a replay. If the same document is still pending, offer a new capture.

`WDODocumentScanningException.reason` is the value to handle in your UI. `originalError` may provide diagnostic context, but provider initialization and capture errors do not expose raw vendor exceptions.

Cancelling the caller's coroutine propagates cancellation rather than returning `USER_CANCELLED`. If submission was already dispatched, refresh `status()` on resume rather than assuming it was cancelled.

## Continue verification

Do not upload the images separately. Use `result.state` as the next state in the [server-driven flow](Verifying-User.md#server-driven-flow). If it is `PROCESSING`, show the processing UI and poll `status()` as described in [Processing](Verifying-User.md#processing). Scan another document only when the server returns `SCAN_DOCUMENT` and there is a pending document.

## Read next

- [Presence Check](Presence-Check.md)
