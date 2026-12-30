/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding

/** Progress of an optional document-scanning integration. */
sealed class WDODocumentScanningStatus {
    object RetrievingLicense : WDODocumentScanningStatus()
    object InitializingSDK : WDODocumentScanningStatus()
    object Scanning : WDODocumentScanningStatus()
    data class UploadingDocuments(val progress: Double) : WDODocumentScanningStatus()
    object Finished : WDODocumentScanningStatus()
    object UserCancel : WDODocumentScanningStatus()
    data class Error(val error: WDODocumentScanningException) : WDODocumentScanningStatus()
}

/** An error from the document-scanning flow. */
class WDODocumentScanningException(
    val reason: Reason,
    val originalError: Throwable? = null
) : Exception(reason.name, originalError) {
    enum class Reason {
        INVALID_STATE,
        ALREADY_IN_PROGRESS,
        MISSING_DOCUMENT_TO_SCAN,
        LICENSE_RETRIEVAL_FAILED,
        SDK_INITIALIZATION_FAILED,
        DOCUMENT_MISMATCH,
        MISSING_CAPTURED_IMAGES,
        USER_CANCELLED,
        DOCUMENT_UPLOAD_FAILED,
        VENDOR_ERROR,
        COUNTRY_MISMATCH,
        CAPTURE_UI_ERROR
    }
}

/** Decision made after inspecting an extracted result and before upload. */
enum class WDODocumentScanDecision {
    SUBMIT,
    CANCEL
}
