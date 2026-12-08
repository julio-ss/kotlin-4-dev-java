package br.jss.filezire.shared.dto

import br.jss.filezire.shared.UploadStatus
import kotlinx.serialization.Serializable

@Serializable
data class UploadStatusDto(
    val uploadId: String,
    val fileName: String,
    val sha256: String,
    val size: Long,
    val partSize: Long,
    val partCount: Int,
    val receivedParts: List<Int>,
    val status: UploadStatus,
)

/** Cabeçalhos HTTP usados no upload/download em partes. */
object TransferHeaders {
    /** SHA-256 (hex minúsculo) do corpo da parte enviada. */
    const val PART_SHA256 = "X-Part-Sha256"

    /** SHA-256 (hex minúsculo) do arquivo completo, retornado no download. */
    const val FILE_SHA256 = "X-Sha256"
}

/** Número de partes de um arquivo de [size] bytes com partes de [partSize] bytes (mínimo 1, inclusive arquivo vazio). */
fun partCount(size: Long, partSize: Long): Int {
    require(size >= 0 && partSize > 0)
    return if (size == 0L) 1 else ((size + partSize - 1) / partSize).toInt()
}
