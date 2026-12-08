package br.jss.filezire.shared

import br.jss.filezire.shared.dto.CreateVersionRequest
import br.jss.filezire.shared.dto.DuplicateConflict
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.ReservationDto
import br.jss.filezire.shared.dto.partCount
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DtoTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `part count rounds up and is at least one`() {
        val mib8 = 8L * 1024 * 1024
        assertEquals(1, partCount(0, mib8))
        assertEquals(1, partCount(1, mib8))
        assertEquals(1, partCount(mib8, mib8))
        assertEquals(2, partCount(mib8 + 1, mib8))
        assertEquals(2560, partCount(20L * 1024 * 1024 * 1024, mib8)) // 20 GiB
    }

    @Test
    fun `part count rejects invalid input`() {
        assertFailsWith<IllegalArgumentException> { partCount(-1, 10) }
        assertFailsWith<IllegalArgumentException> { partCount(10, 0) }
    }

    @Test
    fun `api error with conflicts round trips`() {
        val error = ApiError(
            code = ErrorCode.DUPLICATE_CONFLICT,
            message = "Já existe",
            conflicts = listOf(
                DuplicateConflict(ConflictType.NUMBER, "SO Terminal X", "2.3.1", "v1"),
                DuplicateConflict(ConflictType.CONTENT, "SO Terminal X", "2.3.0", "v0", "imagem.zip", "nova.zip"),
            ),
        )
        val text = json.encodeToString(ApiError.serializer(), error)
        assertEquals(error, json.decodeFromString(ApiError.serializer(), text))
        assertTrue("\"DUPLICATE_CONFLICT\"" in text)
    }

    @Test
    fun `create version request defaults are optional in json`() {
        val text = """{"productId":"p","number":"1.0","files":[{"name":"a.zip","sha256":"ab","size":3}]}"""
        val req = json.decodeFromString(CreateVersionRequest.serializer(), text)
        assertEquals(null, req.reservation)
        assertEquals(FileRole.MAIN, req.files.single().role)
        assertEquals(FileDescriptor("a.zip", "ab", 3), req.files.single())
        assertEquals(20, ReservationDto.MIN_NOTE_LENGTH)
    }
}
