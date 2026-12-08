package br.jss.filezire.shared

import kotlinx.serialization.Serializable

@Serializable
enum class Role { ADMIN, PUBLISHER, READER }

@Serializable
enum class VersionStatus { DRAFT, PUBLISHED, DISCONTINUED }

@Serializable
enum class FileRole { MAIN, ATTACHMENT }

@Serializable
enum class ConflictType {
    /** Número de versão já existe no mesmo produto. */
    NUMBER,

    /** Conteúdo (SHA-256) já existe em alguma versão do repositório. */
    CONTENT,
}

@Serializable
enum class UploadStatus { OPEN, COMPLETED, DISCARDED }
