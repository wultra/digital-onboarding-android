# Migration from 3.2.x to 4.0.x

## Fix compilation errors in existing integrations

When upgrading to 4.0, Kotlin callers of the following low-level APIs must add `@OptIn(WDOCustomIntegrationApi::class)` to the functions that call them:

- **Document scanning:** `documentsInitSDK()` and `documentsSubmit()`.
- **Presence check:** `presenceCheckInit()` and `presenceCheckSubmit()`.

No dependency or flow changes are required to keep an existing integration. See the guides for [app-managed document scanning](App-Managed-Document-Scanning.md) and [app-managed presence checks](App-Managed-Presence-Check.md). If your app does not call these methods, no opt-in is needed.

## Recommended approach for new integrations

Starting with 4.0, we recommend SDK-managed document scanning and presence checks for new integrations. Existing clients can keep their app-managed flows after applying the Kotlin opt-in above. Adopting either module is optional.

### Adopt SDK-managed document scanning (optional)

Choose either the [BlinkID module](Document-Scanning.md) (`wultra-digital-onboarding-document-scanning`) for on-device OCR and document/country classification, or the [BlinkID Verify module](Document-Scanning-Verify.md) (`wultra-digital-onboarding-document-scanning-verify`) for capture-only server-side verification:

1. Follow the [BlinkID module setup instructions](Document-Scanning.md#set-up-the-module) or [BlinkID Verify module setup instructions](Document-Scanning-Verify.md#set-up-the-module), including the Android and backend requirements.
2. Keep your document selection UI. When verification reaches `SCAN_DOCUMENT`, replace manual scanner initialization, capture, and upload with [`scanDocument()`](Document-Scanning.md#run-document-scanning) or [`scanDocumentVerify()`](Document-Scanning-Verify.md#run-document-scanning). Pass the document requirements from the current process configuration and continue from `result.state`.
3. If your app uses BlinkID with an OCR review screen, use `onDocumentScanned` to show it and return the user's decision. Do not separately call `documentsInitSDK()` or `documentsSubmit()` for a scan handled by either module.
4. Remove the old BlinkID scanner code and direct dependency from the build variant adopting SDK-managed scanning. Do not mix App-managed BlinkID 7 with the module's BlinkID UX 8 or BlinkID Verify runtime in the same variant.
5. On upload failure, refresh `status()` and offer a rescan if the document is still pending. Unlike an App-managed flow that retains images, `scanDocument()` and `scanDocumentVerify()` cannot retry an upload using the previous capture.

### Adopt SDK-managed presence checks (optional)

1. Follow the [module setup instructions](Presence-Check.md#set-up-the-module), including the Android and backend requirements.
2. When `status()` returns `PRESENCE_CHECK`, replace manual initialization, capture, and submission with [`startPresenceCheck()`](Presence-Check.md#run-the-presence-check). Continue from `result.state`. Do not submit confirmation separately.
3. Remove the direct provider dependency if no other app code uses it. Keep the provider Maven repository so Gradle can resolve the runtime dependency.

If your app previously submitted confirmation after a rejected capture, note that the managed flow returns `REJECTED` **without submitting confirmation**. Handle rejection in the app UI and refresh `status()` before offering another attempt.
