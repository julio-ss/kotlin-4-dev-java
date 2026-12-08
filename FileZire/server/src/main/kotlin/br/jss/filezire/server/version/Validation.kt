package br.jss.filezire.server.version

import br.jss.filezire.server.error.ApiException
import br.jss.filezire.server.storage.FileSystemBlobStorage
import br.jss.filezire.shared.dto.FileDescriptor
import br.jss.filezire.shared.dto.ReleaseNotesDto
import br.jss.filezire.shared.dto.ReservationDto

object Validation {
    const val MAX_NOTES_FIELD = 20_000
    const val MAX_FILES = 100
    const val MIN_REASON = 5
    /** Nome da versão: texto livre (ex.: "2.4.0", "Rev. B", "Manual de instalação (2026)"), sem os caracteres proibidos em pastas do Windows. */
    private val FORBIDDEN_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
    private val RESERVED_NAMES = Regex("""^(CON|PRN|AUX|NUL|COM\d|LPT\d)(\..*)?$""", RegexOption.IGNORE_CASE)

    fun versionNumber(raw: String): String {
        val n = raw.trim().replace(Regex("""\s+"""), " ")
        if (n.isEmpty() || n.length > 64) throw ApiException.validation("Nome da versão deve ter de 1 a 64 caracteres")
        if (FORBIDDEN_CHARS.containsMatchIn(n)) throw ApiException.validation("Nome da versão não pode conter \\ / : * ? \" < > |")
        return n
    }

    fun files(files: List<FileDescriptor>): List<FileDescriptor> {
        if (files.isEmpty()) throw ApiException.validation("Selecione ao menos um arquivo")
        if (files.size > MAX_FILES) throw ApiException.validation("Máximo de $MAX_FILES arquivos por versão")
        return files.map { f ->
            val name = fileName(f.name)
            if (!FileSystemBlobStorage.SHA256.matches(f.sha256)) throw ApiException.validation("Hash inválido para '$name'")
            if (f.size < 0) throw ApiException.validation("Tamanho inválido para '$name'")
            f.copy(name = name, sha256 = f.sha256.lowercase())
        }.also { list ->
            val dupNames = list.groupBy { it.name.lowercase() }.filterValues { it.size > 1 }.keys
            if (dupNames.isNotEmpty()) throw ApiException.validation("Nome de arquivo repetido na versão: ${dupNames.first()}")
        }
    }

    /** Nomes usados só para exibição/download; o disco usa o hash. Mesmo assim, recusamos nomes perigosos. */
    fun fileName(raw: String): String {
        val name = raw.trim()
        val invalid = name.isEmpty() || name.length > 255 || name == "." || name == ".." ||
            FORBIDDEN_CHARS.containsMatchIn(name) || name.endsWith(".") || RESERVED_NAMES.matches(name)
        if (invalid) throw ApiException.validation("Nome de arquivo inválido: '$raw'")
        return name
    }

    fun reservation(r: ReservationDto?): String? {
        if (r == null) return null
        val note = r.note.trim()
        if (note.length < ReservationDto.MIN_NOTE_LENGTH) {
            throw ApiException.validation("A observação da ressalva deve ter pelo menos ${ReservationDto.MIN_NOTE_LENGTH} caracteres")
        }
        if (note.length > 2000) throw ApiException.validation("A observação da ressalva deve ter no máximo 2000 caracteres")
        return note
    }

    fun reason(raw: String?, what: String): String {
        val r = raw?.trim().orEmpty()
        if (r.length < MIN_REASON) throw ApiException.validation("Informe o motivo da $what (mínimo $MIN_REASON caracteres)")
        if (r.length > 2000) throw ApiException.validation("Motivo muito longo (máximo 2000 caracteres)")
        return r
    }

    fun notesLength(n: ReleaseNotesDto): ReleaseNotesDto {
        val fields = listOf(n.news, n.fixes, n.knownIssues, n.compatibility, n.freeText)
        if (fields.any { it.length > MAX_NOTES_FIELD }) {
            throw ApiException.validation("Cada campo do release notes pode ter no máximo $MAX_NOTES_FIELD caracteres")
        }
        return n.copy(
            news = n.news.trim(), fixes = n.fixes.trim(), knownIssues = n.knownIssues.trim(),
            compatibility = n.compatibility.trim(), freeText = n.freeText.trim(),
        )
    }

    /** Categoria com release notes obrigatório exige "Novidades" ou "Correções". */
    fun notesComplete(n: ReleaseNotesDto, required: Boolean) {
        if (required && n.news.isBlank() && n.fixes.isBlank()) {
            throw ApiException.validation("Release notes obrigatório nesta categoria: preencha \"Novidades\" ou \"Correções\"")
        }
    }
}
