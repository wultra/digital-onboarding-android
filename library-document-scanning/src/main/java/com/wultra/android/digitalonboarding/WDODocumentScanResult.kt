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

/** Provider-neutral multi-alphabet text value extracted from a scanned document. */
data class WDODocumentText(
    val latin: String? = null,
    val arabic: String? = null,
    val cyrillic: String? = null,
    val greek: String? = null
) {
    /** Best available non-blank string value across supported alphabets. */
    val value: String?
        get() = listOf(latin, cyrillic, arabic, greek).firstOrNull { !it.isNullOrBlank() }
}

/** Provider-neutral date extracted from a scanned document. */
data class WDODocumentDate(
    val day: Int? = null,
    val month: Int? = null,
    val year: Int? = null,
    val originalString: String? = null,
    val filledByDomainKnowledge: Boolean = false,
    val successfullyParsed: Boolean = false
)

/** Classification metadata of the scanned document. Fields can be absent when recognition is inconclusive. */
data class WDODocumentClassInfo(
    val documentType: String? = null,
    val region: String? = null,
    val country: String? = null,
    val countryName: String? = null,
    val isoAlpha2CountryCode: String? = null,
    val isoAlpha3CountryCode: String? = null,
    val isoNumericCountryCode: String? = null
)

/** Extracted Visual Inspection Zone (VIZ) fields for a single scanned side. */
data class WDODocumentVizResult(
    val firstName: WDODocumentText? = null,
    val lastName: WDODocumentText? = null,
    val fullName: WDODocumentText? = null,
    val additionalNameInformation: WDODocumentText? = null,
    val localizedName: WDODocumentText? = null,
    val fathersName: WDODocumentText? = null,
    val mothersName: WDODocumentText? = null,
    val maidenName: WDODocumentText? = null,
    val husbandName: WDODocumentText? = null,
    val address: WDODocumentText? = null,
    val additionalAddressInformation: WDODocumentText? = null,
    val additionalOptionalAddressInformation: WDODocumentText? = null,
    val placeOfBirth: WDODocumentText? = null,
    val nationality: WDODocumentText? = null,
    val race: WDODocumentText? = null,
    val religion: WDODocumentText? = null,
    val profession: WDODocumentText? = null,
    val maritalStatus: WDODocumentText? = null,
    val legalStatus: WDODocumentText? = null,
    val residentialStatus: WDODocumentText? = null,
    val employer: WDODocumentText? = null,
    val ethnicity: WDODocumentText? = null,
    val sex: WDODocumentText? = null,
    val sponsor: WDODocumentText? = null,
    val bloodType: WDODocumentText? = null,
    val dateOfBirth: WDODocumentDate? = null,
    val dateOfIssue: WDODocumentDate? = null,
    val dateOfExpiry: WDODocumentDate? = null,
    val dateOfExpiryPermanent: Boolean? = null,
    val dateOfEntry: WDODocumentDate? = null,
    val effectiveDate: WDODocumentDate? = null,
    val documentNumber: WDODocumentText? = null,
    val personalIdNumber: WDODocumentText? = null,
    val documentAdditionalNumber: WDODocumentText? = null,
    val documentOptionalAdditionalNumber: WDODocumentText? = null,
    val additionalPersonalIdNumber: WDODocumentText? = null,
    val issuingAuthority: WDODocumentText? = null,
    val visaType: WDODocumentText? = null,
    val documentSubtype: WDODocumentText? = null,
    val remarks: WDODocumentText? = null,
    val residencePermitType: WDODocumentText? = null,
    val manufacturingYear: WDODocumentText? = null,
    val vehicleType: WDODocumentText? = null,
    val vehicleOwner: WDODocumentText? = null,
    val eligibilityCategory: WDODocumentText? = null,
    val specificDocumentValidity: WDODocumentText? = null,
    val countryCode: WDODocumentText? = null,
    val certificateNumber: WDODocumentText? = null,
    val nationalInsuranceNumber: WDODocumentText? = null,
    val localityCode: WDODocumentText? = null,
    val municipalityCode: WDODocumentText? = null,
    val municipalityOfRegistration: WDODocumentText? = null,
    val pollingStationCode: WDODocumentText? = null,
    val registrationCenterCode: WDODocumentText? = null,
    val sectionCode: WDODocumentText? = null,
    val socialSecurityStatus: WDODocumentText? = null,
    val workRestriction: WDODocumentText? = null,
    val stateCode: WDODocumentText? = null,
    val stateName: WDODocumentText? = null,
    val cardAccessNumber: WDODocumentText? = null,
    val vehicleNumber: WDODocumentText? = null,
    val passportNumber: WDODocumentText? = null,
    val trafficParticipantNumber: WDODocumentText? = null
)

/** Extracted Machine Readable Zone (MRZ) fields for a single scanned side. */
data class WDODocumentMrzResult(
    val rawMrzString: String,
    val documentCode: String,
    val issuer: String,
    val documentNumber: String,
    val opt1: String,
    val opt2: String,
    val gender: String,
    val nationality: String,
    val primaryId: String,
    val secondaryId: String,
    val issuerName: String,
    val nationalityName: String,
    val verified: Boolean,
    val dateOfBirth: WDODocumentDate?,
    val dateOfExpiry: WDODocumentDate?,
    val documentType: String,
    val sanitizedOpt1: String,
    val sanitizedOpt2: String,
    val sanitizedNationality: String,
    val sanitizedIssuer: String,
    val sanitizedDocumentCode: String,
    val sanitizedDocumentNumber: String
)

/** Extracted barcode fields for a single scanned side. */
data class WDODocumentBarcodeResult(
    val stringData: String?,
    val barcodeType: String?,
    val uncertain: Boolean,
    val parsed: Boolean,
    val firstName: String? = null,
    val middleName: String? = null,
    val lastName: String? = null,
    val fullName: String? = null,
    val additionalNameInformation: String? = null,
    val address: String? = null,
    val placeOfBirth: String? = null,
    val nationality: String? = null,
    val race: String? = null,
    val religion: String? = null,
    val profession: String? = null,
    val maritalStatus: String? = null,
    val residentialStatus: String? = null,
    val employer: String? = null,
    val sex: String? = null,
    val dateOfBirth: WDODocumentDate? = null,
    val dateOfIssue: WDODocumentDate? = null,
    val dateOfExpiry: WDODocumentDate? = null,
    val documentNumber: String? = null,
    val personalIdNumber: String? = null,
    val documentAdditionalNumber: String? = null,
    val issuingAuthority: String? = null
)

/** Per-side OCR sub-results from VIZ, MRZ, and barcode recognition. */
data class WDODocumentSideScanResult(
    val viz: WDODocumentVizResult? = null,
    val mrz: WDODocumentMrzResult? = null,
    val barcode: WDODocumentBarcodeResult? = null
)

/** OCR details for an individual driving licence vehicle class. */
data class WDODocumentVehicleClassInfo(
    val vehicleClass: WDODocumentText?,
    val licenceType: WDODocumentText?,
    val effectiveDate: WDODocumentDate?,
    val expiryDate: WDODocumentDate?
)

/** Additional OCR fields extracted from a driving licence. */
data class WDODocumentDriverLicenseDetailedInfo(
    val restrictions: WDODocumentText?,
    val endorsements: WDODocumentText?,
    val vehicleClass: WDODocumentText?,
    val conditions: WDODocumentText?,
    val vehicleClassesInfo: List<WDODocumentVehicleClassInfo>
)

/** Provider-neutral OCR result returned to the optional `onDocumentScanned` hook. */
data class WDODocumentScanResult(
    val requestedDocumentType: DocumentType,
    val documentClassInfo: WDODocumentClassInfo = WDODocumentClassInfo(),
    val firstName: WDODocumentText? = null,
    val lastName: WDODocumentText? = null,
    val fullName: WDODocumentText? = null,
    val additionalNameInformation: WDODocumentText? = null,
    val localizedName: WDODocumentText? = null,
    val fathersName: WDODocumentText? = null,
    val mothersName: WDODocumentText? = null,
    val maidenName: WDODocumentText? = null,
    val husbandName: WDODocumentText? = null,
    val address: WDODocumentText? = null,
    val additionalAddressInformation: WDODocumentText? = null,
    val additionalOptionalAddressInformation: WDODocumentText? = null,
    val placeOfBirth: WDODocumentText? = null,
    val nationality: WDODocumentText? = null,
    val race: WDODocumentText? = null,
    val religion: WDODocumentText? = null,
    val profession: WDODocumentText? = null,
    val maritalStatus: WDODocumentText? = null,
    val legalStatus: WDODocumentText? = null,
    val residentialStatus: WDODocumentText? = null,
    val employer: WDODocumentText? = null,
    val ethnicity: WDODocumentText? = null,
    val sex: WDODocumentText? = null,
    val sponsor: WDODocumentText? = null,
    val bloodType: WDODocumentText? = null,
    val dateOfBirth: WDODocumentDate? = null,
    val dateOfIssue: WDODocumentDate? = null,
    val dateOfExpiry: WDODocumentDate? = null,
    val dateOfExpiryPermanent: Boolean? = null,
    val dateOfEntry: WDODocumentDate? = null,
    val effectiveDate: WDODocumentDate? = null,
    val documentNumber: WDODocumentText? = null,
    val personalIdNumber: WDODocumentText? = null,
    val documentAdditionalNumber: WDODocumentText? = null,
    val documentOptionalAdditionalNumber: WDODocumentText? = null,
    val additionalPersonalIdNumber: WDODocumentText? = null,
    val issuingAuthority: WDODocumentText? = null,
    val visaType: WDODocumentText? = null,
    val documentSubtype: WDODocumentText? = null,
    val remarks: WDODocumentText? = null,
    val residencePermitType: WDODocumentText? = null,
    val manufacturingYear: WDODocumentText? = null,
    val vehicleType: WDODocumentText? = null,
    val vehicleOwner: WDODocumentText? = null,
    val eligibilityCategory: WDODocumentText? = null,
    val specificDocumentValidity: WDODocumentText? = null,
    val countryCode: WDODocumentText? = null,
    val certificateNumber: WDODocumentText? = null,
    val nationalInsuranceNumber: WDODocumentText? = null,
    val localityCode: WDODocumentText? = null,
    val municipalityCode: WDODocumentText? = null,
    val municipalityOfRegistration: WDODocumentText? = null,
    val pollingStationCode: WDODocumentText? = null,
    val registrationCenterCode: WDODocumentText? = null,
    val sectionCode: WDODocumentText? = null,
    val socialSecurityStatus: WDODocumentText? = null,
    val workRestriction: WDODocumentText? = null,
    val stateCode: WDODocumentText? = null,
    val stateName: WDODocumentText? = null,
    val cardAccessNumber: WDODocumentText? = null,
    val vehicleNumber: WDODocumentText? = null,
    val passportNumber: WDODocumentText? = null,
    val trafficParticipantNumber: WDODocumentText? = null,
    val subResults: List<WDODocumentSideScanResult> = emptyList(),
    val driverLicenseDetailedInfo: WDODocumentDriverLicenseDetailedInfo? = null
)
