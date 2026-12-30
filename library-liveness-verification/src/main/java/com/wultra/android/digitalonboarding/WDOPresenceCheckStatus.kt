/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions
 * and limitations under the License.
 */

package com.wultra.android.digitalonboarding

/** Progress reported while running a presence check. */
sealed class WDOPresenceCheckStatus {
    object RetrievingToken : WDOPresenceCheckStatus()
    object Starting : WDOPresenceCheckStatus()
    object Ready : WDOPresenceCheckStatus()
    data class Processing(val progress: Double, val message: String?) : WDOPresenceCheckStatus()
    object UploadingConfirmation : WDOPresenceCheckStatus()
    object Finished : WDOPresenceCheckStatus()
    object UserCancel : WDOPresenceCheckStatus()
    data class Error(val error: WDOPresenceCheckException) : WDOPresenceCheckStatus()
}

/**
 * Failure of a presence check.
 *
 * [originalError] contains the underlying backend failure when available. For
 * [Reason.VENDOR_ERROR], it contains a sanitized [IllegalStateException] without
 * the underlying provider exception.
 */
class WDOPresenceCheckException(
    val reason: Reason,
    val originalError: Throwable? = null
) : Exception(reason.name, originalError) {
    enum class Reason {
        INVALID_STATE,
        ALREADY_IN_PROGRESS,
        TOKEN_RETRIEVAL_FAILED,
        MISSING_VERIFICATION_TOKEN,
        INVALID_STREAMING_URL,
        USER_CANCELLED,
        REJECTED,
        CONFIRMATION_UPLOAD_FAILED,
        VENDOR_ERROR
    }
}
