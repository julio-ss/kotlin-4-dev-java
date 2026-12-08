package br.jss.filezire.server.db

/** Chaves de pg_advisory_xact_lock usadas para serializar operações entre transações. */
object Locks {
    /** Publicações (checagem de duplicidade de conteúdo é global). */
    const val PUBLISH = 7_340_001L

    /** Coleta de blobs órfãos (exclusivo) x criação de rascunhos que reaproveitam blobs (compartilhado). */
    const val BLOB_GC = 7_340_002L
}
