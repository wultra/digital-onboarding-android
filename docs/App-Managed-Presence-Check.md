# Legacy: App-Managed Presence Check

Use this guide if your app integrates a presence-check provider directly. The recommended path is the [SDK-managed presence check](Presence-Check.md). **Legacy** describes the integration recommendation, not an API deprecation or removal.

Add or keep your provider SDK dependency and make sure your onboarding backend is configured for that provider. You do not need the liveness verification module. Before implementing capture, confirm which initialization attributes your backend returns, how the provider SDK uses them, and which capture outcomes your backend expects you to submit.

## Run the app-managed flow

1. **Initialize.** When `VerificationService.status()` returns `PRESENCE_CHECK`, call `presenceCheckInit()` on the same service. Pass the required values from the returned `Map<String, Any>` to your provider SDK. The attribute names and types depend on your backend and provider.
2. **Capture.** Launch the provider's capture UI. Your app owns the capture session and handles cancellation, rejection, and operational errors.
3. **Submit and continue.** Call `presenceCheckSubmit()` for the outcomes agreed with your backend. On success, the returned `state` is `PROCESSING` with `ProcessingItem.VERIFYING_PRESENCE`. Show a waiting screen and call `status()` again to get the next step in the [server-driven flow](Verifying-User.md#server-driven-flow). Neither capture nor submission determines the final verification outcome.

Kotlin callers of both low-level methods must opt in with `@OptIn(WDOCustomIntegrationApi::class)`. The example assumes your backend expects submission only after successful capture. Supply your own `capture` function and invoke `onCaptured` only after that outcome. If your backend expects other completed outcomes to be submitted, adapt the callback to match that contract.

```kotlin
@OptIn(WDOCustomIntegrationApi::class)
fun runAppManagedPresenceCheck(
    verificationService: VerificationService,
    capture: (attributes: Map<String, Any>, onCaptured: () -> Unit) -> Unit,
    showState: (VerificationStateData) -> Unit,
    showError: (VerificationService.Fail) -> Unit
) {
    verificationService.presenceCheckInit { init ->
        init.onSuccess { attributes ->
            capture(attributes) {
                verificationService.presenceCheckSubmit { submission ->
                    submission.onSuccess { showState(it.state) }.onFailure(showError)
                }
            }
        }.onFailure(showError)
    }
}
```
