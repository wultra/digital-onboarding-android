# Presence Check

The liveness verification module initializes the check with the backend, launches the capture UI, and submits confirmation after a successful capture. Your app decides when to start the check, handles the outcome, and continues the server-driven verification flow. It does not need to initialize the provider SDK, manage its capture session, or submit confirmation itself.

The module uses iProov internally and maps its configuration, progress, and errors to Wultra types. Your app does not need to import iProov models. These types describe the current module, not a provider-independent contract. Other provider modules may expose different options, progress updates, or errors. The app still uses the returned verification state to decide what to show next.

## Set up the module

- Follow [SDK Integration](SDK-Integration.md#presence-check) to add the liveness module and its Maven repository. The module requires Android 10 (API level 29) or newer.
- Make sure your onboarding backend is configured to run presence checks with iProov. The SDK obtains the session token directly from the backend.

## Configure the presence check

Configuration is optional. To customize capture, create a `WDOPresenceCheckConfiguration`. Its `Options` model exposes the current provider's settings for branding (title, colors, logo, font, and close button), capture appearance (filters, prompts, and oval colors), accessibility, screenshots, and session settings. Unset options retain the provider defaults. The backend determines which assurance mode to run. Use `genuinePresenceAssurance` or `livenessAssurance` to customize that mode's UI.

For example, set a localized title and a custom logo. `localizedTitle` and `logoResId` are values supplied by your app:

```kotlin
val configuration = WDOPresenceCheckConfiguration(
    options = WDOPresenceCheckConfiguration.Options(
        title = localizedTitle,
        logo = WDOPresenceCheckConfiguration.Icon.Resource(logoResId)
    )
)
```

For environment-specific setup, `url` overrides the built-in streaming URL only when the backend does not supply one. The URL must use `wss://` and include a host. An invalid URL results in `INVALID_STREAMING_URL` rather than a fallback. `options.timeoutSecs` sets the session timeout in seconds. If your deployment requires certificate pinning, `options.certificates` accepts Base64-encoded SHA-256 hashes of certificate subject public key information (SPKI).

## Run the presence check

Call `VerificationService.status()` on entry to verification. When the current state is `PRESENCE_CHECK`, show the presence-check screen. When the user taps Start, call the liveness module's `startPresenceCheck()` extension on the same service from a main-thread coroutine. The callbacks in this example represent your app's UI handlers:

```kotlin
suspend fun runPresenceCheck(
    verificationService: VerificationService,
    showState: (VerificationStateData) -> Unit,
    showCancelled: () -> Unit,
    showRejected: () -> Unit,
    showError: (WDOPresenceCheckException) -> Unit
) {
    val result = try {
        verificationService.startPresenceCheck()
    } catch (error: WDOPresenceCheckException) {
        when (error.reason) {
            WDOPresenceCheckException.Reason.USER_CANCELLED -> showCancelled()
            WDOPresenceCheckException.Reason.REJECTED -> showRejected()
            else -> showError(error)
        }
        return
    }

    showState(result.state)
}
```

The example uses the defaults. To apply custom settings, call `startPresenceCheck(configuration = configuration)` in the same `try` block.

## Observe progress

Pass `progressCallback` if your UI needs updates. It receives `WDOPresenceCheckStatus` values: `RetrievingToken`, `Starting`, `Ready`, `Processing(progress, message)`, `UploadingConfirmation`, and `Finished`. It can also report `UserCancel` or `Error(error)`. Use these updates for UI feedback, not to advance onboarding. `Finished` means confirmation was submitted, not that the backend accepted the check.

## Handle cancellation and errors

Use `WDOPresenceCheckException.reason` to decide what to show or do next:

- `USER_CANCELLED` means the user closed the capture. Return them to your verification UI without treating cancellation as a rejection.
- `REJECTED` means the capture was not accepted. The SDK does not submit confirmation. Show the rejection without advancing the flow. Before offering another attempt after cancellation or rejection, refresh `status()` and only restart capture if the state is still `PRESENCE_CHECK`.
- `INVALID_STATE` means the check cannot run for the current verification state or the process has changed. Refresh `status()` and follow the returned state.
- `ALREADY_IN_PROGRESS` means another managed verification operation is active on this service. Wait for it to finish rather than launching a second check.
- `TOKEN_RETRIEVAL_FAILED`, `MISSING_VERIFICATION_TOKEN`, and `INVALID_STREAMING_URL` indicate a session setup problem. Check the backend response or the configured fallback URL as applicable.
- `VENDOR_ERROR` means the capture SDK could not start or complete the session. `originalError` contains a sanitized error for this case, not the underlying provider exception.
- `CONFIRMATION_UPLOAD_FAILED` means capture succeeded but the SDK could not confirm submission. Refresh `status()` before retrying instead of assuming the backend did not receive confirmation.

Cancelling the caller's coroutine is different from the user closing the capture. The SDK cancels the active capture session and lets coroutine cancellation propagate. If a backend request was already sent, fetch fresh status when resuming the flow.

## Continue verification

Do not submit confirmation yourself. After the SDK submits confirmation, use `result.state` as the next state in the [server-driven flow](Verifying-User.md#server-driven-flow). For `PROCESSING` with `ProcessingItem.VERIFYING_PRESENCE`, show the processing UI and call `status()` again as described in [Processing](Verifying-User.md#processing). A successful capture and confirmation are not the final backend verdict. For example, show the OTP screen only if the backend returns `OTP`.

## Read next

- [Language Configuration](Language-Configuration.md)
