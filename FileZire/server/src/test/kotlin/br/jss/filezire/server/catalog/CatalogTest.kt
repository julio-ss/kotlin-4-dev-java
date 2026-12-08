package br.jss.filezire.server.catalog

import br.jss.filezire.server.TestEnv
import br.jss.filezire.server.auth
import br.jss.filezire.server.json
import br.jss.filezire.server.login
import br.jss.filezire.shared.Role
import br.jss.filezire.shared.VersionStatus
import br.jss.filezire.shared.dto.CategoryDto
import br.jss.filezire.shared.dto.ProductDto
import br.jss.filezire.shared.dto.SaveCategoryRequest
import br.jss.filezire.shared.dto.SaveProductRequest
import br.jss.filezire.shared.dto.VersionSummaryDto
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.http.HttpStatusCode
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogTest {

    private val env = TestEnv()

    @Test
    fun `lists categories and active products`() = env.test { client ->
        env.createUser("leitor", Role.READER)
        val p = env.createProduct("SO Terminal X")
        val inactive = env.createProduct("SO Antigo")
        env.services.catalog.updateProduct(inactive, SaveProductRequest(env.categoryId("sistema-operacional").toString(), "SO Antigo", active = false))
        val tokens = client.login("leitor")

        val cats = client.get("/categories") { auth(tokens) }.body<List<CategoryDto>>()
        assertEquals(4, cats.size)
        val so = cats.single { it.slug == "sistema-operacional" }
        val products = client.get("/categories/${so.id}/products") { auth(tokens) }.body<List<ProductDto>>()
        assertEquals(listOf(p.toString()), products.map { it.id })
    }

    @Test
    fun `versions sorted by semver when all numbers are semver`() = env.test { client ->
        val pub = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("SO Terminal X")
        val base = OffsetDateTime.now(env.clock)
        env.createVersion(p, "2.9.1", pub, publishedAt = base)
        env.createVersion(p, "2.10.0", pub, publishedAt = base.minusDays(5)) // publicada antes, mas é maior
        env.createVersion(p, "v1.0", pub, publishedAt = base.plusDays(1))
        val tokens = client.login("pub")
        val numbers = client.get("/products/$p/versions") { auth(tokens) }.body<List<VersionSummaryDto>>().map { it.number }
        assertEquals(listOf("2.10.0", "2.9.1", "v1.0"), numbers)
    }

    @Test
    fun `versions sorted by date when some number is not semver`() = env.test { client ->
        val pub = env.createUser("pub", Role.PUBLISHER)
        val p = env.createProduct("Manual Y", "manual")
        val base = OffsetDateTime.now(env.clock)
        env.createVersion(p, "2.0", pub, publishedAt = base.minus(Duration.ofDays(2)))
        env.createVersion(p, "Revisão Março", pub, publishedAt = base)
        env.createVersion(p, "1.0", pub, publishedAt = base.minus(Duration.ofDays(1)))
        val tokens = client.login("pub")
        val numbers = client.get("/products/$p/versions") { auth(tokens) }.body<List<VersionSummaryDto>>().map { it.number }
        assertEquals(listOf("Revisão Março", "1.0", "2.0"), numbers)
    }

    @Test
    fun `drafts are visible only to their author and admins`() = env.test { client ->
        val ana = env.createUser("ana", Role.PUBLISHER)
        env.createUser("bia", Role.PUBLISHER)
        env.createUser("admin", Role.ADMIN)
        val p = env.createProduct("SDK Pagamentos", "sdk")
        env.createVersion(p, "1.0.0", ana)
        env.createVersion(p, "1.1.0", ana, status = VersionStatus.DRAFT)

        assertEquals(2, client.get("/products/$p/versions") { auth(client.login("ana")) }.body<List<VersionSummaryDto>>().size)
        assertEquals(1, client.get("/products/$p/versions") { auth(client.login("bia")) }.body<List<VersionSummaryDto>>().size)
        assertEquals(2, client.get("/products/$p/versions") { auth(client.login("admin")) }.body<List<VersionSummaryDto>>().size)
    }

    @Test
    fun `publisher creates products, only admin edits them and manages categories, names are unique`() = env.test { client ->
        env.createUser("admin", Role.ADMIN)
        env.createUser("pub", Role.PUBLISHER)
        env.createUser("leitor", Role.READER)
        val pub = client.login("pub")
        val admin = client.login("admin")
        val sdk = env.categoryId("sdk").toString()

        assertEquals(HttpStatusCode.Forbidden, client.post("/products") { auth(client.login("leitor")); json(SaveProductRequest(sdk, "SDK Y")) }.status)
        val byPub = client.post("/products") { auth(pub); json(SaveProductRequest(sdk, "SDK P", active = false)) }
        assertEquals(HttpStatusCode.Created, byPub.status)
        val pubProduct = byPub.body<ProductDto>()
        assertTrue(pubProduct.active, "publicador não cria produto inativo")
        assertEquals(HttpStatusCode.Forbidden, client.put("/products/${pubProduct.id}") { auth(pub); json(SaveProductRequest(sdk, "SDK P2")) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/categories") { auth(pub); json(SaveCategoryRequest("Outra", "outra", false)) }.status)

        val created = client.post("/products") { auth(admin); json(SaveProductRequest(sdk, "SDK X", "desc")) }
        assertEquals(HttpStatusCode.Created, created.status)
        assertEquals(HttpStatusCode.Conflict, client.post("/products") { auth(pub); json(SaveProductRequest(sdk, "sdk x")) }.status)

        val cat = client.post("/categories") { auth(admin); json(SaveCategoryRequest("Firmware", "firmware", true)) }
        assertEquals(HttpStatusCode.Created, cat.status)
        val catId = cat.body<CategoryDto>().id
        assertEquals(HttpStatusCode.Conflict, client.post("/categories") { auth(admin); json(SaveCategoryRequest("FIRMWARE", "fw", false)) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/categories") { auth(admin); json(SaveCategoryRequest("Outra", "Com Espaço", false)) }.status)
        val renamed = client.put("/categories/$catId") { auth(admin); json(SaveCategoryRequest("Firmware POS", "firmware", false)) }
        assertEquals("Firmware POS", renamed.body<CategoryDto>().name)
    }
}
