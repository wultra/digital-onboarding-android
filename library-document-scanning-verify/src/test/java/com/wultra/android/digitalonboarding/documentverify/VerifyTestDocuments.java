/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentverify;

import com.wultra.android.digitalonboarding.DocumentSide;
import com.wultra.android.digitalonboarding.ScannedDocument;
import java.util.List;

final class VerifyTestDocuments {
    private VerifyTestDocuments() {}

    // The core module's Kotlin-internal constructor is available to this JVM test fixture.
    static ScannedDocument rejectedIdCard(String frontId, String backId) {
        return new ScannedDocument("ID_CARD", List.of(
            new ScannedDocument.Side(DocumentSide.FRONT, frontId, ScannedDocument.UploadState.REJECTED),
            new ScannedDocument.Side(DocumentSide.BACK, backId, ScannedDocument.UploadState.ACCEPTED)
        ));
    }
}
