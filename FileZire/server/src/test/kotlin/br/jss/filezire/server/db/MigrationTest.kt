package br.jss.filezire.server.db

import br.jss.filezire.server.TestDb
import org.jetbrains.exposed.sql.selectAll
import kotlin.test.Test
import kotlin.test.assertEquals

class MigrationTest {

    private val db = TestDb.fresh()

    @Test
    fun `seeds the four default categories with release notes rules`() {
        val rows = db.tx {
            Categories.selectAll().associate { it[Categories.slug] to it[Categories.releaseNotesRequired] }
        }
        assertEquals(
            mapOf(
                "sistema-operacional" to true,
                "sdk" to true,
                "manual" to false,
                "informacao-tecnica" to false,
            ),
            rows,
        )
    }

    @Test
    fun `release notes search column is generated in portuguese`() {
        val matched = db.tx {
            exec(
                """
                WITH u AS (INSERT INTO users (login, display_name, password_hash, role) VALUES ('a', 'A', 'x', 'ADMIN') RETURNING id),
                     c AS (SELECT id FROM categories WHERE slug = 'sdk'),
                     p AS (INSERT INTO products (category_id, name) SELECT id, 'SDK Pagamentos' FROM c RETURNING id),
                     v AS (INSERT INTO versions (product_id, number, status, created_by)
                           SELECT p.id, '1.0', 'DRAFT', u.id FROM p, u RETURNING id)
                INSERT INTO release_notes (version_id, fixes) SELECT id, 'Corrigidas falhas de impressão' FROM v
                """.trimIndent()
            )
            exec("SELECT count(*) FROM release_notes WHERE search @@ plainto_tsquery('portuguese', 'falha corrigida')") {
                it.next(); it.getInt(1)
            }
        }
        assertEquals(1, matched)
    }

    @Test
    fun `same sha256 twice in the same version is rejected by the database`() {
        val error = runCatching {
            db.tx {
                exec(
                    """
                    WITH u AS (INSERT INTO users (login, display_name, password_hash, role) VALUES ('b', 'B', 'x', 'ADMIN') RETURNING id),
                         c AS (SELECT id FROM categories WHERE slug = 'manual'),
                         p AS (INSERT INTO products (category_id, name) SELECT id, 'Manual X' FROM c RETURNING id),
                         v AS (INSERT INTO versions (product_id, number, status, created_by)
                               SELECT p.id, '1.0', 'DRAFT', u.id FROM p, u RETURNING id)
                    INSERT INTO version_files (version_id, sha256, size, name, role)
                    SELECT id, repeat('a', 64), 1, n, 'MAIN' FROM v, (VALUES ('a.pdf'), ('b.pdf')) AS t(n)
                    """.trimIndent()
                )
            }
        }.exceptionOrNull()
        assert(error != null && "version_files_version_id_sha256_key" in error.message.orEmpty()) { "esperava violação de unicidade, veio: $error" }
    }
}
