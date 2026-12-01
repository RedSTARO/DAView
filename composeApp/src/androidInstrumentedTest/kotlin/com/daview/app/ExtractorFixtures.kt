package com.daview.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.TrackOutput
import java.io.ByteArrayOutputStream

@androidx.annotation.OptIn(UnstableApi::class)
internal fun extractorInput(bytes: ByteArray, position: Long = 0): DefaultExtractorInput {
    val source = ByteArrayDataSource(bytes)
    source.open(DataSpec.Builder().setUri(Uri.EMPTY).setPosition(position).build())
    return DefaultExtractorInput(source, position, bytes.size.toLong())
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class RecordingTrack(val type: Int) : TrackOutput {
    var format: Format? = null
    val samples = ArrayList<Pair<Long, ByteArray>>()
    private val pending = ByteArrayOutputStream()

    override fun format(format: Format) {
        this.format = format
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        val buffer = ByteArray(length)
        val read = input.read(buffer, 0, length)
        if (read == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
        pending.write(buffer, 0, read)
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        val buffer = ByteArray(length)
        data.readBytes(buffer, 0, length)
        pending.write(buffer, 0, length)
    }

    override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
        val bytes = pending.toByteArray()
        val end = bytes.size - offset
        samples.add(timeUs to bytes.copyOfRange(end - size, end))
        pending.reset()
        pending.write(bytes, end, offset)
    }
}
