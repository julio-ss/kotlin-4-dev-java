package br.jss.filezire.server.error

import br.jss.filezire.shared.ApiError
import br.jss.filezire.shared.ConflictType
import br.jss.filezire.shared.ErrorCode
import br.jss.filezire.shared.dto.DuplicateConflict
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

class StatusPagesTest {

    private fun ApplicationTestBuilder.setup() {
        application {
            install(ContentNegotiation) { json() }
            installErrorHandling()
            routing {
                get("/not-found") { throw ApiException.notFound("Produto") }
                get("/conflict") {
                    throw ApiException(
                        HttpStatusCode.Conflict, ErrorCode.DUPLICATE_CONFLICT, "Duplicidade",
                        conflicts = listOf(DuplicateConflict(ConflictType.NUMBER, "P", "1.0", "v1")),
                    )
                }
                get("/boom") { error("detalhe interno secreto") }
            }
        }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient { install(ClientContentNegotiation) { json() } }

    @Test
    fun `api exception becomes json error`() = testApplication {
        setup()
        val res = jsonClient().get("/not-found")
        assertEquals(HttpStatusCode.NotFound, res.status)
        assertEquals(ApiError(ErrorCode.NOT_FOUND, "Produto não encontrado(a)"), res.body<ApiError>())
    }

    @Test
    fun `conflicts are serialized`() = testApplication {
        setup()
        val res = jsonClient().get("/conflict")
        assertEquals(HttpStatusCode.Conflict, res.status)
        assertEquals(ConflictType.NUMBER, res.body<ApiError>().conflicts.single().type)
    }

    @Test
    fun `unexpected exception hides details`() = testApplication {
        setup()
        val res = jsonClient().get("/boom")
        assertEquals(HttpStatusCode.InternalServerError, res.status)
        assertEquals(ApiError(ErrorCode.INTERNAL, "Erro interno no servidor"), res.body<ApiError>())
    }

    @Test
    fun `unknown route returns json 404`() = testApplication {
        setup()
        val res = jsonClient().get("/nao-existe")
        assertEquals(HttpStatusCode.NotFound, res.status)
        assertEquals(ErrorCode.NOT_FOUND, res.body<ApiError>().code)
    }
}
