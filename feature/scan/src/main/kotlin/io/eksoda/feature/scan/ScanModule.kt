package io.eksoda.feature.scan

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import io.eksoda.feature.scan.share.SharedFileDecoder
import io.eksoda.feature.scan.share.SharedFileQrReader

/**
 * The QR readers the scan screen and the share dialog use: zxing-cpp on the device, for photos
 * ([QrImageDecoder]), PDFs ([PdfQrDecoder]) and either one shared from another app.
 */
@Module
@InstallIn(ViewModelComponent::class)
internal interface ScanModule {
    @Binds
    fun photoQrReader(decoder: QrImageDecoder): PhotoQrReader

    @Binds
    fun pdfQrReader(decoder: PdfQrDecoder): PdfQrReader

    @Binds
    fun sharedFileQrReader(decoder: SharedFileDecoder): SharedFileQrReader
}
