# App-managed document scanning

Use this guide if your app integrates a document scanner directly. For new integrations, we recommend [SDK-managed document scanning (BlinkID)](Document-Scanning.md) or [SDK-managed document scanning (BlinkID Verify)](Document-Scanning-Verify.md).

Keep your provider dependency and make sure your onboarding backend supports it. You do not need the document scanning module. Your app owns camera capture, document and side validation, errors, and submission. Passing `captureUi` or `nativeSettings` to `scanDocument()` does not make the flow app-managed: the SDK still captures and submits the document in both cases.

## Run the app-managed flow

1. **Select the next document.** When `VerificationService.status()` returns `SCAN_DOCUMENT`, use `VerificationStateScanDocumentData.scanDocumentProcess.nextDocumentToScan()`. If there is no pending document, refresh status instead of starting capture.
2. **Initialize the scanner if required.** Pass the provider's challenge to `documentsInitSDK()` and use the returned token to authorize the scanner. Initialization alone does not advance verification.
3. **Capture and submit.** Capture the required sides and [validate the result](#validate-captured-documents) before creating one `DocumentFile` per side. Use `DocumentSide.FRONT` for a one-sided document. Supply an image signature only if your backend supports it. `ScannedDocument.createFileForUpload()` can carry forward the original side ID for a re-upload. Keep images to hundreds of kilobytes where possible to avoid slow uploads.
4. **Continue from the returned state.** On successful submission, show the returned verification state and poll `status()` for `PROCESSING`, as in the [server-driven flow](Verifying-User.md#server-driven-flow).

Kotlin callers must opt in with `@OptIn(WDOCustomIntegrationApi::class)` when calling `documentsInitSDK()` or `documentsSubmit()`. The following example submits captured images for the selected document:

```kotlin
@OptIn(WDOCustomIntegrationApi::class)
fun submitCapturedDocument(
    verificationService: VerificationService,
    document: ScannedDocument,
    capturedSides: Map<DocumentSide, ByteArray>,
    showState: (VerificationStateData) -> Unit,
    showError: (VerificationService.Fail) -> Unit
) {
    val files = capturedSides.map { (side, image) ->
        document.createFileForUpload(side, image)
    }
    verificationService.documentsSubmit(files, progressCallback = {}) { result ->
        result.onSuccess { showState(it.state) }.onFailure(showError)
    }
}
```

## Validate captured documents

Before showing an OCR preview or uploading, check the scan against the selected document and the [current process configuration](Process-Configuration.md):

- **Document type:** Map the scanner's recognized type to a backend document type and compare it with the selected type. If the scanner cannot identify the type, do not treat that alone as a mismatch.
- **Issuing country:** Compare the scanner's ISO 3166-1 alpha-3 country code with the selected document type's configured `country`, ignoring case. Skip this check if either code is missing. This is the country that issued the document, not the holder's nationality.

On a mismatch, ask the user to scan the expected document and do not upload the rejected capture. These checks are app-side feedback, not a substitute for backend verification.
