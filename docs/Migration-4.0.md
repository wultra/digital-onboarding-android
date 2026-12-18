# Migration from 3.2.x to 4.0.x

The optional liveness verification module adds [SDK-managed presence checks](Presence-Check.md).

## Switch to SDK-managed presence checks

1. Follow the [module setup instructions](Presence-Check.md#set-up-the-module), including the Android and backend requirements.
2. When `status()` returns `PRESENCE_CHECK`, replace manual initialization, capture, and submission with [`startPresenceCheck()`](Presence-Check.md#run-the-presence-check). Continue from `result.state`. Do not submit confirmation separately.
3. Remove the direct provider dependency if no other app code uses it. Keep the provider Maven repository so Gradle can resolve the runtime dependency.

If your app previously submitted confirmation after a rejected capture, note that the managed flow returns `REJECTED` **without submitting confirmation**. Handle rejection in the app UI and refresh `status()` before offering another attempt.

## Keep an existing app-managed integration (Legacy)

You can keep your existing provider dependency and app-managed flow without adding the module. When recompiling Kotlin callers of `presenceCheckInit()` or `presenceCheckSubmit()`, add `@OptIn(WDOCustomIntegrationApi::class)`. See [Legacy: App-Managed Presence Check](App-Managed-Presence-Check.md) for the full flow.

Apps that do not call the low-level presence-check methods and do not adopt the optional module need no changes for this feature.
