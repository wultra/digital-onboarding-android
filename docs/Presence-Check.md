# Presence Check

The liveness verification module initializes the check with the backend, launches the capture UI, and submits confirmation after a successful capture. Your app decides when to start the check, handles the outcome, and continues the server-driven verification flow. It does not need to initialize the provider SDK, manage its capture session, or submit confirmation itself.

The module uses iProov internally and maps its configuration, progress, and errors to Wultra types. Your app does not need to import iProov models. These types describe the current module, not a provider-independent contract. Other provider modules may expose different options, progress updates, or errors. The app still uses the returned verification state to decide what to show next.

Your app can replace the screens around capture, such as the instructions, waiting screen, and error screens. It can style the built-in iProov capture screen through `WDOPresenceCheckConfiguration.Options`, but it cannot replace the capture screen in the SDK-managed flow. If your app needs to own the capture integration, see [App-Managed Presence Check](App-Managed-Presence-Check.md).

## Set up the module

- Follow [SDK Integration](SDK-Integration.md#presence-check) to add the liveness module and its Maven repository. The module requires Android 10 (API level 29) or newer.
- Make sure your onboarding backend is configured to run presence checks with iProov. The SDK obtains the session token directly from the backend.

## Configure the presence check

Pass a `WDOPresenceCheckConfiguration` as the `configuration` argument to `startPresenceCheck()`. Configuration is optional: unset (`null`) option values retain iProov's defaults. Color options take Android color integers (`@ColorInt`), not resource IDs. Resolve color resources with `Context.getColor()` before passing them in.

This example sets branding, styles the built-in prompts, and enables vibration feedback for Genuine Presence Assurance. The `R` entries are resources supplied by your app.

```kotlin
fun createPresenceCheckConfiguration(context: Context) = WDOPresenceCheckConfiguration(
    options = WDOPresenceCheckConfiguration.Options(
        title = context.getString(R.string.presence_check_title),
        logo = WDOPresenceCheckConfiguration.Icon.Resource(R.drawable.brand_logo),
        headerBackgroundColor = context.getColor(R.color.presence_check_header),
        titleTextColor = context.getColor(R.color.presence_check_title),
        promptTextColor = context.getColor(R.color.presence_check_prompt_text),
        promptBackgroundColor = context.getColor(R.color.presence_check_prompt_background),
        promptRoundedCorners = true,
        genuinePresenceAssurance = WDOPresenceCheckConfiguration.GenuinePresenceAssurance(
            scanningPrompts = true,
            vibrationEnabled = true
        )
    )
)
```

### Branding, prompts, and capture appearance

| `Options` property | What it controls |
|---|---|
| `title`, `titleTextColor`, `headerBackgroundColor` | Header title, title text color, and header background color. Supply a localized string for `title`. |
| `font` | Custom font: `Font.Resource(resourceId)` for an Android font resource or `Font.Path(path)` for a font specified by path. |
| `logo` | Logo image: `Icon.Resource(resourceId)`, `Icon.BitmapIcon(bitmap)`, or `Icon.DrawableIcon(drawable)`. |
| `closeButton` | `CloseButton(icon = ..., colorTint = ...)` overrides the close button icon and tint independently. The `icon` accepts the same `Icon` variants as `logo`. |
| `filter` | `Filter.Natural(style)` uses `NaturalStyle.CLEAR` (the default when constructing `Natural()`) or `NaturalStyle.BLUR`. `Filter.LineDrawing(style, foregroundColor, backgroundColor)` uses `LineDrawingStyle.CLASSIC`, `SHADED`, or `VIBRANT` with the specified colors. |
| `surroundColor`, `disableExteriorEffects` | Color of the area around the capture oval and whether to disable exterior effects. |
| `promptTextColor`, `promptBackgroundColor`, `promptRoundedCorners` | Text color, background color, and rounded corners of the built-in prompts. These options do not replace the prompt text. |
| `enableScreenshots` | Whether screenshots of the capture screen are allowed. |

### Assurance modes and accessibility

The backend determines which assurance mode runs. Setting `genuinePresenceAssurance` or `livenessAssurance` only customizes that mode's capture UI.

| Model under `Options` | Properties | What they control |
|---|---|---|
| `genuinePresenceAssurance` | `readyOvalStrokeColor`, `notReadyOvalStrokeColor` | Oval outline colors for ready and not-ready states. |
| `genuinePresenceAssurance` | `controlXPosition`, `controlYPosition` | Whether horizontal and vertical positioning controls are enabled, respectively. |
| `genuinePresenceAssurance` | `scanningPrompts` | Whether prompts are shown during scanning. |
| `genuinePresenceAssurance` | `vibrationEnabled`, `soundEnabled`, `colorEnabled` | Whether vibration, sound, and color accessibility feedback are enabled, respectively. |
| `livenessAssurance` | `ovalStrokeColor`, `completedOvalStrokeColor` | Oval outline colors during capture and after completion. |

### Session settings

- `WDOPresenceCheckConfiguration.url` overrides the built-in streaming URL only when the backend does not supply one. The URL must use `wss://` and include a host. An invalid URL results in `INVALID_STREAMING_URL` rather than a fallback.
- `options.timeoutSecs` sets the session timeout in seconds.
- `options.certificates` accepts a list of Base64-encoded SHA-256 hashes of certificate subject public key information (SPKI) for deployments that require certificate pinning.

## Run the presence check

Call `VerificationService.status()` on entry to verification. When the current state is `PRESENCE_CHECK`, show your app's pre-capture screen. When the user taps Start, call the liveness module's `startPresenceCheck()` extension on the same service from a main-thread coroutine. The callbacks in this example represent your app's UI handlers:

```kotlin
suspend fun runPresenceCheck(
    verificationService: VerificationService,
    configuration: WDOPresenceCheckConfiguration,
    showState: (VerificationStateData) -> Unit,
    showCancelled: () -> Unit,
    showRejected: () -> Unit,
    showError: (WDOPresenceCheckException) -> Unit
) {
    val result = try {
        verificationService.startPresenceCheck(configuration = configuration)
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

Pass the configuration created above to `runPresenceCheck()`. If you want all provider defaults, call `startPresenceCheck()` without a configuration.

## Observe progress

Pass `progressCallback` if your UI needs updates. It receives `WDOPresenceCheckStatus` values: `RetrievingToken`, `Starting`, `Ready`, `Processing(progress, message)`, `UploadingConfirmation`, and `Finished`. It can also report `UserCancel` or `Error(error)`. Use these updates for UI feedback, not to advance onboarding. `Finished` means confirmation was submitted, not that the backend accepted the check.

## Handle cancellation and errors

Use `WDOPresenceCheckException.reason` to decide what to show or do next:

- `USER_CANCELLED` means the user closed the capture. Return them to your verification UI without treating cancellation as a rejection.
- `REJECTED` means the capture was not accepted. The SDK does not submit confirmation. Show the rejection without advancing the flow. Before offering another attempt after cancellation or rejection, refresh `status()` and only restart capture if the state is still `PRESENCE_CHECK`.
- [`INVALID_STATE`](#invalid_state) means the current verification state or attempt does not allow the check.
- `ALREADY_IN_PROGRESS` means another managed verification operation is active on this service. Wait for it to finish rather than launching a second check.
- `TOKEN_RETRIEVAL_FAILED`, `MISSING_VERIFICATION_TOKEN`, and `INVALID_STREAMING_URL` indicate a session setup problem. Check the backend response or the configured fallback URL as applicable.
- `VENDOR_ERROR` means the capture SDK could not start or complete the session. `originalError` contains a sanitized error for this case, not the underlying provider exception.
- `CONFIRMATION_UPLOAD_FAILED` means capture succeeded but the SDK could not confirm submission. Refresh `status()` before retrying instead of assuming the backend did not receive confirmation.

Cancelling the caller's coroutine is different from the user closing the capture. The SDK cancels the active capture session and lets coroutine cancellation propagate. If a backend request was already sent, fetch fresh status when resuming the flow.

### `INVALID_STATE`

The SDK can report this reason in several situations:

- **Presence checking is not ready.** The app has not fetched the current verification status, or the current state does not allow a presence check.
- **The attempt is no longer current.** Verification restarted, the process changed, or a status update replaced the attempt. A restart invalidates the old attempt even if its confirmation was already sent or the server reuses the process ID.

Refresh [`status()`](Verifying-User.md#getting-the-verification-status) and follow the returned `state`. Start a new capture only if it is `PRESENCE_CHECK`. If confirmation succeeds and a concurrent status check already observed normal progression, `startPresenceCheck()` returns the newer `result.state` instead of `INVALID_STATE`.

### Where to find error details

The thrown `WDOPresenceCheckException` is also available as `Error(error)` in progress updates. `reason` is the code to handle. The nullable `originalError` may contain diagnostic context, but local `INVALID_STATE` checks may leave it empty. If it is a `VerificationService.Fail`, look at `originalError.reason` for the underlying error and `originalError.state` for the verification state, when available. See [verification errors](Verifying-User.md#errors).

## Continue verification

Do not submit confirmation yourself. After the SDK submits confirmation, use `result.state` as the next state in the [server-driven flow](Verifying-User.md#server-driven-flow). For `PROCESSING` with `ProcessingItem.VERIFYING_PRESENCE`, show the processing UI and call `status()` again as described in [Processing](Verifying-User.md#processing). A successful capture and confirmation are not the final backend verdict. For example, show the OTP screen only if the backend returns `OTP`.

## Read next

- [Language Configuration](Language-Configuration.md)
