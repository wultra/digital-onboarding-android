# Migration from 3.2.x to 4.0.x

The optional liveness verification module adds an SDK-managed presence check. Apps can still manage their own provider without adding the module.

## Keep your existing provider

Keep your provider dependency and your existing calls to `VerificationService.presenceCheckInit()` and `VerificationService.presenceCheckSubmit()`. When recompiling Kotlin code, add `@OptIn(WDOCustomIntegrationApi::class)` to the functions that make those calls:

```kotlin
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.WDOCustomIntegrationApi

@OptIn(WDOCustomIntegrationApi::class)
fun initializePresenceCheck(verificationService: VerificationService) {
    verificationService.presenceCheckInit { result ->
        // Use the returned attributes to start your provider's SDK.
    }
}
```

Apply the same opt-in to the function that calls `presenceCheckSubmit()` after a successful capture. The backend must still support your provider. The core SDK continues to support API level 28 and does not bring in a provider SDK.

## Switch to the optional liveness module

1. Add `wultra-digital-onboarding-liveness-verification` at the same version as core and follow the [SDK integration instructions](SDK-Integration.md#optional-liveness-verification). The optional module requires API level 29 or newer.
2. When `status()` returns `PRESENCE_CHECK`, replace the manual initialization, capture, and submission with [`startPresenceCheck()`](Verifying-User.md#provider-integration). Do not call `presenceCheckSubmit()` separately: the module submits successful captures and returns `REJECTED` to the app without submitting rejected captures.
3. Remove the direct provider dependency if no other app code uses it. Keep the vendor Maven repository: the optional module resolves the provider as a runtime dependency.

Apps that do not call the low-level presence-check methods and do not adopt the optional module need no changes for this feature.
