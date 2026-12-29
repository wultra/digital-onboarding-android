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

package com.wultra.android.digitalonboarding.documentscanning

import androidx.compose.ui.graphics.Color
import com.microblink.blinkid.core.BlinkIdSdkSettings
import com.microblink.blinkid.core.image.InputImageCropType
import com.microblink.blinkid.core.image.InputImageSelectionStrategy
import com.microblink.blinkid.core.network.RequestTimeout
import com.microblink.blinkid.core.result.AlphabetType
import com.microblink.blinkid.core.result.DateResult
import com.microblink.blinkid.core.result.DriverLicenseDetailedInfo
import com.microblink.blinkid.core.result.SingleSideScanningResult
import com.microblink.blinkid.core.result.StringResult
import com.microblink.blinkid.core.result.barcode.BarcodeResult
import com.microblink.blinkid.core.result.classinfo.DocumentClassInfo
import com.microblink.blinkid.core.result.classinfo.DocumentTypeId
import com.microblink.blinkid.core.result.mrz.MrzResult
import com.microblink.blinkid.core.result.viz.VizResult
import com.microblink.blinkid.core.session.BlinkIdScanningResult
import com.microblink.blinkid.core.session.BlinkIdSessionSettings
import com.microblink.blinkid.core.session.InputImageSource
import com.microblink.blinkid.core.session.ScanningMode
import com.microblink.blinkid.core.settings.OtaResourcesConfig
import com.microblink.blinkid.core.settings.ResourcesConfig
import com.microblink.blinkid.core.settings.ScanningSettings
import com.microblink.blinkid.core.settings.SensitivityLevel
import com.microblink.blinkid.core.settings.scanning.BarcodeModuleSettings
import com.microblink.blinkid.core.settings.scanning.DocumentCaptureModuleSettings
import com.microblink.blinkid.core.settings.scanning.MrzModuleSettings
import com.microblink.blinkid.core.settings.scanning.VizModuleSettings
import com.microblink.blinkid.ux.UiSettings
import com.microblink.blinkid.ux.camera.CameraLensFacing
import com.microblink.blinkid.ux.camera.CameraSettings
import com.microblink.blinkid.ux.camera.DesiredAspectRatio
import com.microblink.blinkid.ux.camera.Resolution
import com.microblink.blinkid.ux.settings.BlinkIdUxSettings
import com.microblink.blinkid.ux.theme.AccessibilityStrings
import com.microblink.blinkid.ux.theme.BlinkIdSdkStrings
import com.microblink.blinkid.ux.theme.UiColors
import com.wultra.android.digitalonboarding.DocumentType
import com.wultra.android.digitalonboarding.WDODocumentBarcodeResult
import com.wultra.android.digitalonboarding.WDODocumentClassInfo
import com.wultra.android.digitalonboarding.WDODocumentDate
import com.wultra.android.digitalonboarding.WDODocumentDriverLicenseDetailedInfo
import com.wultra.android.digitalonboarding.WDODocumentMrzResult
import com.wultra.android.digitalonboarding.WDODocumentScanResult
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration
import com.wultra.android.digitalonboarding.WDODocumentSideScanResult
import com.wultra.android.digitalonboarding.WDODocumentText
import com.wultra.android.digitalonboarding.WDODocumentVehicleClassInfo
import com.wultra.android.digitalonboarding.WDODocumentVizResult
import kotlin.time.Duration.Companion.milliseconds

internal fun WDODocumentScanningConfiguration.SdkSettings.toBlinkIdSdkSettings(
    licenseKey: String
): BlinkIdSdkSettings {
    val defaultResources = ResourcesConfig()
    val resourcesConfig = defaultResources.copy(
        download = downloadResources,
        serviceUrl = resourceDownloadUrl ?: defaultResources.serviceUrl,
        localFolder = localResourcesFolder ?: defaultResources.localFolder,
        requestTimeout = resourceRequestTimeout?.toBlinkIdRequestTimeout() ?: defaultResources.requestTimeout
    )
    val defaultOta = OtaResourcesConfig()
    val otaConfig = defaultOta.copy(
        checkForUpdates = checkForOtaUpdates,
        strict = strictOtaUpdates,
        serviceUrl = otaDownloadUrl ?: defaultOta.serviceUrl,
        localFolder = otaLocalFolder ?: defaultOta.localFolder,
        requestTimeout = otaRequestTimeout?.toBlinkIdRequestTimeout() ?: defaultOta.requestTimeout
    )
    return BlinkIdSdkSettings(
        licenseKey = licenseKey,
        licensee = licensee,
        resourcesConfig = resourcesConfig,
        otaResourcesConfig = otaConfig,
        microblinkProxyUrl = microblinkProxyUrl
    )
}

internal fun WDODocumentScanningConfiguration.RequestTimeout.toBlinkIdRequestTimeout(): RequestTimeout =
    RequestTimeout(
        connectionTimeout = connectionTimeoutMillis.milliseconds,
        writeTimeout = writeTimeoutMillis.milliseconds,
        readTimeout = readTimeoutMillis.milliseconds
    )

internal fun WDODocumentScanningConfiguration.SessionSettings.toBlinkIdSessionSettings(): BlinkIdSessionSettings {
    val mappedInputSource = when (inputImageSource) {
        WDODocumentScanningConfiguration.InputImageSource.VIDEO -> InputImageSource.Video
        WDODocumentScanningConfiguration.InputImageSource.PHOTO -> InputImageSource.Photo
    }
    val mappedScanningMode = when (scanningMode) {
        WDODocumentScanningConfiguration.ScanningMode.SINGLE -> ScanningMode.Single
        WDODocumentScanningConfiguration.ScanningMode.AUTOMATIC -> ScanningMode.Automatic
    }
    return BlinkIdSessionSettings(
        inputImageSource = mappedInputSource,
        scanningMode = mappedScanningMode,
        scanningSettings = scanningSettings.toBlinkIdScanningSettings()
    )
}

internal fun WDODocumentScanningConfiguration.ScanningSettings.toBlinkIdScanningSettings(): ScanningSettings {
    val defaultSettings = ScanningSettings()
    val defaultCapture = defaultSettings.documentCaptureModule ?: DocumentCaptureModuleSettings()
    val capture = documentCapture.let { s ->
        defaultCapture.copy(
            cropType = s.cropType?.toBlinkIdCropType() ?: defaultCapture.cropType,
            unsupportedDocumentsAllowed = s.unsupportedDocumentsAllowed ?: defaultCapture.unsupportedDocumentsAllowed,
            secondSideWithNoExtractableDataSkipped = s.secondSideWithNoExtractableDataSkipped
                ?: defaultCapture.secondSideWithNoExtractableDataSkipped,
            passportDataPageScanOnly = s.passportDataPageScanOnly ?: defaultCapture.passportDataPageScanOnly,
            faceImageExtractionEnabled = s.faceImagePresenceMandatory == true || defaultCapture.faceImageExtractionEnabled,
            faceImagePresenceMandatory = s.faceImagePresenceMandatory ?: defaultCapture.faceImagePresenceMandatory,
            inputImageReturnEnabled = true,
            inputImageMargin = s.inputImageMargin ?: defaultCapture.inputImageMargin,
            dotsPerInch = s.dotsPerInch ?: defaultCapture.dotsPerInch,
            extensionFactor = s.extensionFactor ?: defaultCapture.extensionFactor,
            blurSensitivityLevel = s.blurSensitivityLevel?.toBlinkIdSensitivityLevel()
                ?: defaultCapture.blurSensitivityLevel,
            imageWithBlurRejected = s.rejectBlurredImages ?: defaultCapture.imageWithBlurRejected,
            glareSensitivityLevel = s.glareSensitivityLevel?.toBlinkIdSensitivityLevel()
                ?: defaultCapture.glareSensitivityLevel,
            imageWithGlareRejected = s.rejectGlareImages ?: defaultCapture.imageWithGlareRejected,
            tiltSensitivityLevel = s.tiltSensitivityLevel?.toBlinkIdSensitivityLevel()
                ?: defaultCapture.tiltSensitivityLevel,
            imageWithPoorLightingRejected = s.rejectPoorLightingImages ?: defaultCapture.imageWithPoorLightingRejected,
            imageWithHandOcclusionRejected = s.rejectHandOcclusionImages ?: defaultCapture.imageWithHandOcclusionRejected,
            inputImageSelectionStrategy = s.inputImageSelectionStrategy?.toBlinkIdSelectionStrategy()
                ?: defaultCapture.inputImageSelectionStrategy
        )
    }
    val defaultBarcode = defaultSettings.barcodeModule ?: BarcodeModuleSettings()
    val mappedBarcode = barcode.let { b ->
        defaultBarcode.copy(
            presenceMandatory = b.presenceMandatory ?: defaultBarcode.presenceMandatory,
            pdf417ScanningEnabled = b.pdf417Enabled ?: defaultBarcode.pdf417ScanningEnabled,
            qrScanningEnabled = b.qrEnabled ?: defaultBarcode.qrScanningEnabled,
            upceScanningEnabled = b.upceEnabled ?: defaultBarcode.upceScanningEnabled,
            upcaScanningEnabled = b.upcaEnabled ?: defaultBarcode.upcaScanningEnabled,
            code128ScanningEnabled = b.code128Enabled ?: defaultBarcode.code128ScanningEnabled,
            code39ScanningEnabled = b.code39Enabled ?: defaultBarcode.code39ScanningEnabled,
            ean8ScanningEnabled = b.ean8Enabled ?: defaultBarcode.ean8ScanningEnabled,
            ean13ScanningEnabled = b.ean13Enabled ?: defaultBarcode.ean13ScanningEnabled,
            itfScanningEnabled = b.itfEnabled ?: defaultBarcode.itfScanningEnabled,
            dataMatrixScanningEnabled = b.dataMatrixEnabled ?: defaultBarcode.dataMatrixScanningEnabled,
            aztecScanningEnabled = b.aztecEnabled ?: defaultBarcode.aztecScanningEnabled
        )
    }
    val defaultMrz = defaultSettings.mrzModule ?: MrzModuleSettings()
    val mappedMrz = defaultMrz.copy(
        presenceMandatory = mrz.presenceMandatory ?: defaultMrz.presenceMandatory
    )
    val defaultViz = defaultSettings.vizModule ?: VizModuleSettings()
    val mappedViz = viz.let { v ->
        defaultViz.copy(
            presenceMandatory = v.presenceMandatory ?: defaultViz.presenceMandatory,
            characterValidationEnabled = v.characterValidationEnabled ?: defaultViz.characterValidationEnabled,
            resultAggregationEnabled = v.resultAggregationEnabled ?: defaultViz.resultAggregationEnabled
        )
    }
    val maxMismatches = maxAllowedMismatchesPerField?.toUInt() ?: defaultSettings.maxAllowedMismatchesPerField
    return defaultSettings.copy(
        documentCaptureModule = capture,
        barcodeModule = mappedBarcode,
        mrzModule = mappedMrz,
        vizModule = mappedViz,
        maxAllowedMismatchesPerField = maxMismatches
    )
}

internal fun WDODocumentScanningConfiguration.UxSettings.toBlinkIdUxSettings(): BlinkIdUxSettings {
    val defaultUx = BlinkIdUxSettings()
    return defaultUx.copy(
        stepTimeoutDuration = stepTimeoutDurationMillis?.milliseconds ?: defaultUx.stepTimeoutDuration,
        inactivityTimeoutDuration = inactivityTimeoutDurationMillis?.milliseconds ?: defaultUx.inactivityTimeoutDuration,
        allowHapticFeedback = allowHapticFeedback,
        allowScanSound = allowScanSound,
        passportOnly = passportOnly,
        helpTooltipShowDelay = helpTooltipShowDelayMillis?.milliseconds ?: defaultUx.helpTooltipShowDelay,
        helpTooltipHideDelay = helpTooltipHideDelayMillis?.milliseconds ?: defaultUx.helpTooltipHideDelay
    )
}

internal fun WDODocumentScanningConfiguration.UiSettings.toBlinkIdUiSettings(): UiSettings {
    val defaultUi = UiSettings()
    val mappedColors = uiColors?.let {
        UiColors(
            helpButtonBackground = Color(it.helpButtonBackground),
            helpButton = Color(it.helpButton),
            helpTooltipBackground = Color(it.helpTooltipBackground),
            helpTooltipText = Color(it.helpTooltipText)
        )
    }
    val mappedStrings = if (scanningStrings != null || accessibilityStrings != null) {
        val defaultStrings = BlinkIdSdkStrings.Default
        val mappedScanning = scanningStrings?.let { s ->
            defaultStrings.blinkIdScanningStrings.copy(
                instructionsFirstSide = s.instructionsFirstSide,
                instructionsSecondSide = s.instructionsSecondSide,
                instructionsFlip = s.instructionsFlip,
                instructionsNotFullyVisible = s.instructionsNotFullyVisible,
                instructionsTilted = s.instructionsTilted,
                instructionsScanningWrongSide = s.instructionsScanningWrongSide,
                instructionsBlurDetected = s.instructionsBlurDetected,
                instructionsMoveFarther = s.instructionsMoveFarther,
                instructionsMoveCloser = s.instructionsMoveCloser,
                snackbarFlashlightWarning = s.snackbarFlashlightWarning
            )
        } ?: defaultStrings.blinkIdScanningStrings
        val mappedAccessibility = accessibilityStrings?.let { a ->
            AccessibilityStrings(
                scanCompleted = a.scanCompleted,
                firstSideScanned = a.firstSideScanned,
                previousPage = a.previousPage,
                nextPage = a.nextPage,
                showHelpScreens = a.showHelpScreens,
                turnFlashlightOff = a.turnFlashlightOff,
                turnFlashlightOn = a.turnFlashlightOn,
                exitScanning = a.exitScanning,
                flashlightOff = a.flashlightOff,
                flashlightOn = a.flashlightOn
            )
        } ?: defaultStrings.blinkIdAccessibilityStrings
        defaultStrings.copy(
            blinkIdScanningStrings = mappedScanning,
            blinkIdAccessibilityStrings = mappedAccessibility
        )
    } else {
        null
    }
    return defaultUi.copy(
        uiColors = mappedColors ?: defaultUi.uiColors,
        sdkStrings = mappedStrings ?: defaultUi.sdkStrings,
        showOnboardingDialog = showOnboardingDialog,
        showHelpButton = showHelpButton
    )
}

internal fun WDODocumentScanningConfiguration.CameraSettings.toBlinkIdCameraSettings(): CameraSettings {
    val defaultCamera = CameraSettings()
    val mappedLens = when (lensFacing) {
        WDODocumentScanningConfiguration.CameraLensFacing.BACK -> CameraLensFacing.LensFacingBack
        WDODocumentScanningConfiguration.CameraLensFacing.FRONT -> CameraLensFacing.LensFacingFront
    }
    val mappedResolution = when (desiredResolution) {
        WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_720P -> Resolution.Resolution720p
        WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_1080P -> Resolution.Resolution1080p
        WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_2160P -> Resolution.Resolution2160p
        WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_4320P -> Resolution.Resolution4320p
    }
    val mappedAspectRatio = desiredAspectRatio?.let {
        when (it) {
            WDODocumentScanningConfiguration.CameraAspectRatio.RATIO_16_9 -> DesiredAspectRatio.RATIO_16_9
            WDODocumentScanningConfiguration.CameraAspectRatio.RATIO_4_3 -> DesiredAspectRatio.RATIO_4_3
        }
    } ?: defaultCamera.desiredAspectRatio
    return defaultCamera.copy(
        lensFacing = mappedLens,
        desiredResolution = mappedResolution,
        desiredAspectRatio = mappedAspectRatio
    )
}

private fun WDODocumentScanningConfiguration.InputImageCropType.toBlinkIdCropType(): InputImageCropType = when (this) {
    WDODocumentScanningConfiguration.InputImageCropType.NOT_CROPPED -> InputImageCropType.NotCropped
    WDODocumentScanningConfiguration.InputImageCropType.UNKNOWN -> InputImageCropType.Unknown
    WDODocumentScanningConfiguration.InputImageCropType.CROPPED -> InputImageCropType.Cropped
}

private fun WDODocumentScanningConfiguration.SensitivityLevel.toBlinkIdSensitivityLevel(): SensitivityLevel = when (this) {
    WDODocumentScanningConfiguration.SensitivityLevel.OFF -> SensitivityLevel.Off
    WDODocumentScanningConfiguration.SensitivityLevel.LOW -> SensitivityLevel.Low
    WDODocumentScanningConfiguration.SensitivityLevel.MID -> SensitivityLevel.Mid
    WDODocumentScanningConfiguration.SensitivityLevel.HIGH -> SensitivityLevel.High
}

private fun WDODocumentScanningConfiguration.InputImageSelectionStrategy.toBlinkIdSelectionStrategy(): InputImageSelectionStrategy =
    when (this) {
        WDODocumentScanningConfiguration.InputImageSelectionStrategy.SINGLE_IMAGE -> InputImageSelectionStrategy.SingleImage
        WDODocumentScanningConfiguration.InputImageSelectionStrategy.OPTIMIZE_FOR_SPEED -> InputImageSelectionStrategy.OptimizeForSpeed
        WDODocumentScanningConfiguration.InputImageSelectionStrategy.BALANCED -> InputImageSelectionStrategy.Balanced
        WDODocumentScanningConfiguration.InputImageSelectionStrategy.OPTIMIZE_FOR_QUALITY -> InputImageSelectionStrategy.OptimizeForQuality
    }

/**
 * Maps a BlinkID [DocumentTypeId] to a WDO document type string for mismatch checks.
 * Unknown or ambiguous types return `null` so they are allowed through without false positives.
 */
internal fun DocumentTypeId.toWdoDocumentType(): String? = when (this) {
    DocumentTypeId.Passport,
    DocumentTypeId.AlienPassport,
    DocumentTypeId.ConsularPassport,
    DocumentTypeId.MinorsPassport,
    DocumentTypeId.RefugeePassport,
    DocumentTypeId.PassportCard,
    DocumentTypeId.EmergencyPassport,
    DocumentTypeId.TemporaryPassport -> "PASSPORT"

    DocumentTypeId.Dl,
    DocumentTypeId.ProfessionalDl,
    DocumentTypeId.DrivingPrivilegeCard,
    DocumentTypeId.ProvisionalDl,
    DocumentTypeId.DriverCard,
    DocumentTypeId.DriverQualificationCard,
    DocumentTypeId.AdrCertificate -> "DRIVING_LICENSE"

    DocumentTypeId.Id,
    DocumentTypeId.MultipurposeId,
    DocumentTypeId.ResidentId,
    DocumentTypeId.AlienId,
    DocumentTypeId.MinorsId,
    DocumentTypeId.Eid,
    DocumentTypeId.ConsularId,
    DocumentTypeId.MyKad,
    DocumentTypeId.MyKid,
    DocumentTypeId.MyPr,
    DocumentTypeId.MyTentera,
    DocumentTypeId.ResidencePermit,
    DocumentTypeId.TemporaryResidencePermit,
    DocumentTypeId.MilitaryId,
    DocumentTypeId.VoterId,
    DocumentTypeId.GreenCard,
    DocumentTypeId.RefugeeId,
    DocumentTypeId.TribalId,
    DocumentTypeId.VeteranId,
    DocumentTypeId.CitizenshipCertificate,
    DocumentTypeId.MyNumberCard,
    DocumentTypeId.SpecialId,
    DocumentTypeId.UniformedServicesId,
    DocumentTypeId.ConsularVoterId,
    DocumentTypeId.TemporaryProtectionPermit,
    DocumentTypeId.AfghanCitizenCard,
    DocumentTypeId.SisId,
    DocumentTypeId.BidoonCard,
    DocumentTypeId.NonVoterId,
    DocumentTypeId.EsaadCard,
    DocumentTypeId.DiplomaticId,
    DocumentTypeId.MedicalMarijuanaId -> "ID_CARD"

    else -> null
}

internal fun BlinkIdScanningResult.toWdoResult(requestedDocumentType: DocumentType): WDODocumentScanResult =
    WDODocumentScanResult(
        requestedDocumentType = requestedDocumentType,
        documentClassInfo = documentClassInfo?.toWdoClassInfo() ?: WDODocumentClassInfo(),
        firstName = firstName?.toWdoText(),
        lastName = lastName?.toWdoText(),
        fullName = fullName?.toWdoText(),
        additionalNameInformation = additionalNameInformation?.toWdoText(),
        localizedName = localizedName?.toWdoText(),
        fathersName = fathersName?.toWdoText(),
        mothersName = mothersName?.toWdoText(),
        maidenName = maidenName?.toWdoText(),
        husbandName = husbandName?.toWdoText(),
        address = address?.toWdoText(),
        additionalAddressInformation = additionalAddressInformation?.toWdoText(),
        additionalOptionalAddressInformation = additionalOptionalAddressInformation?.toWdoText(),
        placeOfBirth = placeOfBirth?.toWdoText(),
        nationality = nationality?.toWdoText(),
        race = race?.toWdoText(),
        religion = religion?.toWdoText(),
        profession = profession?.toWdoText(),
        maritalStatus = maritalStatus?.toWdoText(),
        legalStatus = legalStatus?.toWdoText(),
        residentialStatus = residentialStatus?.toWdoText(),
        employer = employer?.toWdoText(),
        ethnicity = ethnicity?.toWdoText(),
        sex = sex?.toWdoText(),
        sponsor = sponsor?.toWdoText(),
        bloodType = bloodType?.toWdoText(),
        dateOfBirth = dateOfBirth?.toWdoDate(),
        dateOfIssue = dateOfIssue?.toWdoDate(),
        dateOfExpiry = dateOfExpiry?.toWdoDate(),
        dateOfExpiryPermanent = dateOfExpiryPermanent,
        dateOfEntry = dateOfEntry?.toWdoDate(),
        effectiveDate = effectiveDate?.toWdoDate(),
        documentNumber = documentNumber?.toWdoText(),
        personalIdNumber = personalIdNumber?.toWdoText(),
        documentAdditionalNumber = documentAdditionalNumber?.toWdoText(),
        documentOptionalAdditionalNumber = documentOptionalAdditionalNumber?.toWdoText(),
        additionalPersonalIdNumber = additionalPersonalIdNumber?.toWdoText(),
        issuingAuthority = issuingAuthority?.toWdoText(),
        visaType = visaType?.toWdoText(),
        documentSubtype = documentSubtype?.toWdoText(),
        remarks = remarks?.toWdoText(),
        residencePermitType = residencePermitType?.toWdoText(),
        manufacturingYear = manufacturingYear?.toWdoText(),
        vehicleType = vehicleType?.toWdoText(),
        vehicleOwner = vehicleOwner?.toWdoText(),
        eligibilityCategory = eligibilityCategory?.toWdoText(),
        specificDocumentValidity = specificDocumentValidity?.toWdoText(),
        countryCode = countryCode?.toWdoText(),
        certificateNumber = certificateNumber?.toWdoText(),
        nationalInsuranceNumber = nationalInsuranceNumber?.toWdoText(),
        localityCode = localityCode?.toWdoText(),
        municipalityCode = municipalityCode?.toWdoText(),
        municipalityOfRegistration = municipalityOfRegistration?.toWdoText(),
        pollingStationCode = pollingStationCode?.toWdoText(),
        registrationCenterCode = registrationCenterCode?.toWdoText(),
        sectionCode = sectionCode?.toWdoText(),
        socialSecurityStatus = socialSecurityStatus?.toWdoText(),
        workRestriction = workRestriction?.toWdoText(),
        stateCode = stateCode?.toWdoText(),
        stateName = stateName?.toWdoText(),
        cardAccessNumber = cardAccessNumber?.toWdoText(),
        vehicleNumber = vehicleNumber?.toWdoText(),
        passportNumber = passportNumber?.toWdoText(),
        trafficParticipantNumber = trafficParticipantNumber?.toWdoText(),
        subResults = subResults.map { it.toWdoSideResult() },
        driverLicenseDetailedInfo = driverLicenseDetailedInfo?.toWdoDriverLicenseDetails()
    )

internal fun DriverLicenseDetailedInfo<out StringResult?>.toWdoDriverLicenseDetails() = WDODocumentDriverLicenseDetailedInfo(
    restrictions = restrictions?.toWdoText(),
    endorsements = endorsements?.toWdoText(),
    vehicleClass = vehicleClass?.toWdoText(),
    conditions = conditions?.toWdoText(),
    vehicleClassesInfo = vehicleClassesInfo.orEmpty().map {
        WDODocumentVehicleClassInfo(
            vehicleClass = it.vehicleClass?.toWdoText(),
            licenceType = it.licenceType?.toWdoText(),
            effectiveDate = it.effectiveDate?.toWdoDate(),
            expiryDate = it.expiryDate?.toWdoDate()
        )
    }
)

private fun DocumentClassInfo.toWdoClassInfo(): WDODocumentClassInfo = WDODocumentClassInfo(
    documentType = documentType?.rawValue ?: documentType?.id?.name,
    region = region?.rawValue ?: region?.id?.name,
    country = country?.rawValue ?: country?.id?.name,
    countryName = countryName,
    isoAlpha2CountryCode = isoAlpha2CountryCode,
    isoAlpha3CountryCode = isoAlpha3CountryCode,
    isoNumericCountryCode = isoNumericCountryCode
)

private fun StringResult.toWdoText(): WDODocumentText = WDODocumentText(
    latin = value(AlphabetType.Latin).takeIf { it.isNotEmpty() },
    arabic = value(AlphabetType.Arabic).takeIf { it.isNotEmpty() },
    cyrillic = value(AlphabetType.Cyrillic).takeIf { it.isNotEmpty() },
    greek = value(AlphabetType.Greek).takeIf { it.isNotEmpty() }
)

internal fun DateResult<*>.toWdoDate(): WDODocumentDate? = WDODocumentDate(
    day = day,
    month = month,
    year = year,
    originalString = when (val original = originalString) {
        is StringResult -> original.toWdoText().value
        is String -> original.takeIf { it.isNotBlank() }
        else -> original?.toString()?.takeIf { it.isNotBlank() }
    },
    filledByDomainKnowledge = filledByDomainKnowledge,
    successfullyParsed = successfullyParsed
).takeIf { it.day != null || it.month != null || it.year != null || it.originalString != null }

private fun SingleSideScanningResult.toWdoSideResult(): WDODocumentSideScanResult = WDODocumentSideScanResult(
    viz = viz?.toWdoVizResult(),
    mrz = mrz?.toWdoMrzResult(),
    barcode = barcode?.toWdoBarcodeResult()
)

private fun VizResult.toWdoVizResult(): WDODocumentVizResult = WDODocumentVizResult(
    firstName = firstName?.toWdoText(),
    lastName = lastName?.toWdoText(),
    fullName = fullName?.toWdoText(),
    additionalNameInformation = additionalNameInformation?.toWdoText(),
    localizedName = localizedName?.toWdoText(),
    fathersName = fathersName?.toWdoText(),
    mothersName = mothersName?.toWdoText(),
    maidenName = maidenName?.toWdoText(),
    husbandName = husbandName?.toWdoText(),
    address = address?.toWdoText(),
    additionalAddressInformation = additionalAddressInformation?.toWdoText(),
    additionalOptionalAddressInformation = additionalOptionalAddressInformation?.toWdoText(),
    placeOfBirth = placeOfBirth?.toWdoText(),
    nationality = nationality?.toWdoText(),
    race = race?.toWdoText(),
    religion = religion?.toWdoText(),
    profession = profession?.toWdoText(),
    maritalStatus = maritalStatus?.toWdoText(),
    legalStatus = legalStatus?.toWdoText(),
    residentialStatus = residentialStatus?.toWdoText(),
    employer = employer?.toWdoText(),
    ethnicity = ethnicity?.toWdoText(),
    sex = sex?.toWdoText(),
    sponsor = sponsor?.toWdoText(),
    bloodType = bloodType?.toWdoText(),
    dateOfBirth = dateOfBirth?.toWdoDate(),
    dateOfIssue = dateOfIssue?.toWdoDate(),
    dateOfExpiry = dateOfExpiry?.toWdoDate(),
    dateOfExpiryPermanent = dateOfExpiryPermanent,
    dateOfEntry = dateOfEntry?.toWdoDate(),
    effectiveDate = effectiveDate?.toWdoDate(),
    documentNumber = documentNumber?.toWdoText(),
    personalIdNumber = personalIdNumber?.toWdoText(),
    documentAdditionalNumber = documentAdditionalNumber?.toWdoText(),
    documentOptionalAdditionalNumber = documentOptionalAdditionalNumber?.toWdoText(),
    additionalPersonalIdNumber = additionalPersonalIdNumber?.toWdoText(),
    issuingAuthority = issuingAuthority?.toWdoText(),
    visaType = visaType?.toWdoText(),
    documentSubtype = documentSubtype?.toWdoText(),
    remarks = remarks?.toWdoText(),
    residencePermitType = residencePermitType?.toWdoText(),
    manufacturingYear = manufacturingYear?.toWdoText(),
    vehicleType = vehicleType?.toWdoText(),
    vehicleOwner = vehicleOwner?.toWdoText(),
    eligibilityCategory = eligibilityCategory?.toWdoText(),
    specificDocumentValidity = specificDocumentValidity?.toWdoText(),
    countryCode = countryCode?.toWdoText(),
    certificateNumber = certificateNumber?.toWdoText(),
    nationalInsuranceNumber = nationalInsuranceNumber?.toWdoText(),
    localityCode = localityCode?.toWdoText(),
    municipalityCode = municipalityCode?.toWdoText(),
    municipalityOfRegistration = municipalityOfRegistration?.toWdoText(),
    pollingStationCode = pollingStationCode?.toWdoText(),
    registrationCenterCode = registrationCenterCode?.toWdoText(),
    sectionCode = sectionCode?.toWdoText(),
    socialSecurityStatus = socialSecurityStatus?.toWdoText(),
    workRestriction = workRestriction?.toWdoText(),
    stateCode = stateCode?.toWdoText(),
    stateName = stateName?.toWdoText(),
    cardAccessNumber = cardAccessNumber?.toWdoText(),
    vehicleNumber = vehicleNumber?.toWdoText(),
    passportNumber = passportNumber?.toWdoText(),
    trafficParticipantNumber = trafficParticipantNumber?.toWdoText()
)

private fun MrzResult.toWdoMrzResult(): WDODocumentMrzResult = WDODocumentMrzResult(
    rawMrzString = rawMRZString,
    documentCode = documentCode,
    issuer = issuer,
    documentNumber = documentNumber,
    opt1 = opt1,
    opt2 = opt2,
    gender = gender,
    nationality = nationality,
    primaryId = primaryID,
    secondaryId = secondaryID,
    issuerName = issuerName,
    nationalityName = nationalityName,
    verified = verified,
    dateOfBirth = dateOfBirth.toWdoDate(),
    dateOfExpiry = dateOfExpiry.toWdoDate(),
    documentType = documentType.name,
    sanitizedOpt1 = sanitizedOpt1,
    sanitizedOpt2 = sanitizedOpt2,
    sanitizedNationality = sanitizedNationality,
    sanitizedIssuer = sanitizedIssuer,
    sanitizedDocumentCode = sanitizedDocumentCode,
    sanitizedDocumentNumber = sanitizedDocumentNumber
)

private fun BarcodeResult.toWdoBarcodeResult(): WDODocumentBarcodeResult = WDODocumentBarcodeResult(
    stringData = barcodeData.stringData,
    barcodeType = barcodeData.barcodeType.name,
    uncertain = barcodeData.uncertain,
    parsed = parsed,
    firstName = firstName,
    middleName = middleName,
    lastName = lastName,
    fullName = fullName,
    additionalNameInformation = additionalNameInformation,
    address = address,
    placeOfBirth = placeOfBirth,
    nationality = nationality,
    race = race,
    religion = religion,
    profession = profession,
    maritalStatus = maritalStatus,
    residentialStatus = residentialStatus,
    employer = employer,
    sex = sex,
    dateOfBirth = dateOfBirth.toWdoDate(),
    dateOfIssue = dateOfIssue.toWdoDate(),
    dateOfExpiry = dateOfExpiry.toWdoDate(),
    documentNumber = documentNumber,
    personalIdNumber = personalIdNumber,
    documentAdditionalNumber = documentAdditionalNumber,
    issuingAuthority = issuingAuthority
)
