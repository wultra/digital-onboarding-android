/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding

/** Progress of the BlinkID Verify document-scanning integration. */
sealed class WDODocumentVerifyStatus {
    object RetrievingLicense : WDODocumentVerifyStatus()
    object InitializingSDK : WDODocumentVerifyStatus()
    object Scanning : WDODocumentVerifyStatus()
    data class UploadingDocuments(val progress: Double) : WDODocumentVerifyStatus()
    object Finished : WDODocumentVerifyStatus()
    object UserCancel : WDODocumentVerifyStatus()
    data class Error(val error: WDODocumentVerifyException) : WDODocumentVerifyStatus()
}

/** An error from the BlinkID Verify document-scanning flow. */
class WDODocumentVerifyException(
    val reason: Reason,
    val originalError: Throwable? = null
) : Exception(reason.name, originalError) {
    enum class Reason {
        INVALID_STATE,
        ALREADY_IN_PROGRESS,
        MISSING_DOCUMENT_TO_SCAN,
        LICENSE_RETRIEVAL_FAILED,
        SDK_INITIALIZATION_FAILED,
        MISSING_CAPTURED_IMAGES,
        USER_CANCELLED,
        DOCUMENT_UPLOAD_FAILED,
        VENDOR_ERROR
    }
}
